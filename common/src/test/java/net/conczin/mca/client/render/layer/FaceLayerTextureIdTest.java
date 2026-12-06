package net.conczin.mca.client.render.layer;

import net.conczin.mca.client.resources.EyeTextureLayers;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class FaceLayerTextureIdTest {
    @Test
    void generatedLayersDoNotCollideWhenEyePathsContainUnderscores() {
        Identifier first = Identifier.fromNamespaceAndPath("addon", "skins/face/a_b/c.png");
        Identifier second = Identifier.fromNamespaceAndPath("addon", "skins/face/a/b_c.png");

        assertNotEquals(
                FaceLayer.eyeTextureId(first, "primary", EyeTextureLayers.Side.FULL, 0),
                FaceLayer.eyeTextureId(second, "primary", EyeTextureLayers.Side.FULL, 0)
        );
    }

    @Test
    void generatedLayersKeepNamespaceAndPathBoundariesDistinct() {
        Identifier first = Identifier.fromNamespaceAndPath("a_b", "c/d.png");
        Identifier second = Identifier.fromNamespaceAndPath("a", "b_c/d.png");

        assertNotEquals(
                FaceLayer.eyeTextureId(first, "shadow", EyeTextureLayers.Side.LEFT, 0),
                FaceLayer.eyeTextureId(second, "shadow", EyeTextureLayers.Side.LEFT, 0)
        );
    }

    @Test
    void neutralEyeHeightVariantsHaveDistinctTextureIds() {
        Identifier eye = Identifier.parse("mca:skins/face/normal/2.png");
        assertEquals(4, IntStream.rangeClosed(-2, 1)
                .mapToObj(height -> FaceLayer.eyeTextureId(eye, "primary", EyeTextureLayers.Side.FULL, height))
                .distinct().count());
    }
}
