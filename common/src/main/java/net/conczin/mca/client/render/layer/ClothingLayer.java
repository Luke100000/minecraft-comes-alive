package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.VillagerLikeEntityMCARenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

public class ClothingLayer<T extends LivingEntity> extends VillagerLayer<T> {
    private final String variant;
    private final boolean slimTexture;
    private final RenderLayerParent<T, PlayerModel<T>> renderer;

    public ClothingLayer(RenderLayerParent<T, PlayerModel<T>> renderer, VillagerOverlayModel<T> model, String variant) {
        this(renderer, model, variant, false);
    }

    public ClothingLayer(RenderLayerParent<T, PlayerModel<T>> renderer, VillagerOverlayModel<T> model, String variant, boolean slimTexture) {
        super(renderer, model);
        this.renderer = renderer;
        this.variant = variant;
        this.slimTexture = slimTexture;
    }

    @Override
    public void render(PoseStack transform, MultiBufferSource provider, int light, T villager, float limbAngle, float limbDistance, float tickDelta, float animationProgress, float headYaw, float headPitch) {
        if (villager instanceof AbstractClientPlayer player && !DynamicSkinCache.usesLivePlayerSkin(player)) {
            return;
        }
        if (renderer instanceof VillagerLikeEntityMCARenderer<?> villagerRenderer
                && villagerRenderer.isUsingSlimModel() != slimTexture) {
            return;
        }
        super.render(transform, provider, light, villager, limbAngle, limbDistance, tickDelta, animationProgress, headYaw, headPitch);
    }

    @Override
    protected void configureModel(T villager) {
        model.applyMorphology(MCAClient.resolveVillager(villager));
    }

    @Override
    protected void renderFinal(PoseStack transform, MultiBufferSource provider, int light, T villager,
                               float tickDelta, Visibility visibility) {
        ResourceLocation clothes = DynamicSkinCache.getClothingTexture(MCAClient.resolveVillager(villager), variant, slimTexture);
        if (canUse(clothes)) {
            int overlay = LivingEntityRenderer.getOverlayCoords(villager, 0);
            renderModel(transform, provider, light, 0xFFFFFFFF, clothes, overlay, visibility);
        }
    }
}
