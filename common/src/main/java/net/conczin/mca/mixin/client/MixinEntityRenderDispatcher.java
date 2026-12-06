package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerRenderStateHooks;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.PlayerModelType;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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

    // Renderer caches can bypass the vanilla avatar lookup during render-state extraction.
    @ModifyReturnValue(
            method = "getRenderer(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("RETURN")
    )
    private EntityRenderer<?, ?> mca$selectEntityRenderer(EntityRenderer<?, ?> original, Entity entity) {
        if (!(entity instanceof AbstractClientPlayer player)) {
            return original;
        }
        AvatarRenderer<AbstractClientPlayer> selected = mca$selectPlayerRenderer(original, player);
        return selected != null ? selected : original;
    }

    @ModifyReturnValue(
            method = "getPlayerRenderer(Lnet/minecraft/client/player/AbstractClientPlayer;)Lnet/minecraft/client/renderer/entity/player/AvatarRenderer;",
            at = @At("RETURN")
    )
    private AvatarRenderer<AbstractClientPlayer> mca$selectHandRenderer(AvatarRenderer<AbstractClientPlayer> original,
                                                                        AbstractClientPlayer player) {
        AvatarRenderer<AbstractClientPlayer> selected = mca$selectPlayerRenderer(original, player);
        return selected != null ? selected : original;
    }

    @Unique
    private @Nullable AvatarRenderer<AbstractClientPlayer> mca$selectPlayerRenderer(EntityRenderer<?, ?> original,
                                                                                    AbstractClientPlayer player) {
        if (original == null) {
            return null;
        }
        PlayerModelType originalModel;
        if (original == playerRenderers.get(PlayerModelType.SLIM)) {
            originalModel = PlayerModelType.SLIM;
        } else if (original == playerRenderers.get(PlayerModelType.WIDE)) {
            originalModel = PlayerModelType.WIDE;
        } else {
            return null;
        }

        var data = VillagerRenderStateHooks.playerRenderData(player);
        if (data == null || !data.usesVillagerRenderer()) {
            return null;
        }
        PlayerModelType model = DynamicSkinCache.getPlayerModel(originalModel, data.visuals());
        return playerRenderers.get(model);
    }

    @Inject(method = "getRenderer(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = @At("HEAD"), cancellable = true)
    private void mca$getVillagerRenderer(EntityRenderState state, CallbackInfoReturnable<EntityRenderer<?, ?>> cir) {
        if (state instanceof VillagerRenderState) {
            cir.setReturnValue(renderers.get(state.entityType));
        }
    }
}
