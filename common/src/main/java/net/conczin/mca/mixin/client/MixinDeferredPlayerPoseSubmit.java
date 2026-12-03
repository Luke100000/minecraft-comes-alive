package net.conczin.mca.mixin.client;

import net.conczin.mca.client.render.DeferredPlayerPose;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelFeatureRenderer.Submit.class)
abstract class MixinDeferredPlayerPoseSubmit implements DeferredPlayerPose.Submission {
    @Unique
    private @Nullable DeferredPlayerPose mca$deferredPlayerPose;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mca$linkPlayerPose(CallbackInfo ci) {
        var submit = (ModelFeatureRenderer.Submit<?>) (Object) this;
        if (submit.model() instanceof PlayerModel parent && submit.state() instanceof AvatarRenderState state) {
            mca$deferredPlayerPose = DeferredPlayerPose.claimPrimary(parent, state);
        }
    }

    @Override
    public @Nullable DeferredPlayerPose mca$getDeferredPlayerPose() {
        return mca$deferredPlayerPose;
    }
}
