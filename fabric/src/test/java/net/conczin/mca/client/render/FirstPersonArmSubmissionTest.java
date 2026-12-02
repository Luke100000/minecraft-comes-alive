package net.conczin.mca.client.render;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.SharedConstants;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Unit;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FirstPersonArmSubmissionTest {
    @Test
    void deferredClothingFollowsRenderedSkinThroughNativeModelSubmissions() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        RecordingCube skinCube = new RecordingCube();
        RecordingCube clothingCube = new RecordingCube();
        ModelPart skinSleeve = new ModelPart(List.of(new RecordingCube()), Map.of());
        ModelPart clothingSleeve = new ModelPart(List.of(new RecordingCube()), Map.of());
        ModelPart skin = new ModelPart(List.of(skinCube), Map.of("sleeve", skinSleeve));
        ModelPart clothing = new ModelPart(List.of(clothingCube), Map.of("sleeve", clothingSleeve));
        PartPose animated = new PartPose(4, 5, 6, -.3F, .5F, -.7F, 1.2F, .8F, 1.1F);
        PartPose sleevePose = PartPose.offset(0, 1, 0);
        clothingSleeve.setInitialPose(sleevePose);
        clothingSleeve.visible = false;
        var submissions = new SubmitNodeStorage();
        var collector = submissions.order(0);
        PoseStack pose = new PoseStack();
        var skinType = RenderTypes.entitySolid(Identifier.parse("mca:test_skin"));
        var clothingType = RenderTypes.entityTranslucent(Identifier.parse("mca:test_clothing"));

        assertFalse(skinType.hasBlending());
        assertTrue(clothingType.hasBlending());
        assertFalse(clothingType.forceSolidModelPhase());
        // submitModel queries Minecraft's active game renderer in 26.3.
        // Construct the same Model.Simple submissions and queue them in their native phases.
        FirstPersonArmRender.submit(skin, skinSleeve,
                () -> collector.solid.submit(submit(skin, pose, skinType)),
                new FirstPersonArmRender.Clothing(clothing, clothingSleeve),
                () -> collector.translucentModels.submit(submit(clothing, pose, clothingType)));
        assertEquals(0, skinCube.compiles);
        assertEquals(0, clothingCube.compiles);
        assertFalse(skinSleeve.visible);

        // Drain the actual phases without initializing Minecraft's GPU and texture managers.
        List<ModelFeatureRenderer.Submit<?>> queued = new ArrayList<>();
        submissions.drainPhases(phase -> phase.sortInto((submit, ordered) ->
                queued.add((ModelFeatureRenderer.Submit<?>) submit)));
        assertEquals(2, queued.size());
        assertSame(skin, queued.get(0).model().root());
        assertSame(clothing, queued.get(1).model().root());
        var skinPair = ((FirstPersonArmRender.Submission) (Object) queued.get(0)).mca$getFirstPersonArm();
        assertNotNull(skinPair);
        assertSame(skinPair, ((FirstPersonArmRender.Submission) (Object) queued.get(1)).mca$getFirstPersonArm());
        // Transform the real renderer as well, checking that its mixin targets resolve.
        assertNotNull(new ModelFeatureRenderer());

        try (ByteBufferBuilder storage = new ByteBufferBuilder(4096)) {
            BufferBuilder vertices = new BufferBuilder(storage, PrimitiveTopology.QUADS, DefaultVertexFormat.ENTITY);
            skin.loadPose(animated);
            render(queued.get(0), vertices);
            assertEquals(1, skinCube.compiles);
            assertEquals(0, clothingCube.compiles);
            skin.loadPose(PartPose.ZERO);
            render(queued.get(1), vertices);
            assertEquals(animated, poseOf(clothing));
            assertEquals(sleevePose, poseOf(clothingSleeve));
            assertTrue(clothingSleeve.visible);
            assertEquals(1, clothingCube.compiles);
            assertSame(vertices, skinCube.writer);
            assertSame(vertices, clothingCube.writer);
            try (MeshData mesh = vertices.buildOrThrow()) {
                assertEquals(72, mesh.drawState().vertexCount());
            }
        }
    }

    private static ModelFeatureRenderer.Submit<Unit> submit(ModelPart part, PoseStack pose, RenderType type) {
        return new ModelFeatureRenderer.Submit<>(type, pose.last().copy(), new Model.Simple(part, texture -> type),
                Unit.INSTANCE, 0, 0, -1, null, null);
    }

    private static <S> void render(ModelFeatureRenderer.Submit<S> submit, VertexConsumer vertices) {
        PoseStack pose = new PoseStack();
        pose.last().set(submit.pose());
        submit.model().setupAnim(submit.state());
        FirstPersonArmRender.render(submit, submit.model().root(), () ->
                submit.model().renderToBuffer(pose, vertices, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor()));
    }

    private static PartPose poseOf(ModelPart part) {
        return new PartPose(part.x, part.y, part.z, part.xRot, part.yRot, part.zRot,
                part.xScale, part.yScale, part.zScale);
    }

    private static final class RecordingCube extends ModelPart.Cube {
        int compiles;
        VertexConsumer writer;

        RecordingCube() {
            super(0, 0, 0, 0, 0, 1, 1, 1, 0, 0, 0, false, 64, 64, EnumSet.allOf(Direction.class));
        }

        @Override
        public void compile(PoseStack.Pose pose, VertexConsumer vertices, int light, int overlay, int color) {
            compiles++;
            writer = vertices;
            super.compile(pose, vertices, light, overlay, color);
        }
    }
}
