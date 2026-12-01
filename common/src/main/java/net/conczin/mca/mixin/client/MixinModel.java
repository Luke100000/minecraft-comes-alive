package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.conczin.mca.client.model.MCAModelMorphology;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(PlayerModel.class)
public abstract class MixinModel {
    @WrapMethod(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V")
    private void mca$applyPlayerMorphology(AvatarRenderState state, Operation<Void> original) {
        if (state instanceof VillagerRenderState || !(state instanceof VillagerStateHolder holder) || !holder.mca$isGeneticsRendererActive()) {
            original.call(state);
            return;
        }

        VillagerVisuals visuals = VillagerVisuals.require(state);
        float walkPosition = state.walkAnimationPos;
        float walkSpeed = state.walkAnimationSpeed;
        float yaw = state.yRot;
        try {
            if (visuals.baby() && !state.isPassenger) {
                state.walkAnimationSpeed = (float) Math.sin(state.ageInTicks / 12F);
                state.walkAnimationPos = (float) Math.cos(state.ageInTicks / 9F) * 3F;
                state.yRot += (float) Math.sin(state.ageInTicks / 2F);
            }
            original.call(state);
        } finally {
            state.walkAnimationPos = walkPosition;
            state.walkAnimationSpeed = walkSpeed;
            state.yRot = yaw;
        }

        PlayerModel model = (PlayerModel) (Object) this;
        MCAModelMorphology.applyHeadScale(model.head, model.hat, visuals.dimensions().getHead());
        if (holder.mca$isVillagerRendererActive()) {
            model.jacket.visible = false;
            model.leftSleeve.visible = false;
            model.rightSleeve.visible = false;
            model.leftPants.visible = false;
            model.rightPants.visible = false;
        }
    }
}
