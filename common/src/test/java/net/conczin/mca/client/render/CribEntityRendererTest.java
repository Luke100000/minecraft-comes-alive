package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.CribWoodType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.world.item.DyeColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CribEntityRendererTest {
    @Test
    void rebuildingCribTexturesReplacesOnlyTheSameVariant() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        // TextureManager checks the missing sprite during replacement, before a client exists here.
        var missing = MissingTextureAtlasSprite.class.getDeclaredField("missingTexture");
        missing.setAccessible(true);
        var previous = missing.get(null);
        try (var placeholder = new DynamicTexture(new NativeImage(1, 1, true));
             var textures = new TextureManager(null)) {
            if (previous == null) missing.set(null, placeholder);
            var oak = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.OAK, DyeColor.RED);
            var birch = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.BIRCH, DyeColor.RED);
            var blue = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.OAK, DyeColor.BLUE);
            assertNotEquals(oak, birch);
            assertNotEquals(oak, blue);
            var old = assertInstanceOf(DynamicTexture.class, textures.getTexture(oak, null));
            var other = textures.getTexture(birch, null);
            var rebuilt = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.OAK, DyeColor.RED);
            assertEquals(oak, rebuilt);
            assertNull(old.getPixels());
            assertSame(other, textures.getTexture(birch, null));
            assertNotNull(assertInstanceOf(DynamicTexture.class, textures.getTexture(oak, null)).getPixels());
        } finally {
            missing.set(null, previous);
        }
    }
}
