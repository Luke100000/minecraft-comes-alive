package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.GeneratedTextures;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.resources.EyeDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

public class FaceLayer extends VillagerLayer {
    private static final int OPAQUE_WHITE = 0xFFFFFFFF;
    private static final Map<EyeLayerKey, EyeLayerTextures> EYE_TEXTURE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, Identifier> BLINK_TEXTURE_CACHE = new ConcurrentHashMap<>();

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
        if (state.skin != null && DynamicSkinCache.hasBakedPlayerFace(state.skin.body().texturePath())) {
            return;
        }
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0F);
        EyeTextureLayers.Appearance eyes = visuals.eyes();
        Identifier skin = eyes.texture();
        if (visuals.isBlinking()) {
            Identifier blink = getBlinkSkin(eyes.height());
            if (canUse(blink)) {
                renderModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE, blink, overlay, visibility);
            }
            return;
        }

        if (!canUse(skin)) {
            return;
        }
        if (eyes.definition() == null) {
            renderModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE, skin, overlay, visibility);
            return;
        }

        EyeLayerTextures layers = getOrGenerateEyeLayers(skin, eyes.height());
        float time = visuals.tickCount() + tickDelta;
        if (eyes.heterochromia()) {
            renderTones(poseStack, collector, light, state, modelState, visibility, overlay, layers,
                    eyes.tones(time, true), EyeTextureLayers.Side.LEFT);
        }
        renderTones(poseStack, collector, light, state, modelState, visibility, overlay, layers,
                eyes.tones(time, false), eyes.heterochromia() ? EyeTextureLayers.Side.RIGHT : EyeTextureLayers.Side.FULL);
        renderEyeModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE, layers.fixed(), overlay, visibility);
    }

    private void renderTones(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                             AvatarRenderState modelState, Visibility visibility, int overlay, EyeLayerTextures layers,
                             EyeDefinition.Tones tones, EyeTextureLayers.Side side) {
        renderEyeModel(poseStack, collector, light, state, modelState, tones.shadow(), layers.shadow(side), overlay, visibility);
        renderEyeModel(poseStack, collector, light, state, modelState, tones.primary(), layers.primary(side), overlay, visibility);
        renderEyeModel(poseStack, collector, light, state, modelState, tones.highlight(), layers.highlight(side), overlay, visibility);
    }

    private void renderEyeModel(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                                AvatarRenderState modelState, int color, Identifier texture, int overlay,
                                Visibility visibility) {
        if (texture != null) {
            renderModel(poseStack, collector, light, state, modelState, color, texture, overlay, visibility);
        }
    }

    private Identifier getBlinkSkin(int height) {
        Identifier blink = EyeTextureLayers.BLINK_TEXTURE;
        if (height == 0 || !canUse(blink)) {
            return blink;
        }
        return BLINK_TEXTURE_CACHE.computeIfAbsent(height, offset -> generateBlink(blink, offset));
    }

    private static Identifier generateBlink(Identifier id, int height) {
        List<NativeImage> images = new ArrayList<>();
        List<Identifier> registered = new ArrayList<>();
        try {
            var resource = Minecraft.getInstance().getResourceManager().getResource(id).orElseThrow();
            try (InputStream stream = resource.open(); NativeImage source = NativeImage.read(stream)) {
                NativeImage shifted = EyeTextureLayers.translate(source, height);
                images.add(shifted);
                return register(new EyeLayerKey(id, height), "blink", EyeTextureLayers.Side.FULL, shifted, images, registered);
            }
        } catch (Exception exception) {
            registered.forEach(GeneratedTextures::retire);
            MCA.LOGGER.warn("Failed to generate blink texture for {} at height {}", id, height, exception);
            return id;
        } finally {
            images.forEach(NativeImage::close);
        }
    }

    public static void clearGeneratedEyeTextureCache() {
        EYE_TEXTURE_CACHE.values().stream().flatMap(EyeLayerTextures::ids).forEach(GeneratedTextures::retire);
        EYE_TEXTURE_CACHE.clear();
        BLINK_TEXTURE_CACHE.values().forEach(GeneratedTextures::retire);
        BLINK_TEXTURE_CACHE.clear();
        EyeTextureLayers.clearTextureCaches();
    }

    private EyeLayerTextures getOrGenerateEyeLayers(Identifier id, int height) {
        return EYE_TEXTURE_CACHE.computeIfAbsent(new EyeLayerKey(id, height), this::generateEyeLayers);
    }

    private EyeLayerTextures generateEyeLayers(EyeLayerKey key) {
        try {
            return generateSingle(key);
        } catch (Exception exception) {
            MCA.LOGGER.warn("Failed to generate eye texture layers for {}", key, exception);
            return EyeLayerTextures.invalid();
        }
    }

    private EyeLayerTextures generateSingle(EyeLayerKey key) throws Exception {
        Identifier id = key.id();
        var resource = Minecraft.getInstance().getResourceManager().getResource(id).orElseThrow(() -> new IllegalStateException("Missing eye texture " + id));
        try (InputStream stream = resource.open(); NativeImage image = NativeImage.read(stream)) {
            EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(image);
            if (key.height() == 0) {
                return generateLayers(key, image, bounds);
            }
            try (NativeImage shifted = EyeTextureLayers.translate(image, key.height())) {
                return generateLayers(key, shifted, bounds);
            }
        }
    }

    private EyeLayerTextures generateLayers(EyeLayerKey key, NativeImage source, EyeTextureLayers.Bounds bounds) {
        List<NativeImage> images = new ArrayList<>();
        List<Identifier> registered = new ArrayList<>();
        try {
            int width = source.getWidth(), height = source.getHeight(), splitX = bounds.minX() + bounds.width() / 2;
            NativeImage fixed = image(images, width, height);
            NativeImage[] full = {image(images, width, height), image(images, width, height), image(images, width, height)};
            NativeImage[] left = {image(images, width, height), image(images, width, height), image(images, width, height)};
            NativeImage[] right = {image(images, width, height), image(images, width, height), image(images, width, height)};
            for (int x = 0; x < width; x++) for (int y = 0; y < height; y++) {
                EyeTextureLayers.DecodedPixel decoded = EyeTextureLayers.decodePixel(source.getPixel(x, y));
                if (decoded == null) {
                    continue;
                }
                if (decoded.kind() == EyeTextureLayers.PixelKind.FIXED) {
                    fixed.setPixel(x, y, decoded.pixel());
                    continue;
                }
                int tone = decoded.tone().ordinal();
                full[tone].setPixel(x, y, decoded.pixel());
                (x >= splitX ? left[tone] : right[tone]).setPixel(x, y, decoded.pixel());
            }
            Identifier fixedId = registerIfVisible(key, "fixed", EyeTextureLayers.Side.FULL, fixed, images, registered);
            return new EyeLayerTextures(
                    fixedId,
                    registerIfVisible(key, "shadow", EyeTextureLayers.Side.FULL, full[0], images, registered), registerIfVisible(key, "primary", EyeTextureLayers.Side.FULL, full[1], images, registered), registerIfVisible(key, "highlight", EyeTextureLayers.Side.FULL, full[2], images, registered),
                    registerIfVisible(key, "shadow", EyeTextureLayers.Side.LEFT, left[0], images, registered), registerIfVisible(key, "primary", EyeTextureLayers.Side.LEFT, left[1], images, registered), registerIfVisible(key, "highlight", EyeTextureLayers.Side.LEFT, left[2], images, registered),
                    registerIfVisible(key, "shadow", EyeTextureLayers.Side.RIGHT, right[0], images, registered), registerIfVisible(key, "primary", EyeTextureLayers.Side.RIGHT, right[1], images, registered), registerIfVisible(key, "highlight", EyeTextureLayers.Side.RIGHT, right[2], images, registered));
        } catch (RuntimeException exception) {
            registered.forEach(GeneratedTextures::retire);
            throw exception;
        } finally {
            images.forEach(NativeImage::close);
        }
    }

    private static NativeImage image(List<NativeImage> images, int width, int height) {
        NativeImage image = new NativeImage(width, height, true);
        images.add(image);
        return image;
    }

    private static Identifier registerIfVisible(EyeLayerKey key, String material, EyeTextureLayers.Side side, NativeImage image, List<NativeImage> pending, List<Identifier> registered) {
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                if (ARGB.alpha(image.getPixel(x, y)) != 0) {
                    return register(key, material, side, image, pending, registered);
                }
            }
        }
        return null;
    }

    private static Identifier register(EyeLayerKey key, String material, EyeTextureLayers.Side side, NativeImage image, List<NativeImage> pending, List<Identifier> registered) {
        pending.remove(image);
        Identifier id = GeneratedTextures.register(eyeTextureId(key.id(), material, side, key.height()), image);
        registered.add(id);
        return id;
    }

    static Identifier eyeTextureId(Identifier original, String material, EyeTextureLayers.Side side, int height) {
        String variant = height == 0 ? "" : "height/" + height + "/";
        return Identifier.fromNamespaceAndPath(MCA.MOD_ID, "dynamic/eye/" + variant + side.name().toLowerCase(Locale.ROOT) + "/" + material + "/" + original.getNamespace() + "/" + original.getPath());
    }

    private record EyeLayerKey(Identifier id, int height) {
    }

    private record EyeLayerTextures(Identifier fixed, Identifier shadowFull, Identifier primaryFull, Identifier highlightFull, Identifier shadowLeft, Identifier primaryLeft, Identifier highlightLeft, Identifier shadowRight, Identifier primaryRight, Identifier highlightRight) {
        Identifier shadow(EyeTextureLayers.Side side) {
            return side(side, shadowFull, shadowLeft, shadowRight);
        }

        Identifier primary(EyeTextureLayers.Side side) {
            return side(side, primaryFull, primaryLeft, primaryRight);
        }

        Identifier highlight(EyeTextureLayers.Side side) {
            return side(side, highlightFull, highlightLeft, highlightRight);
        }

        Stream<Identifier> ids() {
            return Stream.of(fixed, shadowFull, primaryFull, highlightFull, shadowLeft, primaryLeft, highlightLeft, shadowRight, primaryRight, highlightRight).filter(Objects::nonNull);
        }

        static EyeLayerTextures invalid() {
            return new EyeLayerTextures(null, null, null, null, null, null, null, null, null, null);
        }

        private static Identifier side(EyeTextureLayers.Side side, Identifier full, Identifier left, Identifier right) {
            return switch (side) {
                case FULL -> full;
                case LEFT -> left;
                case RIGHT -> right;
            };
        }
    }
}
