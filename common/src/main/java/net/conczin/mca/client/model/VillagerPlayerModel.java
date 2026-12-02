package net.conczin.mca.client.model;

import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

public class VillagerPlayerModel extends PlayerModel {
    public VillagerPlayerModel(ModelPart root, boolean slim) {
        super(root, slim);
        hidePlayerWears();
    }

    @Override
    public void setupAnim(AvatarRenderState state) {
        VillagerVisuals visuals = VillagerVisuals.require(state);
        float walkPosition = state.walkAnimationPos;
        float walkSpeed = state.walkAnimationSpeed;
        float yaw = state.yRot;
        boolean passenger = state.isPassenger;
        try {
            if (visuals.baby()) {
                state.isPassenger = true;
                if (!passenger) {
                    state.walkAnimationSpeed = (float) Math.sin(state.ageInTicks / 12F);
                    state.walkAnimationPos = (float) Math.cos(state.ageInTicks / 9F) * 3F;
                    state.yRot += (float) Math.sin(state.ageInTicks / 2F);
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
        MCAModelMorphology.applyHeadScale(head, hat, visuals.dimensions().getHead());
        hidePlayerWears();
    }

    private void hidePlayerWears() {
        jacket.visible = false;
        leftSleeve.visible = false;
        rightSleeve.visible = false;
        leftPants.visible = false;
        rightPants.visible = false;
    }
}
