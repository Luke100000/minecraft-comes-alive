package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.conczin.mca.client.model.MCAModelGeometry;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.layer.ClothingLayer;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.resources.EyeStyles;
import net.minecraft.SharedConstants;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.resources.Identifier;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;
import sun.misc.Unsafe;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ThirdPersonPoseSubmissionTest {
    @Test
    void clothingLegFollowsSkinWhenAnimationChangesDuringDeferredDraw() throws ReflectiveOperationException {
        assertClothingFollowsSkin(false, Identifier.parse("mca:test_skin"), Identifier.parse("mca:temp"), false, false);
    }

    @Test
    void unrelatedPlayerModelSubmissionDoesNotReplaceTheSkinPose() throws ReflectiveOperationException {
        assertClothingFollowsSkin(false, Identifier.parse("mca:test_skin"), Identifier.parse("mca:temp"), true, false);
    }

    @Test
    void clothingFollowsSkinWhenADistantTranslucentModelIsSubmittedAfterIt() throws ReflectiveOperationException {
        assertClothingFollowsSkin(false, Identifier.parse("mca:test_skin"), Identifier.parse("mca:temp"), false, true);
    }

    @Test
    void outlineOnlyClothingFollowsSkinEvenWhenTextureBucketsWouldDrawClothingFirst() throws ReflectiveOperationException {
        assertClothingFollowsSkinWithReversedBuckets(true);
    }

    @Test
    void opaqueClothingFollowsSkinEvenWhenTextureBucketsWouldDrawClothingFirst() throws ReflectiveOperationException {
        assertClothingFollowsSkinWithReversedBuckets(false);
    }

    private static void assertClothingFollowsSkinWithReversedBuckets(boolean outlined) throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Identifier first = Identifier.parse("test:solid_0");
        // Vanilla batches solid submissions by RenderType in a HashMap. Select
        // two actual materials whose buckets would draw the clothing first.
        for (int i = 1; i < 64; i++) {
            Identifier second = Identifier.parse("test:solid_" + i);
            RenderType a = outlined ? RenderTypes.outline(first) : RenderTypes.entityCutout(first);
            RenderType b = outlined ? RenderTypes.outline(second) : RenderTypes.entityCutout(second);
            Map<RenderType, Boolean> buckets = new HashMap<>();
            buckets.put(a, true);
            buckets.put(b, false);
            if (buckets.keySet().iterator().next() == b) {
                assertClothingFollowsSkin(outlined, first, second, false, false);
                return;
            }
            buckets.clear();
            buckets.put(b, true);
            buckets.put(a, false);
            if (buckets.keySet().iterator().next() == a) {
                assertClothingFollowsSkin(outlined, second, first, false, false);
                return;
            }
        }
        throw new AssertionError("Could not find distinct solid texture buckets");
    }

    @SuppressWarnings("unchecked")
    private static void assertClothingFollowsSkin(boolean outlineOnly, Identifier skin, Identifier clothing,
                                                  boolean submitUnrelatedModel, boolean submitDistantModel) throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // The headless fixture tests draw order. Supply a resource lookup result without a GPU.
        var field = VillagerLayer.class.getDeclaredField("TEXTURE_EXIST_CACHE");
        field.setAccessible(true);
        var availability = (Map<Identifier, Boolean>) field.get(null);
        Boolean previous = availability.put(clothing, true);
        try {
            drawClothing(outlineOnly, skin, clothing, submitUnrelatedModel, submitDistantModel);
        } finally {
            if (previous == null) {
                availability.remove(clothing);
            } else {
                availability.put(clothing, previous);
            }
        }
    }

    private static VillagerEntityMCARenderer headlessRenderer(PlayerModel skin) throws ReflectiveOperationException {
        // The headless fixture uses the production texture and render-type selection without a live graphics context.
        var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var renderer = (VillagerEntityMCARenderer) ((Unsafe) unsafeField.get(null))
                .allocateInstance(VillagerEntityMCARenderer.class);
        var model = LivingEntityRenderer.class.getDeclaredField("model");
        model.setAccessible(true);
        model.set(renderer, skin);
        return renderer;
    }

    private static void drawClothing(boolean outlineOnly, Identifier skinTexture, Identifier clothingTexture,
                                     boolean submitUnrelatedModel, boolean submitDistantModel) throws ReflectiveOperationException {
        ModelPart baked = LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, false),
                64, 64).bakeRoot();
        ModelPart leg = baked.getChild("right_leg");
        ModelPart.Cube drawAnimation = new ModelPart.Cube(0, 0, 0, 0, 0, 1, 1, 1,
                0, 0, 0, false, 64, 64, EnumSet.allOf(Direction.class)) {
            @Override
            public void compile(PoseStack.Pose pose, VertexConsumer vertices, int light, int overlay, int color) {
                // Emulate an animation mod adjusting a limb after setupAnim, before its vertices are emitted.
                leg.yRot = 0.6F;
                super.compile(pose, vertices, light, overlay, color);
            }
        };
        Map<String, ModelPart> children = new LinkedHashMap<>();
        for (String part : List.of("head", "body", "left_arm", "right_arm", "left_leg", "right_leg")) {
            children.put(part, baked.getChild(part));
        }
        PlayerModel skin = new PlayerModel(new ModelPart(List.of(drawAnimation), children), false);
        VillagerOverlayModel clothing = new VillagerOverlayModel(LayerDefinition.create(
                MCAModelGeometry.overlayData(new CubeDeformation(0.0625F), false), 64, 64).bakeRoot(), false);
        var villagerRenderer = headlessRenderer(skin);
        ClothingLayer layer = new ClothingLayer(villagerRenderer, clothing, false);
        var state = new VillagerRenderState();
        state.body = new DynamicSkinCache.BodyTextures(skinTexture, clothingTexture, 0xFFFFFFFF, false);
        VillagerStateHolder.require(state).mca$setVillagerRenderData(new VillagerRenderData(
                VillagerLike.PlayerModel.VILLAGER, visuals(clothingTexture)));
        state.ageInTicks = 20.25F;
        if (outlineOnly) {
            state.isInvisible = true;
            state.isInvisibleToPlayer = true;
            state.outlineColor = 0xFFFFFFFF;
        }
        var submissions = new HeadlessSubmitNodeStorage();
        PoseStack pose = new PoseStack();
        RenderType skinType = villagerRenderer.getRenderType(state, !outlineOnly, false, outlineOnly);
        DeferredPlayerPose.submitPrimary(skin, state, () -> submissions.submitModel(skin, state, pose, skinType,
                0, 0, -1, null, state.outlineColor));
        skin.setupAnim(state);
        leg.yRot = -0.25F;
        if (submitUnrelatedModel) {
            PlayerModel unrelated = new PlayerModel(LayerDefinition.create(
                    PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64).bakeRoot(), false);
            submissions.submitModel(unrelated, state, pose, unrelated.renderType(Identifier.parse("mca:unrelated")),
                    0, 0, -1, null, state.outlineColor);
        }
        layer.submit(pose, submissions, 0, state, 0, 0);
        if (submitDistantModel) {
            PlayerModel distant = new PlayerModel(LayerDefinition.create(
                    PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64).bakeRoot(), false);
            PoseStack distantPose = new PoseStack();
            distantPose.translate(0, 0, 4);
            submissions.submitModel(distant, state, distantPose, distant.renderType(Identifier.parse("mca:distant")),
                    0, 0, -1, null, state.outlineColor);
        }

        try (ByteBufferBuilder storage = new ByteBufferBuilder(32768)) {
            BufferBuilder vertices = new BufferBuilder(storage, PrimitiveTopology.QUADS, DefaultVertexFormat.ENTITY);
            List<ModelFeatureRenderer.Submit<?>> queued = new ArrayList<>();
            submissions.drainPhases(phase -> phase.sortInto((submit, ordered) ->
                    queued.add((ModelFeatureRenderer.Submit<?>) submit)));
            // Transform the real renderer to validate the hook; phase draining avoids GPU initialization.
            assertNotNull(new ModelFeatureRenderer());
            for (var submit : queued) {
                render(submit, vertices);
            }
            assertEquals(0.6F, skin.rightLeg.yRot, "skin animation executes during the draw");
            assertEquals(0.6F, clothing.rightLeg.yRot, "clothing must use the visible skin's leg rotation");
            try (MeshData mesh = vertices.buildOrThrow()) {
                assertEquals(0, mesh.drawState().vertexCount() % 4);
            }
        }
    }

    private static final class HeadlessSubmitNodeStorage extends SubmitNodeStorage {
        @Override
        public SubmitNodeCollection order(int order) {
            return getSubmitsPerOrder().computeIfAbsent(order, ignored -> new SubmitNodeCollection(false, seeThrough()) {
                @Override
                public <S> void submitModel(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType,
                                            int light, int overlay, int color, @Nullable UvMapping uvMapping, int outlineColor) {
                    if (renderType.isOutline()) {
                        super.submitModel(model, state, poseStack, renderType, light, overlay, color, uvMapping, outlineColor);
                        return;
                    }
                    assertEquals(0, outlineColor);
                    // Route each non-water-mask fixture through its actual native ordered phases
                    // without querying the GPU-backed water-mask render type.
                    var submit = new ModelFeatureRenderer.Submit<S>(renderType, poseStack.last().copy(), model, state,
                            light, overlay, color, uvMapping, null);
                    if (!renderType.forceSolidModelPhase() && renderType.hasBlending()) {
                        translucentModels.submit(submit);
                    } else {
                        solid.submit(submit);
                    }
                }
            });
        }
    }

    private static <S> void render(ModelFeatureRenderer.Submit<S> submit, VertexConsumer vertices) {
        PoseStack pose = new PoseStack();
        pose.last().set(submit.pose());
        submit.model().setupAnim(submit.state());
        DeferredPlayerPose.render(submit, () -> submit.model().renderToBuffer(pose, vertices,
                submit.lightCoords(), submit.overlayCoords(), submit.tintedColor()));
    }

    private static VillagerVisuals visuals(Identifier clothingTexture) {
        var eyes = new EyeTextureLayers.Appearance(EyeStyles.DEFAULT, null, 0, -1, -1, false, false, 1.0F);
        return new VillagerVisuals("male", false, false, 0,
                new VillagerVisuals.Dimensions(1, 1, 1, 1), 1, 1,
                false, false, false,
                0, 0, 0, 0, 0, eyes,
                "", "", "", "", "", "", -1, -1,
                clothingTexture.toString(), 0, 20, 1, false, false, false, false);
    }
}
