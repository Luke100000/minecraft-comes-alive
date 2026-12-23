package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SkinExporterTest {
    @Test
    void libraryHairTintsGrayStrandsButPreservesPaintedHairAndFlowers() {
        try (NativeImage hair = new NativeImage(4, 1, true);
             NativeImage result = new NativeImage(4, 1, true)) {
            // 26.x NativeImage uses ARGB. Brown and pink sampled from Flaming June (88191).
            hair.setPixel(0, 0, 0xFFCCCCCC);
            hair.setPixel(1, 0, 0xFFFF8FE6);
            hair.setPixel(2, 0, 0xFF9E6837);
            SkinExporter.compositeLibraryHair(result, hair, 0xFFAA552D);

            assertEquals(0xFF884424, result.getPixel(0, 0));
            assertEquals(0xFFFF8FE6, result.getPixel(1, 0), "pink flower");
            assertEquals(0xFF9E6837, result.getPixel(2, 0), "brown hair");
            assertEquals(0, result.getPixel(3, 0));
        }
    }

    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void malformedStoredSkinFallsBackToGenetics() {
        assertEquals(Identifier.parse("mca:skins/skin/female/2.png"),
                SkinExporter.getSkin(villagerWithSkin("not a resource identifier")));
    }

    @Test
    void validCustomSkinIsPreserved() {
        assertEquals(Identifier.parse("example:skins/custom.png"),
                SkinExporter.getSkin(villagerWithSkin("example:skins/custom.png")));
    }

    @Test
    void compositionAlignsStandardAndHighResolutionUvCoordinates() {
        try (NativeImage canvas = new NativeImage(128, 128, true);
             NativeImage standard = new NativeImage(64, 64, true);
             NativeImage highResolution = new NativeImage(128, 128, true)) {
            standard.setPixel(40, 8, 0xFF123456);
            highResolution.setPixel(81, 17, 0xFFABCDEF);

            SkinExporter.composite(canvas, standard, 0xFFFFFFFF);
            SkinExporter.composite(canvas, highResolution, 0xFFFFFFFF);

            assertEquals(0xFF123456, canvas.getPixel(80, 16));
            assertEquals(0xFF123456, canvas.getPixel(81, 16));
            assertEquals(0xFF123456, canvas.getPixel(80, 17));
            assertEquals(0xFFABCDEF, canvas.getPixel(81, 17));
            assertEquals(0, canvas.getPixel(40, 8));
        }
    }

    private static VillagerLike<?> villagerWithSkin(String skin) {
        return (VillagerLike<?>) Proxy.newProxyInstance(VillagerLike.class.getClassLoader(),
                new Class<?>[]{VillagerLike.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSkin" -> skin;
                    case "getGenetics" -> new Genetics((VillagerLike<?>) proxy);
                    case "getTrackedValue" -> args[0] == Genetics.SKIN.getParam() ? 0.5f : Gender.FEMALE;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bakesHighResolutionClothesWithoutTintingTheirPixels(boolean slim) {
        try (NativeImage skin = new NativeImage(64, 64, true);
             NativeImage clothes = new NativeImage(128, 128, true)) {
            skin.setPixel(8, 8, 0xFFFFFFFF);
            clothes.setPixel(42, 74, 0xFF0060FF);
            clothes.setPixel(94, 72, 0xFF403020);

            var result = SkinExporter.bakePlayerSkin(skin, clothes, 0xFFFF8040, slim, null, null);
            assertNotNull(result);
            try (NativeImage baked = result.pixels()) {
                assertEquals(128, baked.getWidth());
                assertEquals(0xFFFF8040, baked.getPixel(17, 17));
                assertEquals(0xFF0060FF, baked.getPixel(42, 74));
                assertEquals(0xFF403020, baked.getPixel(slim ? 92 : 94, 72));
            }
        }
    }

    @Test
    void acceptsANakedSkinAndRejectsMalformedSelectedClothes() {
        try (NativeImage skin = new NativeImage(64, 64, true);
             NativeImage invalid = new NativeImage(64, 32, true)) {
            var result = SkinExporter.bakePlayerSkin(skin, null, 0xFFFFFFFF, false, null, null);
            assertNotNull(result);
            try (NativeImage bare = result.pixels()) {
                assertEquals(64, bare.getWidth());
            }
            assertNull(SkinExporter.bakePlayerSkin(skin, invalid, 0xFFFFFFFF, false, null, null));
            assertNull(SkinExporter.bakePlayerSkin(null, null, 0xFFFFFFFF, false, null, null));
        }
    }

    @Test
    void preservesBodyAndOutfitWhenOptionalFaceCannotBeBaked() {
        var facePaint = new EyeTextureLayers.Appearance(Identifier.withDefaultNamespace("face.png"), null, 0, -1, -1, false, false, 0);
        try (NativeImage skin = new NativeImage(64, 64, true);
             NativeImage clothes = new NativeImage(64, 64, true);
             NativeImage malformedFace = new NativeImage(64, 32, true)) {
            skin.setPixel(8, 8, 0xFFFFFFFF);
            clothes.setPixel(20, 36, 0xFF0060FF);

            for (NativeImage face : new NativeImage[]{null, malformedFace}) {
                var result = SkinExporter.bakePlayerSkin(skin, clothes, 0xFFFF8040, false, face, facePaint);
                assertNotNull(result, "An unavailable face must not discard the baked appearance");
                try (NativeImage baked = result.pixels()) {
                    assertFalse(result.hasFace());
                    assertEquals(0xFFFF8040, baked.getPixel(8, 8));
                    assertEquals(0xFF0060FF, baked.getPixel(20, 36));
                }
            }
        }
    }
}
