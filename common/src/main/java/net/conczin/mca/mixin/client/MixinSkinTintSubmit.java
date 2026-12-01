package net.conczin.mca.mixin.client;

import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.renderer.SubmitNodeStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({SubmitNodeStorage.ModelSubmit.class, SubmitNodeStorage.ModelPartSubmit.class})
abstract class MixinSkinTintSubmit implements SkinTintBuffers.TintSubmission {
    @Unique
    private SkinTintBuffers.TintContext mca$skinTint;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mca$captureSkinTint(CallbackInfo ci) {
        mca$skinTint = SkinTintBuffers.currentSubmissionTint();
    }

    @Override
    public SkinTintBuffers.TintContext mca$getSkinTint() {
        return mca$skinTint;
    }
}
