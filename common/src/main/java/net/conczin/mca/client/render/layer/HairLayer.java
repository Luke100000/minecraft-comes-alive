package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.resources.VillagerAppearance;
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
    protected void renderFinal(PoseStack transform, MultiBufferSource provider, int light, T villager, float tickDelta, Visibility visibility) {
        int overlay = LivingEntityRenderer.getOverlayCoords(villager, 0);
        var villagerData = MCAClient.resolveVillager(villager);
        int color = VillagerAppearance.hairColor(villagerData, villager, tickDelta);
        VillagerAppearance.forEachHairLayer(villagerData, identifier -> {
            boolean library = SkinCache.isLibraryIdentifier(identifier);
            ResourceLocation texture = library
                    ? SkinCache.resolveTextureIdentifier(identifier) : cached(identifier, ResourceLocation::tryParse);
            if (texture != null && (library || DynamicSkinCache.LIBRARY_CANVAS.equals(texture))) {
                var layers = DynamicSkinCache.libraryHair(texture);
                if (layers == null) return;
                if (layers.tinted() != null) {
                    renderModel(transform, provider, light, color, layers.tinted(), overlay, visibility);
                }
                if (layers.fixed() != null) {
                    renderModel(transform, provider, light, 0xFFFFFFFF, layers.fixed(), overlay, visibility);
                }
                return;
            }
            if (canUse(texture)) {
                renderModel(transform, provider, light, color, texture, overlay, visibility);
            }

            String overlayIdentifier = VillagerAppearance.hairOverlayIdentifier(identifier);
            if (overlayIdentifier != null) {
                ResourceLocation overlayTexture = cached(overlayIdentifier, ResourceLocation::tryParse);
                if (canUse(overlayTexture)) {
                    renderModel(transform, provider, light, 0xFFFFFFFF, overlayTexture, overlay, visibility);
                }
            }
        });
    }
}
