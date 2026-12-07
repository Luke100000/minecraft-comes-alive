package net.conczin.mca.client.resources;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SkinExporterTest {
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

            try (NativeImage baked = SkinExporter.bakePlayerSkin(skin, clothes, 0xFFFF8040, slim, null, null)) {
                assertNotNull(baked);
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
             NativeImage invalid = new NativeImage(64, 32, true);
             NativeImage bare = SkinExporter.bakePlayerSkin(skin, null, 0xFFFFFFFF, false, null, null)) {
            assertNotNull(bare);
            assertEquals(64, bare.getWidth());
            assertNull(SkinExporter.bakePlayerSkin(skin, invalid, 0xFFFFFFFF, false, null, null));
            assertNull(SkinExporter.bakePlayerSkin(null, null, 0xFFFFFFFF, false, null, null));
        }
    }
}
