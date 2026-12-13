package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.VillagerLikeEntityMCARenderer;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;

public class ClothingLayer extends VillagerLayer {
    private final VillagerLikeEntityMCARenderer<?> renderer;
    private final boolean slimTexture;

    public ClothingLayer(VillagerLikeEntityMCARenderer<?> renderer, VillagerOverlayModel model, boolean slimTexture) {
        super(renderer, model);
        this.renderer = renderer;
        this.slimTexture = slimTexture;
    }

    @Override
    protected boolean accepts(AvatarRenderState state) {
        return state instanceof VillagerRenderState villager && villager.body.slim() == slimTexture;
    }

    @Override
    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        Identifier texture = renderer.clothingTexture(state);
        if (canUse(texture)) {
            var modelState = model.capture(getParentModel(), state, visuals, false, true, false);
            renderModel(poseStack, collector, light, state, modelState, 0xFFFFFFFF, texture,
                    LivingEntityRenderer.getOverlayCoords(state, 0.0F), visibility);
        }
    }
}
