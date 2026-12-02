package net.conczin.mca.client.render;

import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.layer.ClothingLayer;
import net.conczin.mca.client.render.layer.FaceLayer;
import net.conczin.mca.client.render.layer.HairLayer;
import net.conczin.mca.client.render.layer.MorphologyLayer;
import net.conczin.mca.client.render.layer.VillagerFishingLineLayer;
import net.conczin.mca.entity.MCAFishingBobberEntity;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.FishingRodItem;
import org.jetbrains.annotations.Nullable;

public class VillagerEntityMCARenderer extends VillagerLikeEntityMCARenderer<VillagerEntityMCA> {
    private static final double BOBBER_SEARCH_RADIUS = 32.0;

    public VillagerEntityMCARenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new VillagerPlayerModel(ctx.bakeLayer(ModelLayers.PLAYER), false),
                new VillagerPlayerModel(ctx.bakeLayer(ModelLayers.PLAYER_SLIM), true));
        layers.add(0, new MorphologyLayer(this, ctx.bakeLayer(MCAModelLayers.PLAYER_ATTACHMENTS)));
        addLayer(new FaceLayer(this, createOverlay(ctx, MCAModelLayers.VILLAGER_FACE).hideWears()));
        addLayer(new ClothingLayer(this, createOverlay(ctx, MCAModelLayers.VILLAGER_CLOTHING), "normal"));
        addLayer(new ClothingLayer(this, new VillagerOverlayModel(
                ctx.bakeLayer(MCAModelLayers.VILLAGER_CLOTHING_SLIM), true), "normal", true));
        addLayer(new HairLayer(this, createOverlay(ctx, MCAModelLayers.VILLAGER_HAIR)));
        addLayer(new VillagerFishingLineLayer(this));
    }

    @Override
    public void extractRenderState(VillagerEntityMCA entity, AvatarRenderState state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        if (state.bedOrientation != null && entity.hasPose(Pose.SLEEPING)) {
            state.eyeHeight += VillagerLike.PLAYER_MODEL_EYE_HEIGHT
                    * (entity.getVisualVerticalScaleFactor() - entity.getPhysicalVerticalScaleFactor());
        }
        MCAFishingBobberEntity bobber = findOwnedBobber(entity);
        ((VillagerRenderState) state).fishingHookPosition = bobber == null
                ? null : bobber.getPosition(partialTicks).add(0.0, 0.25, 0.0);
    }

    @Nullable
    private static MCAFishingBobberEntity findOwnedBobber(VillagerEntityMCA villager) {
        if (!(villager.getItemInHand(villager.getDominantHand()).getItem() instanceof FishingRodItem)) {
            return null;
        }
        return villager.level().getEntitiesOfClass(MCAFishingBobberEntity.class,
                villager.getBoundingBox().inflate(BOBBER_SEARCH_RADIUS),
                bobber -> !bobber.isRemoved() && bobber.getVillagerOwner() == villager)
                .stream().findFirst().orElse(null);
    }
}
