package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ModelPartFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FirstPersonArmSubmissionTest {
    @Test
    void deferredClothingFollowsRenderedSkinThroughActualMixins() {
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

        FirstPersonArmRender.submit(skin, skinSleeve,
                () -> collector.submitModelPart(skin, pose, skinType, 0, 0, null),
                new FirstPersonArmRender.Clothing(clothing, clothingSleeve),
                () -> collector.submitModelPart(clothing, pose, clothingType, 0, 0, null));
        assertEquals(0, skinCube.compiles);
        assertEquals(0, clothingCube.compiles);
        assertFalse(skinSleeve.visible);

        try (ByteBufferBuilder storage = new ByteBufferBuilder(4096)) {
            BufferBuilder vertices = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.ENTITY);
            var buffers = new MultiBufferSource.BufferSource(storage, new LinkedHashMap<>()) {
                @Override
                public VertexConsumer getBuffer(RenderType renderType) {
                    return vertices;
                }
            };
            var renderer = new ModelPartFeatureRenderer();
            skin.loadPose(animated);
            renderer.renderSolid(collector, buffers, null, null);
            assertEquals(1, skinCube.compiles);
            assertEquals(0, clothingCube.compiles);
            skin.loadPose(PartPose.ZERO);
            renderer.renderTranslucent(collector, buffers, null, null);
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
