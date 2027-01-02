package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.client.resources.HairTextureLayers;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class DynamicSkinCache {
    private static final Identifier STEVE = Identifier.parse("textures/entity/player/wide/steve.png");
    public static final Identifier LIBRARY_CANVAS = MCA.locate("temp");
    static final Identifier EMPTY_LIBRARY_TEXTURE = MCA.locate("skins/empty.png");

    private static final String BAKED_PLAYER_SKIN_PATH = "dynamic/player_body/";
    private static final String BAKED_PLAYER_FACE_PATH = BAKED_PLAYER_SKIN_PATH + "face/";
    private static final String GENERATED_PLAYER_SKIN_PATH = "dynamic/generated/player_body/";
    private static final int RECENT_PLAYER_APPEARANCES = 32;
    private static final long BAKE_RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final Map<PlayerBodyKey, BodyBake> PLAYER_BODY_CACHE =
            new LinkedHashMap<>(RECENT_PLAYER_APPEARANCES, 0.75F, true);

    // Library assets and the editor canvas own the lifetime of their derived hair.
    private static final Map<Identifier, HairTextures> LIBRARY_HAIR = new HashMap<>();
    private static final Map<SkinKey, CachedTexture> STITCHED_SKINS = textureCache();
    private static final Map<SkinKey, CachedTexture> CROPPED_FACES = textureCache();

    record CachedTexture(Identifier id, boolean incomplete, long retryAfterNanos) {
        CachedTexture(Identifier id, boolean incomplete) {
            this(id, incomplete, 0L);
        }
    }

    private static Map<SkinKey, CachedTexture> textureCache() {
        return new MaxSizeHashMap<>(128, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<SkinKey, CachedTexture> eldest) {
                if (!super.removeEldestEntry(eldest)) return false;
                releaseDynamicTexture(eldest.getValue().id());
                return true;
            }
        };
    }

    private DynamicSkinCache() {}

    public static void clear() {
        LIBRARY_HAIR.values().forEach(HairTextures::release);
        LIBRARY_HAIR.clear();
        PLAYER_BODY_CACHE.values().forEach(BodyBake::release);
        PLAYER_BODY_CACHE.clear();
        STITCHED_SKINS.values().forEach(texture -> releaseDynamicTexture(texture.id()));
        STITCHED_SKINS.clear();
        CROPPED_FACES.values().forEach(texture -> releaseDynamicTexture(texture.id()));
        CROPPED_FACES.clear();
        SlimTextureCache.clear();
    }

    /** Retires derived textures and pending conversions after a source changes under the same ID. */
    public static void invalidateSourceTexture(Identifier source) {
        invalidateSourceTexture(source, source);
    }

    public static void invalidateSourceTexture(@Nullable Identifier source, @Nullable Identifier appearanceId) {
        if (source == null) return;

        invalidateLibraryHair(source);
        SlimTextureCache.invalidate(source);
        PLAYER_BODY_CACHE.entrySet().removeIf(entry -> {
            PlayerBodyKey key = entry.getKey();
            if (!source.equals(key.body().skin()) && !source.equals(key.body().clothes())
                    && (key.face() == null || !source.equals(key.face().texture()))) {
                return false;
            }
            entry.getValue().release();
            return true;
        });
        String sourceId = source.toString();
        String appearance = appearanceId == null ? sourceId : appearanceId.toString();
        invalidateDerivedSkins(STITCHED_SKINS, sourceId, appearance);
        invalidateDerivedSkins(CROPPED_FACES, sourceId, appearance);
    }

    private static void invalidateDerivedSkins(Map<SkinKey, CachedTexture> cache, String sourceId, String appearanceId) {
        cache.entrySet().removeIf(entry -> {
            if (!entry.getKey().references(sourceId) && !entry.getKey().references(appearanceId)) return false;
            releaseDynamicTexture(entry.getValue().id());
            return true;
        });
    }

    public record HairTextures(@Nullable Identifier tinted, @Nullable Identifier fixed) {
        private void release() {
            if (tinted != null && fixed != null) {
                releaseDynamicTexture(tinted);
                releaseDynamicTexture(fixed);
            }
        }
    }

    public static void invalidateLibraryHair(Identifier source) {
        HairTextures previous = LIBRARY_HAIR.remove(source);
        if (previous != null) previous.release();
    }

    public static @Nullable HairTextures libraryHair(Identifier source) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) return null;

        return LIBRARY_HAIR.computeIfAbsent(source, id -> {
            if (!(GeneratedTextures.registered(client.getTextureManager(), id) instanceof DynamicTexture texture)) {
                return null;
            }
            NativeImage pixels = texture.getPixels();
            if (pixels == null) return null;
            HairTextureLayers layers = HairTextureLayers.split(pixels);
            if (layers.tinted() == pixels) return new HairTextures(id, null);
            if (layers.fixed() == pixels) return new HairTextures(null, id);

            Identifier base = MCA.locate("dynamic/hair/" + id.getNamespace() + "/" + id.getPath());
            Identifier tinted;
            try {
                tinted = GeneratedTextures.register(base, layers.tinted());
            } catch (RuntimeException | Error failure) {
                layers.fixed().close();
                throw failure;
            }
            try {
                return new HairTextures(tinted, GeneratedTextures.register(base.withSuffix("_fixed"), layers.fixed()));
            } catch (RuntimeException | Error failure) {
                releaseDynamicTexture(tinted);
                throw failure;
            }
        });
    }

    public static @Nullable Identifier getOrCreateSlimTexture(@Nullable Identifier source) {
        return SlimTextureCache.getOrCreate(source);
    }

    static @Nullable Identifier getReadySlimTexture(@Nullable Identifier source) {
        return SlimTextureCache.ready(source);
    }

    /** Composes wide source textures once per ready appearance for vanilla and other skin consumers. */
    static @Nullable PlayerBodySkin getBakedPlayerSkin(Minecraft client, AbstractClientPlayer player,
                                                       VillagerVisuals visuals) {
        BodyTextures body = BodyTextures.resolve(visuals);
        if (body.skin() == null || (!MCA.isBlankString(visuals.clothes())
                && (EMPTY_LIBRARY_TEXTURE.equals(body.clothes()) || !VillagerLayer.canUse(body.clothes())))) {
            return null;
        }
        EyeTextureLayers.Appearance face = Config.getInstance().bakePlayerFace && player == client.player && !visuals.eyes().emissiveIris()
                ? visuals.eyes().withStaticColors() : null;
        PlayerBodyKey key = new PlayerBodyKey(body, face);
        BodyBake baked = PLAYER_BODY_CACHE.get(key);
        if (baked == null || (baked.skin() == null && System.nanoTime() - baked.retryAfter() >= 0)) {
            PlayerBodySkin result = bakePlayerBody(key);
            baked = new BodyBake(result, result == null ? System.nanoTime() + BAKE_RETRY_NANOS : 0L);
            PLAYER_BODY_CACHE.put(key, baked);
            // A stable roster must fit even when every player has a distinct appearance.
            int capacity = Math.max(RECENT_PLAYER_APPEARANCES, client.level.players().size() + 1);
            var oldest = PLAYER_BODY_CACHE.values().iterator();
            while (PLAYER_BODY_CACHE.size() > capacity) {
                var evicted = oldest.next();
                oldest.remove();
                evicted.release();
            }
        }
        return baked.skin();
    }

    public static boolean isBakedPlayerTexture(Identifier texture) {
        return MCA.MOD_ID.equals(texture.getNamespace()) && texture.getPath().startsWith(GENERATED_PLAYER_SKIN_PATH);
    }

    public static boolean hasBakedPlayerFace(Identifier texture) {
        return isBakedPlayerTexture(texture) && texture.getPath().startsWith(GENERATED_PLAYER_SKIN_PATH + "face/");
    }

    private record BodyBake(@Nullable PlayerBodySkin skin, long retryAfter) {
        void release() {
            if (skin != null) releaseDynamicTexture(skin.texture());
        }
    }

    private static @Nullable PlayerBodySkin bakePlayerBody(PlayerBodyKey key) {
        BodyTextures body = key.body();
        var baked = SkinExporter.createBakedPlayerSkin(body.skin(), body.clothes(), body.tint(), body.slim(), key.face());
        if (baked == null) return null;
        String path = baked.hasFace() ? BAKED_PLAYER_FACE_PATH : BAKED_PLAYER_SKIN_PATH;
        try {
            String appearanceId = UUID.nameUUIDFromBytes(key.toString().getBytes(StandardCharsets.UTF_8)).toString();
            Identifier id = GeneratedTextures.registerPlayerAppearance(MCA.locate(path + appearanceId), baked.pixels());
            return new PlayerBodySkin(id, body.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE);
        } catch (RuntimeException exception) {
            MCA.LOGGER.warn("Failed to register baked MCA player skin {}", body.skin(), exception);
            return null;
        }
    }

    private record PlayerBodyKey(BodyTextures body, EyeTextureLayers.@Nullable Appearance face) {}

    public record PlayerBodySkin(Identifier texture, PlayerModelType model) {
        public PlayerSkin apply(PlayerSkin original) {
            return PlayerSkin.insecure(new ClientAsset.ResourceTexture(texture, texture), original.cape(), original.elytra(), model);
        }
    }

    /** The player bake reads the wide sources; NPCs use two separate textures of the same width. */
    public record BodyTextures(@Nullable Identifier skin, @Nullable Identifier clothes, int tint, boolean slim) {
        static final BodyTextures EMPTY = new BodyTextures(null, null, 0xFFFFFFFF, false);

        public static BodyTextures resolve(VillagerVisuals visuals) {
            return new BodyTextures(getSkinTexture(visuals, false),
                    getClothingTexture(visuals, visuals.zombie() ? "zombie" : "normal", false),
                    SkinExporter.getSkinColor(visuals), visuals.slim());
        }

        public BodyTextures forVillager() {
            if (!slim) return this;
            Identifier slimSkin = getOrCreateSlimTexture(skin);
            boolean needsClothes = VillagerLayer.canUse(clothes);
            Identifier slimClothes = needsClothes ? getOrCreateSlimTexture(clothes) : null;
            if (slimSkin == null || EMPTY_LIBRARY_TEXTURE.equals(clothes) || (needsClothes && slimClothes == null)) {
                return new BodyTextures(skin, clothes, tint, false);
            }
            return new BodyTextures(slimSkin, slimClothes, tint, true);
        }
    }

    public static @Nullable Identifier getSkinTexture(VillagerLike<?> villager, boolean slim) {
        return readySkin(SkinExporter.getSkin(villager), slim);
    }

    public static @Nullable Identifier getSkinTexture(VillagerVisuals visuals, boolean slim) {
        return readySkin(SkinExporter.getSkin(visuals), slim);
    }

    private static @Nullable Identifier readySkin(@Nullable Identifier source, boolean slim) {
        if (source != null && SkinCache.isLibraryIdentifier(source.toString())) {
            source = SkinCache.resolveTextureIdentifier(source.toString());
        }
        if (source == null || EMPTY_LIBRARY_TEXTURE.equals(source) || !VillagerLayer.canUse(source)) return null;
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    public static @Nullable Identifier getClothingTexture(VillagerLike<?> villager, String variant, boolean slim) {
        return getClothingTexture(VillagerVisuals.capture(villager), variant, slim);
    }

    public static @Nullable Identifier getClothingTexture(VillagerVisuals visuals, String variant, boolean slim) {
        String identifier = visuals.clothes();
        String selectedVariant = visuals.burned() ? "burnt" : variant;
        if (MCA.isBlankString(identifier)) return null;
        Identifier source = SkinCache.isLibraryIdentifier(identifier)
                ? SkinExporter.getClothes(visuals, selectedVariant)
                : VillagerLayer.cached("clothes:" + identifier + ":" + selectedVariant,
                        ignored -> SkinExporter.getClothes(visuals, selectedVariant));
        return slim ? getOrCreateSlimTexture(source) : source;
    }

    public static boolean isSlimVillagerReady(VillagerLike<?> villager) {
        return villager.isSlim() && isSlimVillagerReady(VillagerVisuals.capture(villager));
    }

    public static boolean isSlimVillagerReady(VillagerVisuals visuals) {
        return visuals.slim() && BodyTextures.resolve(visuals).forVillager().slim();
    }

    public static Identifier getOrCreateStitchedSkin(Entity entity) {
        if (!isClientThread() || !(entity instanceof VillagerLike<?> villager)) return STEVE;
        return getOrCreateStitchedSkin(VillagerVisuals.capture(villager));
    }

    public static Identifier getOrCreateStitchedSkin(VillagerVisuals visuals) {
        if (!isClientThread()) return STEVE;
        SkinKey key = SkinKey.from(visuals);
        Identifier id = getOrCreate(STITCHED_SKINS, key, isMissingImmersiveLibraryAssets(visuals),
                () -> generateStitchedSkin(visuals, key));
        return id != null ? id : STEVE;
    }

    public static @Nullable Identifier getOrCreateCroppedFace(Entity entity) {
        if (!isClientThread() || !(entity instanceof VillagerLike<?> villager)) return null;
        return getOrCreateCroppedFace(VillagerVisuals.capture(villager));
    }

    public static @Nullable Identifier getOrCreateCroppedFace(VillagerVisuals visuals) {
        if (!isClientThread()) return null;
        SkinKey key = SkinKey.from(visuals);
        return getOrCreate(CROPPED_FACES, key, isMissingImmersiveLibraryAssets(visuals),
                () -> generateCroppedFace(visuals, key));
    }

    private static @Nullable Identifier getOrCreate(Map<SkinKey, CachedTexture> cache, SkinKey key,
                                                     boolean missingAssets, Supplier<@Nullable Identifier> generate) {
        CachedTexture texture = cache.get(key);
        if (texture != null) {
            boolean retryDue = texture.retryAfterNanos() != 0L && Util.getNanos() - texture.retryAfterNanos() >= 0L;
            if (!retryDue && (!texture.incomplete() || missingAssets)) return texture.id();
            cache.remove(key);
            releaseDynamicTexture(texture.id());
        }
        Identifier id = generate.get();
        if (id != null) {
            long retryAfter = STEVE.equals(id) ? Util.getNanos() + BAKE_RETRY_NANOS : 0L;
            cache.put(key, new CachedTexture(id, missingAssets, retryAfter));
        }
        return id;
    }

    private static boolean isClientThread() {
        Minecraft client = Minecraft.getInstance();
        return client != null && client.isSameThread();
    }

    private static Identifier generateStitchedSkin(VillagerVisuals visuals, SkinKey key) {
        try {
            String clothesVariant = visuals.burned() ? "burnt" : visuals.zombie() ? "zombie" : "normal";
            Identifier id = MCA.locate("dynamic/stitched/" + key.id());
            return GeneratedTextures.register(id, SkinExporter.createCachedSkin(visuals, clothesVariant));
        } catch (Exception exception) {
            MCA.LOGGER.error("Failed to generate dynamic MCA skin texture", exception);
            return STEVE;
        }
    }

    private static @Nullable Identifier generateCroppedFace(VillagerVisuals visuals, SkinKey key) {
        try {
            Identifier stitchedId = getOrCreateStitchedSkin(visuals);
            if (STEVE.equals(stitchedId)) return null;
            AbstractTexture texture = GeneratedTextures.registered(Minecraft.getInstance().getTextureManager(), stitchedId);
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
                    return GeneratedTextures.register(id, scaled);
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

    static void releaseDynamicTexture(Identifier id) {
        GeneratedTextures.retire(id);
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
        boolean rainbowHair,
        boolean burned,
        boolean zombie,
        float skinGene,
        float melaninGene,
        float hemoglobinGene,
        float eumelaninGene,
        float pheomelaninGene,
        EyeTextureLayers.Appearance eyes,
        String skin,
        String hairBase,
        String hairBangs,
        String hairBack,
        String hairFront,
        String hairExtra,
        int skinColor,
        int hairDye,
        String clothes
    ) {
        public static SkinKey from(VillagerVisuals visuals) {
            return new SkinKey(
                visuals.genderDataName(),
                visuals.female(),
                visuals.albinism(),
                visuals.rainbowHair(),
                visuals.burned(),
                visuals.zombie(),
                visuals.skinGene(),
                visuals.melaninGene(),
                visuals.hemoglobinGene(),
                visuals.eumelaninGene(),
                visuals.pheomelaninGene(),
                visuals.eyes(),
                visuals.skin(),
                visuals.hairBase(),
                visuals.hairBangs(),
                visuals.hairBack(),
                visuals.hairFront(),
                visuals.hairExtra(),
                SkinExporter.getSkinColor(visuals),
                visuals.hairDye(),
                visuals.clothes()
            );
        }

        String id() {
            return UUID.nameUUIDFromBytes(toString().getBytes(StandardCharsets.UTF_8)).toString();
        }

        boolean references(String identifier) {
            return identifier.equals(eyes.texture().toString())
                   || identifier.equals(skin)
                   || identifier.equals(hairBase)
                   || identifier.equals(hairBangs)
                   || identifier.equals(hairBack)
                   || identifier.equals(hairFront)
                   || identifier.equals(hairExtra)
                   || identifier.equals(clothes);
        }
    }

}
