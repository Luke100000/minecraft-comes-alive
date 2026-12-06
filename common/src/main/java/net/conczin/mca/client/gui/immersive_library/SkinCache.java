package net.conczin.mca.client.gui.immersive_library;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.responses.ContentResponse;
import net.conczin.mca.client.gui.immersive_library.responses.ErrorResponse;
import net.conczin.mca.client.gui.immersive_library.responses.Response;
import net.conczin.mca.client.gui.immersive_library.types.Content;
import net.conczin.mca.client.gui.immersive_library.types.LiteContent;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.GeneratedTextures;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.client.resources.SkinMeta;
import net.conczin.mca.client.resources.SkinPorter;
import net.conczin.mca.util.AtomicFileMove;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.util.PngInfo;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static net.conczin.mca.client.gui.immersive_library.Api.request;

public class SkinCache {
    private static final String LIBRARY_NAMESPACE = "immersive_library";
    private static final String LIBRARY_PREFIX = LIBRARY_NAMESPACE + ":";
    static final Path CACHE_DIR = Path.of("immersive_library");
    static final Map<Integer, Boolean> requested = new ConcurrentHashMap<>();
    static final Map<Integer, Object> loading = new ConcurrentHashMap<>();
    static final Map<Integer, Integer> cachedVersions = Collections.synchronizedMap(new MaxSizeHashMap<>(4096));
    private static final int MAX_LOADED_TEXTURES = 512;
    static final Map<Integer, Identifier> textureIdentifiers = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75F, true));
    static final Map<Integer, SkinMeta> metas = new ConcurrentHashMap<>();
    static final Map<Integer, Integer> loadedVersions = new ConcurrentHashMap<>();
    static final Map<Integer, Long> retryAfter = Collections.synchronizedMap(new MaxSizeHashMap<>(1024));
    static final long MISSING_RETRY_NANOS = TimeUnit.MINUTES.toNanos(30);
    static final long FAILURE_RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final Identifier DEFAULT_SKIN = MCA.locate("skins/empty.png");
    private static final Gson gson = new Gson();
    private static final Object[] FILE_LOCKS = new Object[64];

    static {
        for (int i = 0; i < FILE_LOCKS.length; i++) {
            FILE_LOCKS[i] = new Object();
        }
    }

    private static Path getPath(String key) {
        return CACHE_DIR.resolve(key);
    }

    public static void writeAtomic(Path target, byte[] bytes) throws IOException {
        Path normalized = target.toAbsolutePath().normalize();
        synchronized (fileLock(normalized)) {
            Path parent = normalized.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tempFile = Files.createTempFile(parent, normalized.getFileName().toString() + ".", ".tmp");
            try {
                Files.write(tempFile, bytes);
                AtomicFileMove.replace(tempFile, normalized);
            } finally {
                Files.deleteIfExists(tempFile);
            }
        }
    }

    static byte[] readBytes(Path path) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        // A Windows reader can temporarily prevent replacing the target file.
        synchronized (fileLock(normalized)) {
            return Files.readAllBytes(normalized);
        }
    }

    private static Object fileLock(Path normalized) {
        return FILE_LOCKS[Math.floorMod(normalized.hashCode(), FILE_LOCKS.length)];
    }

    static String readUtf8(Path path) throws IOException {
        return new String(readBytes(path), StandardCharsets.UTF_8);
    }

    private static String read(String file) throws IOException {
        return readUtf8(getPath(file));
    }

    private static int readDiskVersion(int contentid) {
        Path file = getPath(contentid + ".version");
        if (Files.exists(file)) {
            try {
                return Integer.parseInt(readUtf8(file).trim());
            } catch (IOException | NumberFormatException e) {
                MCA.LOGGER.warn("Invalid cached version for immersive library asset {}", contentid, e);
            }
        }
        return -1;
    }

    /**
     * @param contentid The content id
     *                  Enforces re downloading the assets, mostly when local files appear to be corrupted
     */
    public static synchronized void enforceSync(int contentid) {
        retryAfter.remove(contentid);
        loadedVersions.remove(contentid);
        invalidateDiskVersion(contentid);
    }

    private static void invalidateDiskVersion(int contentid) {
        try {
            Files.deleteIfExists(getPath(contentid + ".version"));
        } catch (IOException e) {
            MCA.LOGGER.warn("Failed to delete corrupted version file for {}", contentid, e);
        } finally {
            cachedVersions.put(contentid, -1);
            loading.remove(contentid);
        }
    }

    public static void sync(LiteContent content) {
        sync(content.content_id(), content.version());
    }

    /**
     * @param contentid      The content id
     * @param currentVersion The current version, used to invalidate the cache
     *                       Downloads the assets if they are not up to date
     */
    public static void sync(int contentid, int currentVersion) {
        // Fetch the version identifier which we have on disk, or -1
        int version = cachedVersions.computeIfAbsent(contentid, SkinCache::readDiskVersion);

        // A committed cached version can render while its replacement downloads.
        Identifier loaded = textureIdentifiers.get(contentid);
        if (version >= 0 && (loaded == null || loadedVersions.getOrDefault(contentid, -1) != version)) {
            loadResources(contentid, version);
        }

        if (currentVersion != version && (version < 0 || currentVersion > version || loaded == null)
            && !isBackingOff(contentid)
            && requested.putIfAbsent(contentid, true) == null) {
            // A previous download can have completed between the cooldown check and reservation.
            if (isBackingOff(contentid)) {
                requested.remove(contentid);
                return;
            }
            CompletableFuture.runAsync(() -> {
                try {
                    Response response = request(Api.HttpMethod.GET, ContentResponse.class, "v3/content/mca/" + contentid, Map.of("version", String.valueOf(version)));
                    if (response instanceof ContentResponse(Content content) && content != null && content.content_id() == contentid) {
                        store(content);
                    } else {
                        backOff(contentid, response);
                    }
                } catch (RuntimeException e) {
                    backOff(contentid, FAILURE_RETRY_NANOS);
                    MCA.LOGGER.warn("Unable to sync immersive library asset {}", contentid, e);
                } finally {
                    requested.remove(contentid);
                }
            });
        }
    }

    private static boolean isBackingOff(int contentid) {
        synchronized (retryAfter) {
            Long until = retryAfter.get(contentid);
            if (until != null && System.nanoTime() - until >= 0) {
                retryAfter.remove(contentid);
                return false;
            }
            return until != null;
        }
    }

    private static void backOff(int contentid, Response response) {
        boolean gone = response instanceof ErrorResponse(int code, String ignored) && (code == 404 || code == 410);
        backOff(contentid, gone ? MISSING_RETRY_NANOS : FAILURE_RETRY_NANOS);
        if (gone) {
            MCA.LOGGER.warn("Immersive library asset {} no longer exists", contentid);
        }
    }

    private static void backOff(int contentid, long delay) {
        long now = System.nanoTime();
        synchronized (retryAfter) {
            retryAfter.values().removeIf(until -> now - until >= 0);
            retryAfter.put(contentid, now + delay);
        }
    }

    public static synchronized void updateAfterUpload(int contentId, Content content, BooleanSupplier isCurrentAccount) {
        // The account can change while the upload is waiting for another cache write.
        if (!isCurrentAccount.getAsBoolean()) return;
        if (content == null) {
            enforceSync(contentId);
        } else {
            store(content);
        }
    }

    public static synchronized void store(Content content) {
        int contentid = content.content_id();
        int cachedVersion = cachedVersions.computeIfAbsent(contentid, SkinCache::readDiskVersion);
        if (content.version() <= cachedVersion) {
            retryAfter.remove(contentid);
            return;
        }
        byte[] png = Base64.getDecoder().decode(content.data());
        byte[] json = content.meta().getBytes(StandardCharsets.UTF_8);
        Path marker = getPath(contentid + ".version");
        try {
            // An interrupted replacement can leave assets from different versions.
            Files.deleteIfExists(marker);
            cachedVersions.put(contentid, -1);
            loading.remove(contentid);
            writeAtomic(getPath(contentid + ".png"), png);
            writeAtomic(getPath(contentid + ".json"), json);
            writeAtomic(marker, Integer.toString(content.version()).getBytes(StandardCharsets.UTF_8));
            cachedVersions.put(contentid, content.version());
            retryAfter.remove(contentid);
        } catch (IOException e) {
            backOff(contentid, FAILURE_RETRY_NANOS);
            MCA.LOGGER.warn("Failed to store immersive library asset {}", contentid, e);
        }
    }

    private static void loadResources(int contentid, int expectedVersion) {
        Object load = new Object();
        if (loading.putIfAbsent(contentid, load) != null) {
            return;
        }
        CompletableFuture.runAsync(() -> decodeResources(contentid, expectedVersion, load));
    }

    /** Convert arm UVs without blocking the render thread or changing source colors. */
    public static void loadSlimTextureAsync(Identifier source, Consumer<NativeImage> onLoaded) {
        Minecraft client = Minecraft.getInstance();
        boolean librarySource = LIBRARY_NAMESPACE.equals(source.getNamespace());
        // Copy the registered pixels on their owning thread. The disk cache may
        // already contain a newer version, and registration can close the old image.
        NativeImage snapshot = librarySource ? copyRegisteredImage(source) : null;
        try {
            CompletableFuture.runAsync(() -> convertSlimTexture(client, source, snapshot, onLoaded));
        } catch (RuntimeException e) {
            if (snapshot != null) {
                snapshot.close();
            }
            throw e;
        }
    }

    private static void convertSlimTexture(Minecraft client, Identifier source,
                                           NativeImage snapshot, Consumer<NativeImage> onLoaded) {
        NativeImage image = snapshot;
        try {
            if (!LIBRARY_NAMESPACE.equals(source.getNamespace())) {
                image = SkinExporter.loadTexture(source);
            }
            if (image != null) {
                SkinPorter.convertDefaultToSlim(image);
            }
        } catch (Exception e) {
            if (image != null) {
                image.close();
                image = null;
            }
            MCA.LOGGER.warn("Failed to prepare MCA player texture {}", source, e);
        }

        NativeImage converted = image;
        try {
            client.execute(() -> onLoaded.accept(converted));
        } catch (RuntimeException e) {
            if (converted != null) {
                converted.close();
            }
            MCA.LOGGER.warn("Failed to deliver MCA player texture {}", source, e);
        }
    }

    @Nullable
    public static NativeImage copyRegisteredImage(Identifier source) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) {
            return null;
        }
        NativeImage pixels = getRegisteredImage(client, source);
        if (pixels == null) {
            return null;
        }
        NativeImage copy = new NativeImage(pixels.format(), pixels.getWidth(), pixels.getHeight(), false);
        try {
            copy.copyFrom(pixels);
            return copy;
        } catch (RuntimeException e) {
            copy.close();
            throw e;
        }
    }

    private static boolean isCurrentLoad(int contentid, int expectedVersion, Object load) {
        return loading.get(contentid) == load && cachedVersions.getOrDefault(contentid, -1) == expectedVersion;
    }

    private static void decodeResources(int contentid, int expectedVersion, Object load) {
        NativeImage unscheduledImage = null;
        boolean scheduled = false;
        try {
            if (!isCurrentLoad(contentid, expectedVersion, load)) {
                return;
            }
            SkinMeta meta = gson.fromJson(read(contentid + ".json"), SkinMeta.class);
            if (meta == null) {
                throw new JsonParseException("Empty skin metadata for " + contentid);
            }

            NativeImage image;
            byte[] pngBytes = readBytes(getPath(contentid + ".png"));
            // The vanilla ByteBuffer header check assumes the PNG header fits.
            PngInfo.fromBytes(pngBytes);
            try (InputStream stream = new ByteArrayInputStream(pngBytes)) {
                image = NativeImage.read(stream);
            }
            unscheduledImage = image;
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.execute(() -> registerTexture(contentid, expectedVersion, load, meta, image));
                scheduled = true;
            }
        } catch (JsonParseException | IOException e) {
            MCA.LOGGER.warn("Failed to load immersive library asset {}", contentid, e);
            synchronized (SkinCache.class) {
                if (isCurrentLoad(contentid, expectedVersion, load)) {
                    backOff(contentid, FAILURE_RETRY_NANOS);
                    invalidateDiskVersion(contentid);
                }
            }
        } finally {
            if (!scheduled) {
                if (unscheduledImage != null) {
                    unscheduledImage.close();
                }
                loading.remove(contentid, load);
            }
        }
    }

    private static synchronized void registerTexture(int contentid, int expectedVersion,
                                                     Object load, SkinMeta meta, NativeImage image) {
        boolean handedOff = false;
        try {
            if (!isCurrentLoad(contentid, expectedVersion, load)) {
                return;
            }
            Identifier appearance = Identifier.fromNamespaceAndPath(LIBRARY_NAMESPACE, String.valueOf(contentid));
            handedOff = true;
            Identifier identifier = GeneratedTextures.register(appearance, image);
            Identifier previous = textureIdentifiers.put(contentid, identifier);
            metas.put(contentid, meta);
            loadedVersions.put(contentid, expectedVersion);
            DynamicSkinCache.invalidateSourceTexture(previous == null ? appearance : previous, appearance);
            if (previous != null) {
                GeneratedTextures.retire(previous);
            }
            evictUnusedTextures();
        } finally {
            if (!handedOff) {
                image.close();
            }
            loading.remove(contentid, load);
        }
    }

    private static void evictUnusedTextures() {
        synchronized (textureIdentifiers) {
            while (textureIdentifiers.size() > MAX_LOADED_TEXTURES) {
                var iterator = textureIdentifiers.entrySet().iterator();
                var eldest = iterator.next();
                int contentid = eldest.getKey();
                Identifier identifier = eldest.getValue();
                iterator.remove();
                metas.remove(contentid);
                loadedVersions.remove(contentid);
                Identifier appearance = Identifier.fromNamespaceAndPath(LIBRARY_NAMESPACE, String.valueOf(contentid));
                DynamicSkinCache.invalidateSourceTexture(identifier, appearance);
                GeneratedTextures.retire(identifier);
            }
        }
    }

    public static Optional<SkinMeta> getMeta(LiteContent content) {
        sync(content);
        return Optional.ofNullable(metas.get(content.content_id()));
    }

    public static Optional<NativeImage> getImage(LiteContent content) {
        sync(content);
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) {
            return Optional.empty();
        }
        Identifier identifier = textureIdentifiers.get(content.content_id());
        if (identifier == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(getRegisteredImage(client, identifier));
    }

    @Nullable
    private static NativeImage getRegisteredImage(Minecraft client, Identifier identifier) {
        TextureManager textureManager = client.getTextureManager();
        if (textureManager == null) {
            return null;
        }
        AbstractTexture texture = GeneratedTextures.registered(textureManager, identifier);
        if (texture instanceof DynamicTexture dynamicTexture) {
            return dynamicTexture.getPixels();
        }
        return null;
    }

    public static Identifier getTextureIdentifier(LiteContent content) {
        sync(content);
        return textureIdentifiers.getOrDefault(content.content_id(), DEFAULT_SKIN);
    }

    /**
     * @param contentid The content id
     * @return The texture identifier
     * Unlike the other getters this function will sync at least once no matter the local state of the cache, as it lacks the current version
     */
    public static Identifier getTextureIdentifier(int contentid) {
        sync(contentid, -2);
        return textureIdentifiers.getOrDefault(contentid, DEFAULT_SKIN);
    }

    public static boolean isLoaded(int contentid) {
        return textureIdentifiers.containsKey(contentid);
    }

    public static String libraryIdentifier(int contentId) {
        return LIBRARY_PREFIX + contentId;
    }

    public static boolean isLibraryIdentifier(String identifier) {
        return !MCA.isBlankString(identifier) && identifier.startsWith(LIBRARY_PREFIX);
    }

    @Nullable
    public static Integer getContentId(String identifier) {
        if (!isLibraryIdentifier(identifier)) {
            return null;
        }
        try {
            return Integer.parseInt(identifier.substring(LIBRARY_PREFIX.length()));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    @Nullable
    public static Identifier resolveTextureIdentifier(String identifier) {
        if (MCA.isBlankString(identifier)) {
            return null;
        }
        if (!isLibraryIdentifier(identifier)) {
            return Identifier.tryParse(identifier);
        }
        Integer contentId = getContentId(identifier);
        if (contentId != null) {
            return getTextureIdentifier(contentId);
        }
        Identifier generation = Identifier.tryParse(identifier);
        return generation != null && GeneratedTextures.isGenerated(generation) ? generation : null;
    }
}
