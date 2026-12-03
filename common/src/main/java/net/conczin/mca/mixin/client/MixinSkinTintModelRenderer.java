package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DeferredPlayerPose;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelFeatureRenderer.class)
abstract class MixinSkinTintModelRenderer {
    @WrapOperation(method = "renderModel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            ordinal = 0))
    private void mca$renderWithSkinTint(Model<?> model, PoseStack pose, VertexConsumer vertices,
                                        int light, int overlay, int color, Operation<Void> original,
                                        @Local(argsOnly = true) SubmitNodeStorage.ModelSubmit<?> submit,
                                        @Local(argsOnly = true) RenderType renderType) {
        if (model instanceof VillagerOverlayModel overlayModel && submit.state() instanceof AvatarRenderState state) {
            overlayModel.applyRenderedPose(state);
        }
        DeferredPlayerPose deferredPose = (Object) submit instanceof DeferredPlayerPose.Submission submission
                ? submission.mca$getDeferredPlayerPose() : null;
        SkinTintBuffers.withRenderedTint(submit, renderType,
                () -> original.call(model, pose, vertices, light, overlay, color));
        if (deferredPose != null) {
            deferredPose.captureRendered();
        }
    }
}
