package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.client.render.DeferredPlayerPose;
import net.conczin.mca.client.render.FirstPersonArmRender;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelFeatureRenderer.class)
abstract class MixinSkinTintModelRenderer {
    @WrapOperation(method = "prepareModel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            ordinal = 0))
    private void mca$renderWithSkinTint(Model<?> model, PoseStack pose, VertexConsumer vertices,
                                        int light, int overlay, int color, Operation<Void> original,
                                        @Local(argsOnly = true) ModelFeatureRenderer.Submit<?> submit) {
        DeferredPlayerPose.render(submit, () -> SkinTintBuffers.withRenderedTint(submit, submit.renderType(),
                () -> FirstPersonArmRender.render(submit, model.root(),
                        () -> original.call(model, pose, vertices, light, overlay, color))));
    }
}
