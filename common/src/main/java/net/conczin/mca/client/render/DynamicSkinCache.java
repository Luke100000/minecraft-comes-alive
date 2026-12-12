package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.client.resources.HairTextureLayers;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.client.resources.VillagerAppearance;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class DynamicSkinCache {
    public static final ResourceLocation LIBRARY_CANVAS = MCA.locate("temp");
    // Lifetime is bounded by SkinCache eviction and editor canvas changes.
    private static final Map<ResourceLocation, HairTextures> LIBRARY_HAIR = new HashMap<>();
    private static final ResourceLocation EMPTY_LIBRARY_TEXTURE = MCA.locate("skins/empty.png");
    private static final String BAKED_PLAYER_SKIN_PATH = "dynamic/player_body/";
    private static final String BAKED_PLAYER_FACE_PATH = BAKED_PLAYER_SKIN_PATH + "face/";
    private static final int RECENT_PLAYER_APPEARANCES = 32;
    private static final Map<PlayerBodyKey, Optional<PlayerBodySkin>> PLAYER_BODY_CACHE =
            new LinkedHashMap<>(RECENT_PLAYER_APPEARANCES, 0.75F, true);

    private static final Set<SkinKey> INCOMPLETE_CACHE = new HashSet<>();
    private static final Set<SkinKey> INCOMPLETE_FACE_CACHE = new HashSet<>();
    private static final Map<ResourceLocation, Object> SLIM_TEXTURE_PENDING = new HashMap<>();
    private static final Map<ResourceLocation, Long> SLIM_TEXTURE_FAILED = new MaxSizeHashMap<>(256);
    private static final long SLIM_RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final Map<ResourceLocation, ResourceLocation> SLIM_TEXTURE_CACHE = new MaxSizeHashMap<>(256) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ResourceLocation, ResourceLocation> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                releaseAfterRender(eldest.getValue());
            }
            return remove;
        }
    };
    private static final Map<SkinKey, ResourceLocation> CACHE = new MaxSizeHashMap<>(128) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SkinKey, ResourceLocation> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                releaseAfterRender(eldest.getValue());
                INCOMPLETE_CACHE.remove(eldest.getKey());
            }
            return remove;
        }
    };
    private static final Map<SkinKey, ResourceLocation> FACE_CACHE = new MaxSizeHashMap<>(128) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SkinKey, ResourceLocation> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                releaseAfterRender(eldest.getValue());
                INCOMPLETE_FACE_CACHE.remove(eldest.getKey());
            }
            return remove;
        }
    };

    private DynamicSkinCache() {
    }

    public static void clear() {
        LIBRARY_HAIR.values().forEach(HairTextures::release);
        LIBRARY_HAIR.clear();
        PLAYER_BODY_CACHE.values().forEach(value -> value.map(PlayerBodySkin::texture).ifPresent(DynamicSkinCache::releaseDynamicTexture));
        PLAYER_BODY_CACHE.clear();
        CACHE.values().forEach(DynamicSkinCache::releaseDynamicTexture);
        FACE_CACHE.values().forEach(DynamicSkinCache::releaseDynamicTexture);
        SLIM_TEXTURE_CACHE.values().forEach(DynamicSkinCache::releaseDynamicTexture);
        CACHE.clear();
        FACE_CACHE.clear();
        SLIM_TEXTURE_CACHE.clear();
        SLIM_TEXTURE_PENDING.clear();
        SLIM_TEXTURE_FAILED.clear();
        INCOMPLETE_CACHE.clear();
        INCOMPLETE_FACE_CACHE.clear();
    }

    /**
     * Evicts derived textures whose source was replaced in-place (for example an
     * Immersive Library asset receiving a new version under the same identifier).
     */
    public static void invalidateSourceTexture(ResourceLocation source) {
        if (source == null) {
            return;
        }

        invalidateLibraryHair(source);
        ResourceLocation converted = SLIM_TEXTURE_CACHE.remove(source);
        if (converted != null) {
            releaseDynamicTexture(converted);
        }
        SLIM_TEXTURE_PENDING.remove(source);
        SLIM_TEXTURE_FAILED.remove(source);

        PLAYER_BODY_CACHE.entrySet().removeIf(entry -> {
            PlayerBodyKey key = entry.getKey();
            if (!source.equals(key.skin()) && !source.equals(key.clothes())
                    && (key.face() == null || !source.equals(key.face().texture()))) {
                return false;
            }
            entry.getValue().map(PlayerBodySkin::texture).ifPresent(DynamicSkinCache::releaseAfterRender);
            return true;
        });
        String sourceId = source.toString();
        invalidateDerivedSkins(CACHE, INCOMPLETE_CACHE, sourceId);
        invalidateDerivedSkins(FACE_CACHE, INCOMPLETE_FACE_CACHE, sourceId);
    }

    private static void invalidateDerivedSkins(
            Map<SkinKey, ResourceLocation> cache,
            Set<SkinKey> incomplete,
            String sourceId
    ) {
        cache.entrySet().removeIf(entry -> {
            if (!entry.getKey().references(sourceId)) {
                return false;
            }
            releaseDynamicTexture(entry.getValue());
            incomplete.remove(entry.getKey());
            return true;
        });
    }

    public record HairTextures(@Nullable ResourceLocation tinted, @Nullable ResourceLocation fixed) {
        private void release() {
            if (tinted != null && fixed != null) {
                releaseDynamicTexture(tinted);
                releaseDynamicTexture(fixed);
            }
        }
    }

    public static void invalidateLibraryHair(ResourceLocation source) {
        HairTextures previous = LIBRARY_HAIR.remove(source);
        if (previous != null) previous.release();
    }

    public static @Nullable HairTextures libraryHair(ResourceLocation source) {
        return LIBRARY_HAIR.computeIfAbsent(source, id -> {
            var textures = Minecraft.getInstance().getTextureManager();
            if (!(textures.getTexture(id, null) instanceof DynamicTexture texture)) return null;
            NativeImage pixels = texture.getPixels();
            if (pixels == null) return null;
            HairTextureLayers layers = HairTextureLayers.split(pixels);
            if (layers.tinted() == pixels) return new HairTextures(id, null);
            if (layers.fixed() == pixels) return new HairTextures(null, id);

            ResourceLocation tinted = MCA.locate("dynamic/hair/" + id.getPath());
            ResourceLocation fixed = tinted.withSuffix("_fixed");
            textures.register(tinted, new DynamicTexture(layers.tinted()));
            textures.register(fixed, new DynamicTexture(layers.fixed()));
            return new HairTextures(tinted, fixed);
        });
    }

    /** Returns a registered slim texture, or null while conversion is unavailable. */
    public static ResourceLocation getOrCreateSlimTexture(ResourceLocation source) {
        if (source == null || EMPTY_LIBRARY_TEXTURE.equals(source)) {
            return null;
        }
        ResourceLocation cached = SLIM_TEXTURE_CACHE.get(source);
        if (cached != null) {
            return cached;
        }
        Long retryAfter = SLIM_TEXTURE_FAILED.get(source);
        if (retryAfter != null) {
            if (System.nanoTime() - retryAfter < 0) {
                return null;
            }
            SLIM_TEXTURE_FAILED.remove(source);
        }
        if (SLIM_TEXTURE_PENDING.containsKey(source)) {
            return null;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) {
            return null;
        }

        Object request = new Object();
        SLIM_TEXTURE_PENDING.put(source, request);
        try {
            SkinCache.loadSlimTextureAsync(source, image -> finishSlimTexture(source, request, image));
        } catch (RuntimeException e) {
            SLIM_TEXTURE_PENDING.remove(source, request);
            SLIM_TEXTURE_FAILED.put(source, System.nanoTime() + SLIM_RETRY_NANOS);
            MCA.LOGGER.error("Failed to schedule slim MCA texture {}", source, e);
        }
        return null;
    }

    static ResourceLocation getReadySlimTexture(ResourceLocation source) {
        return SLIM_TEXTURE_CACHE.get(source);
    }

    public static @Nullable PlayerBodySkin getBakedPlayerSkin(AbstractClientPlayer player) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level == null || !client.isSameThread() || player.level() != client.level) {
            return null;
        }
        VillagerLike<?> villager = MCAClient.getRenderedVillagerPlayerData(player.getUUID()).orElse(null);
        if (villager == null) {
            return null;
        }
        ResourceLocation skin = getSkinTexture(villager, false);
        ResourceLocation clothes = getClothingTexture(villager, "normal", false);
        if (skin == null || (!MCA.isBlankString(villager.getClothes())
                && (EMPTY_LIBRARY_TEXTURE.equals(clothes) || !VillagerLayer.canUse(clothes)))) {
            return null;
        }
        SkinExporter.FacePaint face = Config.getInstance().bakePlayerFace && player == client.player
                ? SkinExporter.getStaticFacePaint(villager) : null;
        PlayerBodyKey key = new PlayerBodyKey(skin, clothes, VillagerAppearance.skinColor(villager), villager.isSlim(), face);
        var baked = PLAYER_BODY_CACHE.get(key);
        if (baked == null) {
            baked = bakePlayerBody(key);
            PLAYER_BODY_CACHE.put(key, baked);
            // A stable roster must fit even when every player has a distinct appearance.
            int capacity = Math.max(RECENT_PLAYER_APPEARANCES, client.level.players().size() + 1);
            var oldest = PLAYER_BODY_CACHE.values().iterator();
            while (PLAYER_BODY_CACHE.size() > capacity) {
                var evicted = oldest.next();
                oldest.remove();
                evicted.map(PlayerBodySkin::texture).ifPresent(DynamicSkinCache::releaseAfterRender);
            }
        }
        return baked.orElse(null);
    }

    public static boolean hasBakedPlayerFace(ResourceLocation texture) {
        return texture.getNamespace().equals(MCA.MOD_ID) && texture.getPath().startsWith(BAKED_PLAYER_FACE_PATH);
    }

    private static Optional<PlayerBodySkin> bakePlayerBody(PlayerBodyKey key) {
        var baked = SkinExporter.createBakedPlayerSkin(key.skin(), key.clothes(), key.tint(), key.slim(), key.face());
        if (baked == null) {
            return Optional.empty();
        }
        NativeImage image = baked.pixels();
        String path = baked.hasFace() ? BAKED_PLAYER_FACE_PATH : BAKED_PLAYER_SKIN_PATH;
        ResourceLocation id = MCA.locate(path + UUID.randomUUID());
        DynamicTexture texture = null;
        boolean registered = false;
        try {
            texture = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            registered = true;
            return Optional.of(new PlayerBodySkin(id, key.slim() ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE));
        } catch (RuntimeException exception) {
            MCA.LOGGER.warn("Failed to register baked MCA player skin {}", key.skin(), exception);
            return Optional.empty();
        } finally {
            if (!registered) {
                if (texture == null) {
                    image.close();
                } else {
                    texture.close();
                }
            }
        }
    }

    private record PlayerBodyKey(ResourceLocation skin, @Nullable ResourceLocation clothes, int tint, boolean slim,
                                 @Nullable SkinExporter.FacePaint face) {
    }

    public record PlayerBodySkin(ResourceLocation texture, PlayerSkin.Model model) {
    }

    /** The wide skin must be ready before it can be used as a render texture. */
    public static ResourceLocation getSkinTexture(VillagerLike<?> villager, boolean slim) {
        ResourceLocation source = VillagerAppearance.skinTexture(villager);
        if (SkinCache.isLibraryIdentifier(source.toString())) {
            source = SkinCache.resolveTextureIdentifier(source.toString());
        }
        if (source == null || EMPTY_LIBRARY_TEXTURE.equals(source) || !VillagerLayer.canUse(source)) {
            return null;
        }
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    public static ResourceLocation getClothingTexture(VillagerLike<?> villager, String variant, boolean slim) {
        String identifier = villager.getClothes();
        String selectedVariant = villager.isBurned() ? "burnt" : variant;
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        ResourceLocation source = SkinCache.isLibraryIdentifier(identifier)
                ? VillagerAppearance.clothingTexture(identifier, selectedVariant)
                : VillagerLayer.cached("clothes:" + identifier + ":" + selectedVariant,
                        ignored -> VillagerAppearance.clothingTexture(identifier, selectedVariant));
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    private static boolean isSlimClothingReady(VillagerLike<?> villager, String variant) {
        ResourceLocation source = getClothingTexture(villager, variant, false);
        if (EMPTY_LIBRARY_TEXTURE.equals(source)) {
            return false;
        }
        return !VillagerLayer.canUse(source) || getOrCreateSlimTexture(source) != null;
    }

    public static boolean isSlimVillagerReady(VillagerLike<?> villager) {
        if (!villager.isSlim()) {
            return false;
        }
        ResourceLocation skin = getSkinTexture(villager, true);
        String variant = villager instanceof ZombieVillagerEntityMCA ? "zombie" : "normal";
        return isSlimClothingReady(villager, variant) && skin != null;
    }

    private static void finishSlimTexture(ResourceLocation source, Object request, NativeImage image) {
        DynamicTexture texture = null;
        boolean registered = false;
        try {
            if (SLIM_TEXTURE_PENDING.get(source) != request) {
                return;
            }
            if (image == null) {
                SLIM_TEXTURE_FAILED.put(source, System.nanoTime() + SLIM_RETRY_NANOS);
                return;
            }
            ResourceLocation id = MCA.locate("dynamic/slim/" + UUID.nameUUIDFromBytes(
                    source.toString().getBytes(StandardCharsets.UTF_8)));
            texture = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            registered = true;
            SLIM_TEXTURE_CACHE.put(source, id);
        } catch (Exception exception) {
            if (SLIM_TEXTURE_PENDING.get(source) == request) {
                SLIM_TEXTURE_FAILED.put(source, System.nanoTime() + SLIM_RETRY_NANOS);
            }
            MCA.LOGGER.error("Failed to generate slim MCA texture {}", source, exception);
        } finally {
            SLIM_TEXTURE_PENDING.remove(source, request);
            if (!registered) {
                if (texture == null) {
                    if (image != null) {
                        image.close();
                    }
                } else {
                    texture.close();
                }
            }
        }
    }

    public static ResourceLocation getOrCreateStitchedSkin(Entity entity) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || !(entity instanceof VillagerLike<?> villager)) {
            return DefaultPlayerSkin.getDefaultTexture();
        }

        SkinKey key = SkinKey.from(entity, villager);
        boolean missingAssets = isMissingImmersiveLibraryAssets(villager);
        ResourceLocation cachedId = CACHE.get(key);
        if (cachedId != null) {
            if (!missingAssets && INCOMPLETE_CACHE.remove(key)) {
                releaseDynamicTexture(cachedId);
                CACHE.remove(key);
            } else {
                return cachedId;
            }
        }

        ResourceLocation generated = generateStitchedSkin(entity, villager, key);
        CACHE.put(key, generated);
        if (missingAssets) {
            INCOMPLETE_CACHE.add(key);
        } else {
            INCOMPLETE_CACHE.remove(key);
        }
        return generated;
    }

    public static ResourceLocation getOrCreateCroppedFace(Entity entity) {
        if (!(entity instanceof VillagerLike<?> villager)) {
            return null;
        }

        SkinKey key = SkinKey.from(entity, villager);
        boolean missingAssets = isMissingImmersiveLibraryAssets(villager);

        ResourceLocation cachedId = FACE_CACHE.get(key);
        if (cachedId != null) {
            if (!missingAssets && INCOMPLETE_FACE_CACHE.remove(key)) {
                releaseDynamicTexture(cachedId);
                FACE_CACHE.remove(key);
            } else {
                return cachedId;
            }
        }

        if (!Minecraft.getInstance().isSameThread()) {
            return null;
        }

        ResourceLocation generated = generateCroppedFace(entity, key);
        if (generated == null) {
            return null;
        }
        FACE_CACHE.put(key, generated);
        if (missingAssets) {
            INCOMPLETE_FACE_CACHE.add(key);
        } else {
            INCOMPLETE_FACE_CACHE.remove(key);
        }
        return generated;
    }

    private static ResourceLocation generateStitchedSkin(Entity entity, VillagerLike<?> villager, SkinKey key) {
        try {
            String clothesVariant = villager.isBurned() ? "burnt" : entity instanceof ZombieVillagerEntityMCA ? "zombie" : "normal";
            ResourceLocation id = MCA.locate("dynamic/stitched/" + key.id());
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(SkinExporter.createSkin(villager, clothesVariant)));
            return id;
        } catch (Exception exception) {
            MCA.LOGGER.error("Failed to generate dynamic MCA skin texture", exception);
            return DefaultPlayerSkin.getDefaultTexture();
        }
    }

    private static ResourceLocation generateCroppedFace(Entity entity, SkinKey key) {
        try {
            ResourceLocation stitchedId = getOrCreateStitchedSkin(entity);
            AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(stitchedId);
            if (!(texture instanceof DynamicTexture dynamicTexture) || dynamicTexture.getPixels() == null) {
                return null;
            }

            NativeImage base = dynamicTexture.getPixels();
            NativeImage face = new NativeImage(8, 8, true);
            try {
                for (int x = 0; x < 8; x++) {
                    for (int y = 0; y < 8; y++) {
                        face.setPixelRGBA(x, y, base.getPixelRGBA(8 + x, 8 + y));
                    }
                }

                for (int x = 0; x < 8; x++) {
                    for (int y = 0; y < 8; y++) {
                        int overlayPixel = base.getPixelRGBA(40 + x, 8 + y);
                        SkinExporter.compositePixel(face, x, y, overlayPixel, 0xFFFFFFFF);
                    }
                }

                NativeImage scaled = new NativeImage(24, 24, true);
                boolean registered = false;
                try {
                    for (int x = 0; x < 24; x++) {
                        for (int y = 0; y < 24; y++) {
                            scaled.setPixelRGBA(x, y, face.getPixelRGBA(x / 3, y / 3));
                        }
                    }

                    ResourceLocation id = MCA.locate("dynamic/icon/" + key.id());
                    Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(scaled));
                    registered = true;
                    return id;
                } finally {
                    if (!registered) {
                        scaled.close();
                    }
                }
            } finally {
                face.close();
            }
        } catch (Exception exception) {
            MCA.LOGGER.error("Failed to generate dynamic MCA face icon texture", exception);
            return null;
        }
    }

    private static void releaseDynamicTexture(ResourceLocation id) {
        if (id.getNamespace().equals(MCA.MOD_ID) && id.getPath().startsWith("dynamic/")) {
            Minecraft.getInstance().getTextureManager().release(id);
        }
    }

    private static void releaseAfterRender(ResourceLocation id) {
        if (!id.getNamespace().equals(MCA.MOD_ID) || !id.getPath().startsWith("dynamic/")) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        var textureManager = client.getTextureManager();
        AbstractTexture evicted = textureManager.getTexture(id, null);
        if (evicted != null) {
            // Buffered render layers can still reference the evicted texture this frame.
            // tell queues even on the client thread; execute may run inline.
            client.tell(() -> {
                if (textureManager.getTexture(id, null) == evicted) {
                    textureManager.release(id);
                }
            });
        }
    }

    private static boolean isMissingImmersiveLibraryAssets(VillagerLike<?> villager) {
        if (isMissingImmersiveLibraryAsset(villager.getClothes())) {
            return true;
        }
        if (isMissingImmersiveLibraryAsset(villager.getHair())) {
            return true;
        }
        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            if (isMissingImmersiveLibraryAsset(villager.getLayeredHair(category))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMissingImmersiveLibraryAsset(String identifier) {
        Integer contentId = SkinCache.getContentId(identifier);
        if (contentId == null) {
            return false;
        }
        return EMPTY_LIBRARY_TEXTURE.equals(SkinCache.getTextureIdentifier(contentId));
    }

    private record SkinKey(
            String gender,
            boolean albinism,
            boolean heterochromia,
            boolean rainbowEyes,
            boolean rainbowHair,
            float skinGene,
            float melaninGene,
            float hemoglobinGene,
            int rightNaturalEyeColor,
            int leftNaturalEyeColor,
            float eyeBrightnessGene,
            ResourceLocation eyeTexture,
            int eyeHeightOffset,
            float eumelaninGene,
            float pheomelaninGene,
            String skin,
            String hair,
            String hairBase,
            String hairBangs,
            String hairBack,
            String hairFront,
            String hairExtra,
            int skinDye,
            int hairDye,
            int eyeDye,
            int eyeLeftDye,
            String clothes,
            boolean zombie,
            boolean burned,
            int infectionProgress
    ) {
        static SkinKey from(Entity entity, VillagerLike<?> villager) {
            return new SkinKey(
                    villager.getGenetics().getGender().getDataName(),
                    villager.getTraits().hasTrait(Traits.ALBINISM),
                    villager.getTraits().hasTrait(Traits.HETEROCHROMIA),
                    villager.getTraits().hasTrait(Traits.RAINBOW_EYES),
                    villager.getTraits().hasTrait(Traits.RAINBOW),
                    villager.getGenetics().getGene(Genetics.SKIN),
                    villager.getGenetics().getGene(Genetics.MELANIN),
                    villager.getGenetics().getGene(Genetics.HEMOGLOBIN),
                    villager.getGenetics().getNaturalEyeColor(false),
                    villager.getGenetics().getNaturalEyeColor(true),
                    villager.getGenetics().getGene(Genetics.EYE_BRIGHTNESS),
                    villager.getEyeTexture(),
                    villager.getEyeHeightOffset(),
                    villager.getGenetics().getGene(Genetics.EUMELANIN),
                    villager.getGenetics().getGene(Genetics.PHEOMELANIN),
                    villager.getSkin(),
                    villager.getHair(),
                    villager.getHairBase(),
                    villager.getHairBangs(),
                    villager.getHairBack(),
                    villager.getHairFront(),
                    villager.getHairExtra(),
                    villager.getSkinDye(),
                    villager.getHairDye(),
                    villager.getEyeDye(),
                    villager.getEyeLeftDye(),
                    villager.getClothes(),
                    entity instanceof ZombieVillagerEntityMCA,
                    villager.isBurned(),
                    Math.round(villager.getInfectionProgress() * 100.0f)
            );
        }

        String id() {
            return UUID.nameUUIDFromBytes(toString().getBytes(StandardCharsets.UTF_8)).toString();
        }

        boolean references(String identifier) {
            return identifier.equals(skin)
                   || identifier.equals(hair)
                   || identifier.equals(hairBase)
                   || identifier.equals(hairBangs)
                   || identifier.equals(hairBack)
                   || identifier.equals(hairFront)
                   || identifier.equals(hairExtra)
                   || identifier.equals(clothes);
        }
    }
}
