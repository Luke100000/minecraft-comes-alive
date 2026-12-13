package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.client.model.BreastMorphologyModel;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.render.VillagerLikeEntityMCARenderer;
import net.conczin.mca.client.render.layer.VillagerLayer.Visibility;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

/** Renders MCA morphology using the authoritative parent model's body transform. */
public final class MorphologyLayer<T extends LivingEntity> extends RenderLayer<T, PlayerModel<T>> {
    private final RenderLayerParent<T, PlayerModel<T>> renderer;
    private final BreastMorphologyModel morphology;

    public MorphologyLayer(
            RenderLayerParent<T, PlayerModel<T>> renderer,
            ModelPart attachments
    ) {
        super(renderer);
        this.renderer = renderer;
        morphology = new BreastMorphologyModel(attachments);
    }

    @Override
    public void render(
            PoseStack matrices,
            MultiBufferSource buffers,
            int light,
            T entity,
            float limbAngle,
            float limbDistance,
            float tickDelta,
            float animationProgress,
            float headYaw,
            float headPitch
    ) {
        VillagerLike<?> villager = PlayerRenderState.appearance(entity);
        if (villager == null) {
            return;
        }

        PlayerModel<T> parent = getParentModel();
        if (!parent.body.visible || !morphology.apply(villager, entity instanceof AbstractClientPlayer && parent.jacket.visible)) {
            return;
        }

        Visibility visibility = Visibility.of(entity);
        if (visibility == Visibility.HIDDEN) return;

        // NPC clothing and hair already draw their own attachment geometry.
        ResourceLocation texture = renderer instanceof VillagerLikeEntityMCARenderer<?> npc
                ? npc.bodyTexture() : getTextureLocation(entity);
        RenderType renderType = visibility.renderType(parent, texture, false);
        if (renderType == null) {
            return;
        }

        VertexConsumer vertices = buffers.getBuffer(renderType);
        morphology.render(
                parent,
                matrices,
                vertices,
                light,
                LivingEntityRenderer.getOverlayCoords(entity, 0.0F),
                visibility.tint(0xFFFFFFFF)
        );
    }
}
