package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelPart.class)
abstract class MixinModelPart {
    @WrapOperation(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/geom/ModelPart;compile(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void mca$tintCuboids(ModelPart part, PoseStack.Pose pose, VertexConsumer vertices,
                                 int light, int overlay, int color, Operation<Void> original) {
        if (vertices instanceof SkinTintBuffers.TintedVertices tinted) {
            // Cuboids share one input color. Keep the original writer for Sodium and other optimized consumers.
            original.call(part, pose, tinted.delegate(), light, overlay, tinted.tintColor(color));
        } else {
            original.call(part, pose, vertices, light, overlay, color);
        }
    }
}
