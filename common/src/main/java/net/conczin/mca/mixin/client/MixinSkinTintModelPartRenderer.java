package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.client.render.FirstPersonArmRender;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ModelPartFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelPartFeatureRenderer.class)
abstract class MixinSkinTintModelPartRenderer {
    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/geom/ModelPart;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            ordinal = 0))
    private void mca$renderWithSkinTint(ModelPart part, PoseStack pose, VertexConsumer vertices,
                                        int light, int overlay, int color, Operation<Void> original,
                                        @Local SubmitNodeStorage.ModelPartSubmit submit,
                                        @Local RenderType renderType) {
        SkinTintBuffers.withRenderedTint(submit, renderType,
                () -> FirstPersonArmRender.render(submit, part,
                        () -> original.call(part, pose, vertices, light, overlay, color)));
    }
}
