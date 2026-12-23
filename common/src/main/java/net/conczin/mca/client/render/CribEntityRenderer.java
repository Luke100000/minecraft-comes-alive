package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.CribEntityModel;
import net.conczin.mca.entity.CribEntity;
import net.conczin.mca.entity.CribWoodType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class CribEntityRenderer extends EntityRenderer<CribEntity, CribEntityRenderState> {
    private static final int TEXTURE_WIDTH = 88;
    private static final int TEXTURE_HEIGHT = 60;

    private final Map<String, Identifier> registeredTextures = new HashMap<>();
    private final ItemModelResolver itemModelResolver;
    protected final CribEntityModel model;

    public CribEntityRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);

        this.itemModelResolver = ctx.getItemModelResolver();
        this.model = new CribEntityModel(LayerDefinition.create(CribEntityModel.getModelData(CubeDeformation.NONE), TEXTURE_WIDTH, TEXTURE_HEIGHT).bakeRoot());
        this.shadowRadius = 0.75F;

        TextureManager textures = Minecraft.getInstance().getTextureManager();
        for (CribWoodType woodType : CribWoodType.values()) {
            for (DyeColor color : DyeColor.values()) {
                try {
                    registeredTextures.put(getTextureID(woodType, color), generateMultiTexture(textures, woodType, color));
                } catch (IOException e) {
                    MCA.LOGGER.warn("Failed to load crib texture for {} and {}", woodType, color, e);
                }
            }
        }
    }

    @Override
    public CribEntityRenderState createRenderState() {
        return new CribEntityRenderState();
    }

    @Override
    public void extractRenderState(CribEntity cribEntity, CribEntityRenderState state, float partialTicks) {
        super.extractRenderState(cribEntity, state, partialTicks);
        state.crib = cribEntity;
        state.yRot = Mth.rotLerp(partialTicks, cribEntity.yRotO, cribEntity.getYRot());
        this.itemModelResolver.updateForNonLiving(state.babyItem, cribEntity.getBabyItem(), ItemDisplayContext.FIXED, cribEntity);
    }

    @Override
    public void submit(CribEntityRenderState state, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, CameraRenderState camera) {
        CribEntity crib = state.crib;
        if (crib == null) {
            return;
        }

        Identifier texture = getTextureLocation(state);

        poseStack.pushPose();
        poseStack.translate(0.0, 0.375, 0.0);
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - state.yRot));
        poseStack.scale(-1.0F, -1.0F, 1.0F);
        poseStack.mulPose(Axis.YP.rotationDegrees(90.0F));

        this.model.setupAnim(state);
        submitNodeCollector.submitModel(this.model, state, poseStack, texture, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor, null);

        ItemStack babyItem = crib.getBabyItem();
        if (!babyItem.equals(ItemStack.EMPTY) && !state.babyItem.isEmpty()) {
            poseStack.translate(0.0F, 0.05F, 0.0F);
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
            poseStack.mulPose(Axis.ZP.rotationDegrees(180.0F));
            poseStack.scale(0.75F, 0.75F, 0.75F);
            state.babyItem.submit(poseStack, submitNodeCollector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
        }

        poseStack.popPose();
        super.submit(state, poseStack, submitNodeCollector, camera);
    }

    private String getTextureID(CribEntity cribEntity) {
        return getTextureID(cribEntity.getWoodType(), cribEntity.getColor());
    }

    private static String getTextureID(CribWoodType wood, DyeColor color) {
        return wood.toString().toLowerCase(Locale.ROOT) + "-" + color.getName();
    }

    // Create the crib texture from multiple layers depending on crib wood material and wool color
    static Identifier generateMultiTexture(TextureManager textures, CribWoodType wood, DyeColor color) throws IOException {
        BufferedImage frame = readLayer("frames", wood.toString().toLowerCase(Locale.ROOT), "oak");
        BufferedImage bed = readLayer("beds", color.getName(), "white");

        BufferedImage combined = new BufferedImage(TEXTURE_WIDTH, TEXTURE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics g = combined.getGraphics();
        try {
            g.drawImage(frame, 0, 0, null);
            g.drawImage(bed, 0, 0, null);
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(combined, "png", baos);
        byte[] bytes = baos.toByteArray();

        // Renderer reconstruction must replace the previous image for this variant on reload.
        Identifier id = MCA.locate("dynamic/crib/" + getTextureID(wood, color));
        NativeImage image = NativeImage.read(bytes);
        DynamicTexture texture = null;
        try {
            texture = new DynamicTexture(id::toString, image);
            textures.register(id, texture);
        } catch (RuntimeException | Error failure) {
            if (texture == null) image.close();
            else texture.close();
            throw failure;
        }
        return id;
    }

    private static BufferedImage readLayer(String folder, String name, String fallback) throws IOException {
        ClassLoader loader = MCA.class.getClassLoader();
        String path = "assets/mca/textures/entity/crib/" + folder + "/";
        InputStream source = loader.getResourceAsStream(path + name + ".png");
        try (InputStream stream = source != null ? source : loader.getResourceAsStream(path + fallback + ".png")) {
            if (stream == null) throw new IOException("Missing crib layer and fallback in " + path);
            BufferedImage image = ImageIO.read(stream);
            if (image == null) throw new IOException("Invalid crib layer in " + path);
            return image;
        }
    }

    public Identifier getTextureLocation(CribEntityRenderState state) {
        return state.crib == null ? registeredTextures.values().stream().findFirst().orElseThrow() : registeredTextures.get(getTextureID(state.crib));
    }
}
