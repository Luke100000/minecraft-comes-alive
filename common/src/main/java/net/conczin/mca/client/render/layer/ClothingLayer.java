package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;

public class ClothingLayer extends VillagerLayer {
    private final String variant;
    private final boolean slimTexture;

    public ClothingLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model, String variant) {
        this(renderer, model, variant, false);
    }

    public ClothingLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model, String variant, boolean slimTexture) {
        super(renderer, model);
        this.variant = variant;
        this.slimTexture = slimTexture;
    }

    @Override
    protected boolean accepts(AvatarRenderState state) {
        return state instanceof VillagerRenderState villager && villager.slim == slimTexture;
    }

    @Override
    protected AvatarRenderState captureModel(AvatarRenderState state, VillagerVisuals visuals) {
        return model.capture(getParentModel(), state, visuals, false, true, false);
    }

    @Override
    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               AvatarRenderState modelState, VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        Identifier texture = DynamicSkinCache.getClothingTexture(visuals, variant, slimTexture);
        if (canUse(texture)) {
            renderModel(poseStack, collector, light, state, modelState, 0xFFFFFFFF, texture,
                    LivingEntityRenderer.getOverlayCoords(state, 0.0F), visibility);
        }
    }
}
