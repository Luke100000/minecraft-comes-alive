package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.resources.VillagerAppearance;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;

public class HairLayer extends VillagerLayer {
    public HairLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model) {
        super(renderer, model);
    }

    @Override
    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        var modelState = model.capture(getParentModel(), state, visuals, true, true, false);
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0F);
        int color = VillagerAppearance.hairColor(visuals, tickDelta);
        VillagerAppearance.forEachHairLayer(visuals, identifier -> {
            Identifier texture = getTexture(identifier);
            if (SkinCache.isLibraryIdentifier(identifier) || DynamicSkinCache.LIBRARY_CANVAS.equals(texture)) {
                if (!canUse(texture)) return;
                var layers = DynamicSkinCache.libraryHair(texture);
                if (layers == null) return;
                if (layers.tinted() != null) {
                    renderModel(poseStack, collector, light, state, modelState, color, layers.tinted(), overlay, visibility);
                }
                if (layers.fixed() != null) {
                    renderModel(poseStack, collector, light, state, modelState, 0xFFFFFFFF, layers.fixed(), overlay, visibility);
                }
                return;
            }
            if (canUse(texture)) {
                renderModel(poseStack, collector, light, state, modelState, color, texture, overlay, visibility);
            }
            Identifier overlayTexture = getOverlayTexture(identifier);
            if (canUse(overlayTexture)) {
                renderModel(poseStack, collector, light, state, modelState, 0xFFFFFFFF, overlayTexture, overlay, visibility);
            }
        });
    }
    private Identifier getTexture(String identifier) {
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        if (SkinCache.isLibraryIdentifier(identifier)) {
            return SkinCache.resolveTextureIdentifier(identifier);
        }
        return cached(identifier, Identifier::tryParse);
    }

    private Identifier getOverlayTexture(String identifier) {
        if (MCA.isBlankString(identifier) || SkinCache.isLibraryIdentifier(identifier) || !identifier.endsWith(".png")) {
            return null;
        }
        return cached(VillagerAppearance.hairOverlayIdentifier(identifier), Identifier::tryParse);
    }

}
