package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.resources.ResourceLocation;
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
    void mapIconCombinesTheFaceAndHatBeforeEnlargingEachPixel() {
        try (NativeImage skin = new NativeImage(64, 64, true)) {
            skin.setPixelRGBA(8, 8, 0xFF123456);
            skin.setPixelRGBA(15, 15, 0xFF000000);
            skin.setPixelRGBA(47, 15, 0x80FFFFFF);
            try (NativeImage icon = SkinExporter.createFaceIcon(skin)) {
                assertEquals(24, icon.getWidth());
                assertEquals(24, icon.getHeight());
                assertEquals(0xFF123456, icon.getPixelRGBA(2, 2));
                assertEquals(0, icon.getPixelRGBA(3, 2));
                assertEquals(0xFF808080, icon.getPixelRGBA(23, 23));
                assertEquals(0xFF000000, skin.getPixelRGBA(15, 15));
            }
        }
    }

    @Test
    void libraryHairTintsGrayStrandsButPreservesPaintedHairAndFlowers() {
        try (NativeImage hair = new NativeImage(4, 1, true);
             NativeImage result = new NativeImage(4, 1, true)) {
            // NativeImage uses ABGR. Brown and pink sampled from Flaming June (88191).
            hair.setPixelRGBA(0, 0, 0xFFCCCCCC);
            hair.setPixelRGBA(1, 0, 0xFFE68FFF);
            hair.setPixelRGBA(2, 0, 0xFF37689E);
            SkinExporter.compositeLibraryHair(result, hair, 0xFFAA552D);

            assertEquals(0xFF244488, result.getPixelRGBA(0, 0));
            assertEquals(0xFFE68FFF, result.getPixelRGBA(1, 0), "pink flower");
            assertEquals(0xFF37689E, result.getPixelRGBA(2, 0), "brown hair");
            assertEquals(0, result.getPixelRGBA(3, 0));
        }
    }

    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void malformedStoredSkinFallsBackToGenetics() {
        assertEquals(ResourceLocation.parse("mca:skins/skin/female/2.png"),
                VillagerAppearance.skinTexture(villagerWithSkin("not a resource identifier")));
    }

    @Test
    void validCustomSkinIsPreserved() {
        assertEquals(ResourceLocation.parse("example:skins/custom.png"),
                VillagerAppearance.skinTexture(villagerWithSkin("example:skins/custom.png")));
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
            skin.setPixelRGBA(8, 8, 0xFFFFFFFF);
            clothes.setPixelRGBA(42, 74, 0xFF0060FF);
            clothes.setPixelRGBA(94, 72, 0xFF403020);

            var result = SkinExporter.bakePlayerSkin(skin, clothes, 0xFFFF8040, slim, null, null);
            assertNotNull(result);
            try (NativeImage baked = result.pixels()) {
                assertEquals(128, baked.getWidth());
                assertEquals(0xFF4080FF, baked.getPixelRGBA(17, 17));
                assertEquals(0xFF0060FF, baked.getPixelRGBA(42, 74));
                assertEquals(0xFF403020, baked.getPixelRGBA(slim ? 92 : 94, 72));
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
        var facePaint = new SkinExporter.FacePaint(ResourceLocation.withDefaultNamespace("face.png"), 0, null, null);
        try (NativeImage skin = new NativeImage(64, 64, true);
             NativeImage clothes = new NativeImage(64, 64, true);
             NativeImage malformedFace = new NativeImage(64, 32, true)) {
            skin.setPixelRGBA(8, 8, 0xFFFFFFFF);
            clothes.setPixelRGBA(20, 36, 0xFF0060FF);

            for (NativeImage face : new NativeImage[]{null, malformedFace}) {
                var result = SkinExporter.bakePlayerSkin(skin, clothes, 0xFFFF8040, false, face, facePaint);
                assertNotNull(result, "An unavailable face must not discard the baked appearance");
                try (NativeImage baked = result.pixels()) {
                    assertFalse(result.hasFace());
                    assertEquals(0xFF4080FF, baked.getPixelRGBA(8, 8));
                    assertEquals(0xFF0060FF, baked.getPixelRGBA(20, 36));
                }
            }
        }
    }
}
