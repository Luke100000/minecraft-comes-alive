package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.resources.VillagerAppearance;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

public class HairLayer<T extends LivingEntity> extends VillagerLayer<T> {
    public HairLayer(RenderLayerParent<T, PlayerModel<T>> renderer, VillagerOverlayModel<T> model) {
        super(renderer, model);
    }

    @Override
    protected void configureModel(T villager) {
        var villagerData = MCAClient.resolveVillager(villager);
        model.showHairOnly();
        model.applyMorphology(villagerData);
    }

    @Override
    public void renderFinal(PoseStack transform, MultiBufferSource provider, int light, T villager, float tickDelta, Visibility visibility) {
        int overlay = LivingEntityRenderer.getOverlayCoords(villager, 0);
        int color = getColor(villager, tickDelta);
        var villagerData = MCAClient.resolveVillager(villager);
        boolean hasLayeredHair = false;

        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            String identifier = villagerData.getLayeredHair(category);
            if (identifier.isBlank()) {
                continue;
            }

            hasLayeredHair = true;

            ResourceLocation texture = getTexture(identifier);
            if (canUse(texture)) {
                renderModel(transform, provider, light, color, texture, overlay, visibility);
            }

            ResourceLocation overlayTexture = getOverlayTexture(identifier);
            if (canUse(overlayTexture)) {
                renderModel(transform, provider, light, 0xFFFFFFFF, overlayTexture, overlay, visibility);
            }
        }

        if (!hasLayeredHair) {
            super.renderFinal(transform, provider, light, villager, tickDelta, visibility);
        }
    }

    @Override
    public ResourceLocation getSkin(T villager) {
        return getTexture(MCAClient.resolveVillager(villager).getHair());
    }

    private ResourceLocation getTexture(String identifier) {
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        if (SkinCache.isLibraryIdentifier(identifier)) {
            return SkinCache.resolveTextureIdentifier(identifier);
        }
        return cached(identifier, ResourceLocation::tryParse);
    }

    @Override
    protected ResourceLocation getOverlay(T villager) {
        return getOverlayTexture(MCAClient.resolveVillager(villager).getHair());
    }

    private ResourceLocation getOverlayTexture(String identifier) {
        if (SkinCache.isLibraryIdentifier(identifier) || !identifier.endsWith(".png")) {
            return null;
        }
        return cached(identifier.replace(".png", "_overlay.png"), ResourceLocation::tryParse);
    }

    @Override
    public int getColor(T villager, float tickDelta) {
        return VillagerAppearance.hairColor(MCAClient.resolveVillager(villager), villager, tickDelta);
    }
}
