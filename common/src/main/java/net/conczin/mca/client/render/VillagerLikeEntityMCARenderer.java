package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.VillagerEditorScreen;
import net.conczin.mca.client.model.MCAArmorModel;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.entity.Infectable;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;

public abstract class VillagerLikeEntityMCARenderer<T extends Mob & VillagerLike<T>>
        extends HumanoidMobRenderer<T, AvatarRenderState, PlayerModel> {
    private static final float BABY_SITTING_OFFSET_Y = 0.6F;
    private final PlayerModel wideModel;
    private final PlayerModel slimModel;

    protected VillagerLikeEntityMCARenderer(EntityRendererProvider.Context ctx, PlayerModel wideModel, PlayerModel slimModel) {
        super(ctx, wideModel, 0.5F);
        this.wideModel = wideModel;
        this.slimModel = slimModel;
        addLayer(new HumanoidArmorLayer<>(this,
                ArmorModelSet.bake(MCAModelLayers.VILLAGER_ARMOR, ctx.getModelSet(), MCAArmorModel<AvatarRenderState>::new),
                ctx.getEquipmentRenderer()));
    }

    protected VillagerOverlayModel createOverlay(EntityRendererProvider.Context ctx, ModelLayerLocation layer) {
        return new VillagerOverlayModel(ctx.bakeLayer(layer), false);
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
        villagerState.slim = DynamicSkinCache.isSlimVillagerReady(VillagerVisuals.require(state));
        villagerState.vanillaBaby = state.isBaby;
        state.isBaby = false;
    }

    @Override
    protected void scale(AvatarRenderState state, PoseStack matrices) {
        model = ((VillagerRenderState) state).slim ? slimModel : wideModel;
        VillagerVisuals visuals = VillagerVisuals.require(state);
        float height = visuals.rawVerticalScaleFactor();
        float width = visuals.rawHorizontalScaleFactor();
        matrices.scale(width, height, width);
        if (visuals.baby() && !state.isPassenger) {
            matrices.translate(0.0F, BABY_SITTING_OFFSET_Y, 0.0F);
        }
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
            return model.renderType(skin);
        }
        return glowing ? net.minecraft.client.renderer.rendertype.RenderTypes.outline(skin) : null;
    }

    public Identifier getBaseTexture(AvatarRenderState state) {
        Identifier skin = DynamicSkinCache.getSkinTexture(VillagerVisuals.require(state), ((VillagerRenderState) state).slim);
        return skin != null ? skin : MCA.locate("skins/empty.png");
    }

    @Override
    protected boolean isShaking(AvatarRenderState state) {
        return VillagerVisuals.require(state).infectionProgress() > Infectable.FEVER_THRESHOLD;
    }
}
