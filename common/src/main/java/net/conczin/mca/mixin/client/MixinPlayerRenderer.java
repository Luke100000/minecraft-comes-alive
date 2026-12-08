package net.conczin.mca.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.VillagerRenderStateHooks;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.client.render.layer.FaceLayer;
import net.conczin.mca.client.render.layer.HairLayer;
import net.conczin.mca.client.render.layer.MorphologyLayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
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
        addLayer(new FaceLayer(this, new VillagerOverlayModel(ctx.bakeLayer(MCAModelLayers.VILLAGER_FACE), false).hideWears()));
        addLayer(new HairLayer(this, new VillagerOverlayModel(ctx.bakeLayer(MCAModelLayers.VILLAGER_HAIR), false)));
        layers.add(0, new MorphologyLayer(this, ctx.bakeLayer(MCAModelLayers.PLAYER_ATTACHMENTS)));
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
    private void mca$extractPlayer(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
        VillagerRenderStateHooks.extract(entity, state);
        VillagerRenderStateHooks.extractScaledBounds(entity, state);
        if (entity instanceof AbstractClientPlayer player) {
            var baked = DynamicSkinCache.getBakedPlayerSkin(player);
            if (baked != null) {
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
        float width = visuals.rawHorizontalScaleFactor();
        poseStack.scale(width, visuals.rawVerticalScaleFactor(), width);
        if (visuals.baby() && !state.isPassenger) {
            poseStack.translate(0.0F, 0.6F, 0.0F);
        }
    }

    @ModifyVariable(method = "renderHand", at = @At("HEAD"), argsOnly = true)
    private Identifier mca$useVillagerHandTexture(Identifier original) {
        var player = Minecraft.getInstance().player;
        var baked = player == null ? null : DynamicSkinCache.getBakedPlayerSkin(player);
        return baked == null ? original : baked.texture();
    }

    @ModifyVariable(method = "renderHand", at = @At("HEAD"), argsOnly = true)
    private boolean mca$showBakedSleeve(boolean original) {
        var player = Minecraft.getInstance().player;
        return original || (player != null && DynamicSkinCache.getBakedPlayerSkin(player) != null);
    }
}
