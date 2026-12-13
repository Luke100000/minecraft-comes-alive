package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.conczin.mca.client.render.VillagerLikeEntityMCARenderer;
import net.minecraft.client.Minecraft;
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

    // Keep the vanilla model width matched to the MCA texture, including renderer cache hits.
    @ModifyReturnValue(
            method = "getRenderer(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("RETURN")
    )
    private EntityRenderer<?> mca$selectPlayerRenderer(EntityRenderer<?> original, Entity entity) {
        if (!(entity instanceof AbstractClientPlayer player) || player instanceof PlayerRenderState.AccountPreview) {
            return original;
        }

        var slim = playerRenderers.get(PlayerSkin.Model.SLIM);
        var wide = playerRenderers.get(PlayerSkin.Model.WIDE);
        if (original != slim && original != wide) return original;

        // Vanilla already chose a renderer from getSkin(). Only check baked texture
        // availability if a skin provider or renderer cache picked the other arm width.
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || player.level() != client.level) return original;
        var appearance = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        if (appearance == null) return original;
        var expected = appearance.isSlim() ? slim : wide;
        if (expected == null || expected == original) return original;
        return PlayerRenderState.skin(player) == null ? original : expected;
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void mca$tintSkinBuffers(EntityRenderer<?> renderer, Entity entity, float yaw, float tickDelta,
                                     PoseStack matrices, MultiBufferSource buffers, int light, Operation<Void> original) {
        // MCA's renderer resolves its own tint together with the outfit.
        var target = renderer instanceof VillagerLikeEntityMCARenderer<?>
                ? SkinTintBuffers.unwrap(buffers) : SkinTintBuffers.forEntity(buffers, entity);
        original.call(renderer, entity, yaw, tickDelta, matrices, target, light);
    }
}
