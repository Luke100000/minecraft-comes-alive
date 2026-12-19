package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.render.layer.VillagerFishingLineLayer;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Pose;

public class VillagerEntityMCARenderer extends VillagerLikeEntityMCARenderer<VillagerEntityMCA> {
    public VillagerEntityMCARenderer(EntityRendererProvider.Context ctx) {
        super(ctx, MCAModelLayers.VILLAGER_FACE, MCAModelLayers.VILLAGER_CLOTHING,
                MCAModelLayers.VILLAGER_CLOTHING_SLIM, MCAModelLayers.VILLAGER_HAIR);
        addLayer(new VillagerFishingLineLayer(this));
    }

    @Override
    protected void setupRotations(VillagerEntityMCA villager, PoseStack poseStack, float bob, float bodyRot,
                                  float partialTick, float scale) {
        if (villager.hasPose(Pose.SLEEPING)) {
            Direction direction = villager.getBedOrientation();
            if (direction != null) {
                // Vanilla already offset by the physical eye height; add the uncapped visual remainder.
                float correction = VillagerLike.PLAYER_MODEL_EYE_HEIGHT
                        * (villager.getVisualVerticalScaleFactor() - villager.getPhysicalVerticalScaleFactor());
                poseStack.translate(
                        -direction.getStepX() * correction,
                        0.0,
                        -direction.getStepZ() * correction
                );
            }
        }

        super.setupRotations(villager, poseStack, bob, bodyRot, partialTick, scale);
    }
}
