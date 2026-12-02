package net.conczin.mca.mixin.client;

import net.conczin.mca.client.render.FirstPersonArmRender;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelFeatureRenderer.Submit.class)
abstract class MixinFirstPersonArmSubmit implements FirstPersonArmRender.Submission {
    @Shadow @Final private Model<?> model;

    @Unique
    private @Nullable FirstPersonArmRender mca$firstPersonArm;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void mca$captureFirstPersonArm(CallbackInfo ci) {
        mca$firstPersonArm = FirstPersonArmRender.currentSubmission(model.root());
    }

    @Override
    public @Nullable FirstPersonArmRender mca$getFirstPersonArm() {
        return mca$firstPersonArm;
    }
}
