package net.conczin.mca.client.render;

import com.google.common.collect.MapMaker;
import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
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
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class DynamicSkinCache {
    public static final ResourceLocation LIBRARY_CANVAS = MCA.locate("temp");
    // Lifetime is bounded by SkinCache eviction and editor canvas changes.
    private static final Map<ResourceLocation, HairTextures> LIBRARY_HAIR = new HashMap<>();
    static final ResourceLocation EMPTY_LIBRARY_TEXTURE = MCA.locate("skins/empty.png");
    private static final String BAKED_PLAYER_SKIN_PATH = "dynamic/player_body/";
    private static final String BAKED_PLAYER_FACE_PATH = BAKED_PLAYER_SKIN_PATH + "face/";
    private static final int RECENT_PLAYER_APPEARANCES = 32;
    private static final long BAKE_RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final Map<PlayerBodyKey, BodyBake> PLAYER_BODY_CACHE =
            new LinkedHashMap<>(RECENT_PLAYER_APPEARANCES, 0.75F, true);
    private static final Map<ResourceLocation, AbstractTexture> RETIRED = new HashMap<>();

    private static final Map<SkinKey, CachedTexture> STITCHED_SKINS = textureCache();
    private static final Map<SkinKey, CachedTexture> CROPPED_FACES = Collections.synchronizedMap(textureCache());

    // Weak identity keys avoid invoking entity methods on JourneyMap workers. The bounded
    // face cache remains authoritative for eviction and source invalidation.
    private static final Map<Entity, SkinKey> PUBLISHED_FACES = new MapMaker().weakKeys().makeMap();

    record CachedTexture(ResourceLocation id, boolean incomplete, @Nullable Long retryAfter) {
        CachedTexture(ResourceLocation id, boolean incomplete) {
            this(id, incomplete, null);
        }
    }

    private static Map<SkinKey, CachedTexture> textureCache() {
        return new MaxSizeHashMap<>(128) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<SkinKey, CachedTexture> eldest) {
                if (!super.removeEldestEntry(eldest)) return false;
                releaseAfterRender(eldest.getValue().id());
                return true;
            }
        };
    }

    private DynamicSkinCache() {
    }

    public static void clear() {
        // Minecraft.disconnect drops queued tasks before GameRenderer resets its data.
        releaseRetired();
        LIBRARY_HAIR.values().forEach(HairTextures::release);
        LIBRARY_HAIR.clear();
        PLAYER_BODY_CACHE.values().forEach(bake -> {
            if (bake.skin() != null) releaseDynamicTexture(bake.skin().texture());
        });
        PLAYER_BODY_CACHE.clear();
        STITCHED_SKINS.values().forEach(texture -> releaseDynamicTexture(texture.id()));
        CROPPED_FACES.values().forEach(texture -> releaseDynamicTexture(texture.id()));
        SlimTextureCache.clear();
        STITCHED_SKINS.clear();
        PUBLISHED_FACES.clear();
        CROPPED_FACES.clear();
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
        SlimTextureCache.invalidate(source);

        PLAYER_BODY_CACHE.entrySet().removeIf(entry -> {
            PlayerBodyKey key = entry.getKey();
            if (!source.equals(key.body().skin()) && !source.equals(key.body().clothes())
                    && (key.face() == null || !source.equals(key.face().texture()))) {
                return false;
            }
            entry.getValue().releaseAfterRender();
            return true;
        });
        String sourceId = source.toString();
        invalidateDerivedSkins(STITCHED_SKINS, sourceId);
        invalidateDerivedSkins(CROPPED_FACES, sourceId);
    }

    private static void invalidateDerivedSkins(Map<SkinKey, CachedTexture> cache, String sourceId) {
        cache.entrySet().removeIf(entry -> {
            if (!entry.getKey().references(sourceId)) return false;
            releaseAfterRender(entry.getValue().id());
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
        if (previous != null && previous.tinted() != null && previous.fixed() != null) {
            releaseAfterRender(previous.tinted());
            releaseAfterRender(previous.fixed());
        }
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
            try {
                registerTexture(tinted, layers.tinted());
            } catch (RuntimeException | Error failure) {
                layers.fixed().close();
                throw failure;
            }
            try {
                registerTexture(fixed, layers.fixed());
            } catch (RuntimeException | Error failure) {
                releaseDynamicTexture(tinted);
                throw failure;
            }
            return new HairTextures(tinted, fixed);
        });
    }

    public static @Nullable ResourceLocation getOrCreateSlimTexture(ResourceLocation source) {
        return SlimTextureCache.getOrCreate(source);
    }

    static @Nullable PlayerBodySkin getBakedPlayerSkin(Minecraft client, AbstractClientPlayer player,
                                                       VillagerLike<?> villager) {
        BodyTextures body = BodyTextures.resolve(villager);
        if (body.skin() == null || (!MCA.isBlankString(villager.getClothes())
                && (EMPTY_LIBRARY_TEXTURE.equals(body.clothes()) || !VillagerLayer.canUse(body.clothes())))) {
            return null;
        }
        SkinExporter.FacePaint face = Config.getInstance().bakePlayerFace && player == client.player
                ? SkinExporter.getStaticFacePaint(villager) : null;
        PlayerBodyKey key = new PlayerBodyKey(body, face);
        var baked = PLAYER_BODY_CACHE.get(key);
        if (baked == null || (baked.skin() == null && System.nanoTime() - baked.retryAfter() >= 0)) {
            PlayerBodySkin result = bakePlayerBody(key);
            baked = new BodyBake(result, result == null ? System.nanoTime() + BAKE_RETRY_NANOS : 0);
            PLAYER_BODY_CACHE.put(key, baked);
            // A stable roster must fit even when every player has a distinct appearance.
            int capacity = Math.max(RECENT_PLAYER_APPEARANCES, client.level.players().size() + 1);
            var oldest = PLAYER_BODY_CACHE.values().iterator();
            while (PLAYER_BODY_CACHE.size() > capacity) {
                var evicted = oldest.next();
                oldest.remove();
                evicted.releaseAfterRender();
            }
        }
        return baked.skin();
    }

    public static boolean hasBakedPlayerFace(ResourceLocation texture) {
        return texture.getNamespace().equals(MCA.MOD_ID) && texture.getPath().startsWith(BAKED_PLAYER_FACE_PATH);
    }

    private record BodyBake(@Nullable PlayerBodySkin skin, long retryAfter) {
        void releaseAfterRender() {
            if (skin != null) DynamicSkinCache.releaseAfterRender(skin.texture());
        }
    }

    private static @Nullable PlayerBodySkin bakePlayerBody(PlayerBodyKey key) {
        BodyTextures body = key.body();
        var baked = SkinExporter.createBakedPlayerSkin(body.skin(), body.clothes(), body.tint(), body.slim(), key.face());
        if (baked == null) {
            return null;
        }
        NativeImage image = baked.pixels();
        String path = baked.hasFace() ? BAKED_PLAYER_FACE_PATH : BAKED_PLAYER_SKIN_PATH;
        // PlayerSkin is public. Reuse IDs for the same appearance, never for unrelated outfits.
        // A source edit can require the next version before the preceding draw has flushed.
        ResourceLocation base = MCA.locate(path + UUID.nameUUIDFromBytes(key.toString().getBytes(StandardCharsets.UTF_8)));
        ResourceLocation id = base;
        for (int version = 1; RETIRED.containsKey(id); version++) id = base.withSuffix("_" + version);
        try {
            registerTexture(id, image);
            return new PlayerBodySkin(id, body.slim() ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE);
        } catch (RuntimeException exception) {
            MCA.LOGGER.warn("Failed to register baked MCA player skin {}", body.skin(), exception);
            return null;
        }
    }

    static void registerTexture(ResourceLocation id, NativeImage image) {
        registerTexture(Minecraft.getInstance().getTextureManager(), id, image);
    }

    /** Takes ownership of the pixels, including when upload or registration fails. */
    public static void registerTexture(TextureManager textures, ResourceLocation id, NativeImage image) {
        DynamicTexture texture = null;
        try {
            texture = new DynamicTexture(image);
            textures.register(id, texture);
        } catch (RuntimeException | Error failure) {
            if (texture == null) image.close();
            else texture.close();
            throw failure;
        }
    }

    private record PlayerBodyKey(BodyTextures body, @Nullable SkinExporter.FacePaint face) {}

    /** Players bake the wide sources together. NPCs need separate textures with matching arm widths. */
    public record BodyTextures(@Nullable ResourceLocation skin, @Nullable ResourceLocation clothes, int tint, boolean slim) {
        public static BodyTextures resolve(VillagerLike<?> appearance) {
            String variant = appearance instanceof ZombieVillagerEntityMCA ? "zombie" : "normal";
            return new BodyTextures(getSkinTexture(appearance, false), getClothingTexture(appearance, variant, false),
                    VillagerAppearance.skinColor(appearance), appearance.isSlim());
        }

        public BodyTextures forVillager() {
            if (!slim) return this;
            // Start both conversions together, even if neither texture is ready on this draw.
            ResourceLocation slimSkin = getOrCreateSlimTexture(skin);
            boolean needsClothes = VillagerLayer.canUse(clothes);
            ResourceLocation slimClothes = needsClothes ? getOrCreateSlimTexture(clothes) : null;
            if (slimSkin == null || EMPTY_LIBRARY_TEXTURE.equals(clothes) || (needsClothes && slimClothes == null)) {
                return new BodyTextures(skin, clothes, tint, false);
            }
            return new BodyTextures(slimSkin, slimClothes, tint, true);
        }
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

    public static boolean isSlimVillagerReady(VillagerLike<?> villager) {
        return villager.isSlim() && BodyTextures.resolve(villager).forVillager().slim();
    }

    public static ResourceLocation getOrCreateStitchedSkin(Entity entity) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || !(entity instanceof VillagerLike<?> villager)) {
            return DefaultPlayerSkin.getDefaultTexture();
        }

        return stitchedSkin(villager, SkinKey.from(entity, villager), isMissingImmersiveLibraryAssets(villager));
    }

    private static ResourceLocation stitchedSkin(VillagerLike<?> villager, SkinKey key, boolean missingAssets) {
        ResourceLocation cached = lookup(STITCHED_SKINS, key, missingAssets);
        if (cached != null) return cached;

        CachedTexture generated = generateStitchedSkin(villager, key, missingAssets);
        STITCHED_SKINS.put(key, generated);
        return generated.id();
    }

    public static @Nullable ResourceLocation getOrCreateCroppedFace(Entity entity) {
        if (!(entity instanceof VillagerLike<?> villager)) return null;

        Minecraft client = Minecraft.getInstance();
        if (client == null) return null;
        if (!client.isSameThread()) {
            SkinKey published = PUBLISHED_FACES.get(entity);
            CachedTexture face = published == null ? null : CROPPED_FACES.get(published);
            return face == null ? null : face.id();
        }

        SkinKey key = SkinKey.from(entity, villager);
        boolean missingAssets = isMissingImmersiveLibraryAssets(villager);
        ResourceLocation face = lookup(CROPPED_FACES, key, missingAssets);
        if (face == null) {
            face = generateCroppedFace(villager, key, missingAssets);
            if (face == null) {
                PUBLISHED_FACES.remove(entity);
                return null;
            }
            CROPPED_FACES.put(key, new CachedTexture(face, missingAssets));
        }
        PUBLISHED_FACES.put(entity, key);
        return face;
    }

    private static @Nullable ResourceLocation lookup(Map<SkinKey, CachedTexture> cache, SkinKey key, boolean missingAssets) {
        CachedTexture texture = cache.get(key);
        if (texture == null) return null;
        if (texture.retryAfter() != null && Util.getNanos() - texture.retryAfter() >= 0) return null;
        if (!texture.incomplete() || missingAssets) return texture.id();

        cache.remove(key);
        releaseAfterRender(texture.id());
        return null;
    }

    private static CachedTexture generateStitchedSkin(VillagerLike<?> villager, SkinKey key, boolean missingAssets) {
        try {
            String clothesVariant = key.burned() ? "burnt" : key.zombie() ? "zombie" : "normal";
            ResourceLocation id = MCA.locate("dynamic/stitched/" + key.id());
            registerTexture(id, SkinExporter.createCachedSkin(villager, clothesVariant, key.skin(), key.skinColor(), key.hairColor()));
            return new CachedTexture(id, missingAssets);
        } catch (Exception exception) {
            MCA.LOGGER.error("Failed to generate dynamic MCA skin texture", exception);
            return new CachedTexture(DefaultPlayerSkin.getDefaultTexture(), missingAssets, Util.getNanos() + BAKE_RETRY_NANOS);
        }
    }

    private static @Nullable ResourceLocation generateCroppedFace(VillagerLike<?> villager, SkinKey key, boolean missingAssets) {
        try {
            ResourceLocation stitchedId = stitchedSkin(villager, key, missingAssets);
            if (DefaultPlayerSkin.getDefaultTexture().equals(stitchedId)) return null;
            AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(stitchedId);
            if (!(texture instanceof DynamicTexture dynamicTexture) || dynamicTexture.getPixels() == null) {
                return null;
            }

            ResourceLocation id = MCA.locate("dynamic/icon/" + key.id());
            registerTexture(id, SkinExporter.createFaceIcon(dynamicTexture.getPixels()));
            return id;
        } catch (Exception exception) {
            MCA.LOGGER.error("Failed to generate dynamic MCA face icon texture", exception);
            return null;
        }
    }

    static void releaseDynamicTexture(ResourceLocation id) {
        if (id.getNamespace().equals(MCA.MOD_ID) && id.getPath().startsWith("dynamic/")) {
            Minecraft.getInstance().getTextureManager().release(id);
        }
    }

    public static void releaseAfterRender(ResourceLocation id) {
        if (!id.getNamespace().equals(MCA.MOD_ID) || !id.getPath().startsWith("dynamic/")) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        var textures = client.getTextureManager();
        AbstractTexture evicted = textures.getTexture(id, null);
        if (evicted != null) {
            // Buffered render layers can still reference the evicted texture this frame.
            // tell queues even on the client thread; execute may run inline.
            if (RETIRED.put(id, evicted) == evicted) return;
            client.tell(() -> {
                if (RETIRED.remove(id, evicted) && textures.getTexture(id, null) == evicted) {
                    textures.release(id);
                }
            });
        }
    }

    private static void releaseRetired() {
        if (RETIRED.isEmpty()) return;
        var textures = Minecraft.getInstance().getTextureManager();
        RETIRED.forEach((id, texture) -> {
            if (textures.getTexture(id, null) == texture) textures.release(id);
        });
        RETIRED.clear();
    }

    private static boolean isMissingImmersiveLibraryAssets(VillagerLike<?> villager) {
        if (isMissingImmersiveLibraryAsset(villager.getSkin()) || isMissingImmersiveLibraryAsset(villager.getClothes())) {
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
            boolean heterochromia,
            int skinColor,
            int rightNaturalEyeColor,
            int leftNaturalEyeColor,
            float eyeBrightnessGene,
            ResourceLocation eyeTexture,
            int eyeHeightOffset,
            int hairColor,
            ResourceLocation skin,
            String hair,
            String hairBase,
            String hairBangs,
            String hairBack,
            String hairFront,
            String hairExtra,
            int eyeDye,
            int eyeLeftDye,
            String clothes,
            boolean zombie,
            boolean burned
    ) {
        static SkinKey from(Entity entity, VillagerLike<?> villager) {
            return new SkinKey(
                    villager.getGenetics().getGender().getDataName(),
                    villager.getTraits().hasTrait(Traits.HETEROCHROMIA),
                    VillagerAppearance.skinColor(villager),
                    villager.getGenetics().getNaturalEyeColor(false),
                    villager.getGenetics().getNaturalEyeColor(true),
                    villager.getGenetics().getGene(Genetics.EYE_BRIGHTNESS),
                    villager.getEyeTexture(),
                    villager.getEyeHeightOffset(),
                    VillagerAppearance.staticHairColor(villager),
                    VillagerAppearance.skinTexture(villager),
                    villager.getHair(),
                    villager.getHairBase(),
                    villager.getHairBangs(),
                    villager.getHairBack(),
                    villager.getHairFront(),
                    villager.getHairExtra(),
                    villager.getEyeDye(),
                    villager.getEyeLeftDye(),
                    villager.getClothes(),
                    entity instanceof ZombieVillagerEntityMCA,
                    villager.isBurned()
            );
        }

        String id() {
            return UUID.nameUUIDFromBytes(toString().getBytes(StandardCharsets.UTF_8)).toString();
        }

        boolean references(String identifier) {
            return identifier.equals(skin.toString())
                   || (eyeTexture != null && identifier.equals(eyeTexture.toString()))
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
