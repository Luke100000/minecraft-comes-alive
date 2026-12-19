package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.VillagerLikeEntityMCARenderer;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;

public class ClothingLayer<T extends Mob & VillagerLike<T>> extends VillagerLayer<T> {
    private final VillagerLikeEntityMCARenderer<T> renderer;
    private final boolean slimTexture;

    public ClothingLayer(VillagerLikeEntityMCARenderer<T> renderer, VillagerOverlayModel<T> model, boolean slimTexture) {
        super(renderer, model);
        this.renderer = renderer;
        this.slimTexture = slimTexture;
    }

    @Override
    public void render(PoseStack transform, MultiBufferSource provider, int light, T villager, float limbAngle, float limbDistance, float tickDelta, float animationProgress, float headYaw, float headPitch) {
        if (renderer.isUsingSlimModel() != slimTexture) {
            return;
        }
        super.render(transform, provider, light, villager, limbAngle, limbDistance, tickDelta, animationProgress, headYaw, headPitch);
    }

    @Override
    protected void renderLayer(PoseStack transform, MultiBufferSource provider, int light, T villager,
                               VillagerLike<?> appearance, float tickDelta, Visibility visibility) {
        ResourceLocation clothes = renderer.clothingTexture();
        if (canUse(clothes)) {
            model.applyMorphology(appearance);
            int overlay = LivingEntityRenderer.getOverlayCoords(villager, 0);
            renderModel(transform, provider, light, 0xFFFFFFFF, clothes, overlay, visibility);
        }
    }
}
