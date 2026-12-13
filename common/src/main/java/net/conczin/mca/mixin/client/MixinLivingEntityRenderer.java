package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.gui.PreviewEntityAnimation;
import net.conczin.mca.client.render.DeferredPlayerPose;
import net.conczin.mca.client.render.HumanoidModelPose;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
public abstract class MixinLivingEntityRenderer {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void mca$capturePreviewAnimationState(LivingEntity entity, LivingEntityRenderState state, float partialTicks, CallbackInfo ci) {
        VillagerStateHolder holder = VillagerStateHolder.require(state);
        holder.mca$setPreviewEntityAnimationState(PreviewEntityAnimation.getActiveState(entity));
        holder.mca$setVillagerRenderData(null);
        holder.mca$setHumanoidModelPose(null);
        holder.mca$setDeferredPlayerPose(null);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"))
    private void mca$linkPrimaryPlayerPose(SubmitNodeCollector collector, Model<?> model, Object state,
                                           PoseStack poseStack, RenderType renderType, int light, int overlay,
                                           int color, TextureAtlasSprite sprite, int outline,
                                           ModelFeatureRenderer.CrumblingOverlay crumbling, Operation<Void> original) {
        if (model instanceof PlayerModel player && state instanceof AvatarRenderState avatar
                && VillagerStateHolder.require(avatar).mca$isGeneticsRendererActive()) {
            DeferredPlayerPose.submitPrimary(player, avatar,
                    () -> original.call(collector, model, state, poseStack, renderType, light, overlay, color, sprite, outline, crumbling));
        } else {
            original.call(collector, model, state, poseStack, renderType, light, overlay, color, sprite, outline, crumbling);
        }
    }

    @WrapMethod(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void mca$tintSkin(LivingEntityRenderState state, PoseStack poseStack, SubmitNodeCollector collector,
                              CameraRenderState camera, Operation<Void> original) {
        if (state instanceof VillagerStateHolder holder) {
            holder.mca$setDeferredPlayerPose(null);
        }
        collector = state instanceof VillagerRenderState villager
                ? SkinTintBuffers.forBody(collector, villager.wideBody, villager.body)
                : SkinTintBuffers.unwrap(collector);
        original.call(state, poseStack, collector, camera);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Ljava/lang/Object;)V"))
    private void mca$captureAnimatedPose(EntityModel<?> model, Object state, Operation<Void> original) {
        original.call(model, state);
        if (model instanceof HumanoidModel<?> humanoid && state instanceof VillagerStateHolder holder && holder.mca$isGeneticsRendererActive()) {
            holder.mca$setHumanoidModelPose(HumanoidModelPose.capture(humanoid));
        }
    }
}
