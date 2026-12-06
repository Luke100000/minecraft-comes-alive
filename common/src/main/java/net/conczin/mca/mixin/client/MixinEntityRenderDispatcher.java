package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerRenderStateHooks;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.PlayerModelType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

@Mixin(EntityRenderDispatcher.class)
public abstract class MixinEntityRenderDispatcher {
    @Shadow
    private Map<EntityType<?>, EntityRenderer<?, ?>> renderers;

    @ModifyExpressionValue(method = "getAvatarRenderer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/PlayerSkin;model()Lnet/minecraft/world/entity/player/PlayerModelType;"))
    private PlayerModelType mca$selectArmModel(PlayerModelType original, Map<?, ?> rendererMap, Avatar entity) {
        if (entity instanceof AbstractClientPlayer player) {
            var data = VillagerRenderStateHooks.playerRenderData(player);
            if (data != null && data.usesVillagerRenderer()) {
                return DynamicSkinCache.getPlayerModel(original, data.visuals());
            }
        }
        return original;
    }

    @Inject(method = "getRenderer(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("HEAD"), cancellable = true)
    private void mca$getVillagerRenderer(EntityRenderState state, CallbackInfoReturnable<EntityRenderer<?, ?>> cir) {
        if (state instanceof VillagerRenderState) {
            cir.setReturnValue(renderers.get(state.entityType));
        }
    }
}
