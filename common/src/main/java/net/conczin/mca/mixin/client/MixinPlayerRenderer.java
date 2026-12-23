package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.MCAModelMorphology;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.client.render.VillagerRenderStateHooks;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
public abstract class MixinPlayerRenderer extends LivingEntityRenderer<LivingEntity, AvatarRenderState, PlayerModel> {
    protected MixinPlayerRenderer(EntityRendererProvider.Context context, PlayerModel model, float shadowRadius) {
        super(context, model, shadowRadius);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void mca$injectInit(EntityRendererProvider.Context ctx, boolean slim, CallbackInfo ci) {
        VillagerLayer.install(ctx, this, layers, MCAModelLayers.VILLAGER_FACE, MCAModelLayers.VILLAGER_HAIR, slim);
    }

    @WrapMethod(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V")
    private void mca$extractPlayer(Avatar entity, AvatarRenderState state, float partialTicks, Operation<Void> original) {
        if (!(entity instanceof AbstractClientPlayer player)) {
            original.call(entity, state, partialTicks);
            return;
        }
        try (var appearance = PlayerRenderState.openIfNeeded(player)) {
            original.call(entity, state, partialTicks);
            if (player instanceof PlayerRenderState.AccountPreview) {
                state.nameTag = null;
                state.scoreText = null;
                state.nameTagAttachment = null;
            }
            VillagerRenderStateHooks.extract(player, state);
            VillagerRenderStateHooks.extractScaledBounds(player, state);
            var baked = PlayerRenderState.skin(player);
            if (baked != null) {
                // A skin provider may replace getSkin's return, but the native model and hands must use the bake.
                state.skin = baked.apply(state.skin);
                if (!state.isSpectator) {
                    state.showJacket = true;
                    state.showLeftSleeve = true;
                    state.showRightSleeve = true;
                    state.showLeftPants = true;
                    state.showRightPants = true;
                }
            }
        }
    }

    @Inject(method = "scale(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V", at = @At("TAIL"))
    private void mca$injectScale(AvatarRenderState state, PoseStack poseStack, CallbackInfo ci) {
        if (!(state instanceof VillagerStateHolder holder) || !holder.mca$isGeneticsRendererActive()) {
            return;
        }
        VillagerVisuals visuals = VillagerVisuals.require(state);
        MCAModelMorphology.applyBodyScale(poseStack, visuals, state.isPassenger);
    }

    @WrapMethod(method = "renderHand")
    private void mca$useVillagerHandTexture(PoseStack poseStack, SubmitNodeCollector collector, int light,
                                           Identifier texture, ModelPart arm, boolean sleeve, Operation<Void> original) {
        var player = Minecraft.getInstance().player;
        var baked = player == null ? null : PlayerRenderState.skin(player);
        original.call(poseStack, collector, light, baked == null ? texture : baked.texture(), arm, sleeve || baked != null);
    }
}
