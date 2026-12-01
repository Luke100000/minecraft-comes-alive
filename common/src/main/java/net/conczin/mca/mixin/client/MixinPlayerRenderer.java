package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.model.MCALayerDefinitions;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.McaModelAnimationDriver;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.conczin.mca.client.render.VillagerRenderStateHooks;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.client.render.layer.ClothingLayer;
import net.conczin.mca.client.render.layer.FaceLayer;
import net.conczin.mca.client.render.layer.HairLayer;
import net.conczin.mca.client.render.layer.MorphologyLayer;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
public abstract class MixinPlayerRenderer extends LivingEntityRenderer<LivingEntity, AvatarRenderState, PlayerModel> {
    @Unique
    private ClothingLayer mca$clothingLayer;
    @Unique
    private VillagerOverlayModel mca$rightClothingModel;
    @Unique
    private VillagerOverlayModel mca$leftClothingModel;
    @Unique
    private boolean mca$slim;

    protected MixinPlayerRenderer(EntityRendererProvider.Context context, PlayerModel model, float shadowRadius) {
        super(context, model, shadowRadius);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void mca$injectInit(EntityRendererProvider.Context ctx, boolean slim, CallbackInfo ci) {
        mca$slim = slim;
        ModelLayerLocation clothing = slim ? MCAModelLayers.VILLAGER_CLOTHING_SLIM : MCAModelLayers.VILLAGER_CLOTHING;
        addLayer(new FaceLayer(this, new VillagerOverlayModel(ctx.bakeLayer(MCAModelLayers.VILLAGER_FACE), false).hideWears()));
        mca$clothingLayer = new ClothingLayer(this, new VillagerOverlayModel(ctx.bakeLayer(clothing), slim), "normal", slim);
        addLayer(mca$clothingLayer);
        addLayer(new HairLayer(this, new VillagerOverlayModel(ctx.bakeLayer(MCAModelLayers.VILLAGER_HAIR), false)));
        layers.add(0, new MorphologyLayer(this, ctx.bakeLayer(MCAModelLayers.PLAYER_ATTACHMENTS)));
        mca$rightClothingModel = new VillagerOverlayModel(ctx.bakeLayer(clothing), slim);
        mca$leftClothingModel = new VillagerOverlayModel(ctx.bakeLayer(clothing), slim);
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
    private void mca$extractPlayer(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
        VillagerRenderStateHooks.extract(entity, state);
        VillagerRenderStateHooks.extractScaledBounds(entity, state);
        if (state instanceof VillagerStateHolder holder && holder.mca$isVillagerRendererActive()) {
            PlayerSkin original = state.skin;
            PlayerModelType selected = mca$slim ? PlayerModelType.SLIM : PlayerModelType.WIDE;
            state.skin = new PlayerSkin(original.body(), original.cape(), original.elytra(), selected, original.secure());
        }
    }

    @ModifyReturnValue(method = "getTextureLocation(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)Lnet/minecraft/resources/Identifier;", at = @At("RETURN"))
    private Identifier mca$useVillagerSkin(Identifier original, AvatarRenderState state) {
        if (!(state instanceof VillagerStateHolder holder) || !holder.mca$isVillagerRendererActive()) {
            return original;
        }
        Identifier prepared = DynamicSkinCache.getSkinTexture(VillagerVisuals.require(state), mca$slim);
        if (prepared != null) {
            return prepared;
        }
        return original;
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

    @WrapOperation(method = "renderHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModelPart(Lnet/minecraft/client/model/geom/ModelPart;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IILnet/minecraft/client/renderer/texture/TextureAtlasSprite;)V"))
    private void mca$renderVillagerHand(SubmitNodeCollector collector, ModelPart arm, PoseStack matrices,
                                        RenderType originalType, int light, int overlay, TextureAtlasSprite sprite,
                                        Operation<Void> original, PoseStack methodMatrices, SubmitNodeCollector methodCollector,
                                        int methodLight, Identifier originalSkin, ModelPart methodArm, boolean hasSleeve) {
        AbstractClientPlayer player = Minecraft.getInstance().player;
        boolean right = arm == model.rightArm;
        if (player == null || mca$clothingLayer == null || !MCAClient.renderArms(player.getUUID(), right ? "right_arm" : "left_arm")) {
            original.call(collector, arm, matrices, originalType, light, overlay, sprite);
            return;
        }
        VillagerVisuals visuals = VillagerVisuals.capture(MCAClient.resolveVillager(player));
        Identifier skin = DynamicSkinCache.getSkinTexture(visuals, mca$slim);
        if (!mca$clothingLayer.canUse(skin)) {
            original.call(collector, arm, matrices, originalType, light, overlay, sprite);
            return;
        }

        ModelPart sleeve = right ? model.rightSleeve : model.leftSleeve;
        sleeve.visible = false;
        McaModelAnimationDriver.animate(arm, matrices, light, overlay);
        original.call(SkinTintBuffers.forVisuals(collector, visuals), arm, matrices,
                RenderTypes.entitySolid(skin), light, overlay, sprite);

        Identifier clothing = mca$clothingLayer.getSkin(visuals);
        if (mca$clothingLayer.canUse(clothing)) {
            VillagerOverlayModel clothingModel = right ? mca$rightClothingModel : mca$leftClothingModel;
            ModelPart clothingArm = right ? clothingModel.rightArm : clothingModel.leftArm;
            ModelPart clothingSleeve = right ? clothingModel.rightSleeve : clothingModel.leftSleeve;
            clothingArm.loadPose(new PartPose(arm.x, arm.y, arm.z, arm.xRot, arm.yRot, arm.zRot,
                    arm.xScale, arm.yScale, arm.zScale));
            clothingSleeve.resetPose();
            clothingArm.visible = true;
            clothingSleeve.visible = true;
            collector.submitModelPart(clothingArm, matrices, clothingModel.renderType(clothing), light,
                    OverlayTexture.NO_OVERLAY, null);
        }
    }
}
