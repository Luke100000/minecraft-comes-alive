package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.Config;
import net.conczin.mca.client.gui.VillagerEditorScreen;
import net.conczin.mca.client.model.MCAArmorModel;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.MCAModelMorphology;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.layer.ClothingLayer;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.entity.Infectable;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import org.jspecify.annotations.Nullable;

public abstract class VillagerLikeEntityMCARenderer<T extends Mob & VillagerLike<T>>
        extends HumanoidMobRenderer<T, AvatarRenderState, PlayerModel> {
    private final PlayerModel wideModel;
    private final PlayerModel slimModel;

    protected VillagerLikeEntityMCARenderer(EntityRendererProvider.Context ctx, ModelLayerLocation face,
                                            ModelLayerLocation clothing, ModelLayerLocation slimClothing,
                                            ModelLayerLocation hair) {
        super(ctx, new VillagerPlayerModel(ctx.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
        this.wideModel = model;
        this.slimModel = new VillagerPlayerModel(ctx.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        addLayer(new HumanoidArmorLayer<>(this,
                ArmorModelSet.bake(MCAModelLayers.VILLAGER_ARMOR, ctx.getModelSet(), MCAArmorModel<AvatarRenderState>::new),
                ctx.getEquipmentRenderer()));
        VillagerLayer.install(ctx, this, layers, face, hair, false,
                new ClothingLayer(this, new VillagerOverlayModel(ctx.bakeLayer(clothing), false), false),
                new ClothingLayer(this, new VillagerOverlayModel(ctx.bakeLayer(slimClothing), true), true));
    }

    @Override
    protected HumanoidModel.ArmPose getArmPose(T mob, HumanoidArm arm) {
        ItemStack itemStack = mob.getItemHeldByArm(arm);
        InteractionHand hand = arm == mob.getMainArm() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        if (mob.isUsingItem() && mob.getUsedItemHand() == hand) {
            ItemUseAnimation anim = itemStack.getUseAnimation();
            if (anim == ItemUseAnimation.BOW) {
                return HumanoidModel.ArmPose.BOW_AND_ARROW;
            }
            if (anim == ItemUseAnimation.CROSSBOW) {
                return HumanoidModel.ArmPose.CROSSBOW_CHARGE;
            }
        }
        return super.getArmPose(mob, arm);
    }

    @Override
    public VillagerRenderState createRenderState() {
        return new VillagerRenderState();
    }

    @Override
    public void extractRenderState(T entity, AvatarRenderState state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        VillagerRenderState villagerState = (VillagerRenderState) state;
        VillagerStateHolder holder = VillagerStateHolder.require(state);
        holder.mca$setVillagerRenderData(VillagerRenderData.create(VillagerLike.PlayerModel.VILLAGER, entity));
        villagerState.panicAnimationProgress = entity.getVillagerBrain().getPanicAnimationProgress(partialTicks);
        VillagerRenderStateHooks.extractScaledBounds(entity, state);
        villagerState.wideBody = DynamicSkinCache.BodyTextures.resolve(VillagerVisuals.require(state));
        villagerState.body = villagerState.wideBody.forVillager();
        villagerState.vanillaBaby = state.isBaby;
        state.isBaby = false;
    }

    @Override
    protected void scale(AvatarRenderState state, PoseStack matrices) {
        model = ((VillagerRenderState) state).body.slim() ? slimModel : wideModel;
        MCAModelMorphology.applyBodyScale(matrices, VillagerVisuals.require(state), state.isPassenger);
    }

    @Override
    protected boolean shouldShowName(T villager, double distanceToCameraSq) {
        Player player = Minecraft.getInstance().player;
        return villager.getCustomName() != null
               && !(Minecraft.getInstance().gui.screen() instanceof VillagerEditorScreen)
               && player != null
               && Config.getInstance().showNameTags
               && player.distanceToSqr(villager) < Math.pow(Config.getInstance().nameTagDistance, 2.0f)
               && !villager.isInvisibleTo(player);
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) {
        return DynamicSkinCache.getOrCreateStitchedSkin(VillagerVisuals.require(state));
    }

    @Override
    protected net.minecraft.client.renderer.rendertype.RenderType getRenderType(AvatarRenderState state,
            boolean showBody, boolean translucent, boolean glowing) {
        Identifier skin = getBaseTexture(state);
        if (translucent) {
            return net.minecraft.client.renderer.rendertype.RenderTypes.entityTranslucentCullItemTarget(skin);
        }
        if (showBody) {
            return net.minecraft.client.renderer.rendertype.RenderTypes.entityCutout(skin);
        }
        return glowing ? net.minecraft.client.renderer.rendertype.RenderTypes.outline(skin) : null;
    }

    public Identifier getBaseTexture(AvatarRenderState state) {
        Identifier skin = ((VillagerRenderState) state).body.skin();
        return skin != null ? skin : DynamicSkinCache.EMPTY_LIBRARY_TEXTURE;
    }

    public @Nullable Identifier clothingTexture(AvatarRenderState state) {
        return ((VillagerRenderState) state).body.clothes();
    }

    @Override
    protected boolean isShaking(AvatarRenderState state) {
        return VillagerVisuals.require(state).infectionProgress() > Infectable.FEVER_THRESHOLD;
    }
}
