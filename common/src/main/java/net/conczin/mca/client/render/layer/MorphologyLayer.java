package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.client.model.BreastMorphologyModel;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

/** Renders MCA morphology using the authoritative parent model's body transform. */
public final class MorphologyLayer<T extends LivingEntity> extends RenderLayer<T, PlayerModel<T>> {
    private static final int TRANSLUCENT_WHITE = 0x26FFFFFF;

    private final BreastMorphologyModel morphology;

    public MorphologyLayer(
            RenderLayerParent<T, PlayerModel<T>> renderer,
            ModelPart attachments
    ) {
        super(renderer);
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

        Minecraft minecraft = Minecraft.getInstance();
        boolean visible = !entity.isInvisible();
        boolean translucent = !visible && minecraft.player != null && !entity.isInvisibleTo(minecraft.player);
        if (!visible && !translucent && !minecraft.shouldEntityAppearGlowing(entity)) return;

        // A villager texture lookup can assemble and upload a full skin.
        ResourceLocation texture = getTextureLocation(entity);
        RenderType renderType;
        if (translucent) {
            renderType = RenderType.itemEntityTranslucentCull(texture);
        } else if (visible) {
            renderType = parent.renderType(texture);
        } else {
            renderType = RenderType.outline(texture);
        }
        if (renderType == null) {
            return;
        }

        int color = translucent ? TRANSLUCENT_WHITE : 0xFFFFFFFF;
        VertexConsumer vertices = buffers.getBuffer(renderType);
        morphology.render(
                parent,
                matrices,
                vertices,
                light,
                LivingEntityRenderer.getOverlayCoords(entity, 0.0F),
                color
        );
    }
}
