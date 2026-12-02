package net.conczin.mca.client.render;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.FamilyTreeTestSupport;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FirstPersonArmRenderTest {
    private static final PartPose SUBMITTED = new PartPose(1, 2, 3, 0.1F, 0.2F, 0.3F, 1, 1, 1);
    private static final PartPose ANIMATED = new PartPose(4, 5, 6, -0.3F, 0.5F, -0.7F, 1.2F, 0.8F, 1.1F);
    private static final PartPose SLEEVE = PartPose.offset(0, 1, 0);

    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void submissionDoesNotCompileArmGeometryBeforeItsRealDraw() {
        Hand hand = new Hand();
        List<Draw> queued = queue(hand);

        assertEquals(0, hand.skinCube.compiles, "Submitting an arm must not traverse its geometry");
        assertEquals(0, hand.clothingCube.compiles);
        assertEquals(2, queued.size());
        assertFalse(hand.skinSleeve.visible);

        try (ByteBufferBuilder storage = new ByteBufferBuilder(4096)) {
            BufferBuilder vertices = new BufferBuilder(storage, PrimitiveTopology.QUADS, DefaultVertexFormat.ENTITY);
            queued.forEach(draw -> draw.render(() -> draw.part.render(new PoseStack(), vertices, 0, 0)));
            try (MeshData mesh = vertices.buildOrThrow()) {
                assertEquals(72, mesh.drawState().vertexCount());
            }
            assertEquals(1, hand.skinCube.compiles);
            assertEquals(1, hand.clothingCube.compiles);
            assertSame(vertices, hand.skinCube.writer);
            assertSame(vertices, hand.clothingCube.writer);
        }
    }

    @Test
    void clothingUsesThePoseFromTheActualSkinDraw() {
        Hand hand = new Hand();
        List<Draw> queued = queue(hand);
        hand.clothingSleeve.loadPose(PartPose.offset(9, 9, 9));
        hand.clothingSleeve.visible = false;

        queued.get(0).render(() -> hand.skin.loadPose(ANIMATED));
        // Another animation may mutate the live player model before translucent geometry is drawn.
        hand.skin.loadPose(PartPose.ZERO);
        queued.get(1).render(() -> {
            assertEquals(ANIMATED, poseOf(hand.clothing));
            assertEquals(SLEEVE, poseOf(hand.clothingSleeve));
            assertTrue(hand.clothing.visible);
            assertTrue(hand.clothingSleeve.visible);
        });
        assertNull(FirstPersonArmRender.currentSubmission(hand.skin));
    }

    @Test
    void repeatedSubmissionsKeepTheirOwnAnimatedPose() {
        Hand hand = new Hand();
        List<Draw> first = queue(hand);
        List<Draw> second = queue(hand);

        first.get(0).render(() -> hand.skin.loadPose(ANIMATED));
        second.get(0).render(() -> hand.skin.loadPose(SUBMITTED));
        first.get(1).render(() -> assertEquals(ANIMATED, poseOf(hand.clothing)));
        second.get(1).render(() -> assertEquals(SUBMITTED, poseOf(hand.clothing)));
    }

    private static List<Draw> queue(Hand hand) {
        hand.skin.loadPose(SUBMITTED);
        List<Draw> queued = new ArrayList<>();
        FirstPersonArmRender.submit(hand.skin, hand.skinSleeve,
                () -> queued.add(new Draw(hand.skin)),
                new FirstPersonArmRender.Clothing(hand.clothing, hand.clothingSleeve),
                () -> queued.add(new Draw(hand.clothing)));
        return queued;
    }

    private static PartPose poseOf(ModelPart part) {
        return new PartPose(part.x, part.y, part.z, part.xRot, part.yRot, part.zRot,
                part.xScale, part.yScale, part.zScale);
    }

    private static final class Hand {
        final RecordingCube skinCube = new RecordingCube();
        final RecordingCube clothingCube = new RecordingCube();
        final ModelPart skinSleeve = new ModelPart(List.of(new RecordingCube()), Map.of());
        final ModelPart clothingSleeve = new ModelPart(List.of(new RecordingCube()), Map.of());
        final ModelPart skin = new ModelPart(List.of(skinCube), Map.of("sleeve", skinSleeve));
        final ModelPart clothing = new ModelPart(List.of(clothingCube), Map.of("sleeve", clothingSleeve));

        Hand() {
            clothingSleeve.setInitialPose(SLEEVE);
        }
    }

    private record Draw(ModelPart part, FirstPersonArmRender pair) implements FirstPersonArmRender.Submission {
        Draw(ModelPart part) {
            this(part, FirstPersonArmRender.currentSubmission(part));
        }

        @Override
        public FirstPersonArmRender mca$getFirstPersonArm() {
            return pair;
        }

        void render(Runnable draw) {
            FirstPersonArmRender.render(this, part, draw);
        }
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
