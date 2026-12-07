package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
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
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;

@Mixin(EntityRenderDispatcher.class)
public abstract class MixinEntityRenderDispatcher {
    @Shadow
    private Map<PlayerSkin.Model, EntityRenderer<? extends Player>> playerRenderers;

    // Renderer caches can replace the lookup while still returning a registered player renderer.
    @ModifyReturnValue(
            method = "getRenderer(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("RETURN")
    )
    private EntityRenderer<?> mca$selectPlayerRenderer(EntityRenderer<?> original, Entity entity) {
        if (original == null || !(entity instanceof AbstractClientPlayer player)) {
            return original;
        }

        PlayerSkin.Model originalModel;
        if (original == playerRenderers.get(PlayerSkin.Model.SLIM)) {
            originalModel = PlayerSkin.Model.SLIM;
        } else if (original == playerRenderers.get(PlayerSkin.Model.WIDE)) {
            originalModel = PlayerSkin.Model.WIDE;
        } else {
            return original;
        }

        var villager = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        if (villager == null) {
            return original;
        }
        var baked = DynamicSkinCache.getBakedPlayerSkin(player);
        PlayerSkin.Model model = baked == null ? DynamicSkinCache.getPlayerModel(originalModel, villager) : baked.model();
        EntityRenderer<?> selected = playerRenderers.get(model);
        return selected != null ? selected : original;
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void mca$tintSkinBuffers(EntityRenderer<?> renderer, Entity entity, float yaw, float tickDelta,
                                     PoseStack matrices, MultiBufferSource buffers, int light, Operation<Void> original) {
        original.call(renderer, entity, yaw, tickDelta, matrices, SkinTintBuffers.forEntity(buffers, entity), light);
    }
}
