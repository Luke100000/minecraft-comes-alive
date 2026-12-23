package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.FamilyTreeTestSupport;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class SkinTintBuffersTest {
    @Test
    void onlyGeometrySamplingTheSkinReceivesItsCurrentTint() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        ResourceLocation skin = ResourceLocation.parse("mca:test_skin");
        ResourceLocation slim = ResourceLocation.parse("mca:test_skin_slim");
        ResourceLocation clothing = ResourceLocation.parse("mca:test_clothing");
        RecordingVertices vertices = new RecordingVertices();
        MultiBufferSource original = type -> vertices;
        MultiBufferSource tinted = SkinTintBuffers.wrap(original, skin, slim, 0xFF804020);

        tinted.getBuffer(RenderType.entityTranslucent(skin)).setColor(0x80FFFFFF);
        assertEquals(0x80804020, vertices.color);
        tinted.getBuffer(RenderType.entitySolid(slim)).addVertex(0, 0, 0, 0xFF808080,
                0, 0, 0, 0, 0, 1, 0);
        assertEquals(0xFF402010, vertices.color);
        tinted.getBuffer(RenderType.entityCutoutNoCull(skin)).setColor(255, 255, 255, 255);
        assertEquals(0xFF804020, vertices.color, "A separate draw using the same texture also needs skin color");

        assertSame(vertices, tinted.getBuffer(RenderType.entityTranslucent(clothing)));
        tinted.getBuffer(RenderType.entityTranslucent(clothing)).setColor(0xFF123456);
        assertEquals(0xFF123456, vertices.color);
        assertSame(vertices, tinted.getBuffer(RenderType.outline(skin)));

        SkinTintBuffers.wrap(original, skin, slim, 0xFF204080)
                .getBuffer(RenderType.entityTranslucent(skin)).setColor(0xFFFFFFFF);
        assertEquals(0xFF204080, vertices.color);
    }

    private static final class RecordingVertices implements VertexConsumer {
        private int color;

        @Override
        public VertexConsumer addVertex(float x, float y, float z) { return this; }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            color = (alpha << 24) | (red << 16) | (green << 8) | blue;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) { return this; }

        @Override
        public VertexConsumer setUv1(int u, int v) { return this; }

        @Override
        public VertexConsumer setUv2(int u, int v) { return this; }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
