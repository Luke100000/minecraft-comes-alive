package net.conczin.mca.client.render;

import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.minecraft.client.renderer.entity.EntityRendererProvider;

public class ZombieVillagerEntityMCARenderer extends VillagerLikeEntityMCARenderer<ZombieVillagerEntityMCA> {
    public ZombieVillagerEntityMCARenderer(EntityRendererProvider.Context ctx) {
        super(ctx, MCAModelLayers.ZOMBIE_VILLAGER_FACE, MCAModelLayers.ZOMBIE_VILLAGER_CLOTHING,
                MCAModelLayers.ZOMBIE_VILLAGER_CLOTHING_SLIM, MCAModelLayers.ZOMBIE_VILLAGER_HAIR);
    }

    @Override
    protected boolean isShaking(ZombieVillagerEntityMCA entity) {
        return entity.isConverting() || entity.isUnderWaterConverting();
    }
}
