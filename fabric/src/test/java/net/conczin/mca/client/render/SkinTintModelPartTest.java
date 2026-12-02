package net.conczin.mca.client.render;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.vertex.VertexFormat;

import net.minecraft.SharedConstants;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class SkinTintModelPartTest {
    @Test
    void skinCuboidsKeepTheOriginalWriterAndApplyTintExactlyOnce() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Identifier skin = Identifier.parse("mca:test_skin");
        RecordingCube parent = new RecordingCube();
        RecordingCube child = new RecordingCube();
        ModelPart model = new ModelPart(List.of(parent), Map.of("child", new ModelPart(List.of(child), Map.of())));
        VertexFormat format = DefaultVertexFormat.ENTITY;
        try (ByteBufferBuilder storage = new ByteBufferBuilder(2048)) {
            BufferBuilder vertices = new BufferBuilder(storage, PrimitiveTopology.QUADS, format);
            var type = RenderTypes.entitySolid(skin);
            SkinTintBuffers.TintSubmission submission = () -> new SkinTintBuffers.TintContext(skin, null, 0xFF804020);
            SkinTintBuffers.withRenderedTint(submission, type,
                    () -> model.render(new PoseStack(), vertices, 0, 0, 0x8080FFFF));

            try (MeshData mesh = vertices.buildOrThrow()) {
                assertEquals(48, mesh.drawState().vertexCount());
                ByteBuffer data = mesh.vertexBuffer();
                SkinTintRanges ranges = ((SkinTintRanges.Result) (Object) mesh.vertexBufferSlice()).mca$takeSkinTintRanges();
                ranges.apply(type, data, format);
                int colorOffset = format.getElement(DefaultVertexFormat.COLOR_SEMANTIC_NAME).offset();
                for (int vertex = 0; vertex < mesh.drawState().vertexCount(); vertex++) {
                    int offset = vertex * format.getVertexSize() + colorOffset;
                    assertEquals(0x40, Byte.toUnsignedInt(data.get(offset)));
                    assertEquals(0x40, Byte.toUnsignedInt(data.get(offset + 1)));
                    assertEquals(0x20, Byte.toUnsignedInt(data.get(offset + 2)));
                    assertEquals(0x80, Byte.toUnsignedInt(data.get(offset + 3)));
                }
            }
            assertSame(vertices, parent.writer, "A cuboid must receive the original writer so optimized renderers can use it");
            assertSame(vertices, child.writer);
        }
    }

    private static final class RecordingCube extends ModelPart.Cube {
        private VertexConsumer writer;

        RecordingCube() {
            super(0, 0, 0, 0, 0, 1, 1, 1, 0, 0, 0, false, 64, 64, EnumSet.allOf(Direction.class));
        }

        @Override
        public void compile(PoseStack.Pose pose, VertexConsumer vertices, int light, int overlay, int color) {
            writer = vertices;
            super.compile(pose, vertices, light, overlay, color);
        }
    }

}
