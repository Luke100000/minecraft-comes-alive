package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.FamilyTreeTestSupport;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
        assertEquals(0x80804020, recording.color);
        assertEquals(0x80FFFFFF, recording.context.originalColor());

        tinted.order(3).submitModelPart(null, pose, RenderTypes.entitySolid(SLIM), 0, 0,
                null, false, false, 0xFF808080, null, 0);
        assertEquals(0xFF402010, recording.color);
        assertEquals(3, recording.order);

        tinted.submitModel(null, null, pose, RenderTypes.entityCutout(SKIN),
                0, 0, 0xFFFFFFFF, null, 0, null);
        assertEquals(TINT, recording.color, "Separate submissions using the same texture also need tint");

        tinted.submitModel(null, null, pose, RenderTypes.entityTranslucent(CLOTHING),
                0, 0, 0xFF123456, null, 0, null);
        assertEquals(0xFF123456, recording.color);

        tinted.submitModel(null, null, pose, RenderTypes.outline(SKIN),
                0, 0, 0xFFFFFFFF, null, 0, null);
        assertEquals(0xFFFFFFFF, recording.color);

        SkinTintBuffers.wrap(tinted, SKIN, SLIM, 0xFF204080)
                .submitModel(null, null, pose, RenderTypes.entityTranslucent(SKIN),
                        0, 0, 0xFFFFFFFF, null, 0, null);
        assertEquals(0xFF204080, recording.color, "Nested wrappers must not multiply two entity colors");
        assertNull(SkinTintBuffers.currentSubmissionTint());
    }

    @Test
    void customGeometryTintIsDeferredAndTextureSpecific() {
        RecordingCollector recording = new RecordingCollector();
        SubmitNodeCollector tinted = SkinTintBuffers.wrap(recording.collector, SKIN, SLIM, TINT);
        PoseStack pose = new PoseStack();
        RecordingVertices vertices = new RecordingVertices();

        tinted.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SKIN),
                (matrix, buffer) -> buffer.setColor(255, 255, 255, 128));
        recording.geometry.render(pose.last(), vertices);
        assertEquals(0x80804020, vertices.color);

        SubmitNodeCollector.CustomGeometryRenderer original = (matrix, buffer) -> buffer.setColor(0xFF123456);
        tinted.submitCustomGeometry(pose, RenderTypes.entitySolid(CLOTHING), original);
        assertSame(original, recording.geometry);
        recording.geometry.render(pose.last(), vertices);
        assertEquals(0xFF123456, vertices.color);
    }

    @Test
    void emfOverrideUsesOriginalColorAndScopesItToOneDraw() {
        SkinTintBuffers.TintSubmission submission = () ->
                new SkinTintBuffers.TintContext(SKIN, SLIM, TINT, 0x80FFFFFF);

        assertThrows(IllegalStateException.class, () -> SkinTintBuffers.withRenderedTint(submission, () -> {
            assertEquals(0x80FFFFFF, SkinTintBuffers.colorForTextureOverride(
                    RenderTypes.entitySolid(CLOTHING), 0x80804020));
            assertEquals(0x80804020, SkinTintBuffers.colorForTextureOverride(
                    RenderTypes.entitySolid(SLIM), 0x80FFFFFF));
            SkinTintBuffers.withRenderedTint(new Object(), () ->
                    assertEquals(0xFF123456, SkinTintBuffers.colorForTextureOverride(
                            RenderTypes.entitySolid(SKIN), 0xFF123456)));
            assertEquals(0x80804020, SkinTintBuffers.colorForTextureOverride(
                    RenderTypes.entitySolid(SKIN), 0x80FFFFFF));
            throw new IllegalStateException("render failure");
        }));

        assertEquals(0xFF123456, SkinTintBuffers.colorForTextureOverride(
                RenderTypes.entitySolid(SKIN), 0xFF123456));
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
