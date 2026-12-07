package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.resources.ClientAppearanceCatalog;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.EyeDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.LivingEntity;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

public class FaceLayer<T extends LivingEntity> extends VillagerLayer<T> {
    private static final int OPAQUE_WHITE = 0xFFFFFFFF;
    private static final Map<EyeLayerKey, EyeLayerTextures> EYE_TEXTURE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, ResourceLocation> BLINK_TEXTURE_CACHE = new ConcurrentHashMap<>();

    public FaceLayer(RenderLayerParent<T, PlayerModel<T>> renderer, VillagerOverlayModel<T> model) {
        super(renderer, model);
    }

    @Override
    protected void configureModel(T villager) {
        model.setAllVisible(false);
        model.head.visible = getParentModel().head.visible;
    }

    @Override
    protected boolean isTranslucent() {
        return true;
    }

    @Override
    public void renderFinal(PoseStack transform, MultiBufferSource provider, int light, T villager, float tickDelta, Visibility visibility) {
        if (villager instanceof AbstractClientPlayer player && DynamicSkinCache.hasBakedPlayerFace(player)) {
            return;
        }
        int overlay = LivingEntityRenderer.getOverlayCoords(villager, 0);
        ResourceLocation skin = getSkin(villager);
        EyeDefinition definition = ClientAppearanceCatalog.eyeDefinition(skin);
        int height = EyeTextureLayers.effectiveHeight(skin, definition, getVillager(villager));
        if (isBlinking(villager)) {
            ResourceLocation blink = getBlinkSkin(height);
            if (canUse(blink)) {
                renderModel(transform, provider, light, OPAQUE_WHITE, blink, overlay, visibility);
            }
            return;
        }

        if (canUse(skin)) {
            if (definition == null) {
                renderModel(transform, provider, light, OPAQUE_WHITE, skin, overlay, visibility);
            } else {
                EyeLayerTextures layers = getOrGenerateEyeLayers(skin, height);
                renderEyes(transform, provider, light, villager, tickDelta, visibility, overlay, definition, layers);
            }
        }

    }

    private void renderEyes(PoseStack transform, MultiBufferSource provider, int light, T villager, float tickDelta, Visibility visibility, int overlay, EyeDefinition definition, EyeLayerTextures layers) {
        VillagerLike<?> villagerLike = getVillager(villager);
        boolean heterochromia = villagerLike.getTraits().hasTrait(Traits.HETEROCHROMIA);
        if (heterochromia) {
            renderTones(transform, provider, light, visibility, overlay, layers, EyeTextureLayers.resolveTones(definition, villagerLike, true, tickDelta), EyeTextureLayers.Side.LEFT);
            renderTones(transform, provider, light, visibility, overlay, layers, EyeTextureLayers.resolveTones(definition, villagerLike, false, tickDelta), EyeTextureLayers.Side.RIGHT);
        } else {
            renderTones(transform, provider, light, visibility, overlay, layers, EyeTextureLayers.resolveTones(definition, villagerLike, false, tickDelta), EyeTextureLayers.Side.FULL);
        }
        renderEyeModel(transform, provider, light, OPAQUE_WHITE, layers.fixed(), overlay, visibility);
    }

    private void renderTones(PoseStack transform, MultiBufferSource provider, int light, Visibility visibility, int overlay, EyeLayerTextures layers, EyeDefinition.Tones tones, EyeTextureLayers.Side side) {
        renderEyeModel(transform, provider, light, tones.shadow(), layers.shadow(side), overlay, visibility);
        renderEyeModel(transform, provider, light, tones.primary(), layers.primary(side), overlay, visibility);
        renderEyeModel(transform, provider, light, tones.highlight(), layers.highlight(side), overlay, visibility);
    }

    private void renderEyeModel(PoseStack transform, MultiBufferSource provider, int light, int color, ResourceLocation texture, int overlay, Visibility visibility) {
        if (texture != null) {
            renderModel(transform, provider, light, color, texture, overlay, visibility);
        }
    }

    @Override
    public ResourceLocation getSkin(T villager) {
        return EyeTextureLayers.resolveTexture(getVillager(villager));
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
                return register(new EyeLayerKey(id, height), "blink", EyeTextureLayers.Side.FULL, shifted, images, registered);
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
        EYE_TEXTURE_CACHE.values().stream().flatMap(EyeLayerTextures::ids).distinct().forEach(id -> {
            if (id.getNamespace().equals(MCA.MOD_ID) && id.getPath().startsWith("dynamic/eye/")) {
                textures.release(id);
            }
        });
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
            return EyeLayerTextures.invalid();
        }
    }

    private EyeLayerTextures generateSingle(EyeLayerKey key) throws Exception {
        ResourceLocation id = key.id();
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
        List<ResourceLocation> registered = new ArrayList<>();
        try {
            int width = source.getWidth(), height = source.getHeight(), splitX = bounds.minX() + bounds.width() / 2;
            NativeImage fixed = image(images, width, height);
            NativeImage[] full = {image(images, width, height), image(images, width, height), image(images, width, height)};
            NativeImage[] left = {image(images, width, height), image(images, width, height), image(images, width, height)};
            NativeImage[] right = {image(images, width, height), image(images, width, height), image(images, width, height)};
            for (int x = 0; x < width; x++) for (int y = 0; y < height; y++) {
                EyeTextureLayers.DecodedPixel decoded = EyeTextureLayers.decodePixel(source.getPixelRGBA(x, y));
                if (decoded == null) {
                    continue;
                }
                if (decoded.kind() == EyeTextureLayers.PixelKind.FIXED) {
                    fixed.setPixelRGBA(x, y, decoded.pixel());
                    continue;
                }
                int tone = decoded.tone().ordinal();
                full[tone].setPixelRGBA(x, y, decoded.pixel());
                (x >= splitX ? left[tone] : right[tone]).setPixelRGBA(x, y, decoded.pixel());
            }
            ResourceLocation fixedId = registerIfVisible(key, "fixed", EyeTextureLayers.Side.FULL, fixed, images, registered);
            return new EyeLayerTextures(
                    fixedId,
                    registerIfVisible(key, "shadow", EyeTextureLayers.Side.FULL, full[0], images, registered), registerIfVisible(key, "primary", EyeTextureLayers.Side.FULL, full[1], images, registered), registerIfVisible(key, "highlight", EyeTextureLayers.Side.FULL, full[2], images, registered),
                    registerIfVisible(key, "shadow", EyeTextureLayers.Side.LEFT, left[0], images, registered), registerIfVisible(key, "primary", EyeTextureLayers.Side.LEFT, left[1], images, registered), registerIfVisible(key, "highlight", EyeTextureLayers.Side.LEFT, left[2], images, registered),
                    registerIfVisible(key, "shadow", EyeTextureLayers.Side.RIGHT, right[0], images, registered), registerIfVisible(key, "primary", EyeTextureLayers.Side.RIGHT, right[1], images, registered), registerIfVisible(key, "highlight", EyeTextureLayers.Side.RIGHT, right[2], images, registered));
        } catch (RuntimeException exception) {
            registered.forEach(Minecraft.getInstance().getTextureManager()::release);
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

    private static ResourceLocation registerIfVisible(EyeLayerKey key, String material, EyeTextureLayers.Side side, NativeImage image, List<NativeImage> pending, List<ResourceLocation> registered) {
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                if (FastColor.ABGR32.alpha(image.getPixelRGBA(x, y)) != 0) {
                    return register(key, material, side, image, pending, registered);
                }
            }
        }
        return null;
    }

    private static ResourceLocation register(EyeLayerKey key, String material, EyeTextureLayers.Side side, NativeImage image, List<NativeImage> pending, List<ResourceLocation> registered) {
        ResourceLocation id = eyeTextureId(key.id(), material, side, key.height());
        Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(image));
        pending.remove(image);
        registered.add(id);
        return id;
    }

    static ResourceLocation eyeTextureId(ResourceLocation original, String material, EyeTextureLayers.Side side, int height) {
        String variant = height == 0 ? "" : "height/" + height + "/";
        return ResourceLocation.fromNamespaceAndPath(MCA.MOD_ID, "dynamic/eye/" + variant + side.name().toLowerCase(Locale.ROOT) + "/" + material + "/" + original.getNamespace() + "/" + original.getPath());
    }

    private boolean isBlinking(T villager) {
        int time = villager.tickCount / 2 + (int) (getVillager(villager).getGenetics().getGene(Genetics.HEMOGLOBIN) * 65536);
        return time % 50 == 1 || time % 57 == 1 || villager.isSleeping() || villager.isDeadOrDying();
    }

    private VillagerLike<?> getVillager(T villager) {
        return MCAClient.resolveVillager(villager);
    }

    private record EyeLayerKey(ResourceLocation id, int height) {
    }

    private record EyeLayerTextures(ResourceLocation fixed, ResourceLocation shadowFull, ResourceLocation primaryFull, ResourceLocation highlightFull, ResourceLocation shadowLeft, ResourceLocation primaryLeft, ResourceLocation highlightLeft, ResourceLocation shadowRight, ResourceLocation primaryRight, ResourceLocation highlightRight) {
        ResourceLocation shadow(EyeTextureLayers.Side side) {
            return side(side, shadowFull, shadowLeft, shadowRight);
        }

        ResourceLocation primary(EyeTextureLayers.Side side) {
            return side(side, primaryFull, primaryLeft, primaryRight);
        }

        ResourceLocation highlight(EyeTextureLayers.Side side) {
            return side(side, highlightFull, highlightLeft, highlightRight);
        }

        Stream<ResourceLocation> ids() {
            return Stream.of(fixed, shadowFull, primaryFull, highlightFull, shadowLeft, primaryLeft, highlightLeft, shadowRight, primaryRight, highlightRight).filter(Objects::nonNull);
        }

        static EyeLayerTextures invalid() {
            return new EyeLayerTextures(null, null, null, null, null, null, null, null, null, null);
        }

        private static ResourceLocation side(EyeTextureLayers.Side side, ResourceLocation full, ResourceLocation left, ResourceLocation right) {
            return switch (side) {
                case FULL -> full;
                case LEFT -> left;
                case RIGHT -> right;
            };
        }
    }
}
