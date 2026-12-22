package net.conczin.mca.client.gui.immersive_library;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.client.gui.SkinLibraryScreen;
import net.conczin.mca.client.gui.immersive_library.responses.ContentListResponse;
import net.conczin.mca.client.gui.immersive_library.responses.Response;
import net.conczin.mca.client.gui.immersive_library.types.Content;
import net.conczin.mca.client.gui.immersive_library.types.LiteContent;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.JourneyMapIconBridge;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.util.thread.BlockableEventLoop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sun.misc.Unsafe;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SkinCacheVersionTest {
    @ParameterizedTest
    @ValueSource(ints = {64, 128, 256})
    void slimVillagerRenderingRequiresBothPreparedTextures(int size) throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        int skinId = uniqueTestId();
        int clothingId = uniqueTestId();
        ResourceLocation skin = ResourceLocation.fromNamespaceAndPath("immersive_library", Integer.toString(skinId));
        ResourceLocation clothing = ResourceLocation.fromNamespaceAndPath("immersive_library", Integer.toString(clothingId));
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        try {
            SkinCache.writeAtomic(SkinCache.CACHE_DIR.resolve(skinId + ".png"), createSolidPng(0xFF123456, size));
            SkinCache.writeAtomic(SkinCache.CACHE_DIR.resolve(clothingId + ".png"), createSolidPng(0xFFABCDEF, size));
            SkinCache.cachedVersions.put(skinId, 1);
            SkinCache.loadedVersions.put(skinId, 1);
            SkinCache.textureIdentifiers.put(skinId, skin);
            SkinCache.cachedVersions.put(clothingId, 1);
            SkinCache.loadedVersions.put(clothingId, 1);
            SkinCache.textureIdentifiers.put(clothingId, clothing);
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);
            textureManager.register(skin, new DynamicTexture(NativeImage.read(createSolidPng(0xFF123456, size))));
            textureManager.register(clothing, new DynamicTexture(NativeImage.read(createSolidPng(0xFFABCDEF, size))));
            TestPlayerAppearance appearance = allocate(TestPlayerAppearance.class);
            appearance.skin = skin.toString();
            appearance.clothing = clothing.toString();
            appearance.skinDye = 0xFF804020;

            assertFalse(DynamicSkinCache.isSlimVillagerReady(appearance));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (clientTasks.size() < 2 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(2, clientTasks.size(), "A slim villager needs both textures");
            clientTasks.remove().run();
            assertFalse(DynamicSkinCache.isSlimVillagerReady(appearance),
                    "Registering only one slim texture must leave the villager using wide geometry");
            var pending = DynamicSkinCache.BodyTextures.resolve(appearance).forVillager();
            assertFalse(pending.slim());
            assertEquals(skin, pending.skin());
            assertEquals(clothing, pending.clothes());
            assertEquals(skin, DynamicSkinCache.getSkinTexture(appearance, false),
                    "The wide source is immediately usable without preparing another texture");
            drain(clientTasks);
            assertTrue(DynamicSkinCache.isSlimVillagerReady(appearance),
                    "Both registered slim textures allow the villager to switch");
            ResourceLocation preparedSkin = DynamicSkinCache.getSkinTexture(appearance, true);
            ResourceLocation preparedClothing = DynamicSkinCache.getOrCreateSlimTexture(clothing);
            var sources = DynamicSkinCache.BodyTextures.resolve(appearance);
            assertEquals(skin, sources.skin());
            assertEquals(clothing, sources.clothes());
            assertTrue(sources.slim());
            var selected = sources.forVillager();
            assertEquals(preparedSkin, selected.skin());
            assertEquals(preparedClothing, selected.clothes());
            assertEquals(0xFF804020, selected.tint());
            assertNotEquals(skin, preparedSkin);
            assertNotEquals(clothing, preparedClothing);
            DynamicTexture skinTexture = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(preparedSkin, null));
            DynamicTexture clothingTexture = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(preparedClothing, null));
            assertEquals(size, skinTexture.getPixels().getWidth());
            assertEquals(size, clothingTexture.getPixels().getHeight());
            assertEquals(0xFF123456, skinTexture.getPixels().getPixelRGBA(0, 0),
                    "Slim preparation must preserve source colors for live render tinting");
            assertEquals(0xFFABCDEF, clothingTexture.getPixels().getPixelRGBA(0, 0));

            appearance.skinDye = 0xFF112233;
            assertEquals(preparedSkin, DynamicSkinCache.getSkinTexture(appearance, true),
                    "Changing skin color must not require a new texture");
            assertTrue(DynamicSkinCache.isSlimVillagerReady(appearance));
            assertTrue(clientTasks.isEmpty(), "A color change must not schedule texture preparation");

            DynamicSkinCache.invalidateSourceTexture(clothing);
            assertSame(clothingTexture, textureManager.getTexture(preparedClothing, null),
                    "Buffered draws must retain their texture until the client drains its queue");
            drain(clientTasks);
            assertNull(textureManager.getTexture(preparedClothing, null));
            try (var worker = Executors.newSingleThreadExecutor()) {
                assertNull(worker.submit(() -> DynamicSkinCache.getOrCreateSlimTexture(skin)).get(5, TimeUnit.SECONDS),
                        "Only the client thread can query the mutable slim texture cache");
            }
            assertFalse(DynamicSkinCache.isSlimVillagerReady(appearance),
                    "Invalidated clothing must use matching wide geometry");
            awaitAndDrainClientTasks(clientTasks);
            assertTrue(DynamicSkinCache.isSlimVillagerReady(appearance));
        } finally {
            drain(clientTasks);
            DynamicSkinCache.invalidateSourceTexture(skin);
            DynamicSkinCache.invalidateSourceTexture(clothing);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            cleanup(skinId);
            cleanup(clothingId);
        }
    }

    @Test
    void failedStitchedUploadRecoversWithoutReloadOrRepeatedFrameRetries() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        Minecraft previous = Minecraft.getInstance();
        var originalClock = Util.timeSource;
        var now = new AtomicLong(Util.getNanos());
        var source = ResourceLocation.parse("test:portrait_retry");
        var fallback = DefaultPlayerSkin.getDefaultTexture();

        class PortraitVillager extends VillagerEntityMCA {
            private PortraitVillager() { super(null, null, null); }
            @Override public Genetics getGenetics() { return new Genetics(this); }
            @Override public Traits getTraits() { return new Traits(this); }
            @Override public String getSkin() { return "test:portrait_retry"; }
            @Override public <T, U> T getTrackedValue(CParameter<T, U> key) {
                return key.load(new CompoundTag(), null);
            }
        }

        try (var resources = new ReloadableResourceManager(PackType.CLIENT_RESOURCES);
             var textures = new TextureManager(resources) {
                 int attempts;

                 @Override
                 public void register(ResourceLocation id, AbstractTexture texture) {
                     if (id.getPath().startsWith("dynamic/stitched/") && ++attempts == 1) {
                         throw new IllegalStateException("First portrait upload rejected");
                     }
                     super.register(id, texture);
                 }
             }) {
            Minecraft client = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(client, Thread.currentThread());
            field(Minecraft.class, "textureManager").set(client, textures);
            field(Minecraft.class, "resourceManager").set(client, resources);
            field(Minecraft.class, "instance").set(null, client);
            Util.timeSource = now::get;
            var villager = allocate(PortraitVillager.class);
            // Avoid first registering the missing sprite while TextureManager.close iterates its map.
            MissingTextureAtlasSprite.getTexture();
            // Even if a renderer supplies dynamic fallback pixels, they are not this villager's face.
            textures.register(fallback, new DynamicTexture(new NativeImage(64, 64, true)));

            assertEquals(fallback, DynamicSkinCache.getOrCreateStitchedSkin(villager));
            assertEquals(1, textures.attempts);
            var failedFace = DynamicSkinCache.getOrCreateCroppedFace(villager);
            now.addAndGet(TimeUnit.SECONDS.toNanos(29));
            assertEquals(fallback, DynamicSkinCache.getOrCreateStitchedSkin(villager));
            assertEquals(1, textures.attempts, "Drawing again during cooldown must not retry the upload");

            now.addAndGet(TimeUnit.SECONDS.toNanos(1));
            var recovered = DynamicSkinCache.getOrCreateStitchedSkin(villager);
            assertNotEquals(fallback, recovered, "The next request after cooldown should recover without a reload");
            assertNull(failedFace, "A failed stitch must not publish the fallback as a portrait");
            assertInstanceOf(DynamicTexture.class, textures.getTexture(recovered, null));
            assertNotNull(DynamicSkinCache.getOrCreateCroppedFace(villager));
            assertEquals(recovered, DynamicSkinCache.getOrCreateStitchedSkin(villager));
            assertEquals(2, textures.attempts);
        } finally {
            Util.timeSource = originalClock;
            DynamicSkinCache.invalidateSourceTexture(source);
            EyeTextureLayers.clearTextureCaches();
            field(Minecraft.class, "instance").set(null, previous);
        }
    }

    @Test
    void journeyMapWorkerDoesNotReadLiveVillagerData() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        Minecraft previous = Minecraft.getInstance();
        Minecraft client = allocate(Minecraft.class);
        field(Minecraft.class, "gameThread").set(client, Thread.currentThread());
        field(Minecraft.class, "instance").set(null, client);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var villager = allocate(TestPlayerAppearance.class);
            assertNull(worker.submit(() -> JourneyMapIconBridge.getOrCreateFaceIcon(villager)).get(5, TimeUnit.SECONDS));
            assertNull(worker.submit(() -> JourneyMapIconBridge.getOrCreateFaceTexture(villager)).get(5, TimeUnit.SECONDS));
        } finally {
            field(Minecraft.class, "instance").set(null, previous);
        }
    }

    @Test
    void rebakingTheSameOutfitReusesItsIdWithoutReplacingAnInFlightDraw() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var previous = Minecraft.getInstance();
        var tasks = new ConcurrentLinkedQueue<Runnable>();
        int sourceId = uniqueTestId();
        var source = ResourceLocation.fromNamespaceAndPath("immersive_library", Integer.toString(sourceId));
        var bake = DynamicSkinCache.class.getDeclaredMethod("getBakedPlayerSkin",
                Minecraft.class, AbstractClientPlayer.class, VillagerLike.class);
        bake.setAccessible(true);
        try (var textures = new TextureManager(null)) {
            var client = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(client, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(client, tasks);
            field(Minecraft.class, "textureManager").set(client, textures);
            field(Minecraft.class, "instance").set(null, client);
            client.level = allocate(ClientLevel.class);
            var player = allocate(RemotePlayer.class);
            field(ClientLevel.class, "players").set(client.level, List.of(player));
            MissingTextureAtlasSprite.getTexture();
            SkinCache.cachedVersions.put(sourceId, 1);
            SkinCache.loadedVersions.put(sourceId, 1);
            SkinCache.textureIdentifiers.put(sourceId, source);
            textures.register(source, new DynamicTexture(NativeImage.read(createSolidPng(0xFFFFFFFF))));
            var appearance = allocate(TestPlayerAppearance.class);
            appearance.skin = source.toString();
            appearance.skinDye = 0xFF112233;
            var first = (DynamicSkinCache.PlayerBodySkin) bake.invoke(null, client, player, appearance);
            var pixels = textures.getTexture(first.texture(), null);
            DynamicSkinCache.invalidateSourceTexture(source);
            var inFlight = (DynamicSkinCache.PlayerBodySkin) bake.invoke(null, client, player, appearance);
            assertNotEquals(first.texture(), inFlight.texture());
            assertSame(pixels, textures.getTexture(first.texture(), null));
            drain(tasks);
            assertNull(textures.getTexture(first.texture(), null));
            assertNotNull(textures.getTexture(inFlight.texture(), null));
            DynamicSkinCache.clear();
            assertEquals(first, bake.invoke(null, client, player, appearance));
            appearance.skinDye = 0xFF445566;
            assertNotEquals(first, bake.invoke(null, client, player, appearance));
        } finally {
            DynamicSkinCache.clear();
            field(Minecraft.class, "instance").set(null, previous);
            cleanup(sourceId);
        }
    }

    private static final class TestPlayerAppearance extends VillagerEntityMCA {
        @Override
        public Genetics getGenetics() {
            if (!Minecraft.getInstance().isSameThread()) {
                throw new AssertionError("Map worker read live genetics");
            }
            return super.getGenetics();
        }

        private String skin;
        private String clothing;
        private int skinDye;

        private TestPlayerAppearance() {
            super(null, null, null);
        }

        @Override
        public String getSkin() {
            return skin;
        }

        @Override
        public String getClothes() {
            return clothing;
        }

        @Override
        public int getSkinDye() {
            return skinDye;
        }

        @Override
        public PlayerModel getPlayerModel() {
            return PlayerModel.VILLAGER;
        }

        @Override
        public boolean isSlim() {
            return true;
        }
    }

    @Test
    void slimConversionUsesRegisteredSourceRatherThanUnpublishedDiskVersion() throws Exception {
        int id = uniqueTestId();
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        ResourceLocation source = ResourceLocation.fromNamespaceAndPath("immersive_library", Integer.toString(id));
        try {
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            Content first = pngContent(id, 1, 0xFF112233);
            SkinCache.store(first);
            SkinCache.sync(first.lite());
            awaitAndDrainClientTasks(clientTasks);
            assertEquals(source, SkinCache.getTextureIdentifier(first.lite()));

            Content replacement = pngContent(id, 2, 0xFF445566);
            SkinCache.store(replacement);
            // A render request can already hold the source identifier when the disk update occurs.
            DynamicTexture wide = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(source, null));
            assertEquals(0xFF112233, wide.getPixels().getPixelRGBA(0, 0));
            try (NativeImage exported = SkinExporter.loadTexture(source)) {
                assertNotNull(exported);
                assertEquals(0xFF112233, exported.getPixelRGBA(0, 0),
                        "Exports must see the registered library version until the replacement is published");
            }
            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            ResourceLocation slim = DynamicSkinCache.getOrCreateSlimTexture(source);
            DynamicTexture converted = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(slim, null));
            assertEquals(0xFF112233, converted.getPixels().getPixelRGBA(0, 0),
                    "Slim conversion must use the pixels of the registered wide texture");

            SkinCache.sync(replacement.lite());
            awaitAndDrainClientTasks(clientTasks);
            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            DynamicTexture updated = assertInstanceOf(DynamicTexture.class,
                    textureManager.getTexture(DynamicSkinCache.getOrCreateSlimTexture(source), null));
            assertEquals(0xFF445566, updated.getPixels().getPixelRGBA(0, 0));
        } finally {
            drain(clientTasks);
            DynamicSkinCache.invalidateSourceTexture(source);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            cleanup(id);
        }
    }

    @Test
    void slimConversionRecoversFromFailureAndRegistersOnlyAfterClientThreadCompletion() throws Exception {
        int id = uniqueTestId();
        ResourceLocation source = ResourceLocation.fromNamespaceAndPath("immersive_library", Integer.toString(id));
        Path png = SkinCache.CACHE_DIR.resolve(id + ".png");
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        try {
            SkinCache.writeAtomic(png, createSolidPng(0xFF123456));
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            textureManager.register(source, new DynamicTexture(NativeImage.read(createSolidPng(0xFF123456))));

            // Advance the retry deadline without sleeping for the production cooldown.
            @SuppressWarnings("unchecked")
            Map<ResourceLocation, Long> failures = (Map<ResourceLocation, Long>) field(
                    Class.forName("net.conczin.mca.client.render.SlimTextureCache"), "RETRY_AFTER").get(null);
            failures.put(source, System.nanoTime() - 1);

            ResourceLocation pending = DynamicSkinCache.getOrCreateSlimTexture(source);
            awaitClientTasks(clientTasks);
            assertNull(pending, "A wide texture must not be advertised as a ready slim texture");
            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source),
                    "A decoded texture is not ready until client-thread registration");

            drain(clientTasks);
            ResourceLocation slim = DynamicSkinCache.getOrCreateSlimTexture(source);
            assertNotNull(slim);
            assertNotEquals(source, slim, "The converted texture should be cached after registration");
            assertInstanceOf(DynamicTexture.class, textureManager.getTexture(slim, null));
            DynamicTexture registered = (DynamicTexture) textureManager.getTexture(slim, null);
            assertEquals(0xFF123456, registered.getPixels().getPixelRGBA(0, 0));
        } finally {
            drain(clientTasks);
            DynamicSkinCache.invalidateSourceTexture(source);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            Files.deleteIfExists(png);
        }
    }

    @Test
    void invalidatedSlimDecodeDiscardsPixelsAndCanReload() throws Exception {
        int id = uniqueTestId();
        ResourceLocation source = ResourceLocation.fromNamespaceAndPath("immersive_library", Integer.toString(id));
        Path png = SkinCache.CACHE_DIR.resolve(id + ".png");
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        try {
            SkinCache.writeAtomic(png, createSolidPng(0xFF123456));
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);
            textureManager.register(source, new DynamicTexture(NativeImage.read(createSolidPng(0xFF123456))));

            ResourceLocation pending = DynamicSkinCache.getOrCreateSlimTexture(source);
            awaitClientTasks(clientTasks);
            assertNull(pending);
            Runnable staleCompletion = clientTasks.remove();
            NativeImage staleImage = capturedImage(staleCompletion);
            DynamicSkinCache.invalidateSourceTexture(source);
            staleCompletion.run();
            assertThrows(IllegalStateException.class, () -> staleImage.getPixelRGBA(0, 0),
                    "An obsolete decode must release its unregistered NativeImage");

            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            assertNotNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            assertNotEquals(source, DynamicSkinCache.getOrCreateSlimTexture(source),
                    "Invalidation must allow the new source to be converted");
        } finally {
            drain(clientTasks);
            DynamicSkinCache.invalidateSourceTexture(source);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            Files.deleteIfExists(png);
        }
    }

    @Test
    void olderCompletionCannotReplaceNewerCachedVersion() throws Exception {
        int id = uniqueTestId();
        try {
            SkinCache.store(content(id, 5));
            ResourceLocation newerTexture = ResourceLocation.fromNamespaceAndPath("mca", "version_test");
            SkinCache.textureIdentifiers.put(id, newerTexture);

            SkinCache.store(content(id, 4));

            assertVersionFive(id);
            assertEquals(newerTexture, SkinCache.textureIdentifiers.get(id));
            SkinCache.store(content(id, 5));
            assertVersionFive(id);
        } finally {
            cleanup(id);
        }
    }

    @Test
    void higherCompletionReplacesEarlierVersion() throws Exception {
        int id = uniqueTestId();
        try {
            SkinCache.store(content(id, 4));
            SkinCache.store(content(id, 5));
            assertVersionFive(id);
        } finally {
            cleanup(id);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {".png", ".json"})
    void failedAssetWriteDoesNotAdvanceVersion(String suffix) throws Exception {
        int id = uniqueTestId();
        Path blockedAsset = SkinCache.CACHE_DIR.resolve(id + suffix);
        Path child = blockedAsset.resolve("sentinel");
        Path marker = SkinCache.CACHE_DIR.resolve(id + ".version");
        try {
            SkinCache.store(content(id, 4));
            assertEquals("4", Files.readString(marker));
            Files.delete(blockedAsset);
            Files.createDirectory(blockedAsset);
            Files.createFile(child);

            SkinCache.store(content(id, 5));

            assertAll(
                    () -> assertFalse(Files.exists(marker), "Incomplete assets must be unversioned on disk"),
                    () -> assertEquals(-1, SkinCache.cachedVersions.getOrDefault(id, -1)));

            Files.delete(child);
            Files.delete(blockedAsset);
            SkinCache.store(content(id, 5));
            assertVersionFive(id);
        } finally {
            if (Files.isDirectory(blockedAsset)) {
                Files.deleteIfExists(child);
            }
            cleanup(id);
        }
    }

    @Test
    void missingVersionCannotBeUsedToLoadAssets() throws Exception {
        int id = uniqueTestId();
        synchronized (SkinCache.class) {
            try {
                SkinCache.store(content(id, 1));
                SkinCache.enforceSync(id);

                SkinCache.sync(id, -1);

                assertFalse(SkinCache.loading.containsKey(id), "Unversioned files must not be scheduled for decoding");
            } finally {
                cleanup(id);
            }
        }
    }

    @Test
    void concurrentAtomicWritesNeverExposeTruncatedOrCorruptedFiles(@TempDir Path tempDir) throws Exception {
        Path target = tempDir.resolve("concurrent_skin.json");
        byte[] payloadA = ("{\"title\":\"alpha-żółć\",\"pad\":\"" + "a".repeat(2048) + "\"}").getBytes(StandardCharsets.UTF_8);
        byte[] payloadB = ("{\"title\":\"beta-ümlaut\",\"pad\":\"" + "b".repeat(4096) + "\"}").getBytes(StandardCharsets.UTF_8);
        SkinCache.writeAtomic(target, payloadA);

        int writers = 4;
        int readers = 4;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(writers + readers)) {
            for (int w = 0; w < writers; w++) {
                final int writerId = w;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 60; i++) {
                        SkinCache.writeAtomic(target, ((writerId + i) & 1) == 0 ? payloadA : payloadB);
                    }
                    return null;
                }));
            }
            for (int r = 0; r < readers; r++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 120; i++) {
                        byte[] observed = SkinCache.readBytes(target);
                        assertTrue(Arrays.equals(observed, payloadA) || Arrays.equals(observed, payloadB),
                                "Observed truncated or torn write of length " + observed.length);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        }

        try (var residual = Files.list(tempDir)) {
            assertEquals(List.of(target), residual.toList(), "Temporary sibling files must be cleaned up");
        }
    }

    @Test
    void failedReplacementKeepsRegisteredSkinAndMetadata() throws Exception {
        int id = uniqueTestId();
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        Path blocked = SkinCache.CACHE_DIR.resolve(id + ".json");
        Path sentinel = blocked.resolve("sentinel");
        try {
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            Content first = pngContent(id, 1, 0xFF112233);
            SkinCache.store(first);
            SkinCache.sync(first.lite());
            awaitAndDrainClientTasks(clientTasks);
            ResourceLocation source = SkinCache.getTextureIdentifier(first.lite());

            Files.delete(blocked);
            Files.createDirectory(blocked);
            Files.createFile(sentinel);
            Content replacement = pngContent(id, 2, 0xFF445566);
            SkinCache.store(replacement);
            assertEquals(source, SkinCache.getTextureIdentifier(replacement.lite()));
            assertEquals(0xFF112233, SkinCache.getImage(replacement.lite()).orElseThrow().getPixelRGBA(0, 0));
            assertEquals(1, SkinCache.getMeta(replacement.lite()).orElseThrow().getTemperature());

            Files.delete(sentinel);
            Files.delete(blocked);
            SkinCache.store(replacement);
            SkinCache.sync(replacement.lite());
            awaitAndDrainClientTasks(clientTasks);
            assertEquals(0xFF445566, SkinCache.getImage(replacement.lite()).orElseThrow().getPixelRGBA(0, 0));
            assertEquals(2, SkinCache.getMeta(replacement.lite()).orElseThrow().getTemperature());
        } finally {
            drain(clientTasks);
            if (Files.isDirectory(blocked)) {
                Files.deleteIfExists(sentinel);
            }
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            SkinCache.retryAfter.remove(id);
            cleanup(id);
        }
    }

    @Test
    void replacingDynamicTextureFreesOldPixelsWhileEditorReadsLiveUpdatedPixels() throws Exception {
        int id = uniqueTestId();
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        try {
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            Content v1 = pngContent(id, 1, 0xFF112233);
            SkinCache.store(v1);
            LiteContent v1Lite = v1.lite();
            SkinCache.sync(v1Lite);
            awaitAndDrainClientTasks(clientTasks);

            NativeImage firstPixels = SkinCache.getImage(v1Lite).orElseThrow();
            assertEquals(0xFF112233, firstPixels.getPixelRGBA(0, 0));

            Content v2 = pngContent(id, 2, 0xFF445566);
            SkinCache.store(v2);
            LiteContent v2Lite = v2.lite();
            SkinCache.sync(v2Lite);
            awaitAndDrainClientTasks(clientTasks);

            assertThrows(IllegalStateException.class, () -> firstPixels.getPixelRGBA(0, 0),
                    "Replacing a DynamicTexture closes its previous NativeImage");

            NativeImage livePixels = SkinCache.getImage(v2Lite).orElseThrow();
            assertEquals(0xFF445566, livePixels.getPixelRGBA(0, 0));
            try (Workspace workspace = new Workspace(livePixels, SkinCache.getMeta(v2Lite).orElseThrow(), v2Lite)) {
                assertEquals(0xFF445566, workspace.currentImage.getPixelRGBA(0, 0));
            }
        } finally {
            drain(clientTasks);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            cleanup(id);
        }
    }

    @Test
    void olderDecodeCannotPublishTextureAfterNewerVersion() throws Exception {
        int id = uniqueTestId();
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        try {
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            Content v1 = pngContent(id, 1, 0xFF112233);
            SkinCache.store(v1);
            SkinCache.sync(v1.lite());
            awaitAndDrainClientTasks(clientTasks);
            ResourceLocation identifier = SkinCache.getTextureIdentifier(v1.lite());
            var registeredTexture = textureManager.getTexture(identifier, null);
            NativeImage firstPixels = SkinCache.getImage(v1.lite()).orElseThrow();

            Content v2 = pngContent(id, 2, 0xFF445566);
            SkinCache.store(v2);
            SkinCache.sync(v2.lite());
            awaitClientTasks(clientTasks);
            var earlyMeta = SkinCache.metas.get(id);
            Runnable staleRegistration = clientTasks.remove();
            NativeImage stalePixels = capturedImage(staleRegistration);

            Content v3 = pngContent(id, 3, 0xFF778899);
            SkinCache.store(v3);
            staleRegistration.run();

            assertAll(
                    () -> assertTrue(earlyMeta == null || earlyMeta.getTemperature() == 1,
                            "Decoded metadata must wait for texture registration"),
                    () -> assertSame(registeredTexture, textureManager.getTexture(identifier, null),
                            "An obsolete completion must leave the texture manager entry alone"),
                    () -> assertEquals(0xFF112233, firstPixels.getPixelRGBA(0, 0)),
                    () -> assertThrows(IllegalStateException.class, () -> stalePixels.getPixelRGBA(0, 0),
                            "An obsolete completion must free its unregistered image"));

            SkinCache.sync(v3.lite());
            awaitAndDrainClientTasks(clientTasks);
            assertEquals(0xFF778899, SkinCache.getImage(v3.lite()).orElseThrow().getPixelRGBA(0, 0));
            assertEquals(3, SkinCache.getMeta(v3.lite()).orElseThrow().getTemperature());
        } finally {
            drain(clientTasks);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            cleanup(id);
        }
    }

    @Test
    void invalidatedDecodeCannotPublishAfterSameVersionIsStoredAgain() throws Exception {
        int id = uniqueTestId();
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TextureManager(null);
        try {
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            Content first = pngContent(id, 2, 0xFF112233);
            SkinCache.store(first);
            SkinCache.sync(first.lite());
            awaitClientTasks(clientTasks);
            Runnable invalidatedRegistration = clientTasks.remove();
            NativeImage invalidatedPixels = capturedImage(invalidatedRegistration);

            SkinCache.enforceSync(id);
            Content repaired = pngContent(id, 2, 0xFF445566, 3);
            SkinCache.store(repaired);
            SkinCache.sync(repaired.lite());
            invalidatedRegistration.run();

            ResourceLocation identifier = ResourceLocation.fromNamespaceAndPath("immersive_library", String.valueOf(id));
            assertAll(
                    () -> assertNull(textureManager.getTexture(identifier, null)),
                    () -> assertNull(SkinCache.metas.get(id)),
                    () -> assertThrows(IllegalStateException.class, () -> invalidatedPixels.getPixelRGBA(0, 0)),
                    () -> assertTrue(SkinCache.loading.containsKey(id), "Cancellation must leave the replacement load active"));

            awaitAndDrainClientTasks(clientTasks);
            assertEquals(0xFF445566, SkinCache.getImage(repaired.lite()).orElseThrow().getPixelRGBA(0, 0));
            assertEquals(3, SkinCache.getMeta(repaired.lite()).orElseThrow().getTemperature());
        } finally {
            drain(clientTasks);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            textureManager.close();
            cleanup(id);
        }
    }

    @Test
    void windowsPathsDroppedPathsAndNullContentArrayAreHandledSafely(@TempDir Path tempDir) throws Exception {
        assertTrue(SkinLibraryScreen.isLocalPathInput("C:/Users/dev/skin.png"));
        assertTrue(SkinLibraryScreen.isLocalPathInput("D:\\skins\\villager.png"));
        assertTrue(SkinLibraryScreen.isLocalPathInput("relative/skin.png"));
        assertFalse(SkinLibraryScreen.isLocalPathInput("https://example.com/skin.png"));
        assertFalse(SkinLibraryScreen.isLocalPathInput("http://127.0.0.1:8080/skin.png"));

        byte[] pngBytes = createSolidPng(0xFFABCDEF);
        Path localSkin = tempDir.resolve("skin.png");
        Files.write(localSkin, pngBytes);
        String forwardSlashPath = localSkin.toAbsolutePath().toString().replace('\\', '/');
        try (InputStream stream = invokeOpenImage(forwardSlashPath)) {
            assertArrayEquals(pngBytes, stream.readAllBytes());
        }

        // Verify onFilesDrop reads Path directly without URI scheme failure
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        Workspace importedWorkspace = null;
        try {
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "instance").set(null, minecraft);

            DropTestScreen dropScreen = allocate(DropTestScreen.class);
            initializeRequestEpoch(dropScreen);
            field(SkinLibraryScreen.class, "page").set(dropScreen, SkinLibraryScreen.Page.EDITOR_PREPARE);
            field(Minecraft.class, "screen").set(minecraft, dropScreen);

            dropScreen.onFilesDrop(List.of(localSkin));
            // If decoding finished early, Minecraft can run the completion inline on this thread.
            if (dropScreen.navigatedPage == null) {
                awaitAndDrainClientTasks(clientTasks);
            }

            importedWorkspace = (Workspace) field(SkinLibraryScreen.class, "workspace").get(dropScreen);
            assertNotNull(importedWorkspace, "onFilesDrop must load valid 64x64 Path directly into workspace");
            assertEquals(0xFFABCDEF, importedWorkspace.currentImage.getPixelRGBA(0, 0));
            assertEquals(SkinLibraryScreen.Page.EDITOR_TYPE, dropScreen.navigatedPage);
        } finally {
            drain(clientTasks);
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            if (importedWorkspace != null) {
                importedWorkspace.close();
            }
        }

        // Verify null Content[] (from "{}" response) does not throw NPE in acceptContents
        SkinLibraryScreen listScreen = allocate(SkinLibraryScreen.class);
        initializeRequestEpoch(listScreen);
        field(SkinLibraryScreen.class, "page").set(listScreen, SkinLibraryScreen.Page.LIBRARY);
        field(SkinLibraryScreen.class, "filteredString").set(listScreen, "");
        field(SkinLibraryScreen.class, "sortingMode").set(listScreen, SkinLibraryScreen.SortingMode.RECOMMENDATIONS);
        field(SkinLibraryScreen.class, "subscriptionFilter").set(listScreen, SkinLibraryScreen.SubscriptionFilter.LIBRARY);
        field(SkinLibraryScreen.class, "remoteContents").set(listScreen, new ArrayList<>());
        Method createQuery = SkinLibraryScreen.class.getDeclaredMethod("createQuery");
        createQuery.setAccessible(true);
        Object query = createQuery.invoke(listScreen);
        field(SkinLibraryScreen.class, "pendingQuery").set(listScreen, query);

        Method acceptContents = SkinLibraryScreen.class.getDeclaredMethod(
                "acceptContents", query.getClass(), long.class, long.class, String.class, Response.class, Throwable.class);
        acceptContents.setAccessible(true);
        assertDoesNotThrow(() -> acceptContents.invoke(
                listScreen, query, 0L, 0L, Auth.getToken(), new ContentListResponse(null, false), null));
        assertNull(field(SkinLibraryScreen.class, "pendingQuery").get(listScreen));
        assertNull(field(SkinLibraryScreen.class, "loadedQuery").get(listScreen));
        assertNotNull(field(SkinLibraryScreen.class, "error").get(listScreen));
    }

    private static void initializeRequestEpoch(SkinLibraryScreen screen) throws Exception {
        Field epoch = field(SkinLibraryScreen.class, "requestEpoch");
        var constructor = epoch.getType().getDeclaredConstructor();
        constructor.setAccessible(true);
        epoch.set(screen, constructor.newInstance());
    }

    private static final class DropTestScreen extends SkinLibraryScreen {
        private Page navigatedPage;

        @Override
        public void setPage(Page page) {
            this.navigatedPage = page;
        }
    }

    private static InputStream invokeOpenImage(String path) throws Exception {
        Method method = SkinLibraryScreen.class.getDeclaredMethod("openImage", String.class);
        method.setAccessible(true);
        try {
            return (InputStream) method.invoke(null, path);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw e;
        }
    }

    private static Content pngContent(int id, int version, int pixelColor) throws IOException {
        return pngContent(id, version, pixelColor, version);
    }

    private static Content pngContent(int id, int version, int pixelColor, int temperature) throws IOException {
        byte[] png = createSolidPng(pixelColor);
        String meta = "{\"temperature\":" + temperature + ",\"gender\":0,\"chance\":1.0}";
        return new Content(id, 1, "tester", 0, Set.of("clothing"), "skin-" + version, version, false, Set.of(),
                meta, Base64.getEncoder().encodeToString(png));
    }

    private static byte[] createSolidPng(int pixelColor) throws IOException {
        return createSolidPng(pixelColor, 64);
    }

    private static byte[] createSolidPng(int pixelColor, int size) throws IOException {
        try (NativeImage image = new NativeImage(size, size, true)) {
            image.setPixelRGBA(0, 0, pixelColor);
            return image.asByteArray();
        }
    }

    private static void awaitAndDrainClientTasks(Queue<Runnable> tasks) throws InterruptedException {
        awaitClientTasks(tasks);
        drain(tasks);
    }

    private static void awaitClientTasks(Queue<Runnable> tasks) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (tasks.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertFalse(tasks.isEmpty(), "Expected render-thread task to be queued");
    }

    private static NativeImage capturedImage(Runnable task) throws IllegalAccessException {
        Field field = Arrays.stream(task.getClass().getDeclaredFields())
                .filter(candidate -> candidate.getType() == NativeImage.class)
                .findFirst().orElseThrow();
        field.setAccessible(true);
        return (NativeImage) field.get(task);
    }

    private static void drain(Queue<Runnable> tasks) {
        Runnable task;
        while ((task = tasks.poll()) != null) {
            task.run();
        }
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field unsafeField = field(Unsafe.class, "theUnsafe");
        return type.cast(((Unsafe) unsafeField.get(null)).allocateInstance(type));
    }

    private static int uniqueTestId() {
        return ThreadLocalRandom.current().nextInt(Integer.MIN_VALUE, -1_000_000);
    }

    private static Content content(int id, int version) {
        return new Content(id, 1, "test", 0, Set.of(), "asset", version, false, Set.of(),
                "{\"version\":" + version + "}", Base64.getEncoder().encodeToString(new byte[]{(byte) version}));
    }

    private static void assertVersionFive(int id) throws Exception {
        Path directory = Path.of("immersive_library");
        assertEquals("5", Files.readString(directory.resolve(id + ".version"), StandardCharsets.UTF_8));
        assertEquals("{\"version\":5}", Files.readString(directory.resolve(id + ".json"), StandardCharsets.UTF_8));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(directory.resolve(id + ".png")));
        assertEquals(5, SkinCache.cachedVersions.get(id));
    }

    private static void cleanup(int id) throws Exception {
        SkinCache.cachedVersions.remove(id);
        SkinCache.loadedVersions.remove(id);
        SkinCache.textureIdentifiers.remove(id);
        SkinCache.loading.remove(id);
        SkinCache.metas.remove(id);
        SkinCache.requested.remove(id);
        Path directory = Path.of("immersive_library");
        Files.deleteIfExists(directory.resolve(id + ".png"));
        Files.deleteIfExists(directory.resolve(id + ".json"));
        Files.deleteIfExists(directory.resolve(id + ".version"));
    }
}
