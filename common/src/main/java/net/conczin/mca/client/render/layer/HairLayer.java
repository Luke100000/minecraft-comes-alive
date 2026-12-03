package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.RainbowColor;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.client.resources.ColorPalette;
import net.conczin.mca.resources.data.skin.LayeredHair;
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
    protected AvatarRenderState captureModel(AvatarRenderState state, VillagerVisuals visuals) {
        return model.capture(getParentModel(), state, visuals, true, true, false);
    }

    @Override
    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               AvatarRenderState modelState, VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0F);
        int color = getColor(visuals, tickDelta);
        boolean hasLayeredHair = false;
        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            String identifier = visuals.layeredHair(category);
            if (MCA.isBlankString(identifier)) {
                continue;
            }
            hasLayeredHair = true;
            Identifier texture = getTexture(identifier);
            if (canUse(texture)) {
                renderModel(poseStack, collector, light, state, modelState, color, texture, overlay, visibility);
            }

            Identifier overlayTexture = getOverlayTexture(identifier);
            if (canUse(overlayTexture)) {
                renderModel(poseStack, collector, light, state, modelState, 0xFFFFFFFF, overlayTexture, overlay, visibility);
            }
        }
        if (!hasLayeredHair) {
            super.renderFinal(poseStack, collector, light, state, modelState, visuals, tickDelta, visibility);
        }
    }

    @Override
    public Identifier getSkin(VillagerVisuals visuals) {
        return getTexture(visuals.hairBase());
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

    @Override
    protected Identifier getOverlay(VillagerVisuals visuals) {
        return getOverlayTexture(visuals.hairBase());
    }

    private Identifier getOverlayTexture(String identifier) {
        if (MCA.isBlankString(identifier) || SkinCache.isLibraryIdentifier(identifier) || !identifier.endsWith(".png")) {
            return null;
        }
        return cached(identifier.replace(".png", "_overlay.png"), Identifier::tryParse);
    }

    @Override
    public int getColor(VillagerVisuals visuals, float tickDelta) {
        if (visuals.rainbowHair()) {
            return RainbowColor.sheep(visuals.tickCount() + tickDelta);
        }

        int hairDye = visuals.hairDye();
        if (hairDye != 0xFF000000) {
            return hairDye;
        }
        float albinism = visuals.albinism() ? 0.1F : 1.0F;
        return ColorPalette.HAIR.getColor(visuals.eumelaninGene() * albinism,
                visuals.pheomelaninGene() * albinism, 0);
    }
}
