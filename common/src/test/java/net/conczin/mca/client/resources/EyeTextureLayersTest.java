package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.EyeGenetics;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.Identifier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class EyeTextureLayersTest {
    @BeforeAll static void bootstrapMinecraft() {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
    }
    private static VillagerLike<?> preview(CompoundTag data) {
        return (VillagerLike<?>) Proxy.newProxyInstance(VillagerLike.class.getClassLoader(), new Class<?>[]{VillagerLike.class}, (proxy, method, args) -> {
            return switch (method.getName()) {
                case "getTrackedValue" -> ((CParameter<?, ?>) args[0]).load(data, RegistryAccess.EMPTY);
                case "getGenetics" -> new Genetics((VillagerLike<?>) proxy);
                case "getTraits" -> new Traits((VillagerLike<?>) proxy);
                case "getEyeDye" -> data.getIntOr("EyeColor", -1);
                case "getEyeLeftDye" -> data.getIntOr("EyeColorLeft", -1);
                case "getEyeHeightOffset" -> VillagerLike.normalizeEyeHeight(data.getIntOr("EyeHeight", 0));
                default -> throw new AssertionError("read-only appearance tried " + method.getName());
            };
        });
    }
    @Test void clientWithoutInitialSnapshotDoesNotInitializeGenetics() {
        CompoundTag snapshot = new CompoundTag(); snapshot.putFloat("GeneEyeColor", 0.6F);
        var villager = preview(snapshot); var before = snapshot.copy();
        CompoundTag legacy = new CompoundTag(); legacy.putFloat("Scalar", 0.6F);
        assertEquals(EyeGenetics.resolveLegacyNatural(legacy, false, false, false), EyeTextureLayers.getStaticEyeColor(villager, false));
        assertEquals(before, snapshot);
    }
    @Test void dyesAlbinismAndLocalExpressionKeepExistingPrecedence() {
        var genotype = new EyeGenetics.Genotype(new EyeGenetics.Locus(0, 0), new EyeGenetics.Locus(1, 1));
        var local = new EyeGenetics.LocalExpression(0.4F, 0.1F);
        CompoundTag snapshot = new CompoundTag(); snapshot.put(EyeGenetics.KEY, EyeGenetics.encode(genotype, local, new CompoundTag()));
        var villager = preview(snapshot);
        assertEquals(EyeGenetics.resolveNatural(genotype, null, false), EyeTextureLayers.getStaticEyeColor(villager, false));
        CompoundTag traits = new CompoundTag(); traits.putBoolean(Traits.HETEROCHROMIA.getId().toString(), true); snapshot.put("Traits", traits);
        assertEquals(EyeGenetics.resolveNatural(genotype, local, true), EyeTextureLayers.getStaticEyeColor(villager, true));
        traits.putBoolean(Traits.ALBINISM.getId().toString(), true);
        assertEquals(0xFFE8A0A0, EyeTextureLayers.getStaticEyeColor(villager, false));
        snapshot.putInt("EyeColorLeft", 0xFF112233); snapshot.putInt("EyeColor", 0xFF445566);
        assertEquals(0xFF112233, EyeTextureLayers.getStaticEyeColor(villager, true));
        assertEquals(0xFF445566, EyeTextureLayers.getStaticEyeColor(villager, false));
        snapshot.putInt("EyeColor", -1);
        assertEquals(0xFFE8A0A0, EyeTextureLayers.getStaticEyeColor(villager, false));
    }

    @Test void naturalColoursFollowSnapshotReplacementAndHeterochromiaChanges() {
        var snapshot = new CompoundTag();
        var genetics = preview(snapshot).getGenetics();
        snapshot.putFloat("GeneEyeColor", 0.0F);
        assertEquals(0xFF3A98E8, genetics.getNaturalEyeColor(false, false));
        snapshot.putFloat("GeneEyeColor", 0.35F);
        assertEquals(0xFF4CB346, genetics.getNaturalEyeColor(false, false));

        var legacy = new CompoundTag();
        legacy.putInt("Argb", 0xFF224466);
        legacy.putInt("HeteroArgb", 0xFF115599);
        legacy.putInt("HeteroLeftArgb", 0xFF557733);
        var eyes = new CompoundTag();
        eyes.put("LegacyNatural", legacy);
        snapshot.put(EyeGenetics.KEY, eyes);
        assertEquals(0xFF224466, genetics.getNaturalEyeColor(false, false));
        assertEquals(0xFF115599, genetics.getNaturalEyeColor(false, true));
        assertEquals(0xFF557733, genetics.getNaturalEyeColor(true, true));
        assertEquals(0xFF224466, genetics.getNaturalEyeColor(true, false));

        var genotype = new EyeGenetics.Genotype(new EyeGenetics.Locus(1, 1), new EyeGenetics.Locus(0, 1));
        snapshot.put(EyeGenetics.KEY, EyeGenetics.encode(genotype, null, new CompoundTag()));
        assertEquals(0xFF789959, genetics.getNaturalEyeColor(false, false));
    }

    @Test void fixedColorAlternateMustBeVisibleAndBelongToAnExistingStyle(@TempDir Path root) throws Exception {
        var style = Identifier.parse("pack:skins/face/normal/painted.png");
        var alternate = Identifier.parse("pack:skins/face/normal/painted_hetero.png");
        var info = new PackLocationInfo("eyes", Component.literal("Eyes"), PackSource.DEFAULT, Optional.empty());
        var base = root.resolve("assets/pack/" + style.getPath());
        var sibling = root.resolve("assets/pack/" + alternate.getPath());
        Files.createDirectories(base.getParent());
        var definition = new EyeDefinition(style, Gender.NEUTRAL, 1, Map.of());
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(style, definition));
        try (var pack = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(new PathPackResources(info, root)));
             var image = new NativeImage(64, 64, true)) {
            image.writeToFile(sibling);
            image.setPixel(10, 13, 0xFF0099EE);
            image.writeToFile(base);
            assertEquals(style, EyeTextureLayers.findHeterochromiaImage(style, pack), "A transparent alternate hides both eyes");
            image.setPixel(13, 13, 0xFFEE7733);
            image.writeToFile(sibling);
            EyeTextureLayers.clearTextureCaches();
            assertEquals(alternate, EyeTextureLayers.findHeterochromiaImage(style, pack));
            ClientAppearanceCatalog.clear();
            assertEquals(style, EyeTextureLayers.findHeterochromiaImage(style, pack), "No style before the new server sends its catalogue");

            var separate = new EyeDefinition(alternate, Gender.NEUTRAL, 1, Map.of());
            ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                    Map.of(style, definition, alternate, separate));
            EyeTextureLayers.clearTextureCaches();
            assertEquals(style, EyeTextureLayers.findHeterochromiaImage(style, pack), "Another eye style owns this artwork");
        } finally {
            EyeTextureLayers.clearTextureCaches();
            ClientAppearanceCatalog.clear();
        }
    }

    @Test void permanentlyClosedEyesDoNotUseTheBlinkOverride() {
        var closed = Identifier.parse("mca:skins/face/normal/blink.png");
        var open = Identifier.parse("mca:skins/face/normal/0.png");
        assertTrue(EyeTextureLayers.shouldRenderBlink(open, 51, false, false));
        assertFalse(EyeTextureLayers.shouldRenderBlink(open, 52, false, false));
        assertTrue(EyeTextureLayers.shouldRenderBlink(open, 52, true, false));
        assertTrue(EyeTextureLayers.shouldRenderBlink(open, 52, false, true));
        assertFalse(EyeTextureLayers.shouldRenderBlink(closed, 51, false, false));
        assertFalse(EyeTextureLayers.shouldRenderBlink(closed, 52, true, false));
        assertFalse(EyeTextureLayers.shouldRenderBlink(closed, 52, false, true));
    }

    @Test void bakedPlayerFaceUsesTheOriginalClosedArtwork() throws java.io.IOException {
        var closed = Identifier.parse("mca:skins/face/normal/blink.png");
        var definition = new EyeDefinition(closed, Gender.NEUTRAL, 1.0F, Map.of());
        var data = new CompoundTag();
        data.putInt("Gender", Gender.FEMALE.getId());
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(closed, definition));
        try (var in = getClass().getResourceAsStream("/assets/mca/" + closed.getPath());
             var artwork = NativeImage.read(java.util.Objects.requireNonNull(in));
             var base = new NativeImage(64, 64, true)) {
            var paint = EyeTextureLayers.capture(preview(data), ClientAppearanceCatalog.resolveEye(closed, Gender.FEMALE), definition, 0);
            assertEquals(closed, paint.texture());
            var baked = SkinExporter.bakePlayerSkin(base, null, 0xFFFFFFFF, false, artwork, paint);
            assertNotNull(baked);
            assertTrue(baked.hasFace(), "The player skin should carry the baked-face marker");
            try (var pixels = baked.pixels()) {
                int visible = 0;
                for (int x = 8; x < 16; x++) {
                    for (int y = 8; y < 16; y++) {
                        int original = artwork.getPixel(x, y);
                        int bakedPixel = pixels.getPixel(x, y);
                        if ((original >>> 24) == 0) {
                            assertEquals(0, bakedPixel >>> 24);
                        } else {
                            assertEquals(original, bakedPixel, "Baking should keep the original closed-eye colour");
                            visible++;
                        }
                    }
                }
                assertTrue(visible > 0, "The baked face actually contains the closed-eye artwork");
            }
        } finally {
            ClientAppearanceCatalog.clear();
        }
    }

    @Test void closedEyeHeightAppliesToExportedAndBakedFaces() {
        var closed = EyeTextureLayers.BLINK_TEXTURE;
        var definition = new EyeDefinition(closed, Gender.NEUTRAL, 1.0F, Map.of());
        var paint = new EyeTextureLayers.Appearance(closed, definition, -1, -1, -1, false, false, 1);
        try (var face = new NativeImage(64, 64, true); var base = new NativeImage(64, 64, true)) {
            face.setPixel(10, 14, 0xFF334455);
            SkinExporter.compositeFace(base, face, paint, 0);
            assertEquals(0xFF334455, base.getPixel(10, 13));
            assertEquals(0, base.getPixel(10, 14));
        }
    }

    @Test void exportedNeutralEyesAreOnePixelHigherForMaleVillagers() {
        assertEyePlacement(Gender.MALE, Gender.NEUTRAL, 1, 12, 11);
        assertEyePlacement(Gender.FEMALE, Gender.NEUTRAL, 1, 12, 12);
        assertEyePlacement(Gender.NEUTRAL, Gender.NEUTRAL, 1, 12, 12);
        assertEyePlacement(Gender.UNASSIGNED, Gender.NEUTRAL, 1, 12, 12);
        assertEyePlacement(Gender.MALE, Gender.MALE, 1, 11, 11);
        assertEyePlacement(Gender.MALE, Gender.FEMALE, 1, 12, 12);
        assertEyePlacement(Gender.MALE, Gender.NEUTRAL, 2, 24, 22);
        assertEyePlacement(Gender.MALE, Gender.NEUTRAL, 1, 8, 8);
    }

    @Test void manualEyeHeightMovesFixedAndTintedPixelsRelativeToGenderDefault() {
        assertEyePlacement(Gender.MALE, Gender.NEUTRAL, 1, 12, 10, -1);
        assertEyePlacement(Gender.MALE, Gender.NEUTRAL, 1, 12, 12, 1);
        assertEyePlacement(Gender.FEMALE, Gender.NEUTRAL, 1, 12, 11, -1);
        assertEyePlacement(Gender.FEMALE, Gender.FEMALE, 1, 12, 13, 1);
    }

    @Test void highResolutionEyeArtworkFitsTheActual64PixelExport() {
        CompoundTag data = new CompoundTag();
        data.putInt("Gender", Gender.MALE.getId());
        data.putInt("EyeColor", 0xFF336699);
        EyeDefinition definition = new EyeDefinition(Identifier.parse("mca:eye_test"), Gender.NEUTRAL, 1, Map.of());
        try (NativeImage face = new NativeImage(128, 128, true);
             NativeImage base = new NativeImage(64, 64, true);
             NativeImage blink = new NativeImage(64, 64, true)) {
            face.fillRect(18, 24, 2, 2, 0xFF443322);
            face.fillRect(20, 24, 2, 2, 0xFE00FF00);
            blink.setPixel(9, 14, 0xFF443322);
            compositeFace(base, face, blink, definition, preview(data));
            assertEquals(0xFF443322, base.getPixel(9, 11));
            assertNotEquals(0, base.getPixel(10, 11));
            assertEquals(0, base.getPixel(18, 22));
        }
    }

    @Test void unsafeManualHeightFallsBackForTheWholeEyeAndBlinkPair() {
        try (NativeImage open = new NativeImage(64, 64, true);
             NativeImage blink = new NativeImage(128, 128, true)) {
            open.setPixel(9, 12, 0xFF443322);
            blink.setPixel(18, 18, 0xFF443322);
            assertEquals(-1, EyeTextureLayers.effectiveHeight(open, blink, -1, -1));
            assertEquals(0, EyeTextureLayers.effectiveHeight(open, blink, 0, -2));
            blink.setPixel(18, 16, 0xFF443322);
            assertEquals(0, EyeTextureLayers.effectiveHeight(open, blink, -1, -1));
            assertEquals(0, EyeTextureLayers.effectiveHeight(open, null, -1, 0));
            open.setPixel(9, 15, 0xFF443322);
            assertEquals(0, EyeTextureLayers.effectiveHeight(open, blink, 0, 1));
        }
        try (NativeImage open = new NativeImage(64, 64, true);
             NativeImage unsupportedBlink = new NativeImage(64, 32, true)) {
            open.setPixel(9, 12, 0xFF443322);
            unsupportedBlink.setPixel(9, 12, 0xFF443322);
            assertEquals(0, EyeTextureLayers.effectiveHeight(open, unsupportedBlink, -1, 0));
        }
    }

    @Test void heightLabelTracksWhetherTheWholeArtworkActuallyMoved() {
        try (NativeImage open = new NativeImage(64, 64, true);
             NativeImage blink = new NativeImage(64, 64, true)) {
            open.setPixel(9, 9, 0xFFFFFFFF);
            blink.setPixel(9, 11, 0xFFFFFFFF);
            int maleHeight = EyeTextureLayers.effectiveHeight(open, blink, -1, -1);
            int femaleHeight = EyeTextureLayers.effectiveHeight(open, blink, 0, -1);
            assertEquals(0, EyeTextureLayers.displayedHeightOffset(-1, -1, maleHeight));
            assertEquals(-1, EyeTextureLayers.displayedHeightOffset(0, -1, femaleHeight));
        }
    }

    @Test void translationRetainsAllOutsideFacePixelsAndUnmodifiedMarkerValues() {
        try (NativeImage source = new NativeImage(128, 128, true)) {
            source.setPixel(18, 24, 0xFE00FF00);
            source.setPixel(22, 24, 0xFEFF0000);
            source.setPixel(20, 26, 0xFF443322);
            source.setPixel(33, 24, 0xFF112233);
            for (int height : new int[]{-1, 0, 1}) {
                try (NativeImage translated = EyeTextureLayers.translate(source, height)) {
                    assertEquals(0xFE00FF00, translated.getPixel(18, 24 + height * 2));
                    assertEquals(0xFEFF0000, translated.getPixel(22, 24 + height * 2));
                    assertEquals(0xFF443322, translated.getPixel(20, 26 + height * 2));
                    assertEquals(0xFF112233, translated.getPixel(33, 24));
                    if (height != 0) {
                        assertEquals(0, translated.getPixel(18, 24));
                    }
                }
            }
            assertEquals(0xFE00FF00, source.getPixel(18, 24));
            assertEquals(0xFF112233, source.getPixel(33, 24));
        }
    }

    @Test void exportedHeightRetainsDifferentIrisColorsAndFixedArtwork() {
        CompoundTag data = new CompoundTag();
        data.putInt("Gender", Gender.FEMALE.getId());
        data.putInt("EyeHeight", -1);
        data.putFloat("GeneEyeBrightness", 0.5F);
        data.putInt("EyeColor", 0xFF336699);
        data.putInt("EyeColorLeft", 0xFF112233);
        CompoundTag traits = new CompoundTag();
        traits.putBoolean(Traits.HETEROCHROMIA.getId().toString(), true);
        data.put("Traits", traits);
        EyeDefinition definition = new EyeDefinition(Identifier.parse("mca:eye_test"), Gender.NEUTRAL, 1, Map.of());
        try (NativeImage face = new NativeImage(64, 64, true);
             NativeImage blink = new NativeImage(64, 64, true);
             NativeImage base = new NativeImage(64, 64, true)) {
            face.setPixel(9, 12, 0xFE00FF00);
            face.setPixel(14, 12, 0xFE00FF00);
            face.setPixel(10, 13, 0xFF443322);
            blink.setPixel(9, 14, 0xFF443322);
            compositeFace(base, face, blink, definition, preview(data));
            assertEquals(0xFF336699, base.getPixel(9, 11));
            assertEquals(0xFF112233, base.getPixel(14, 11));
            assertEquals(0xFF443322, base.getPixel(10, 12));
            assertEquals(0, base.getPixel(9, 12));
            assertEquals(0, base.getPixel(14, 12));
            assertEquals(0, base.getPixel(10, 13));
        }
    }

    private static void assertEyePlacement(Gender villagerGender, Gender eyeGender, int scale, int sourceY, int expectedY) {
        assertEyePlacement(villagerGender, eyeGender, scale, sourceY, expectedY, 0);
    }

    private static void assertEyePlacement(Gender villagerGender, Gender eyeGender, int scale, int sourceY, int expectedY, int manualHeight) {
        CompoundTag data = new CompoundTag();
        data.putInt("Gender", villagerGender.getId());
        data.putInt("EyeColor", 0xFF336699);
        data.putInt("EyeHeight", manualHeight);
        EyeDefinition definition = new EyeDefinition(Identifier.parse("mca:eye_test"), eyeGender, 1, Map.of());
        int x = 9 * scale;
        try (NativeImage face = new NativeImage(64 * scale, 64 * scale, true);
             NativeImage base = new NativeImage(64 * scale, 64 * scale, true);
             NativeImage blink = new NativeImage(64, 64, true)) {
            face.setPixel(x, sourceY, 0xFF443322);
            face.setPixel(x + 1, sourceY, 0xFE00FF00);
            blink.setPixel(9, 14, 0xFF443322);
            compositeFace(base, face, blink, definition, preview(data));
            assertEquals(0xFF443322, base.getPixel(x, expectedY));
            assertNotEquals(0, base.getPixel(x + 1, expectedY));
            if (sourceY != expectedY) {
                assertEquals(0, base.getPixel(x, sourceY));
                assertEquals(0, base.getPixel(x + 1, sourceY));
            }
        }
    }

    private static void compositeFace(NativeImage base, NativeImage face, NativeImage blink, EyeDefinition definition, VillagerLike<?> villager) {
        int height = EyeTextureLayers.effectiveHeight(face, blink,
                EyeTextureLayers.defaultHeight(definition, villager.getGenetics().getGender()), villager.getEyeHeightOffset());
        var eyes = EyeTextureLayers.capture(villager, definition.id(), definition, height);
        SkinExporter.compositeFace(base, face, eyes, 0.0F);
    }
}
