package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.MCAModelMorphology;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
public abstract class MixinPlayerRenderer extends LivingEntityRenderer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    public MixinPlayerRenderer(EntityRendererProvider.Context ctx, PlayerModel<AbstractClientPlayer> model, float shadowRadius) {
        super(ctx, model, shadowRadius);
    }

    @Inject(method = "<init>(Lnet/minecraft/client/renderer/entity/EntityRendererProvider$Context;Z)V", at = @At("TAIL"))
    private void mca$injectInit(EntityRendererProvider.Context ctx, boolean slim, CallbackInfo ci) {
        if (!MCAClient.isPlayerRendererAllowed()) {
            return;
        }

        VillagerLayer.install(ctx, this, layers, MCAModelLayers.VILLAGER_FACE, MCAModelLayers.VILLAGER_HAIR, slim);
    }

    @Inject(
            method = "renderNameTag(Lnet/minecraft/client/player/AbstractClientPlayer;Lnet/minecraft/network/chat/Component;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IF)V",
            at = @At("HEAD"), cancellable = true
    )
    private void mca$hideEditorPreviewNameTag(AbstractClientPlayer player, Component name, PoseStack matrices,
                                              MultiBufferSource buffers, int light, float partialTick, CallbackInfo ci) {
        if (player instanceof PlayerRenderState.AccountPreview) {
            ci.cancel();
        }
    }

    // Include setModelProperties so the outfit and all layers use the same baked skin.
    @WrapMethod(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V")
    private void mca$preservePlayerModelState(
            AbstractClientPlayer player,
            float yaw,
            float tickDelta,
            PoseStack matrices,
            MultiBufferSource buffers,
            int light,
            Operation<Void> original
    ) {
        var appearance = PlayerRenderState.appearance(player);
        if (appearance == null) {
            original.call(player, yaw, tickDelta, matrices, buffers, light);
            return;
        }

        PlayerModel<AbstractClientPlayer> playerModel = getModel();
        var headScale = MCAModelMorphology.HeadScale.capture(playerModel);
        try (var state = PlayerRenderState.openIfNeeded(player, appearance)) {
            original.call(player, yaw, tickDelta, matrices, buffers, light);
        } finally {
            headScale.restore(playerModel);
        }
    }

    @ModifyReturnValue(
            method = "getTextureLocation(Lnet/minecraft/client/player/AbstractClientPlayer;)Lnet/minecraft/resources/ResourceLocation;",
            at = @At("RETURN")
    )
    private ResourceLocation mca$useVillagerBodyTexture(ResourceLocation original, AbstractClientPlayer player) {
        return mca$preferVillagerTexture(original, player);
    }

    @ModifyExpressionValue(
            method = "renderHand",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/resources/PlayerSkin;texture()Lnet/minecraft/resources/ResourceLocation;"),
            require = 0
    )
    private ResourceLocation mca$useVillagerHandTexture(ResourceLocation original, PoseStack matrices, MultiBufferSource buffers,
                                                       int light, AbstractClientPlayer player) {
        return mca$preferVillagerTexture(original, player);
    }

    @Unique
    private static ResourceLocation mca$preferVillagerTexture(ResourceLocation original, AbstractClientPlayer player) {
        // A later skin provider can replace getSkin(), so choose MCA's texture again at the vanilla draw.
        var baked = PlayerRenderState.skin(player);
        return baked == null ? original : baked.texture();
    }

    @Inject(method = "setModelProperties", at = @At("TAIL"))
    private void mca$showBakedOutfit(AbstractClientPlayer player, CallbackInfo ci) {
        if (player.isSpectator() || PlayerRenderState.skin(player) == null) {
            return;
        }

        // A baked MCA outfit can put entire sleeves on the vanilla outer layer.
        PlayerModel<AbstractClientPlayer> playerModel = getModel();
        playerModel.jacket.visible = true;
        playerModel.leftSleeve.visible = true;
        playerModel.rightSleeve.visible = true;
        playerModel.leftPants.visible = true;
        playerModel.rightPants.visible = true;
    }

    @Inject(method = "scale(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;F)V", at = @At("TAIL"))
    private void mca$injectScale(AbstractClientPlayer player, PoseStack matrices, float tickDelta, CallbackInfo ci) {
        var villager = PlayerRenderState.appearance(player);
        if (villager != null) {
            MCAModelMorphology.applyBodyScale(matrices, villager, player.isPassenger());
        }
    }
}
