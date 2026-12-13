package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.EyeDefinition;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class FaceLayer<T extends LivingEntity> extends VillagerLayer<T> {
    private static final int OPAQUE_WHITE = 0xFFFFFFFF;
    private static final Map<EyeLayerKey, EyeLayerTextures> EYE_TEXTURE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, ResourceLocation> BLINK_TEXTURE_CACHE = new ConcurrentHashMap<>();

    public FaceLayer(RenderLayerParent<T, PlayerModel<T>> renderer, VillagerOverlayModel<T> model) {
        super(renderer, model);
    }

    @Override
    protected boolean isTranslucent() {
        return true;
    }

    @Override
    protected void renderLayer(PoseStack transform, MultiBufferSource provider, int light, T villager,
                               VillagerLike<?> appearance, float tickDelta, Visibility visibility) {
        if (!getParentModel().head.visible) return;
        if (villager instanceof AbstractClientPlayer && DynamicSkinCache.hasBakedPlayerFace(getTextureLocation(villager))) {
            return;
        }
        model.setAllVisible(false);
        model.head.visible = true;
        int overlay = LivingEntityRenderer.getOverlayCoords(villager, 0);
        ResourceLocation style = EyeTextureLayers.resolveTexture(appearance);
        var artwork = EyeTextureLayers.resolveArtwork(style, appearance);
        if (isBlinking(villager, appearance, style)) {
            ResourceLocation blink = getBlinkSkin(artwork.height());
            if (canUse(blink)) {
                renderModel(transform, provider, light, OPAQUE_WHITE, blink, overlay, visibility);
            }
            return;
        }

        ResourceLocation skin = artwork.texture();
        if (canUse(skin)) {
            if (artwork.definition() == null) {
                renderModel(transform, provider, light, OPAQUE_WHITE, skin, overlay, visibility);
            } else {
                EyeLayerTextures layers = getOrGenerateEyeLayers(skin, artwork.height());
                renderEyes(transform, provider, light, appearance, tickDelta, visibility, overlay, artwork.definition(), layers);
            }
        }

    }

    private void renderEyes(PoseStack transform, MultiBufferSource provider, int light, VillagerLike<?> appearance,
                            float tickDelta, Visibility visibility, int overlay, EyeDefinition definition, EyeLayerTextures layers) {
        if (layers.masks.length != 0) {
            int right = EyeTextureLayers.getBaseEyeColor(appearance, false, tickDelta);
            int left = appearance.getTraits().hasTrait(Traits.HETEROCHROMIA)
                    ? EyeTextureLayers.getBaseEyeColor(appearance, true, tickDelta) : right;
            float brightness = appearance.getGenetics().getGene(Genetics.EYE_BRIGHTNESS);
            layers.renderTones(definition, left, right, brightness, (texture, tint) ->
                    renderModel(transform, provider, light, tint, texture, overlay, visibility));
        }
        if (layers.fixed != null) {
            renderModel(transform, provider, light, OPAQUE_WHITE, layers.fixed, overlay, visibility);
        }
    }

    private ResourceLocation getBlinkSkin(int height) {
        ResourceLocation blink = EyeTextureLayers.BLINK_TEXTURE;
        if (height == 0 || !canUse(blink)) {
            return blink;
        }
        return BLINK_TEXTURE_CACHE.computeIfAbsent(height, offset -> generateBlink(blink, offset));
    }

    private static ResourceLocation generateBlink(ResourceLocation id, int height) {
        List<NativeImage> images = new ArrayList<>();
        List<ResourceLocation> registered = new ArrayList<>();
        try {
            var resource = Minecraft.getInstance().getResourceManager().getResource(id).orElseThrow();
            try (InputStream stream = resource.open(); NativeImage source = NativeImage.read(stream)) {
                NativeImage shifted = EyeTextureLayers.translate(source, height);
                images.add(shifted);
                return register(Minecraft.getInstance().getTextureManager(), new EyeLayerKey(id, height), "blink", EyeTextureLayers.Side.FULL, shifted, images, registered);
            }
        } catch (Exception exception) {
            registered.forEach(Minecraft.getInstance().getTextureManager()::release);
            MCA.LOGGER.warn("Failed to generate blink texture for {} at height {}", id, height, exception);
            return id;
        } finally {
            images.forEach(NativeImage::close);
        }
    }

    public static void clearGeneratedEyeTextureCache() {
        var textures = Minecraft.getInstance().getTextureManager();
        EYE_TEXTURE_CACHE.values().forEach(layers -> layers.release(textures));
        EYE_TEXTURE_CACHE.clear();
        BLINK_TEXTURE_CACHE.values().stream().filter(id -> id.getPath().startsWith("dynamic/eye/")).distinct().forEach(textures::release);
        BLINK_TEXTURE_CACHE.clear();
        EyeTextureLayers.clearTextureCaches();
    }

    private EyeLayerTextures getOrGenerateEyeLayers(ResourceLocation id, int height) {
        return EYE_TEXTURE_CACHE.computeIfAbsent(new EyeLayerKey(id, height), this::generateEyeLayers);
    }

    private EyeLayerTextures generateEyeLayers(EyeLayerKey key) {
        try {
            return generateSingle(key);
        } catch (Exception exception) {
            MCA.LOGGER.warn("Failed to generate eye texture layers for {}", key, exception);
            return new EyeLayerTextures(null, new ToneMask[0]);
        }
    }

    private EyeLayerTextures generateSingle(EyeLayerKey key) throws Exception {
        ResourceLocation id = key.id();
        var resource = Minecraft.getInstance().getResourceManager().getResource(id).orElseThrow(() -> new IllegalStateException("Missing eye texture " + id));
        try (InputStream stream = resource.open(); NativeImage image = NativeImage.read(stream)) {
            EyeTextureLayers.Bounds bounds = EyeTextureLayers.findBounds(image);
            if (key.height() == 0) {
                return generateLayers(key, image, bounds, Minecraft.getInstance().getTextureManager());
            }
            try (NativeImage shifted = EyeTextureLayers.translate(image, key.height())) {
                return generateLayers(key, shifted, bounds, Minecraft.getInstance().getTextureManager());
            }
        }
    }

    static EyeLayerTextures generateLayers(EyeLayerKey key, NativeImage source, EyeTextureLayers.Bounds bounds,
                                           TextureManager textures) {
        List<NativeImage> images = new ArrayList<>();
        List<ResourceLocation> registered = new ArrayList<>();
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
                    var decoded = EyeTextureLayers.decodePixel(source.getPixelRGBA(x, y));
                    if (decoded == null) continue;
                    if (decoded.kind() == EyeTextureLayers.PixelKind.FIXED) {
                        if (fixed == null) fixed = image(images, width, height);
                        fixed.setPixelRGBA(x, y, decoded.pixel());
                    } else {
                        int index = decoded.tone().ordinal();
                        if (masks[index] == null) masks[index] = image(images, width, height);
                        masks[index].setPixelRGBA(x, y, decoded.pixel());
                        if (x >= splitX) left[index] = true;
                        else right[index] = true;
                    }
                }
            }

            var full = EyeTextureLayers.Side.FULL;
            ResourceLocation fixedId = fixed == null ? null : register(textures, key, "fixed", full, fixed, images, registered);
            List<ToneMask> visible = new ArrayList<>(tones.length);
            for (int i = 0; i < tones.length; i++) {
                if (masks[i] == null) continue;
                String material = tones[i].name().toLowerCase(Locale.ROOT);
                var id = register(textures, key, material, full, masks[i], images, registered);
                visible.add(new ToneMask(textures, key, tones[i], id, splitX, left[i], right[i]));
            }
            return new EyeLayerTextures(fixedId, visible.toArray(ToneMask[]::new));
        } catch (RuntimeException | Error failure) {
            registered.forEach(textures::release);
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

    private static ResourceLocation register(TextureManager textures, EyeLayerKey key, String material,
                                             EyeTextureLayers.Side side, NativeImage image,
                                             List<NativeImage> pending, List<ResourceLocation> registered) {
        ResourceLocation id = eyeTextureId(key.id(), material, side, key.height());
        pending.remove(image);
        DynamicSkinCache.registerTexture(textures, id, image);
        registered.add(id);
        return id;
    }

    static ResourceLocation eyeTextureId(ResourceLocation original, String material, EyeTextureLayers.Side side, int height) {
        String variant = height == 0 ? "" : "height/" + height + "/";
        return ResourceLocation.fromNamespaceAndPath(MCA.MOD_ID, "dynamic/eye/" + variant + side.name().toLowerCase(Locale.ROOT) + "/" + material + "/" + original.getNamespace() + "/" + original.getPath());
    }

    private boolean isBlinking(T villager, VillagerLike<?> appearance, ResourceLocation style) {
        int time = villager.tickCount / 2 + (int) (appearance.getGenetics().getGene(Genetics.HEMOGLOBIN) * 65536);
        return EyeTextureLayers.shouldRenderBlink(style, time, villager.isSleeping(), villager.isDeadOrDying());
    }

    record EyeLayerKey(ResourceLocation id, int height) {}

    interface DrawTone {
        void draw(ResourceLocation texture, int color);
    }

    record EyeLayerTextures(ResourceLocation fixed, ToneMask[] masks) {
        void renderTones(EyeDefinition definition, int left, int right, float brightness, DrawTone draw) {
            var rightTones = definition.tones(right);
            var leftTones = left == right ? rightTones : definition.tones(left);
            for (ToneMask mask : masks) {
                int rightColor = mask.color(rightTones, brightness);
                int leftColor = leftTones == rightTones ? rightColor : mask.color(leftTones, brightness);
                if (leftColor != rightColor && mask.left && mask.right && mask.ensureSplit()) {
                    draw.draw(mask.leftId, leftColor);
                    draw.draw(mask.rightId, rightColor);
                } else {
                    // A failed split can still draw both eyes in the primary colour.
                    draw.draw(mask.full, mask.right ? rightColor : leftColor);
                }
            }
        }

        void release(TextureManager textures) {
            if (fixed != null) textures.release(fixed);
            for (ToneMask mask : masks) {
                textures.release(mask.full);
                if (mask.leftId != null) textures.release(mask.leftId);
                if (mask.rightId != null) textures.release(mask.rightId);
            }
        }
    }

    private static final class ToneMask {
        final TextureManager textures;
        final EyeLayerKey key;
        final EyeTextureLayers.Tone tone;
        final ResourceLocation full;
        final int splitX;
        final boolean left;
        final boolean right;
        ResourceLocation leftId;
        ResourceLocation rightId;
        long retryAfterNanos;

        ToneMask(TextureManager textures, EyeLayerKey key, EyeTextureLayers.Tone tone, ResourceLocation full,
                 int splitX, boolean left, boolean right) {
            this.textures = textures;
            this.key = key;
            this.tone = tone;
            this.full = full;
            this.splitX = splitX;
            this.left = left;
            this.right = right;
        }

        int color(EyeDefinition.Tones tones, float brightness) {
            int base = switch (tone) {
                case SHADOW -> tones.shadow();
                case PRIMARY -> tones.primary();
                case HIGHLIGHT -> tones.highlight();
            };
            return EyeTextureLayers.applyBrightness(base, brightness);
        }

        boolean ensureSplit() {
            if (leftId != null) return true;
            if (retryAfterNanos != 0 && Util.getNanos() - retryAfterNanos < 0) return false;

            String material = tone.name().toLowerCase(Locale.ROOT);
            var leftTexture = eyeTextureId(key.id(), material, EyeTextureLayers.Side.LEFT, key.height());
            var rightTexture = eyeTextureId(key.id(), material, EyeTextureLayers.Side.RIGHT, key.height());
            try {
                NativeImage source = ((DynamicTexture) textures.getTexture(full)).getPixels();
                registerHalf(textures, leftTexture, source, splitX, source.getWidth() - splitX);
                registerHalf(textures, rightTexture, source, 0, splitX);
                leftId = leftTexture;
                rightId = rightTexture;
                return true;
            } catch (RuntimeException failure) {
                retryAfterNanos = Util.getNanos() + TimeUnit.SECONDS.toNanos(30);
                MCA.LOGGER.warn("Could not split eye mask {}; keeping the full mask until retry", full, failure);
                return false;
            } finally {
                if (leftId == null) {
                    textures.release(leftTexture);
                    textures.release(rightTexture);
                }
            }
        }

        private static void registerHalf(TextureManager textures, ResourceLocation id, NativeImage source, int start, int width) {
            NativeImage half = new NativeImage(source.getWidth(), source.getHeight(), true);
            try {
                source.copyRect(half, start, 0, start, 0, width, source.getHeight(), false, false);
            } catch (RuntimeException | Error failure) {
                half.close();
                throw failure;
            }
            DynamicSkinCache.registerTexture(textures, id, half);
        }
    }
}
