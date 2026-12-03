package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.resources.FaceList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class FaceLayer extends VillagerLayer {
    private static final int OPAQUE_WHITE = 0xFFFFFFFF;

    public FaceLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model) {
        super(renderer, model);
    }

    @Override
    protected AvatarRenderState captureModel(AvatarRenderState state, VillagerVisuals visuals) {
        return model.capture(getParentModel(), state, visuals, false, false, true);
    }

    @Override
    protected boolean isTranslucent() {
        return true;
    }

    @Override
    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               AvatarRenderState modelState, VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0F);
        if (visuals.isBlinking()) {
            Identifier blink = getBlinkSkin();
            if (canUse(blink)) {
                renderModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE, blink, overlay, visibility);
            }
            return;
        }

        Identifier skin = getSkin(visuals);
        if (!canUse(skin)) {
            return;
        }
        renderModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE,
                getOrGenerateEyeLayer(skin, EyeTextureLayers.Layer.SCLERA, EyeTextureLayers.Side.FULL), overlay, visibility);
        renderModel(poseStack, collector, light, state, modelState, EyeTextureLayers.DETAILS_TINT,
                getOrGenerateEyeLayer(skin, EyeTextureLayers.Layer.DETAILS, EyeTextureLayers.Side.FULL), overlay, visibility);
        if (visuals.heterochromia()) {
            renderModel(poseStack, collector, light, state, modelState, visuals.eyeColor(tickDelta, true),
                    getOrGenerateEyeLayer(skin, EyeTextureLayers.Layer.IRIS, EyeTextureLayers.Side.LEFT), overlay, visibility);
            renderModel(poseStack, collector, light, state, modelState, visuals.eyeColor(tickDelta, false),
                    getOrGenerateEyeLayer(skin, EyeTextureLayers.Layer.IRIS, EyeTextureLayers.Side.RIGHT), overlay, visibility);
        } else {
            renderModel(poseStack, collector, light, state, modelState, visuals.eyeColor(tickDelta, false),
                    getOrGenerateEyeLayer(skin, EyeTextureLayers.Layer.IRIS, EyeTextureLayers.Side.FULL), overlay, visibility);
        }
    }

    @Override
    public Identifier getSkin(VillagerVisuals visuals) {
        FaceList list = FaceList.getInstance();
        return list == null ? getBlinkSkin() : list.pick("normal", visuals.faceGene());
    }

    private Identifier getBlinkSkin() {
        return cached("skins/face/normal/blink.png", MCA::locate);
    }

    private static final Map<EyeLayerKey, Identifier> EYE_TEXTURE_CACHE = new ConcurrentHashMap<>();

    public static void clearGeneratedEyeTextureCache() {
        var textureManager = net.minecraft.client.Minecraft.getInstance().getTextureManager();
        EYE_TEXTURE_CACHE.values().forEach(id -> {
            if (id.getNamespace().equals(MCA.MOD_ID) && id.getPath().startsWith("dynamic/eye/")) {
                textureManager.release(id);
            }
        });
        EYE_TEXTURE_CACHE.clear();
    }

    private record EyeLayerKey(Identifier texture, EyeTextureLayers.Layer layer, EyeTextureLayers.Side side) {
    }

    private Identifier getOrGenerateEyeLayer(Identifier original, EyeTextureLayers.Layer layer, EyeTextureLayers.Side side) {
        return EYE_TEXTURE_CACHE.computeIfAbsent(new EyeLayerKey(original, layer, side), key -> {
            try {
                Identifier id = key.texture();
                var resource = Minecraft.getInstance().getResourceManager().getResource(id);
                if (resource.isEmpty()) return id;

                try (InputStream stream = resource.get().open(); NativeImage originalImage = NativeImage.read(stream)) {
                    int w = originalImage.getWidth();
                    int h = originalImage.getHeight();
                    EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(originalImage);
                    if (key.side() != EyeTextureLayers.Side.FULL && bounds.width() % 2 != 0) {
                        throw new IllegalStateException("Face eye texture width must be divisible by 2 for heterochromia: " + id + " bounds=" + bounds);
                    }
                    int splitX = bounds.minX() + bounds.width() / 2;
                    NativeImage newImage = new NativeImage(w, h, true);

                    try {
                        for (int x = 0; x < w; x++) {
                            for (int y = 0; y < h; y++) {
                                int pixel = originalImage.getPixel(x, y);
                                int a = ARGB.alpha(pixel);
                                if (a == 0) continue;
                                if (!EyeTextureLayers.isInSide(x, splitX, key.side())) continue;

                                if (EyeTextureLayers.isPixelForLayer(key.layer(), a, ARGB.red(pixel), ARGB.green(pixel), ARGB.blue(pixel))) {
                                    newImage.setPixel(x, y, pixel);
                                }
                            }
                        }

                        Identifier newId = Identifier.fromNamespaceAndPath("mca", "dynamic/eye/" + key.side().name().toLowerCase(Locale.ROOT) + "/" + key.layer().name().toLowerCase(Locale.ROOT) + "/" + id.getNamespace() + "_" + id.getPath().replace("/", "_"));
                        Minecraft.getInstance().getTextureManager().register(newId, new DynamicTexture(newId::toString, newImage));
                        return newId;
                    } catch (Exception exception) {
                        newImage.close();
                        throw exception;
                    }
                }
            } catch (Exception e) {
                MCA.LOGGER.warn("Failed to generate eye texture layer for {}", key.texture(), e);
                return key.texture();
            }
        });
    }
}
