package net.conczin.mca.client.model;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.VillagerEntityMCARenderer;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.VillagerDimensions;
import net.minecraft.SharedConstants;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VillagerHeadPoseTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void directPosesDoNotStackNewbornScaleOrLeakToTheNextAdult() throws Exception {
        TestVillager newborn = villager(AgeState.BABY);
        TestVillager adult = villager(AgeState.ADULT);
        for (boolean slim : new boolean[]{false, true}) {
            var model = model(slim);
            pose(model, newborn);
            assertScale(model.head, 1.5F, "first newborn head");
            pose(model, newborn);
            float repeatedHead = model.head.xScale;
            float repeatedHat = model.hat.xScale;
            pose(model, adult);
            assertEquals(1.5F, repeatedHead, 0.00001F,
                    "Repeated setupAnim should keep one newborn multiplier; adult head afterward was " + model.head.xScale);
            assertEquals(1.5F, repeatedHat, 0.00001F, "Newborn hat should track one multiplier");
            assertScale(model.head, 1.0F, "following adult head");
            assertScale(model.hat, 1.0F, "following adult hat");
        }
    }

    @Test
    void nestedPlayerDrawRestoresOuterAppearanceAfterFailure() throws Exception {
        var outer = allocate(TestPlayer.class);
        var inner = allocate(TestPlayer.class);
        var adult = villager(AgeState.ADULT);
        var baby = villager(AgeState.BABY);

        try (var outerDraw = new PlayerRenderState(outer, adult)) {
            assertThrows(IllegalStateException.class, () -> {
                try (var innerDraw = new PlayerRenderState(inner, baby)) {
                    assertSame(baby, PlayerRenderState.appearance(inner));
                    assertSame(adult, PlayerRenderState.appearance(outer));
                    throw new IllegalStateException("Interrupted nested draw");
                }
            });
            assertSame(adult, PlayerRenderState.appearance(outer));
            try (var nested = new PlayerRenderState(outer, baby)) {
                assertSame(baby, PlayerRenderState.appearance(outer));
            }
            assertSame(adult, PlayerRenderState.appearance(outer));
        }
        assertNull(outer.mca$getRenderState());
        assertNull(inner.mca$getRenderState());
    }

    @Test
    void posingANewbornRestoresDistinctHeadAndHatScalesOnEveryAxis() throws Exception {
        var model = model(true);
        model.head.xScale = 0.8F;
        model.head.yScale = 1.1F;
        model.head.zScale = 1.2F;
        model.hat.xScale = 1.3F;
        model.hat.yScale = 0.9F;
        model.hat.zScale = 0.7F;

        pose(model, villager(AgeState.BABY));
        model.restoreHeadScale();

        assertEquals(0.8F, model.head.xScale);
        assertEquals(1.1F, model.head.yScale);
        assertEquals(1.2F, model.head.zScale);
        assertEquals(1.3F, model.hat.xScale);
        assertEquals(0.9F, model.hat.yScale);
        assertEquals(0.7F, model.hat.zScale);
    }

    @Test
    void rendererStyleRestorationKeepsTheBabyAndFaceOverlayInProportion() throws Exception {
        var newborn = villager(AgeState.BABY);
        var adult = villager(AgeState.ADULT);
        var model = model(false);
        var face = new VillagerOverlayModel<VillagerEntityMCA>(LayerDefinition.create(
                MCAModelGeometry.overlayData(CubeDeformation.NONE, false), 64, 64).bakeRoot(), false);

        // Models can enter rendering with a non-unit scale from another render layer.
        float baseline = 0.8F;
        setScale(model.head, baseline);
        setScale(model.hat, baseline);
        pose(model, newborn); // A model-only pose before re-entering the entity renderer.
        model.restoreHeadScale();
        assertScale(model.head, baseline, "renderer baseline after a model-only pose");
        for (TestVillager villager : new TestVillager[]{newborn, newborn, adult}) {
            try {
                model.prepareMobModel(villager, 0.0F, 0.0F, 0.0F);
                pose(model, villager);
                face.copyFrom(model);
                float expected = baseline * (villager == newborn ? 1.5F : 1.0F);
                assertScale(model.head, expected, "base head");
                assertScale(model.hat, expected, "base hat");
                assertScale(face.head, expected, "face overlay");
                assertScale(face.hat, expected, "overlay hat");
            } finally {
                // Same save/restore boundary as VillagerLikeEntityMCARenderer, with no graphics driver.
                model.restoreHeadScale();
                setScale(model.head, baseline);
                setScale(model.hat, baseline);
            }
        }
    }

    @Test
    void newbornAndPassengerKeepTheIntendedBodyAndHeadDimensions() throws Exception {
        var model = model(false);
        var renderer = allocate(TestRenderer.class);
        var newborn = villager(AgeState.BABY);

        for (boolean passenger : new boolean[]{false, true}) {
            newborn.passenger = passenger;
            pose(model, newborn);
            PoseStack stack = new PoseStack();
            renderer.applyBodyScale(newborn, stack);
            var matrix = stack.last().pose();
            assertEquals(0.45F, matrix.m00(), 0.00001F, "newborn body width");
            assertEquals(0.4F, matrix.m11(), 0.00001F, "newborn body height");
            assertEquals(0.675F, matrix.m00() * model.head.xScale, 0.00001F, "newborn absolute head width");
            assertEquals(passenger ? 0.0F : 0.24F, matrix.m31(), 0.00001F, "only an uncarried newborn uses the model offset");
        }
    }

    private static VillagerPlayerModel<VillagerEntityMCA> model(boolean slim) {
        return new VillagerPlayerModel<>(LayerDefinition.create(
                PlayerModel.createMesh(CubeDeformation.NONE, slim), 64, 64).bakeRoot(), slim);
    }

    private static void pose(VillagerPlayerModel<VillagerEntityMCA> model, TestVillager villager) {
        model.setupAnim(villager, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F);
    }

    private static void assertScale(ModelPart part, float scale, String desc) {
        assertEquals(scale, part.xScale, 0.00001F, desc + " X");
        assertEquals(scale, part.yScale, 0.00001F, desc + " Y");
        assertEquals(scale, part.zScale, 0.00001F, desc + " Z");
    }

    private static void setScale(ModelPart part, float scale) {
        part.xScale = part.yScale = part.zScale = scale;
    }

    private static TestVillager villager(AgeState age) throws Exception {
        // The entity supplies the renderer's inputs without starting a world, as in the gallery rendering tests.
        var villager = allocate(TestVillager.class);
        villager.age = age;
        villager.modelBrain = new VillagerBrain<VillagerEntityMCA>(villager) {
            @Override
            public boolean isPanicking() {
                return false;
            }
        };
        return villager;
    }

    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    @Test
    void accountPreviewUsesDraftDimensionsAndCanSwitchBackToVanilla() throws Exception {
        var preview = allocate(TestPreview.class);
        var draft = villager(AgeState.BABY);
        preview.draft = draft;
        var matrices = new PoseStack();
        MCAModelMorphology.applyBodyScale(matrices, PlayerRenderState.appearance(preview), false);
        assertEquals(0.4F, matrices.last().pose().m11(), 0.00001F);
        assertNull(PlayerRenderState.skin(preview));
        preview.draft = null;
        assertNull(PlayerRenderState.appearance(preview));
        assertNull(PlayerRenderState.skin(preview));
    }

    private static final class TestPreview extends RemotePlayer implements PlayerRenderState.AccountPreview {
        private TestVillager draft;

        private TestPreview() {
            super(null, null);
        }

        @Override
        public TestVillager previewAppearance() {
            return draft;
        }
    }

    private static final class TestPlayer extends RemotePlayer implements PlayerRenderState.Holder {
        private PlayerRenderState state;

        private TestPlayer() {
            super(null, null);
        }

        @Override
        public PlayerRenderState mca$getRenderState() {
            return state;
        }

        @Override
        public void mca$setRenderState(PlayerRenderState state) {
            this.state = state;
        }
    }

    private static final class TestRenderer extends VillagerEntityMCARenderer {
        private TestRenderer() {
            super(null);
        }

        void applyBodyScale(TestVillager villager, PoseStack stack) {
            scale(villager, stack, 0.0F);
        }
    }

    private static final class TestVillager extends VillagerEntityMCA {
        private AgeState age;
        private boolean passenger;
        private VillagerBrain<VillagerEntityMCA> modelBrain;

        private TestVillager() {
            super(null, null, Gender.MALE);
        }

        @Override public AgeState getAgeState() { return age; }
        @Override public VillagerDimensions getVillagerDimensions() { return age; }
        @Override public boolean isBaby() { return age == AgeState.BABY; }
        @Override public float getVisualVerticalScaleFactor() { return age.getHeight(); }
        @Override public float getVisualHorizontalScaleFactor() { return age.getWidth(); }
        @Override public boolean isPassenger() { return passenger; }
        @Override public VillagerBrain<?> getVillagerBrain() { return modelBrain; }
        @Override public HumanoidArm getMainArm() { return HumanoidArm.RIGHT; }
        @Override public ItemStack getItemBySlot(EquipmentSlot slot) { return ItemStack.EMPTY; }
        @Override public boolean isUsingItem() { return false; }
        @Override public boolean isCrouching() { return false; }
        @Override public boolean isVisuallySwimming() { return false; }
    }
}
