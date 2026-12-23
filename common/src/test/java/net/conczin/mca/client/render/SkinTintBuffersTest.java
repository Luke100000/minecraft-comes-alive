package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.conczin.mca.FamilyTreeTestSupport;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class SkinTintBuffersTest {
    private static final Identifier SKIN = Identifier.parse("mca:test_skin");
    private static final Identifier SLIM = Identifier.parse("mca:test_skin_slim");
    private static final Identifier CLOTHING = Identifier.parse("mca:test_clothing");
    private static final int TINT = 0xFF804020;

    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void onlyGeometrySamplingTheSkinReceivesItsCurrentTint() {
        RecordingCollector recording = new RecordingCollector();
        SubmitNodeCollector tinted = SkinTintBuffers.wrap(recording.collector, SKIN, SLIM, TINT);
        PoseStack pose = new PoseStack();

        tinted.submitModel(null, null, pose, RenderTypes.entityTranslucent(SKIN),
                0, 0, 0x80FFFFFF, null, 0, null);
        assertEquals(0x80FFFFFF, recording.color, "Model collectors must receive the original color before splitting geometry");
        SkinTintBuffers.TintSubmission skinSubmission = () -> recording.context;
        SkinTintBuffers.withRenderedTint(skinSubmission, RenderTypes.entityTranslucent(SKIN),
                () -> assertEquals(TINT, SkinTintBuffers.currentRenderTint().skinTint()));

        tinted.order(3).submitModelPart(null, pose, RenderTypes.entitySolid(SLIM), 0, 0,
                null, false, false, 0xFF808080, null, 0);
        assertEquals(0xFF808080, recording.color);
        assertEquals(3, recording.order);
        SkinTintBuffers.withRenderedTint(skinSubmission, RenderTypes.entitySolid(SLIM),
                () -> assertEquals(TINT, SkinTintBuffers.currentRenderTint().skinTint()));

        tinted.submitModel(null, null, pose, RenderTypes.entityCutout(SKIN),
                0, 0, 0xFFFFFFFF, null, 0, null);
        assertEquals(0xFFFFFFFF, recording.color);

        tinted.submitModel(null, null, pose, RenderTypes.entityTranslucent(CLOTHING),
                0, 0, 0xFF123456, null, 0, null);
        assertEquals(0xFF123456, recording.color);

        tinted.submitModel(null, null, pose, RenderTypes.outline(SKIN),
                0, 0, 0xFFFFFFFF, null, 0, null);
        assertEquals(0xFFFFFFFF, recording.color);
        assertNull(recording.context);

        SkinTintBuffers.wrap(tinted, SKIN, SLIM, 0xFF204080)
                .submitModel(null, null, pose, RenderTypes.entityTranslucent(SKIN),
                        0, 0, 0xFFFFFFFF, null, 0, null);
        assertEquals(0xFFFFFFFF, recording.color);
        assertEquals(0xFF204080, recording.context.skinTint(), "Nested wrappers must use the current entity color");
        assertNull(SkinTintBuffers.currentSubmissionTint());
    }

    @Test
    void customGeometryTintIsDeferredAndTextureSpecific() {
        RecordingCollector recording = new RecordingCollector();
        SubmitNodeCollector tinted = SkinTintBuffers.wrap(recording.collector, SKIN, SLIM, TINT);
        PoseStack pose = new PoseStack();
        RecordingVertices vertices = new RecordingVertices();

        tinted.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SKIN), (matrix, buffer) -> {
            assertSame(vertices, buffer);
            assertEquals(TINT, SkinTintBuffers.currentRenderTint().skinTint());
            buffer.setColor(255, 255, 255, 128);
        });
        recording.geometry.render(pose.last(), vertices);
        assertEquals(0x80FFFFFF, vertices.color);
        assertNull(SkinTintBuffers.currentRenderTint());

        SubmitNodeCollector.CustomGeometryRenderer original = (matrix, buffer) -> buffer.setColor(0xFF123456);
        tinted.submitCustomGeometry(pose, RenderTypes.entitySolid(CLOTHING), original);
        recording.geometry.render(pose.last(), vertices);
        assertEquals(0xFF123456, vertices.color);
        assertNull(SkinTintBuffers.currentRenderTint());
    }

    @Test
    void renderContextKeepsModelColorsNeutralAndRestoresNestedScope() {
        SkinTintBuffers.TintSubmission submission = () ->
                new SkinTintBuffers.TintContext(SKIN, SLIM, TINT);

        assertThrows(IllegalStateException.class, () -> SkinTintBuffers.withRenderedTint(
                submission, RenderTypes.entitySolid(SKIN), () -> {
            assertEquals(TINT, SkinTintBuffers.currentRenderTint().skinTint());
            SkinTintBuffers.withRenderedTint(new Object(), RenderTypes.entitySolid(SKIN), () ->
                    assertNull(SkinTintBuffers.currentRenderTint()));
            assertEquals(TINT, SkinTintBuffers.currentRenderTint().skinTint());
            throw new IllegalStateException("render failure");
        }));

        assertNull(SkinTintBuffers.currentRenderTint());
    }

    @Test
    void activeTintStaysOnItsRenderThread() {
        SkinTintBuffers.TintSubmission submission = () -> new SkinTintBuffers.TintContext(SKIN, SLIM, TINT);
        SkinTintBuffers.TintContext[] seen = {submission.mca$getSkinTint()};
        SkinTintBuffers.withRenderedTint(submission, RenderTypes.entitySolid(SKIN), () -> {
            Thread worker = new Thread(() -> seen[0] = SkinTintBuffers.currentRenderTint());
            worker.start();
            assertDoesNotThrow(() -> worker.join());
        });
        assertNull(seen[0], "Chunk builders reserving vertices must not pick up the render thread's tint");
        assertNull(SkinTintBuffers.currentRenderTint());
    }

    @Test
    void recordedModelVerticesUseTheFinalBatchTexture() {
        SkinTintBuffers.TintSubmission submission = () -> new SkinTintBuffers.TintContext(SKIN, SLIM, TINT);
        int stride = DefaultVertexFormat.ENTITY.getVertexSize();
        SkinTintRanges ranges = new SkinTintRanges();
        SkinTintBuffers.withRenderedTint(submission, RenderTypes.entitySolid(SLIM), () -> {
            ranges.record(0, 2L * stride, SkinTintBuffers.currentRenderTint());
            SkinTintBuffers.withRenderedTint(new Object(), RenderTypes.entitySolid(SKIN), () ->
                    ranges.record(2L * stride, 3L * stride, SkinTintBuffers.currentRenderTint()));
            ranges.record(3L * stride, 4L * stride, SkinTintBuffers.currentRenderTint());
        });
        ByteBuffer clothing = whiteVertices(4);
        ranges.apply(RenderTypes.entitySolid(CLOTHING), clothing, DefaultVertexFormat.ENTITY);
        assertEquals(0x80FFFFFF, vertexColor(clothing, 0));
        ByteBuffer outline = whiteVertices(4);
        ranges.apply(RenderTypes.outline(SKIN), outline, DefaultVertexFormat.ENTITY);
        assertEquals(0x80FFFFFF, vertexColor(outline, 0));
        ByteBuffer skin = whiteVertices(4);
        ranges.apply(RenderTypes.entitySolid(SLIM), skin, DefaultVertexFormat.ENTITY);
        assertEquals(0x80804020, vertexColor(skin, 0));
        assertEquals(0x80804020, vertexColor(skin, 1));
        assertEquals(0x80FFFFFF, vertexColor(skin, 2));
        assertEquals(0x80804020, vertexColor(skin, 3));
        SkinTintBuffers.withRenderedTint(submission, RenderTypes.outline(SKIN), () ->
                assertNull(SkinTintBuffers.currentRenderTint()));
    }

    @Test
    void batchedEntitiesRetainIndependentVertexColorsAndAlpha() {
        int stride = DefaultVertexFormat.ENTITY.getVertexSize();
        SkinTintRanges ranges = new SkinTintRanges();
        ranges.record(0, stride, new SkinTintBuffers.TintContext(SKIN, SLIM, TINT));
        ranges.record(stride, 2L * stride, new SkinTintBuffers.TintContext(SKIN, SLIM, 0x00204080));
        ByteBuffer vertices = whiteVertices(3);
        int colorOffset = DefaultVertexFormat.ENTITY.getOffset(VertexFormatElement.COLOR);
        vertices.put(colorOffset, (byte) 128);
        vertices.put(colorOffset + 1, (byte) 128);
        vertices.put(colorOffset + 2, (byte) 128);
        vertices.put(0, (byte) 42);
        ranges.apply(RenderTypes.entitySolid(SKIN), vertices, DefaultVertexFormat.ENTITY);
        assertEquals(0x80402010, vertexColor(vertices, 0));
        assertEquals(0x80204080, vertexColor(vertices, 1));
        assertEquals(0x80FFFFFF, vertexColor(vertices, 2));
        assertEquals(42, vertices.get(0));
    }

    @Test
    void packedColorMultiplicationRespectsBufferPositionAndByteOrder() {
        int stride = DefaultVertexFormat.ENTITY.getVertexSize();
        ByteBuffer vertices = whiteVertices(3).order(ByteOrder.BIG_ENDIAN);
        vertices.position(stride);
        vertices.limit(2 * stride);
        SkinTintRanges ranges = new SkinTintRanges();
        ranges.record(0, stride, new SkinTintBuffers.TintContext(SKIN, SLIM, TINT));
        ranges.apply(RenderTypes.entitySolid(SKIN), vertices, DefaultVertexFormat.ENTITY);
        assertEquals(stride, vertices.position());
        assertEquals(2 * stride, vertices.limit());
        assertEquals(ByteOrder.BIG_ENDIAN, vertices.order());
        vertices.limit(vertices.capacity());
        assertEquals(0x80FFFFFF, vertexColor(vertices, 0));
        assertEquals(0x80804020, vertexColor(vertices, 1));
        assertEquals(0x80FFFFFF, vertexColor(vertices, 2));
    }

    private static ByteBuffer whiteVertices(int count) {
        int stride = DefaultVertexFormat.ENTITY.getVertexSize();
        int color = DefaultVertexFormat.ENTITY.getOffset(VertexFormatElement.COLOR);
        ByteBuffer result = ByteBuffer.allocate(count * stride);
        for (int i = 0; i < count; i++) {
            int offset = i * stride + color;
            result.put(offset, (byte) 255);
            result.put(offset + 1, (byte) 255);
            result.put(offset + 2, (byte) 255);
            result.put(offset + 3, (byte) 128);
        }
        return result;
    }

    private static int vertexColor(ByteBuffer vertices, int index) {
        int offset = index * DefaultVertexFormat.ENTITY.getVertexSize() +
                DefaultVertexFormat.ENTITY.getOffset(VertexFormatElement.COLOR);
        return (Byte.toUnsignedInt(vertices.get(offset + 3)) << 24) |
                (Byte.toUnsignedInt(vertices.get(offset)) << 16) |
                (Byte.toUnsignedInt(vertices.get(offset + 1)) << 8) |
                Byte.toUnsignedInt(vertices.get(offset + 2));
    }

    private static final class RecordingCollector {
        private int color;
        private int order;
        private SkinTintBuffers.TintContext context;
        private SubmitNodeCollector.CustomGeometryRenderer geometry;

        private final SubmitNodeCollector collector = (SubmitNodeCollector) Proxy.newProxyInstance(
                SubmitNodeCollector.class.getClassLoader(), new Class<?>[]{SubmitNodeCollector.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "submitModel" -> {
                            color = (int) args[6];
                            context = SkinTintBuffers.currentSubmissionTint();
                        }
                        case "submitModelPart" -> {
                            color = (int) args[8];
                            context = SkinTintBuffers.currentSubmissionTint();
                        }
                        case "submitCustomGeometry" -> geometry = (SubmitNodeCollector.CustomGeometryRenderer) args[2];
                        case "order" -> {
                            order = (int) args[0];
                            return proxy;
                        }
                        default -> throw new AssertionError(method.getName());
                    }
                    return null;
                });
    }

    private static final class RecordingVertices implements VertexConsumer {
        private int color;

        @Override
        public VertexConsumer addVertex(float x, float y, float z) { return this; }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return setColor((alpha << 24) | (red << 16) | (green << 8) | blue);
        }

        @Override
        public VertexConsumer setColor(int color) {
            this.color = color;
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

        @Override
        public VertexConsumer setLineWidth(float width) { return this; }
    }
}
