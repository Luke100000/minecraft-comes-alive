package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.layer.ClothingLayer;
import net.conczin.mca.client.render.layer.FaceLayer;
import net.conczin.mca.client.render.layer.HairLayer;
import net.conczin.mca.client.render.layer.MorphologyLayer;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
public abstract class MixinPlayerRenderer extends LivingEntityRenderer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    @Unique
    private boolean mca$slim;

    public MixinPlayerRenderer(EntityRendererProvider.Context ctx, PlayerModel<AbstractClientPlayer> model, float shadowRadius) {
        super(ctx, model, shadowRadius);
    }

    @Unique
    private static VillagerOverlayModel<AbstractClientPlayer> mca$createVisibleModel(
            EntityRendererProvider.Context ctx,
            ModelLayerLocation layer,
            boolean slim
    ) {
        return new VillagerOverlayModel<>(ctx.bakeLayer(layer), slim);
    }

    @Inject(method = "<init>(Lnet/minecraft/client/renderer/entity/EntityRendererProvider$Context;Z)V", at = @At("TAIL"))
    private void mca$injectInit(EntityRendererProvider.Context ctx, boolean slim, CallbackInfo ci) {
        mca$slim = slim;
        if (!MCAClient.isPlayerRendererAllowed()) {
            return;
        }

        addLayer(new FaceLayer<>(
                this,
                mca$createVisibleModel(
                        ctx,
                        MCAModelLayers.VILLAGER_FACE,
                        slim
                ).hideWears()
        ));
        addLayer(new ClothingLayer<>(
                this,
                mca$createVisibleModel(ctx, slim ? MCAModelLayers.VILLAGER_CLOTHING_SLIM
                        : MCAModelLayers.VILLAGER_CLOTHING, slim),
                "normal",
                slim
        ));
        addLayer(new HairLayer<>(
                this,
                mca$createVisibleModel(
                        ctx,
                        MCAModelLayers.VILLAGER_HAIR,
                        false
                )
        ));
        // Player morphology replaces geometry that used to render with the base model,
        // so keep it ahead of armor and the other player render layers.
        layers.add(0, new MorphologyLayer<>(this, ctx.bakeLayer(MCAModelLayers.PLAYER_ATTACHMENTS)));
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"
            )
    )
    private void mca$preservePlayerModelState(
            PlayerRenderer renderer,
            LivingEntity entity,
            float yaw,
            float tickDelta,
            PoseStack matrices,
            MultiBufferSource buffers,
            int light,
            Operation<Void> original
    ) {
        AbstractClientPlayer player = (AbstractClientPlayer) entity;
        if (!MCAClient.useGeneticsRenderer(player.getUUID())) {
            original.call(renderer, entity, yaw, tickDelta, matrices, buffers, light);
            return;
        }

        PlayerModel<AbstractClientPlayer> playerModel = renderer.getModel();
        ModelPart head = playerModel.head;
        ModelPart hat = playerModel.hat;
        float headX = head.xScale;
        float headY = head.yScale;
        float headZ = head.zScale;
        float hatX = hat.xScale;
        float hatY = hat.yScale;
        float hatZ = hat.zScale;
        try {
            original.call(renderer, entity, yaw, tickDelta, matrices, buffers, light);
        } finally {
            head.xScale = headX;
            head.yScale = headY;
            head.zScale = headZ;
            hat.xScale = hatX;
            hat.yScale = hatY;
            hat.zScale = hatZ;
        }
    }

    @ModifyReturnValue(
            method = "getTextureLocation(Lnet/minecraft/client/player/AbstractClientPlayer;)Lnet/minecraft/resources/ResourceLocation;",
            at = @At("RETURN")
    )
    private ResourceLocation mca$useVillagerSkin(ResourceLocation original, AbstractClientPlayer player) {
        var villager = DynamicSkinCache.getLivePlayerAppearance(player);
        if (villager == null) {
            return original;
        }
        ResourceLocation prepared = DynamicSkinCache.getSkinTexture(villager, mca$slim);
        if (prepared != null) {
            return prepared;
        }
        PlayerSkin.Model model = mca$slim ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE;
        return player.getSkin().model() == model ? original
                : ResourceLocation.withDefaultNamespace(mca$slim
                        ? "textures/entity/player/slim/steve.png" : "textures/entity/player/wide/steve.png");
    }

    @Inject(method = "setModelProperties", at = @At("TAIL"))
    private void mca$showBakedOutfit(AbstractClientPlayer player, CallbackInfo ci) {
        if (player.isSpectator() || !DynamicSkinCache.usesBakedPlayerSkin(player)) {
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
        var villager = MCAClient.getRenderedGeneticsPlayerData(player.getUUID()).orElse(null);
        if (villager != null) {
            float width = villager.getVisualHorizontalScaleFactor();
            matrices.scale(width, villager.getVisualVerticalScaleFactor(), width);
            if (villager.getAgeState() == AgeState.BABY && !player.isPassenger()) {
                matrices.translate(0, 0.6F, 0);
            }
        }
    }
}
