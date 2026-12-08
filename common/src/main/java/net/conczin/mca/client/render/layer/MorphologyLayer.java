package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.model.BreastMorphologyModel;
import net.conczin.mca.client.render.VillagerLikeEntityMCARenderer;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

/** Renders MCA morphology using the authoritative parent model's body transform. */
public final class MorphologyLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
    private final BreastMorphologyModel morphology;
    private final LivingEntityRenderer<?, AvatarRenderState, PlayerModel> renderer;

    public MorphologyLayer(LivingEntityRenderer<?, AvatarRenderState, PlayerModel> renderer, ModelPart attachments) {
        super(renderer);
        this.renderer = renderer;
        this.morphology = new BreastMorphologyModel(attachments);
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
        if (!(state instanceof VillagerStateHolder holder) || !holder.mca$isGeneticsRendererActive()) {
            return;
        }
        PlayerModel parent = getParentModel();
        VillagerVisuals visuals = VillagerVisuals.require(state);
        var modelState = morphology.capture(parent, state, visuals, !(state instanceof VillagerRenderState) && parent.jacket.visible);
        Identifier texture = renderer instanceof VillagerLikeEntityMCARenderer<?> villager
                ? villager.getBaseTexture(state)
                : renderer.getTextureLocation(state);

        boolean translucent = state.isInvisible && !state.isInvisibleToPlayer;
        RenderType layer;
        if (translucent) {
            layer = RenderTypes.entityTranslucentCullItemTarget(texture);
        } else if (!state.isInvisible) {
            layer = parent.renderType(texture);
        } else if (state.appearsGlowing()) {
            layer = RenderTypes.outline(texture);
        } else {
            return;
        }
        int color = translucent ? 0x26FFFFFF : 0xFFFFFFFF;
        var orderedCollector = layer.isOutline() ? collector.order(1) : collector;
        orderedCollector.submitModel(morphology, modelState, poseStack, layer, light,
                LivingEntityRenderer.getOverlayCoords(state, 0.0F), color, null, state.outlineColor, null);
    }
}
