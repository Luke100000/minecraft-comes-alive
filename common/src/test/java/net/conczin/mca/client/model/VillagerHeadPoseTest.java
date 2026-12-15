package net.conczin.mca.client.model;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.gui.PreviewEntityAnimation;
import net.conczin.mca.client.render.DeferredPlayerPose;
import net.conczin.mca.client.render.HumanoidModelPose;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.VillagerRenderData;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.VillagerDimensions;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.SharedConstants;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VillagerHeadPoseTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void directPosesDoNotStackNewbornScaleOrLeakToTheNextAdult() {
        var newborn = new PoseState(AgeState.BABY);
        var adult = new PoseState(AgeState.ADULT);
        for (boolean slim : new boolean[]{false, true}) {
            var model = model(slim);
            model.setupAnim(newborn);
            assertScale(model.head, 1.5F, "first newborn head");
            model.setupAnim(newborn);
            assertScale(model.head, 1.5F, "repeated newborn head");
            // In 26.1.2 the hat is parented to the head; scaling both multiplies twice.
            assertSame(model.hat, model.head.getChild("hat"));
            assertScale(model.hat, 1.0F, "hat inherits the newborn scale");
            model.setupAnim(adult);
            assertScale(model.head, 1.0F, "following adult head");
            assertScale(model.hat, 1.0F, "following adult hat");
        }
    }

    @Test
    void nestedPlayerDrawRestoresOuterAppearanceAfterFailure() throws Exception {
        var outer = preview(AgeState.ADULT);
        var inner = preview(AgeState.BABY);
        try (var outerDraw = PlayerRenderState.openIfNeeded(outer)) {
            var adult = PlayerRenderState.data(outer);
            assertFalse(adult.visuals().baby());
            assertThrows(IllegalStateException.class, () -> {
                try (var innerDraw = PlayerRenderState.openIfNeeded(inner)) {
                    assertTrue(PlayerRenderState.data(inner).visuals().baby());
                    assertSame(adult, PlayerRenderState.data(outer));
                    throw new IllegalStateException("Interrupted nested draw");
                }
            });
            assertNull(inner.mca$getRenderState());
            assertSame(adult, PlayerRenderState.data(outer));
            outer.draft = inner.draft;
            try (var nested = PlayerRenderState.openIfNeeded(outer)) {
                assertNull(nested, "nested extraction must not replace the active scope");
                assertSame(outerDraw, outer.mca$getRenderState());
                assertSame(adult, PlayerRenderState.data(outer), "nested extraction reuses its immutable snapshot");
            }
            assertSame(outerDraw, outer.mca$getRenderState());
            assertSame(adult, PlayerRenderState.data(outer));
        }
        assertNull(outer.mca$getRenderState());
        assertTrue(PlayerRenderState.data(outer).visuals().baby(), "next extraction reads the new draft");
    }

    @Test
    void posingANewbornRestoresDistinctHeadAndHatScalesOnEveryAxis() {
        var model = model(true);
        model.head.setInitialPose(model.head.getInitialPose().scaled(0.8F, 1.1F, 1.2F));
        model.hat.setInitialPose(model.hat.getInitialPose().scaled(1.3F, 0.9F, 0.7F));
        model.setupAnim(new PoseState(AgeState.BABY));
        assertEquals(0.8F * 1.5F, model.head.xScale);
        assertEquals(1.1F * 1.5F, model.head.yScale);
        assertEquals(1.2F * 1.5F, model.head.zScale);
        model.setupAnim(new PoseState(AgeState.ADULT));
        assertEquals(0.8F, model.head.xScale);
        assertEquals(1.1F, model.head.yScale);
        assertEquals(1.2F, model.head.zScale);
        assertEquals(1.3F, model.hat.xScale);
        assertEquals(0.9F, model.hat.yScale);
        assertEquals(0.7F, model.hat.zScale);
    }

    @Test
    void rendererStyleRestorationKeepsTheBabyAndFaceOverlayInProportion() {
        var newborn = new PoseState(AgeState.BABY);
        var adult = new PoseState(AgeState.ADULT);
        var model = model(false);
        var face = new VillagerOverlayModel(LayerDefinition.create(
                MCAModelGeometry.overlayData(CubeDeformation.NONE, false), 64, 64).bakeRoot(), false);

        float baseline = 0.8F;
        model.head.setInitialPose(model.head.getInitialPose().withScale(baseline));
        model.hat.setInitialPose(model.hat.getInitialPose().withScale(baseline));
        for (var state : new PoseState[]{newborn, newborn, adult}) {
            model.setupAnim(state);
            var captured = face.capture(model, VillagerVisuals.require(state), false, false, true);
            float expected = baseline * (state == newborn ? 1.5F : 1.0F);
            assertScale(model.head, expected, "base head");
            assertScale(model.hat, baseline, "base hat");
            model.resetPose();
            assertScale(model.head, baseline, "renderer baseline");
            face.setupAnim(captured);
            assertScale(face.head, expected, "deferred face overlay");
            assertScale(face.hat, baseline, "overlay hat");
        }
    }

    @Test
    void newbornAndPassengerKeepTheIntendedBodyAndHeadDimensions() {
        var model = model(false);
        var newborn = new PoseState(AgeState.BABY);
        for (boolean passenger : new boolean[]{false, true}) {
            newborn.isPassenger = passenger;
            model.setupAnim(newborn);
            assertEquals(passenger, newborn.isPassenger, "posing must not leak the temporary riding flag");
            PoseStack stack = new PoseStack();
            MCAModelMorphology.applyBodyScale(stack, VillagerVisuals.require(newborn), newborn.isPassenger);
            var matrix = stack.last().pose();
            assertEquals(0.45F, matrix.m00(), 0.00001F, "newborn body width");
            assertEquals(0.4F, matrix.m11(), 0.00001F, "newborn body height");
            assertEquals(0.675F, matrix.m00() * model.head.xScale, 0.00001F, "newborn absolute head width");
            assertEquals(passenger ? 0.0F : 0.24F, matrix.m31(), 0.00001F, "only an uncarried newborn uses the model offset");
        }
    }

    @Test
    void accountPreviewUsesDraftDimensionsAndCanSwitchBackToVanilla() throws Exception {
        var preview = preview(AgeState.BABY);
        var data = PlayerRenderState.data(preview);
        assertEquals(VillagerLike.PlayerModel.PLAYER, data.playerModel());
        var matrices = new PoseStack();
        MCAModelMorphology.applyBodyScale(matrices, data.visuals(), false);
        assertEquals(0.4F * Gender.MALE.getScaleFactor(), matrices.last().pose().m11(), 0.00001F);
        assertNull(PlayerRenderState.skin(preview));
        preview.draft = null;
        assertNull(PlayerRenderState.data(preview));
        assertNull(PlayerRenderState.skin(preview));
    }

    @Test
    void blinkingTracksTheRenderedPlayerNotTheDetachedAppearance() throws Exception {
        var player = preview(AgeState.ADULT);
        boolean blinked = false;
        boolean opened = false;
        for (player.tickCount = 1; player.tickCount <= 120; player.tickCount++) {
            boolean closed = PlayerRenderState.data(player).visuals().isBlinking();
            blinked |= closed;
            opened |= !closed;
        }
        assertTrue(blinked && opened, "The player must blink even when the appearance copy never ticks");
        player.sleeping = true;
        assertTrue(PlayerRenderState.data(player).visuals().isBlinking(), "The sleeping player's eyes stayed open");
    }

    private static VillagerPlayerModel model(boolean slim) {
        return new VillagerPlayerModel(LayerDefinition.create(
                PlayerModel.createMesh(CubeDeformation.NONE, slim), 64, 64).bakeRoot(), slim);
    }

    private static void assertScale(ModelPart part, float scale, String desc) {
        assertEquals(scale, part.xScale, 0.00001F, desc + " X");
        assertEquals(scale, part.yScale, 0.00001F, desc + " Y");
        assertEquals(scale, part.zScale, 0.00001F, desc + " Z");
    }

    // Plain JUnit does not apply the render-state mixin.
    private static final class PoseState extends VillagerRenderState implements VillagerStateHolder {
        private VillagerRenderData data;
        private HumanoidModelPose pose;
        private DeferredPlayerPose deferred;
        private PreviewEntityAnimation.State animation;

        PoseState(AgeState age) {
            var dimensions = new VillagerVisuals.Dimensions(age.getWidth(), age.getHeight(), age.getBreasts(), age.getHead());
            var visuals = new VillagerVisuals("male", false, age == AgeState.BABY, 0, dimensions,
                    age.getWidth(), age.getHeight(), false, false, false,
                    0, 0, 0, 0, 0, null, "", "", "", "", "", "", 0, 0,
                    "", 0, 0, 0, false, false, false, false);
            data = new VillagerRenderData(VillagerLike.PlayerModel.VILLAGER, visuals);
        }

        @Override public VillagerRenderData mca$getVillagerRenderData() { return data; }
        @Override public void mca$setVillagerRenderData(VillagerRenderData data) { this.data = data; }
        @Override public HumanoidModelPose mca$getHumanoidModelPose() { return pose; }
        @Override public void mca$setHumanoidModelPose(HumanoidModelPose pose) { this.pose = pose; }
        @Override public DeferredPlayerPose mca$getDeferredPlayerPose() { return deferred; }
        @Override public void mca$setDeferredPlayerPose(DeferredPlayerPose pose) { deferred = pose; }
        @Override public PreviewEntityAnimation.State mca$getPreviewEntityAnimationState() { return animation; }
        @Override public void mca$setPreviewEntityAnimationState(PreviewEntityAnimation.State state) { animation = state; }
    }

    private static TestPreview preview(AgeState age) throws ReflectiveOperationException {
        var preview = allocate(TestPreview.class);
        preview.setId(-1); // The real editor assigns an ID to previews outside the world.
        preview.tickCount = 1; // No level clock is available to this detached fixture.
        preview.draft = allocate(TestVillager.class);
        preview.draft.age = age;
        preview.draft.tickCount = 1;
        return preview;
    }

    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static final class TestPreview extends RemotePlayer implements PlayerRenderState.AccountPreview, PlayerRenderState.Holder {
        private TestVillager draft;
        private PlayerRenderState state;
        private boolean sleeping;

        @Override public boolean isSleeping() { return sleeping; }
        @Override public boolean isDeadOrDying() { return false; }

        private TestPreview() {
            super(null, null);
        }

        @Override public TestVillager previewAppearance() { return draft; }
        @Override public PlayerRenderState mca$getRenderState() { return state; }
        @Override public void mca$setRenderState(PlayerRenderState state) { this.state = state; }
    }

    private static final class TestVillager extends VillagerEntityMCA {
        private static final Genetics GENETICS = new Genetics(null) {
            @Override public Gender getGender() { return Gender.MALE; }
            @Override public float getGene(GeneType type) { return 0.5F; }
        };
        private static final Traits TRAITS = new Traits(null) {
            @Override public boolean hasTrait(Trait trait) { return false; }
        };
        private AgeState age;

        private TestVillager() {
            super(null, null, Gender.MALE);
        }

        @Override public AgeState getAgeState() { return age; }
        @Override public VillagerDimensions getVillagerDimensions() { return age; }
        @Override public Genetics getGenetics() { return GENETICS; }
        @Override public Traits getTraits() { return TRAITS; }
        @Override public Identifier getEyeTexture() { return Identifier.parse("mca:skins/face/normal/0.png"); }
        @Override public int getEyeHeightOffset() { return 0; }
        @Override public int getEyeDye() { return 0xFF112233; }
        @Override public String getSkin() { return ""; }
        @Override public String getClothes() { return ""; }
        @Override public String getHairStyleId() { return ""; }
        @Override public String getLayeredHair(LayeredHair.Category category) { return ""; }
        @Override public int getSkinDye() { return 0xFF112233; }
        @Override public int getHairDye() { return 0xFF223344; }
        @Override public float getInfectionProgress() { return 0; }
        @Override public boolean isSlim() { return false; }
        @Override public boolean isSleeping() { return false; }
        @Override public boolean isDeadOrDying() { return false; }
    }
}
