package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.VillagerRenderState;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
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

    @Shadow
    private Map<PlayerModelType, AvatarRenderer<AbstractClientPlayer>> playerRenderers;

    // 26.3 also draws hands from this avatar snapshot, not from a live player lookup.
    @WrapMethod(method = "extractEntity(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/client/renderer/entity/state/EntityRenderState;")
    private EntityRenderState mca$extractPlayer(Entity entity, float partialTicks, Operation<EntityRenderState> original) {
        if (!(entity instanceof AbstractClientPlayer player)) return original.call(entity, partialTicks);
        try (var scope = PlayerRenderState.openIfNeeded(player)) {
            return original.call(entity, partialTicks);
        }
    }

    // Renderer caches can bypass the vanilla avatar lookup during render-state extraction.
    @ModifyReturnValue(
            method = "getRenderer(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("RETURN")
    )
    private EntityRenderer<?, ?> mca$selectEntityRenderer(EntityRenderer<?, ?> original, Entity entity) {
        if (original == null || !(entity instanceof AbstractClientPlayer player)) {
            return original;
        }

        var slim = playerRenderers.get(PlayerModelType.SLIM);
        var wide = playerRenderers.get(PlayerModelType.WIDE);
        if (original != slim && original != wide) return original;
        var skin = PlayerRenderState.skin(player);
        var selected = skin == null ? null : playerRenderers.get(skin.model());
        return selected != null ? selected : original;
    }

    @Inject(method = "getRenderer(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("HEAD"), cancellable = true)
    private void mca$getVillagerRenderer(EntityRenderState state, CallbackInfoReturnable<EntityRenderer<?, ?>> cir) {
        if (state instanceof VillagerRenderState) {
            cir.setReturnValue(renderers.get(state.entityType));
        }
    }
}
