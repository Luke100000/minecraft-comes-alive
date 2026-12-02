package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.PlayerModelType;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class DynamicSkinCache {
    private static final Identifier STEVE = Identifier.parse("textures/entity/player/wide/steve.png");
    private static final Identifier EMPTY_LIBRARY_TEXTURE = MCA.locate("skins/empty.png");

    private static final Set<SkinKey> INCOMPLETE_CACHE = new HashSet<>();
    private static final Set<SkinKey> INCOMPLETE_FACE_CACHE = new HashSet<>();
    private static final Map<Identifier, Object> SLIM_TEXTURE_PENDING = new HashMap<>();
    private static final Set<Identifier> SLIM_TEXTURE_FAILED =
            Collections.newSetFromMap(new MaxSizeHashMap<Identifier, Boolean>(256));
    private static final Map<Identifier, Identifier> SLIM_TEXTURE_CACHE = new MaxSizeHashMap<>(256) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Identifier, Identifier> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                releaseDynamicTexture(eldest.getValue());
            }
            return remove;
        }
    };
    private static final Map<SkinKey, Identifier> CACHE = new MaxSizeHashMap<>(128, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SkinKey, Identifier> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                releaseDynamicTexture(eldest.getValue());
                INCOMPLETE_CACHE.remove(eldest.getKey());
            }
            return remove;
        }
    };
    private static final Map<SkinKey, Identifier> FACE_CACHE = new MaxSizeHashMap<>(128, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SkinKey, Identifier> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                releaseDynamicTexture(eldest.getValue());
                INCOMPLETE_FACE_CACHE.remove(eldest.getKey());
            }
            return remove;
        }
    };

    private DynamicSkinCache() {
    }

    public static void clear() {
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
    public static void invalidateSourceTexture(Identifier source) {
        if (source == null) {
            return;
        }

        Identifier converted = SLIM_TEXTURE_CACHE.remove(source);
        if (converted != null) {
            releaseDynamicTexture(converted);
        }
        SLIM_TEXTURE_PENDING.remove(source);
        SLIM_TEXTURE_FAILED.remove(source);

        String sourceId = source.toString();
        invalidateDerivedSkins(CACHE, INCOMPLETE_CACHE, sourceId);
        invalidateDerivedSkins(FACE_CACHE, INCOMPLETE_FACE_CACHE, sourceId);
    }

    private static void invalidateDerivedSkins(
            Map<SkinKey, Identifier> cache,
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

    /** Returns a registered slim texture, or null while conversion is unavailable. */
    public static Identifier getOrCreateSlimTexture(Identifier source) {
        if (source == null || EMPTY_LIBRARY_TEXTURE.equals(source)) {
            return null;
        }
        Identifier cached = SLIM_TEXTURE_CACHE.get(source);
        if (cached != null) {
            return cached;
        }
        if (SLIM_TEXTURE_FAILED.contains(source) || SLIM_TEXTURE_PENDING.containsKey(source)) {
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
            MCA.LOGGER.error("Failed to schedule slim MCA texture {}", source, e);
        }
        return null;
    }

    static Identifier getReadySlimTexture(Identifier source) {
        return SLIM_TEXTURE_CACHE.get(source);
    }

    /** The wide skin must be ready before it can be used as a render texture. */
    public static Identifier getSkinTexture(VillagerLike<?> villager, boolean slim) {
        Identifier source = SkinExporter.getSkin(villager);
        if (SkinCache.isLibraryIdentifier(source.toString())) {
            source = SkinCache.resolveTextureIdentifier(source.toString());
        }
        if (source == null || EMPTY_LIBRARY_TEXTURE.equals(source) || !VillagerLayer.canUse(source)) {
            return null;
        }
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    public static Identifier getClothingTexture(VillagerLike<?> villager, String variant, boolean slim) {
        String identifier = villager.getClothes();
        String selectedVariant = villager.isBurned() ? "burnt" : variant;
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        Identifier source = SkinCache.isLibraryIdentifier(identifier)
                ? SkinExporter.getClothes(villager, selectedVariant)
                : VillagerLayer.cached("clothes:" + identifier + ":" + selectedVariant,
                        ignored -> SkinExporter.getClothes(villager, selectedVariant));
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    private static boolean isSlimClothingReady(VillagerLike<?> villager, String variant) {
        Identifier source = getClothingTexture(villager, variant, false);
        if (EMPTY_LIBRARY_TEXTURE.equals(source)) {
            return false;
        }
        return !VillagerLayer.canUse(source) || getOrCreateSlimTexture(source) != null;
    }

    public static boolean isSlimVillagerReady(VillagerLike<?> villager) {
        if (!villager.isSlim()) {
            return false;
        }
        Identifier skin = getSkinTexture(villager, true);
        String variant = villager instanceof ZombieVillagerEntityMCA ? "zombie" : "normal";
        return isSlimClothingReady(villager, variant) && skin != null;
    }

    public static PlayerModelType getPlayerModel(PlayerModelType original, VillagerLike<?> villager) {
        if (isSlimVillagerReady(villager)) {
            return PlayerModelType.SLIM;
        }
        return getSkinTexture(villager, false) != null ? PlayerModelType.WIDE : original;
    }

    public static void preloadPlayerTextures(VillagerLike<?> villager) {
        boolean slim = villager.isSlim();
        getSkinTexture(villager, slim);
        if (slim) {
            getClothingTexture(villager, "normal", true);
        }
    }

    public static Identifier getSkinTexture(VillagerVisuals visuals, boolean slim) {
        Identifier source = SkinExporter.getSkin(visuals);
        if (SkinCache.isLibraryIdentifier(source.toString())) {
            source = SkinCache.resolveTextureIdentifier(source.toString());
        }
        if (source == null || EMPTY_LIBRARY_TEXTURE.equals(source) || !VillagerLayer.canUse(source)) {
            return null;
        }
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    public static Identifier getClothingTexture(VillagerVisuals visuals, String variant, boolean slim) {
        String identifier = visuals.clothes();
        String selectedVariant = visuals.burned() ? "burnt" : variant;
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        Identifier source = SkinCache.isLibraryIdentifier(identifier)
                ? SkinExporter.getClothes(visuals, selectedVariant)
                : VillagerLayer.cached("clothes:" + identifier + ":" + selectedVariant,
                        ignored -> SkinExporter.getClothes(visuals, selectedVariant));
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    public static boolean isSlimVillagerReady(VillagerVisuals visuals) {
        if (!visuals.slim()) {
            return false;
        }
        Identifier skin = getSkinTexture(visuals, true);
        Identifier clothing = getClothingTexture(visuals, visuals.zombie() ? "zombie" : "normal", false);
        return !EMPTY_LIBRARY_TEXTURE.equals(clothing)
                && (!VillagerLayer.canUse(clothing) || getOrCreateSlimTexture(clothing) != null)
                && skin != null;
    }

    public static PlayerModelType getPlayerModel(PlayerModelType original, VillagerVisuals visuals) {
        if (isSlimVillagerReady(visuals)) {
            return PlayerModelType.SLIM;
        }
        return getSkinTexture(visuals, false) != null ? PlayerModelType.WIDE : original;
    }

    private static void finishSlimTexture(Identifier source, Object request, NativeImage image) {
        DynamicTexture texture = null;
        boolean registered = false;
        try {
            if (SLIM_TEXTURE_PENDING.get(source) != request) {
                return;
            }
            if (image == null) {
                SLIM_TEXTURE_FAILED.add(source);
                return;
            }
            Identifier id = MCA.locate("dynamic/slim/" + UUID.nameUUIDFromBytes(
                    source.toString().getBytes(StandardCharsets.UTF_8)));
            texture = new DynamicTexture(id::toString, image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            registered = true;
            SLIM_TEXTURE_CACHE.put(source, id);
        } catch (Exception exception) {
            if (SLIM_TEXTURE_PENDING.get(source) == request) {
                SLIM_TEXTURE_FAILED.add(source);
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

    public static Identifier getOrCreateStitchedSkin(Entity entity) {
        if (!(entity instanceof VillagerLike<?> villager)) {
            return STEVE;
        }

        return getOrCreateStitchedSkin(VillagerVisuals.capture(villager));
    }

    public static Identifier getOrCreateStitchedSkin(VillagerVisuals visuals) {
        SkinKey key = SkinKey.from(visuals);
        boolean missingAssets = isMissingImmersiveLibraryAssets(visuals);
        Identifier cachedId = CACHE.get(key);
        if (cachedId != null) {
            if (!missingAssets && INCOMPLETE_CACHE.remove(key)) {
                releaseDynamicTexture(cachedId);
                CACHE.remove(key);
            } else {
                return cachedId;
            }
        }

        Identifier generated = generateStitchedSkin(visuals, key);
        CACHE.put(key, generated);
        if (missingAssets) {
            INCOMPLETE_CACHE.add(key);
        } else {
            INCOMPLETE_CACHE.remove(key);
        }
        return generated;
    }

    public static Identifier getOrCreateCroppedFace(Entity entity) {
        if (!(entity instanceof VillagerLike<?> villager)) {
            return null;
        }

        return getOrCreateCroppedFace(VillagerVisuals.capture(villager));
    }

    public static Identifier getOrCreateCroppedFace(VillagerVisuals visuals) {
        SkinKey key = SkinKey.from(visuals);
        boolean missingAssets = isMissingImmersiveLibraryAssets(visuals);

        Identifier cachedId = FACE_CACHE.get(key);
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

        Identifier generated = generateCroppedFace(visuals, key);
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

    private static Identifier generateStitchedSkin(VillagerVisuals visuals, SkinKey key) {
        try {
            String clothesVariant = visuals.burned() ? "burnt" : visuals.zombie() ? "zombie" : "normal";
            Identifier id = MCA.locate("dynamic/stitched/" + key.id());
            registerOwnedTexture(id, SkinExporter.createSkin(visuals, clothesVariant));
            return id;
        } catch (Exception exception) {
            MCA.LOGGER.error("Failed to generate dynamic MCA skin texture", exception);
            return STEVE;
        }
    }

    private static Identifier generateCroppedFace(VillagerVisuals visuals, SkinKey key) {
        try {
            Identifier stitchedId = getOrCreateStitchedSkin(visuals);
            AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(stitchedId);
            if (!(texture instanceof DynamicTexture dynamicTexture) || dynamicTexture.getPixels() == null) {
                return null;
            }

            NativeImage base = dynamicTexture.getPixels();
            int scale = Math.max(1, base.getWidth() / 64);
            int size = 8 * scale;
            NativeImage face = new NativeImage(size, size, true);
            try {
                for (int x = 0; x < size; x++) {
                    for (int y = 0; y < size; y++) {
                        face.setPixel(x, y, base.getPixel(size + x, size + y));
                    }
                }

                for (int x = 0; x < size; x++) {
                    for (int y = 0; y < size; y++) {
                        int overlayPixel = base.getPixel(40 * scale + x, size + y);
                        SkinExporter.compositePixel(face, x, y, overlayPixel, 0xFFFFFFFF);
                    }
                }

                NativeImage scaled = new NativeImage(size * 3, size * 3, true);
                boolean handedOff = false;
                try {
                    for (int x = 0; x < size * 3; x++) {
                        for (int y = 0; y < size * 3; y++) {
                            scaled.setPixel(x, y, face.getPixel(x / 3, y / 3));
                        }
                    }

                    Identifier id = MCA.locate("dynamic/icon/" + key.id());
                    handedOff = true;
                    registerOwnedTexture(id, scaled);
                    return id;
                } finally {
                    if (!handedOff) {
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

    /** Takes ownership of the image even if native texture construction or registration fails. */
    private static void registerOwnedTexture(Identifier id, NativeImage image) {
        DynamicTexture texture = null;
        boolean registered = false;
        try {
            texture = new DynamicTexture(id::toString, image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            registered = true;
        } finally {
            if (!registered) {
                if (texture != null) {
                    texture.close();
                } else {
                    image.close();
                }
            }
        }
    }

    private static void releaseDynamicTexture(Identifier id) {
        if (id.getNamespace().equals(MCA.MOD_ID) && id.getPath().startsWith("dynamic/")) {
            Minecraft.getInstance().getTextureManager().release(id);
        }
    }

    private static boolean isMissingImmersiveLibraryAssets(VillagerVisuals visuals) {
        if (isMissingImmersiveLibraryAsset(visuals.clothes()) || isMissingImmersiveLibraryAsset(visuals.skin())) {
            return true;
        }
        if (isMissingImmersiveLibraryAsset(visuals.hairBase())) {
            return true;
        }
        for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
            if (isMissingImmersiveLibraryAsset(visuals.layeredHair(category))) {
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
        Identifier texture = SkinCache.getTextureIdentifier(contentId);
        return !SkinCache.isLoaded(contentId) || EMPTY_LIBRARY_TEXTURE.equals(texture);
    }

    private record SkinKey(
        String genderDataName,
        boolean female,
        boolean albinism,
        boolean heterochromia,
        boolean rainbowHair,
        boolean rainbowEyes,
        boolean burned,
        boolean zombie,
        float skinGene,
        float melaninGene,
        float hemoglobinGene,
        float faceGene,
        float eumelaninGene,
        float pheomelaninGene,
        float eyeBrightnessGene,
        String skin,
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
        int infectionProgressKey
    ) {
        public static SkinKey from(VillagerVisuals visuals) {
            int infProgress = Math.round(visuals.infectionProgress() * 100.0f);
            return new SkinKey(
                visuals.genderDataName(),
                visuals.female(),
                visuals.albinism(),
                visuals.heterochromia(),
                visuals.rainbowHair(),
                visuals.rainbowEyes(),
                visuals.burned(),
                visuals.zombie(),
                visuals.skinGene(),
                visuals.melaninGene(),
                visuals.hemoglobinGene(),
                visuals.faceGene(),
                visuals.eumelaninGene(),
                visuals.pheomelaninGene(),
                visuals.eyeBrightnessGene(),
                visuals.skin(),
                visuals.hairBase(),
                visuals.hairBangs(),
                visuals.hairBack(),
                visuals.hairFront(),
                visuals.hairExtra(),
                visuals.skinDye(),
                visuals.hairDye(),
                visuals.eyeDye(),
                visuals.eyeLeftDye(),
                visuals.clothes(),
                infProgress
            );
        }

        String id() {
            return UUID.nameUUIDFromBytes(toString().getBytes(StandardCharsets.UTF_8)).toString();
        }

        boolean references(String identifier) {
            return identifier.equals(skin)
                   || identifier.equals(hairBase)
                   || identifier.equals(hairBangs)
                   || identifier.equals(hairBack)
                   || identifier.equals(hairFront)
                   || identifier.equals(hairExtra)
                   || identifier.equals(clothes);
        }
    }

}
