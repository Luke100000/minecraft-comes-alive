package net.conczin.mca.client.render;

import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.CribWoodType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.conczin.mca.client.gui.immersive_library.HeadlessTextureDevice;
import net.conczin.mca.mixin.client.TextureManagerAccessor;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.world.item.DyeColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(HeadlessTextureDevice.class)
class CribEntityRendererTest {
    @Test
    void rebuildingCribTexturesReplacesOnlyTheSameVariant() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        try (var textures = new TestTextureManager()) {
            var oak = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.OAK, DyeColor.RED);
            var birch = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.BIRCH, DyeColor.RED);
            var blue = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.OAK, DyeColor.BLUE);
            assertNotEquals(oak, birch);
            assertNotEquals(oak, blue);
            var old = assertInstanceOf(DynamicTexture.class, GeneratedTextures.registered(textures, oak));
            var other = GeneratedTextures.registered(textures, birch);
            var rebuilt = CribEntityRenderer.generateMultiTexture(textures, CribWoodType.OAK, DyeColor.RED);
            assertEquals(oak, rebuilt);
            assertTrue(old.getPixels().isClosed());
            assertSame(other, GeneratedTextures.registered(textures, birch));
            assertFalse(assertInstanceOf(DynamicTexture.class, GeneratedTextures.registered(textures, oak)).getPixels().isClosed());
        }
    }

    private static final class TestTextureManager extends TextureManager implements TextureManagerAccessor {
        private TestTextureManager() {
            super(null);
        }

        @Override
        @SuppressWarnings("unchecked")
        public Map<Identifier, AbstractTexture> mca$getRegisteredTextures() {
            try {
                var field = TextureManager.class.getDeclaredField("byPath");
                field.setAccessible(true);
                return (Map<Identifier, AbstractTexture>) field.get(this);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }
    }
}
