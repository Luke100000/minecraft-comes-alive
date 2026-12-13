package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.Config;
import net.conczin.mca.client.gui.VillagerEditorScreen;
import net.conczin.mca.client.model.MCAArmorModel;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.MCAModelMorphology;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.DynamicSkinCache.BodyTextures;
import net.conczin.mca.client.render.layer.ClothingLayer;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.entity.Infectable;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

public abstract class VillagerLikeEntityMCARenderer<T extends Mob & VillagerLike<T>> extends HumanoidMobRenderer<T, PlayerModel<T>> {
    private @Nullable BodyTextures body;
    private final PlayerModel<T> wideModel;
    private final PlayerModel<T> slimModel;

    protected VillagerLikeEntityMCARenderer(EntityRendererProvider.Context ctx, ModelLayerLocation face,
                                            ModelLayerLocation clothing, ModelLayerLocation slimClothing,
                                            ModelLayerLocation hair) {
        super(ctx, new VillagerPlayerModel<>(ctx.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
        wideModel = model;
        slimModel = new VillagerPlayerModel<>(ctx.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        addLayer(new HumanoidArmorLayer<>(
                this,
                new MCAArmorModel<>(ctx.bakeLayer(MCAModelLayers.VILLAGER_INNER_ARMOR)),
                new MCAArmorModel<>(ctx.bakeLayer(MCAModelLayers.VILLAGER_OUTER_ARMOR)),
                ctx.getModelManager()
        ));
        VillagerLayer.install(ctx, this, layers, face, hair, false,
                new ClothingLayer<>(this, new VillagerOverlayModel<>(ctx.bakeLayer(clothing), false), false),
                new ClothingLayer<>(this, new VillagerOverlayModel<>(ctx.bakeLayer(slimClothing), true), true));
    }

    @Override
    public void render(T villager, float yaw, float tickDelta, PoseStack matrices, MultiBufferSource buffers, int light) {
        BodyTextures source = BodyTextures.resolve(villager);
        BodyTextures selected = source.forVillager();
        BodyTextures previousBody = body;
        PlayerModel<T> previousModel = model;
        PlayerModel<T> selectedModel = selected.slim() ? slimModel : wideModel;
        var villagerModel = selectedModel instanceof VillagerPlayerModel<?> typed ? typed : null;
        if (villagerModel != null) villagerModel.restoreHeadScale();
        var headScale = MCAModelMorphology.HeadScale.capture(selectedModel);
        try {
            model = selectedModel;
            body = selected;
            var tinted = SkinTintBuffers.wrap(buffers, source.skin(), SlimTextureCache.ready(source.skin()), source.tint());
            super.render(villager, yaw, tickDelta, matrices, tinted, light);
        } finally {
            if (villagerModel != null) villagerModel.restoreHeadScale();
            headScale.restore(selectedModel);
            body = previousBody;
            model = previousModel;
        }
    }

    public @Nullable ResourceLocation clothingTexture() {
        return body == null ? null : body.clothes();
    }

    public boolean isUsingSlimModel() {
        return model == slimModel;
    }

    @Override
    protected void scale(T villager, PoseStack matrices, float tickDelta) {
        MCAModelMorphology.applyBodyScale(matrices, villager, villager.isPassenger());
    }

    @Override
    protected boolean shouldShowName(T villager) {
        Player player = Minecraft.getInstance().player;
        return villager.getCustomName() != null
               && !(Minecraft.getInstance().screen instanceof VillagerEditorScreen)
               && player != null
               && Config.getInstance().showNameTags
               && player.distanceToSqr(villager) < Math.pow(Config.getInstance().nameTagDistance, 2.0f)
               && !villager.isInvisibleTo(player);
    }

    @Override
    protected void renderNameTag(T villager, Component displayName, PoseStack poseStack, MultiBufferSource bufferSource, int packedLight, float partialTick) {
        if (!(villager.getVehicle() instanceof Player)) {
            super.renderNameTag(villager, displayName, poseStack, bufferSource, packedLight, partialTick);
            return;
        }

        if (this.entityRenderDispatcher.distanceToSqr(villager) > 4096.0) {
            return;
        }

        Vec3 attachment = villager.getAttachments().getNullable(EntityAttachment.NAME_TAG, 0, villager.getViewYRot(partialTick));
        if (attachment == null) {
            return;
        }

        boolean visibleThroughWalls = !villager.isDiscrete();
        int yOffset = "deadmau5".equals(displayName.getString()) ? -10 : 0;
        poseStack.pushPose();
        poseStack.translate(attachment.x, villager.getVisualNameTagHeight() + 0.5, attachment.z);
        poseStack.mulPose(this.entityRenderDispatcher.cameraOrientation());
        poseStack.scale(0.025F, -0.025F, 0.025F);
        Matrix4f matrix = poseStack.last().pose();
        float backgroundOpacity = Minecraft.getInstance().options.getBackgroundOpacity(0.25F);
        int backgroundColor = (int) (backgroundOpacity * 255.0F) << 24;
        Font font = this.getFont();
        float x = (float) (-font.width(displayName) / 2);
        font.drawInBatch(displayName, x, yOffset, 553648127, false, matrix, bufferSource, visibleThroughWalls ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL, backgroundColor, packedLight);
        if (visibleThroughWalls) {
            font.drawInBatch(displayName, x, yOffset, -1, false, matrix, bufferSource, Font.DisplayMode.NORMAL, 0, packedLight);
        }

        poseStack.popPose();
    }

    @Override
    public ResourceLocation getTextureLocation(T villager) {
        // Consumers of the renderer's public texture need the assembled appearance.
        return DynamicSkinCache.getOrCreateStitchedSkin(villager);
    }

    @Nullable
    @Override
    protected RenderType getRenderType(T villager, boolean showBody, boolean translucent, boolean showOutline) {
        // Match vanilla's render type selection using the base texture for the first pass.
        ResourceLocation skin = bodyTexture();
        if (translucent) {
            return RenderType.itemEntityTranslucentCull(skin);
        }
        if (showBody) {
            return model.renderType(skin);
        }
        return showOutline ? RenderType.outline(skin) : null;
    }

    public ResourceLocation bodyTexture() {
        return body != null && body.skin() != null ? body.skin() : DynamicSkinCache.EMPTY_LIBRARY_TEXTURE;
    }

    @Override
    protected boolean isShaking(T entity) {
        return entity.getInfectionProgress() > Infectable.FEVER_THRESHOLD;
    }
}
