package net.conczin.mca.client.model;

import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.item.SwingAnimationType;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

public class VillagerPlayerModel extends PlayerModel {
    private final boolean overlay;

    public VillagerPlayerModel(ModelPart root, boolean slim) {
        this(root, slim, false);
    }

    protected VillagerPlayerModel(ModelPart root, boolean slim, boolean overlay) {
        super(root, slim);
        this.overlay = overlay;
        if (!overlay) {
            hidePlayerWears();
        }
    }

    @Override
    public void setupAnim(AvatarRenderState state) {
        if (overlay) {
            super.setupAnim(state);
            return;
        }
        VillagerVisuals visuals = VillagerVisuals.require(state);
        float walkPosition = state.walkAnimationPos;
        float walkSpeed = state.walkAnimationSpeed;
        float yaw = state.yRot;
        boolean passenger = state.isPassenger;
        try {
            if (visuals.baby()) {
                state.isPassenger = true;
                if (!passenger) {
                    var pose = MCAModelMorphology.BabyPose.at(state.ageInTicks, state.yRot);
                    state.walkAnimationSpeed = pose.limbDistance();
                    state.walkAnimationPos = pose.limbAngle();
                    state.yRot = pose.headYaw();
                }
            }
            if (state instanceof VillagerRenderState villager && villager.vanillaBaby) {
                state.walkAnimationPos /= 3F;
            }
            state.walkAnimationPos /= 0.2F + visuals.rawVerticalScaleFactor();
            super.setupAnim(state);
        } finally {
            state.walkAnimationPos = walkPosition;
            state.walkAnimationSpeed = walkSpeed;
            state.yRot = yaw;
            state.isPassenger = passenger;
        }
        if (state instanceof VillagerRenderState villager && villager.panicAnimationProgress > 0F) {
            float radians = (float) Math.PI / 180F;
            float armRaise = ((float) Math.sin(state.ageInTicks / 5F) * 30F - 180F
                    + (float) Math.sin(state.ageInTicks / 3F) * 3F) * radians;
            float sideways = ((float) Math.sin(state.ageInTicks / 2F) * 12F - 17F) * radians;
            leftArm.xRot = armRaise;
            leftArm.zRot = -sideways;
            rightArm.xRot = -armRaise;
            rightArm.zRot = sideways;
        }
        if (visuals.zombie()) {
            animateZombieArms(state);
        }
        MCAModelMorphology.applyHeadScale(head, hat, visuals.dimensions().getHead());
        hidePlayerWears();
    }

    private void animateZombieArms(AvatarRenderState state) {
        if (state.currentSwing == null || state.currentSwing.animation().type() != SwingAnimationType.STAB) {
            float attackY = Mth.sin(state.swingAnimation * (float) Math.PI);
            float attackX = Mth.sin((1F - (1F - state.swingAnimation) * (1F - state.swingAnimation)) * (float) Math.PI);
            float armDrop = (float) -Math.PI / 2.25F + attackY * 1.2F - attackX * 0.4F;
            rightArm.zRot = 0F;
            rightArm.yRot = -(0.1F - attackY * 0.6F);
            rightArm.xRot = armDrop;
            leftArm.zRot = 0F;
            leftArm.yRot = 0.1F - attackY * 0.6F;
            leftArm.xRot = armDrop;
        }
        AnimationUtils.bobArms(rightArm, leftArm, state.ageInTicks);
    }

    private void hidePlayerWears() {
        jacket.visible = false;
        leftSleeve.visible = false;
        rightSleeve.visible = false;
        leftPants.visible = false;
        rightPants.visible = false;
    }
}
