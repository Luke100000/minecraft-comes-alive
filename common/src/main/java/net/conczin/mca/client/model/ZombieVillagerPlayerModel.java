package net.conczin.mca.client.model;

import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.item.SwingAnimationType;

public final class ZombieVillagerPlayerModel extends VillagerPlayerModel {
    public ZombieVillagerPlayerModel(ModelPart root, boolean slim) {
        super(root, slim);
    }

    @Override
    public void setupAnim(AvatarRenderState state) {
        super.setupAnim(state);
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
}
