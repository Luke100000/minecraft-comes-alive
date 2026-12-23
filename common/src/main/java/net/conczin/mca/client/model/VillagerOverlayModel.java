package net.conczin.mca.client.model;

import net.conczin.mca.client.render.DeferredPlayerPose;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.jspecify.annotations.Nullable;

public final class VillagerOverlayModel extends VillagerPlayerModel {
    private final ModelPart breastTransform;
    private final ModelPart breasts;
    private final ModelPart breastsWear;
    private boolean wearsHidden;

    public VillagerOverlayModel(ModelPart root, boolean slim) {
        super(root, slim, true);
        breastTransform = body.getChild(MCAModelGeometry.BREAST_TRANSFORM);
        breasts = breastTransform.getChild(MCAModelGeometry.BREASTS);
        breastsWear = breastTransform.getChild(MCAModelGeometry.BREASTPLATE);
    }

    private static final class OverlayState extends AvatarRenderState {
        private final DeferredPlayerPose.Snapshot pose;
        private final @Nullable DeferredPlayerPose deferredPose;
        private final VillagerVisuals visuals;
        private final boolean hairOnly, morphology, faceOnly;
        private final boolean rootVisible, headVisible, hatVisible, bodyVisible;
        private final boolean leftArmVisible, rightArmVisible, leftLegVisible, rightLegVisible;

        private OverlayState(PlayerModel parent, VillagerVisuals visuals,
                             boolean hairOnly, boolean morphology, boolean faceOnly,
                             @Nullable DeferredPlayerPose deferredPose) {
            this.pose = deferredPose == null ? DeferredPlayerPose.Snapshot.capture(parent) : deferredPose.fallback();
            this.deferredPose = deferredPose;
            this.visuals = visuals;
            this.hairOnly = hairOnly;
            this.morphology = morphology;
            this.faceOnly = faceOnly;
            rootVisible = parent.root().visible;
            headVisible = parent.head.visible;
            hatVisible = parent.hat.visible;
            bodyVisible = parent.body.visible;
            leftArmVisible = parent.leftArm.visible;
            rightArmVisible = parent.rightArm.visible;
            leftLegVisible = parent.leftLeg.visible;
            rightLegVisible = parent.rightLeg.visible;
        }
    }

    public AvatarRenderState capture(PlayerModel parent, VillagerVisuals visuals, boolean hairOnly, boolean morphology) {
        return capture(parent, visuals, hairOnly, morphology, false);
    }

    public AvatarRenderState capture(PlayerModel parent, VillagerVisuals visuals, boolean hairOnly, boolean morphology, boolean faceOnly) {
        return new OverlayState(parent, visuals, hairOnly, morphology, faceOnly, null);
    }

    public AvatarRenderState capture(PlayerModel parent, AvatarRenderState state, VillagerVisuals visuals,
                                     boolean hairOnly, boolean morphology, boolean faceOnly) {
        return new OverlayState(parent, visuals, hairOnly, morphology, faceOnly,
                DeferredPlayerPose.forParent(state, parent));
    }

    @Override
    public void setupAnim(AvatarRenderState state) {
        if (!(state instanceof OverlayState overlay)) {
            super.setupAnim(state);
            return;
        }
        resetPose();
        overlay.pose.applyTo(this);
        root().visible = overlay.rootVisible;
        setVisibility(overlay.headVisible, overlay.hatVisible, overlay.bodyVisible,
                overlay.leftArmVisible, overlay.rightArmVisible, overlay.leftLegVisible, overlay.rightLegVisible);
        if (overlay.hairOnly) {
            showHairOnly();
        }
        if (overlay.faceOnly) {
            setVisibility(overlay.headVisible, false, false, false, false, false, false);
        }
        if (overlay.morphology) {
            applyMorphology(overlay.visuals);
        } else {
            breastTransform.visible = false;
        }
    }

    /** Applied at the actual draw, after any animation mod's setupAnim hooks. */
    public void applyRenderedPose(AvatarRenderState state) {
        if (state instanceof OverlayState overlay && overlay.deferredPose != null) {
            var rendered = overlay.deferredPose.rendered();
            if (rendered != null) {
                rendered.applyTo(this);
            }
        }
    }

    public void copyFrom(PlayerModel parent) {
        DeferredPlayerPose.Snapshot.capture(parent).applyTo(this);
        root().visible = parent.root().visible;
        syncWearParts();
        copyVisibility(parent);
    }

    public VillagerOverlayModel hideWears() {
        wearsHidden = true;
        jacket.visible = false;
        leftSleeve.visible = false;
        rightSleeve.visible = false;
        leftPants.visible = false;
        rightPants.visible = false;
        breastsWear.visible = false;
        return this;
    }

    public void showHairOnly() {
        leftArm.visible = false;
        rightArm.visible = false;
        leftLeg.visible = false;
        rightLeg.visible = false;
        leftSleeve.visible = false;
        rightSleeve.visible = false;
        leftPants.visible = false;
        rightPants.visible = false;
    }

    public void setAllVisible(boolean visible) {
        root().visible = visible;
        setVisibility(visible, visible, visible, visible, visible, visible, visible);
    }

    public void syncWearParts() {
        // Wear geometry is parented to the animated bones in 26.1.2.
        jacket.resetPose();
        leftSleeve.resetPose();
        rightSleeve.resetPose();
        leftPants.resetPose();
        rightPants.resetPose();
        breastsWear.resetPose();
    }

    public void applyMorphology(VillagerVisuals visuals) {
        MCAModelMorphology.applyBreastDimensions(visuals, breastTransform);
        breastTransform.visible &= body.visible;
        breastsWear.visible = !wearsHidden && breastTransform.visible;
    }

    public void copyVisibility(HumanoidModel<?> model) {
        setVisibility(model.head.visible, model.hat.visible, model.body.visible,
                model.leftArm.visible, model.rightArm.visible, model.leftLeg.visible, model.rightLeg.visible);
    }

    private void setVisibility(boolean headVisible, boolean hatVisible, boolean bodyVisible,
                               boolean leftArmVisible, boolean rightArmVisible,
                               boolean leftLegVisible, boolean rightLegVisible) {
        boolean showWears = !wearsHidden;
        head.visible = headVisible;
        hat.visible = headVisible && hatVisible;
        body.visible = bodyVisible;
        jacket.visible = showWears && bodyVisible;
        leftArm.visible = leftArmVisible;
        leftSleeve.visible = showWears && leftArmVisible;
        rightArm.visible = rightArmVisible;
        rightSleeve.visible = showWears && rightArmVisible;
        leftLeg.visible = leftLegVisible;
        leftPants.visible = showWears && leftLegVisible;
        rightLeg.visible = rightLegVisible;
        rightPants.visible = showWears && rightLegVisible;
        breastTransform.visible = bodyVisible;
        breasts.visible = bodyVisible;
        breastsWear.visible = showWears && bodyVisible;
    }
}
