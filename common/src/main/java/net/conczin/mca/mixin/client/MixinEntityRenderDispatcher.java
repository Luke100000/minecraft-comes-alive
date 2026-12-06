package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderDispatcher.class)
public abstract class MixinEntityRenderDispatcher {
    @ModifyExpressionValue(method = "getRenderer", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/PlayerSkin;model()Lnet/minecraft/client/resources/PlayerSkin$Model;"
    ))
    private PlayerSkin.Model mca$selectArmModel(PlayerSkin.Model original, Entity entity) {
        if (entity instanceof AbstractClientPlayer player) {
            var villager = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
            if (villager != null) {
                return DynamicSkinCache.getPlayerModel(original, villager);
            }
        }
        return original;
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void mca$tintSkinBuffers(EntityRenderer<?> renderer, Entity entity, float yaw, float tickDelta,
                                     PoseStack matrices, MultiBufferSource buffers, int light, Operation<Void> original) {
        original.call(renderer, entity, yaw, tickDelta, matrices, SkinTintBuffers.forEntity(buffers, entity), light);
    }
}
