package net.conczin.mca.client.render;

import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

public class ZombieVillagerEntityMCARenderer extends VillagerLikeEntityMCARenderer<ZombieVillagerEntityMCA> {
    public ZombieVillagerEntityMCARenderer(EntityRendererProvider.Context ctx) {
        super(ctx, MCAModelLayers.ZOMBIE_VILLAGER_FACE, MCAModelLayers.ZOMBIE_VILLAGER_CLOTHING,
                MCAModelLayers.ZOMBIE_VILLAGER_CLOTHING_SLIM, MCAModelLayers.ZOMBIE_VILLAGER_HAIR);
    }

    @Override
    public void extractRenderState(ZombieVillagerEntityMCA entity, AvatarRenderState state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        ((VillagerRenderState) state).isConverting = entity.isConverting() || entity.isUnderWaterConverting();
    }

    @Override
    protected boolean isShaking(AvatarRenderState state) {
        return ((VillagerRenderState) state).isConverting;
    }
}
