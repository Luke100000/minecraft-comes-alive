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
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class FaceLayer extends VillagerLayer {
    private static final int OPAQUE_WHITE = 0xFFFFFFFF;
    private static final int MAX_COMPOSED_EYES = 256;
    private static final ArrayDeque<RetiredEye> RETIRED_EYES = new ArrayDeque<>();
    private static final LinkedHashMap<ComposedEyeKey, ComposedEye> COMPOSED_EYES =
            new LinkedHashMap<>(MAX_COMPOSED_EYES, 0.75F, true);
    private static final Map<EyeLayerKey, EyeLayerTextures> EYE_TEXTURE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, Identifier> BLINK_TEXTURE_CACHE = new ConcurrentHashMap<>();

    public FaceLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model) {
        super(renderer, model);
    }


    @Override
    protected boolean cullBackFaces() {
        return true;
    }

    @Override
    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        if (!getParentModel().root().visible || !getParentModel().head.visible
                || (state.skin != null && DynamicSkinCache.hasBakedPlayerFace(state.skin.body().texturePath()))) {
            return;
        }
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0F);
        EyeTextureLayers.Appearance eyes = visuals.eyes();
        Identifier skin = eyes.texture();
        if (visuals.isBlinking()) {
            if (canUse(EyeTextureLayers.BLINK_TEXTURE)) {
                Identifier blink = getBlinkSkin(eyes.height());
                var modelState = model.capture(getParentModel(), state, visuals, false, false, true);
                renderModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE, blink, overlay, visibility);
            }
            return;
        }

        if (eyes.definition() == null) {
            if (canUse(skin)) {
                var modelState = model.capture(getParentModel(), state, visuals, false, false, true);
                renderModel(poseStack, collector, light, state, modelState, OPAQUE_WHITE, skin, overlay, visibility);
            }
            return;
        }

        EyeLayerTextures layers = getOrGenerateEyeLayers(skin, eyes.height());
        if (layers.fixed() == null && layers.masks().length == 0) return;
        var modelState = model.capture(getParentModel(), state, visuals, false, false, true);
        float time = visuals.tickCount() + tickDelta;
        int right = eyes.color(time, false);
        int left = eyes.heterochromia() ? eyes.color(time, true) : right;
        boolean emissiveIris = eyes.emissiveIris();
        boolean separateLayers = eyes.rainbow() || emissiveIris;
        EyeRenderSettings settings = customizeEyes(visuals, tickDelta, left, right, separateLayers, emissiveIris);
        if (settings != null) {
            left = settings.leftColor();
            right = settings.rightColor();
            emissiveIris = settings.emissiveIris();
            separateLayers = eyes.rainbow() || settings.separateLayers() || emissiveIris;
        }
        final boolean glow = emissiveIris && visibility == Visibility.VISIBLE;
        drawEyes(eyes.definition(), layers, left, right, eyes.brightness(), separateLayers,
                (DrawEyePass) (texture, tint, pass) -> {
                    if (glow && pass == EyePass.IRIS) {
                        renderModelWithVisibleType(poseStack, collector, light, state, modelState, tint, texture,
                                overlay, visibility, RenderTypes.eyes(texture));
                    } else {
                        renderModel(poseStack, collector, light, state, modelState, tint, texture, overlay, visibility);
                    }
                });
    }

    /** Optional live-eye override for addons, based on the captured 26.1.2 render appearance. */
    protected @Nullable EyeRenderSettings customizeEyes(VillagerVisuals appearance, float tickDelta,
                                                        int leftColor, int rightColor,
                                                        boolean separateLayers, boolean emissiveIris) {
        return null;
    }

    /** Iris base colours and rendering preferences; fixed artwork and visibility remain unchanged. */
    public record EyeRenderSettings(int leftColor, int rightColor, boolean separateLayers, boolean emissiveIris) {}

    static void drawEyes(EyeDefinition definition, EyeLayerTextures layers,
                         int left, int right, float brightness, boolean separateLayers, DrawTone draw) {
        if (layers.masks().length != 0) {
            var rightTones = EyeTextureLayers.resolveTones(definition, right, brightness);
            var leftTones = left == right ? rightTones : EyeTextureLayers.resolveTones(definition, left, brightness);
            if (!separateLayers) {
                Identifier composed = getOrCompose(layers, rightTones, leftTones);
                if (composed != null) {
                    draw.draw(composed, OPAQUE_WHITE, EyePass.COMPOSED);
                    return;
                }
            }
            layers.renderTones(rightTones, leftTones, draw);
        }
        if (layers.fixed() != null) draw.draw(layers.fixed(), OPAQUE_WHITE, EyePass.FIXED);
    }

    private static @Nullable Identifier getOrCompose(EyeLayerTextures layers, EyeDefinition.Tones rightTones,
                                                       EyeDefinition.Tones leftTones) {
        var key = new ComposedEyeKey(layers.textures(), layers.masks()[0].key, rightTones, leftTones);
        var cached = COMPOSED_EYES.get(key);
        if (cached != null) {
            if (cached.texture() != null && key.textures().pixels(cached.texture()) != null) return cached.texture();
            if (cached.texture() == null && Util.getNanos() - cached.retryAfter() < 0) return null;
        }
        // 26.1.2 keeps submitted draws alive until the owning render frame ends.
        // Do not flood that retirement queue during a frame with many palettes.
        while (!RETIRED_EYES.isEmpty() && !RETIRED_EYES.getFirst().isStillLive()) RETIRED_EYES.removeFirst();
        if (RETIRED_EYES.size() >= MAX_COMPOSED_EYES) return null;

        Identifier composed = layers.compose(rightTones, leftTones);
        long retryAfter = composed == null ? Util.getNanos() + TimeUnit.SECONDS.toNanos(30) : 0L;
        COMPOSED_EYES.put(key, new ComposedEye(composed, retryAfter));
        if (COMPOSED_EYES.size() > MAX_COMPOSED_EYES) {
            var evicted = COMPOSED_EYES.pollFirstEntry();
            retireComposed(evicted.getKey().textures(), evicted.getValue().texture());
        }
        return composed;
    }

    private static void retireComposed(TextureStore textures, @Nullable Identifier id) {
        if (id == null) return;
        textures.retire(id);
        if (textures.pixels(id) != null) RETIRED_EYES.addLast(new RetiredEye(textures, id));
    }

    private record ComposedEyeKey(TextureStore textures, EyeLayerKey eye, EyeDefinition.Tones right, EyeDefinition.Tones left) {}
    private record ComposedEye(@Nullable Identifier texture, long retryAfter) {}
    private record RetiredEye(TextureStore textures, Identifier id) {
        boolean isStillLive() {
            return textures.pixels(id) != null;
        }
    }

    private Identifier getBlinkSkin(int height) {
        Identifier blink = EyeTextureLayers.BLINK_TEXTURE;
        if (height == 0) {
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
                return register(GENERATED, new EyeLayerKey(id, height), "blink", EyeTextureLayers.Side.FULL, shifted, images, registered);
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
        EYE_TEXTURE_CACHE.values().forEach(EyeLayerTextures::release);
        COMPOSED_EYES.forEach((key, value) -> retireComposed(key.textures(), value.texture()));
        COMPOSED_EYES.clear();
        EYE_TEXTURE_CACHE.clear();
        BLINK_TEXTURE_CACHE.values().forEach(GeneratedTextures::retire);
        BLINK_TEXTURE_CACHE.clear();
        EyeTextureLayers.clearTextureCaches();
    }

    private EyeLayerTextures getOrGenerateEyeLayers(Identifier id, int height) {
        return EYE_TEXTURE_CACHE.computeIfAbsent(new EyeLayerKey(id, height), this::generateEyeLayers);
    }

    private EyeLayerTextures generateEyeLayers(EyeLayerKey key) {
        if (!canUse(key.id())) return new EyeLayerTextures(GENERATED, null, new ToneMask[0]);
        try {
            return generateSingle(key);
        } catch (Exception exception) {
            MCA.LOGGER.warn("Failed to generate eye texture layers for {}", key, exception);
            return new EyeLayerTextures(GENERATED, null, new ToneMask[0]);
        }
    }

    private EyeLayerTextures generateSingle(EyeLayerKey key) throws Exception {
        Identifier id = key.id();
        var resource = Minecraft.getInstance().getResourceManager().getResource(id).orElseThrow(() -> new IllegalStateException("Missing eye texture " + id));
        try (InputStream stream = resource.open(); NativeImage image = NativeImage.read(stream)) {
            EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(image);
            if (key.height() == 0) {
                return generateLayers(key, image, bounds, GENERATED);
            }
            try (NativeImage shifted = EyeTextureLayers.translate(image, key.height())) {
                return generateLayers(key, shifted, bounds, GENERATED);
            }
        }
    }

    interface TextureStore {
        /** Takes ownership of the supplied pixels, including if registration fails. */
        Identifier register(Identifier base, NativeImage ownedPixels);
        @Nullable NativeImage pixels(Identifier id);
        void retire(Identifier id);
    }

    private static final TextureStore GENERATED = new TextureStore() {
        @Override
        public Identifier register(Identifier base, NativeImage pixels) {
            return GeneratedTextures.register(base, pixels);
        }

        @Override
        public @Nullable NativeImage pixels(Identifier id) {
            var texture = GeneratedTextures.registered(Minecraft.getInstance().getTextureManager(), id);
            return texture instanceof DynamicTexture dynamic ? dynamic.getPixels() : null;
        }

        @Override
        public void retire(Identifier id) {
            GeneratedTextures.retire(id);
        }
    };

    static EyeLayerTextures generateLayers(EyeLayerKey key, NativeImage source, EyeTextureLayers.Bounds bounds,
                                           TextureStore textures) {
        List<NativeImage> images = new ArrayList<>();
        List<Identifier> registered = new ArrayList<>();
        try {
            int width = source.getWidth(), height = source.getHeight();
            int splitX = bounds.minX() + bounds.width() / 2;
            NativeImage fixed = null;
            var tones = EyeTextureLayers.Tone.values();
            NativeImage[] masks = new NativeImage[tones.length];
            boolean[] left = new boolean[tones.length];
            boolean[] right = new boolean[tones.length];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    var decoded = EyeTextureLayers.decodePixel(source.getPixel(x, y));
                    if (decoded == null) continue;
                    if (decoded.kind() == EyeTextureLayers.PixelKind.FIXED) {
                        if (fixed == null) fixed = image(images, width, height);
                        fixed.setPixel(x, y, decoded.pixel());
                    } else {
                        int index = decoded.tone().ordinal();
                        if (masks[index] == null) masks[index] = image(images, width, height);
                        masks[index].setPixel(x, y, decoded.pixel());
                        if (x >= splitX) left[index] = true;
                        else right[index] = true;
                    }
                }
            }

            var full = EyeTextureLayers.Side.FULL;
            Identifier fixedId = fixed == null ? null : register(textures, key, "fixed", full, fixed, images, registered);
            List<ToneMask> visible = new ArrayList<>(tones.length);
            for (int i = 0; i < tones.length; i++) {
                if (masks[i] == null) continue;
                String material = tones[i].name().toLowerCase(Locale.ROOT);
                var id = register(textures, key, material, full, masks[i], images, registered);
                visible.add(new ToneMask(textures, key, tones[i], id, splitX, left[i], right[i]));
            }
            return new EyeLayerTextures(textures, fixedId, visible.toArray(ToneMask[]::new));
        } catch (RuntimeException | Error failure) {
            registered.forEach(textures::retire);
            throw failure;
        } finally {
            images.forEach(NativeImage::close);
        }
    }

    private static NativeImage image(List<NativeImage> images, int width, int height) {
        NativeImage image = new NativeImage(width, height, true);
        images.add(image);
        return image;
    }

    private static Identifier register(TextureStore textures, EyeLayerKey key, String material,
                                             EyeTextureLayers.Side side, NativeImage image,
                                             List<NativeImage> pending, List<Identifier> registered) {
        Identifier base = eyeTextureId(key.id(), material, side, key.height());
        pending.remove(image);
        Identifier id = textures.register(base, image);
        registered.add(id);
        return id;
    }

    static Identifier eyeTextureId(Identifier original, String material, EyeTextureLayers.Side side, int height) {
        String variant = height == 0 ? "" : "height/" + height + "/";
        return Identifier.fromNamespaceAndPath(MCA.MOD_ID, "dynamic/eye/" + variant + side.name().toLowerCase(Locale.ROOT) + "/" + material + "/" + original.getNamespace() + "/" + original.getPath());
    }

    record EyeLayerKey(Identifier id, int height) {}

    enum EyePass { COMPOSED, IRIS, FIXED }

    interface DrawEyePass extends DrawTone {
        @Override
        default void draw(Identifier texture, int color) {
            draw(texture, color, EyePass.IRIS);
        }

        @Override
        void draw(Identifier texture, int color, EyePass pass);
    }

    interface DrawTone {
        void draw(Identifier texture, int color);

        default void draw(Identifier texture, int color, EyePass pass) {
            draw(texture, color);
        }
    }

    record EyeLayerTextures(TextureStore textures, @Nullable Identifier fixed, ToneMask[] masks) {
        void renderTones(EyeDefinition definition, int left, int right, float brightness, DrawTone draw) {
            var rightTones = EyeTextureLayers.resolveTones(definition, right, brightness);
            var leftTones = left == right ? rightTones : EyeTextureLayers.resolveTones(definition, left, brightness);
            renderTones(rightTones, leftTones, draw);
        }

        private void renderTones(EyeDefinition.Tones rightTones, EyeDefinition.Tones leftTones, DrawTone draw) {
            for (ToneMask mask : masks) {
                int rightColor = mask.toneColor(rightTones);
                int leftColor = leftTones == rightTones ? rightColor : mask.toneColor(leftTones);
                if (leftColor != rightColor && mask.left && mask.right && mask.ensureSplit()) {
                    draw.draw(mask.leftId, leftColor);
                    draw.draw(mask.rightId, rightColor);
                } else {
                    // A failed split can still draw both eyes in the primary colour.
                    draw.draw(mask.full, mask.right ? rightColor : leftColor);
                }
            }
        }

        @Nullable Identifier compose(EyeDefinition.Tones rightTones, EyeDefinition.Tones leftTones) {
            NativeImage fixedPixels = fixed == null ? null : textures.pixels(fixed);
            NativeImage reference = fixedPixels != null ? fixedPixels : textures.pixels(masks[0].full);
            if (reference == null) return null;
            int width = reference.getWidth(), height = reference.getHeight();
            NativeImage pixels = new NativeImage(width, height, true);
            boolean transferred = false;
            try {
                if (fixedPixels != null) {
                    fixedPixels.copyRect(pixels, 0, 0, 0, 0, width, height, false, false);
                }
                for (ToneMask mask : masks) {
                    NativeImage layer = textures.pixels(mask.full);
                    if (layer == null) return null;
                    int right = mask.toneColor(rightTones), left = mask.toneColor(leftTones);
                    for (int y = 0; y < height; y++) {
                        for (int x = 0; x < width; x++) {
                            int pixel = layer.getPixel(x, y);
                            if ((pixel >>> 24) != 0) {
                                pixels.setPixel(x, y, ARGB.multiply(pixel, x >= mask.splitX ? left : right));
                            }
                        }
                    }
                }
                var eyeKey = masks[0].key;
                Identifier base = eyeTextureId(eyeKey.id(), "composed", EyeTextureLayers.Side.FULL, eyeKey.height());
                transferred = true; // TextureStore owns the pixels even when registration fails.
                return textures.register(base, pixels);
            } catch (RuntimeException failure) {
                MCA.LOGGER.warn("Failed to compose eye texture; falling back to eye masks", failure);
                return null;
            } finally {
                if (!transferred) pixels.close();
            }
        }

        void release() {
            if (masks.length != 0) {
                COMPOSED_EYES.entrySet().removeIf(entry -> {
                    var key = entry.getKey();
                    if (key.textures() != textures || !key.eye().equals(masks[0].key)) return false;
                    retireComposed(textures, entry.getValue().texture());
                    return true;
                });
            }
            if (fixed != null) textures.retire(fixed);
            for (ToneMask mask : masks) {
                textures.retire(mask.full);
                if (mask.leftId != null) textures.retire(mask.leftId);
                if (mask.rightId != null) textures.retire(mask.rightId);
            }
        }
    }

    private static final class ToneMask {
        final TextureStore textures;
        final EyeLayerKey key;
        final EyeTextureLayers.Tone tone;
        final Identifier full;
        final int splitX;
        final boolean left;
        final boolean right;
        @Nullable Identifier leftId;
        @Nullable Identifier rightId;
        long retryAfterNanos;

        ToneMask(TextureStore textures, EyeLayerKey key, EyeTextureLayers.Tone tone, Identifier full,
                 int splitX, boolean left, boolean right) {
            this.textures = textures;
            this.key = key;
            this.tone = tone;
            this.full = full;
            this.splitX = splitX;
            this.left = left;
            this.right = right;
        }

        int toneColor(EyeDefinition.Tones tones) {
            return switch (tone) {
                case SHADOW -> tones.shadow();
                case PRIMARY -> tones.primary();
                case HIGHLIGHT -> tones.highlight();
            };
        }

        boolean ensureSplit() {
            if (leftId != null) return true;
            if (retryAfterNanos != 0L && Util.getNanos() - retryAfterNanos < 0L) return false;

            Identifier first = null;
            try {
                NativeImage source = textures.pixels(full);
                if (source == null) return false;
                String material = tone.name().toLowerCase(Locale.ROOT);
                var leftTexture = eyeTextureId(key.id(), material, EyeTextureLayers.Side.LEFT, key.height());
                var rightTexture = eyeTextureId(key.id(), material, EyeTextureLayers.Side.RIGHT, key.height());
                first = registerHalf(textures, leftTexture, source, splitX, source.getWidth() - splitX);
                rightId = registerHalf(textures, rightTexture, source, 0, splitX);
                leftId = first;
                return true;
            } catch (RuntimeException failure) {
                retryAfterNanos = Util.getNanos() + TimeUnit.SECONDS.toNanos(30);
                MCA.LOGGER.warn("Could not split eye mask {}; keeping the full mask until retry", full, failure);
                return false;
            } finally {
                if (leftId == null && first != null) textures.retire(first);
            }
        }

        private static Identifier registerHalf(TextureStore textures, Identifier id, NativeImage source, int start, int width) {
            NativeImage half = new NativeImage(source.getWidth(), source.getHeight(), true);
            try {
                source.copyRect(half, start, 0, start, 0, width, source.getHeight(), false, false);
            } catch (RuntimeException | Error failure) {
                half.close();
                throw failure;
            }
            return textures.register(id, half);
        }
    }
}
