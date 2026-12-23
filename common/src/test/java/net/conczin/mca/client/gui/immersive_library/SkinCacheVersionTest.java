package net.conczin.mca.client.gui.immersive_library;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.client.gui.SkinLibraryScreen;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.GeneratedTextures;
import net.conczin.mca.client.render.layer.VillagerLayer;
import net.conczin.mca.mixin.client.TextureManagerAccessor;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.client.gui.immersive_library.responses.ContentListResponse;
import net.conczin.mca.client.gui.immersive_library.responses.Response;
import net.conczin.mca.client.gui.immersive_library.types.Content;
import net.conczin.mca.client.gui.immersive_library.types.LiteContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.util.TimeSource;
import net.minecraft.util.Util;
import net.minecraft.util.thread.BlockableEventLoop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sun.misc.Unsafe;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(HeadlessTextureDevice.class)
class SkinCacheVersionTest {
    @Test
    void generatedTextureIdsDoNotAccumulateInResourcePackLookups() throws Exception {
        Minecraft formerMinecraft = Minecraft.getInstance();
        var minecraft = allocate(Minecraft.class);
        var manager = new TestTextureManager();
        field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
        field(Minecraft.class, "textureManager").set(minecraft, manager);
        var existence = (Map<?, ?>) field(VillagerLayer.class, "TEXTURE_EXIST_CACHE").get(null);
        int before = existence.size();
        field(Minecraft.class, "instance").set(null, minecraft);
        try (var texture = new DynamicTexture(() -> "test:slim", new NativeImage(1, 1, true))) {
            var registered = manager.mca$getRegisteredTextures();
            for (int i = 0; i < 5000; i++) {
                var id = Identifier.parse("mca:dynamic/slim/" + i);
                registered.put(id, texture);
                try {
                    assertTrue(VillagerLayer.canUse(id));
                } finally {
                    registered.remove(id);
                }
                assertFalse(VillagerLayer.canUse(id), "Retired textures cannot remain usable");
            }
            assertEquals(before, existence.size());
        } finally {
            field(Minecraft.class, "instance").set(null, formerMinecraft);
            manager.close();
            VillagerLayer.clearTextureCaches();
        }
    }

    @Test
    void generatedRenderTypesStayMemoizedOnlyWhileTheirTextureCanDraw() throws Exception {
        Minecraft formerMinecraft = Minecraft.getInstance();
        TextureManager textureManager = new TestTextureManager();
        Minecraft minecraft = allocate(Minecraft.class);
        field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
        field(Minecraft.class, "textureManager").set(minecraft, textureManager);
        field(Minecraft.class, "instance").set(null, minecraft);
        Identifier generated = null;
        try {
            Identifier ordinary = Identifier.parse("test:overlay.png");
            generated = GeneratedTextures.register(Identifier.parse("mca:dynamic/eye/test"),
                    NativeImage.read(createSolidPng(0xFF112233)));
            var ordinaryCalls = new AtomicInteger();
            var solidCalls = new AtomicInteger();
            var outlineCalls = new AtomicInteger();
            var outline = GeneratedTextures.<Boolean>memoizeRenderTypes((id, cull) -> {
                outlineCalls.incrementAndGet();
                return RenderTypes.lines();
            }, (id, cull) -> fail("Generated outline IDs must bypass the permanent vanilla cache"));
            var solid = GeneratedTextures.memoizeRenderTypes(id -> {
                solidCalls.incrementAndGet();
                // RenderType resolves an outline while building an ordinary render type.
                outline.apply(id, true);
                return RenderTypes.lines();
            }, id -> {
                assertEquals(ordinary, id, "Generated IDs must bypass the permanent vanilla cache");
                ordinaryCalls.incrementAndGet();
                return RenderTypes.lines();
            });
            solid.apply(ordinary);
            GeneratedTextures.beginFrame();
            solid.apply(generated);
            outline.apply(generated, true);
            outline.apply(generated, false);
            var dissolve = GeneratedTextures.<Identifier>memoizeRenderTypes(RenderTypes::entityCutoutDissolve,
                    (base, mask) -> fail("A generated texture in either sampler must bypass the permanent vanilla cache"));
            var generatedBase = dissolve.apply(generated, ordinary);
            var generatedMask = dissolve.apply(ordinary, generated);
            assertNotSame(generatedBase, generatedMask, "The base texture and dissolve mask are ordered");
            assertSame(generatedBase, dissolve.apply(generated, ordinary));
            assertSame(generatedMask, dissolve.apply(ordinary, generated));
            GeneratedTextures.retire(generated);
            solid.apply(generated);
            outline.apply(generated, true);
            outline.apply(generated, false);
            assertEquals(1, ordinaryCalls.get());
            assertEquals(1, solidCalls.get(), "An extracted draw can still reuse the retired texture's render type");
            assertEquals(2, outlineCalls.get(), "Both cull modes should remain separately memoized for the frame");

            GeneratedTextures.endFrame(textureManager);
            assertNull(GeneratedTextures.registered(textureManager, generated));
            solid.apply(generated);
            solid.apply(generated);
            outline.apply(generated, true);
            outline.apply(generated, true);
            assertEquals(3, solidCalls.get(), "Late stale references should bypass both memoizers");
            assertEquals(6, outlineCalls.get(), "Late stale outline references should bypass both memoizers");
        } finally {
            if (generated != null) {
                GeneratedTextures.retire(generated);
            }
            GeneratedTextures.endFrame(textureManager);
            textureManager.close();
            field(Minecraft.class, "instance").set(null, formerMinecraft);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {64, 128, 256})
    void slimVillagerRenderingRequiresBothPreparedTextures(int size) throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        int skinId = uniqueTestId();
        int clothingId = uniqueTestId();
        Identifier skin = Identifier.fromNamespaceAndPath("immersive_library", Integer.toString(skinId));
        Identifier clothing = Identifier.fromNamespaceAndPath("immersive_library", Integer.toString(clothingId));
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TestTextureManager();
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
            textureManager.register(skin, new DynamicTexture(() -> "test skin", NativeImage.read(createSolidPng(0xFF123456, size))));
            textureManager.register(clothing, new DynamicTexture(() -> "test skin", NativeImage.read(createSolidPng(0xFFABCDEF, size))));
            var appearance = slimAppearance(skin, clothing, 0xFF804020);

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
            Identifier preparedSkin = DynamicSkinCache.getSkinTexture(appearance, true);
            Identifier preparedClothing = DynamicSkinCache.getOrCreateSlimTexture(clothing);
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
            DynamicTexture skinTexture = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(preparedSkin));
            DynamicTexture clothingTexture = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(preparedClothing));
            assertEquals(size, skinTexture.getPixels().getWidth());
            assertEquals(size, clothingTexture.getPixels().getHeight());
            assertEquals(0xFF123456, skinTexture.getPixels().getPixel(0, 0),
                    "Slim preparation must preserve source colors for live render tinting");
            assertEquals(0xFFABCDEF, clothingTexture.getPixels().getPixel(0, 0));

            appearance = slimAppearance(skin, clothing, 0xFF112233);
            assertEquals(preparedSkin, DynamicSkinCache.getSkinTexture(appearance, true),
                    "Changing skin color must not require a new texture");
            assertTrue(DynamicSkinCache.isSlimVillagerReady(appearance));
            assertTrue(clientTasks.isEmpty(), "A color change must not schedule texture preparation");

            GeneratedTextures.beginFrame();
            try {
                DynamicSkinCache.invalidateSourceTexture(clothing);
                drain(clientTasks);
                assertSame(clothingTexture, GeneratedTextures.registered(textureManager, preparedClothing),
                        "A buffered draw must retain its texture through the current frame");
            } finally {
                GeneratedTextures.endFrame(textureManager);
            }
            assertNull(GeneratedTextures.registered(textureManager, preparedClothing));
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

    @ParameterizedTest
    @ValueSource(ints = {0, 57})
    void cachedPortraitUsesStaticEyeAndHairColorsRegardlessOfAnimationFrame(int tick) throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        Minecraft previous = Minecraft.getInstance();
        var minecraft = allocate(Minecraft.class);
        var skin = Identifier.parse("immersive_library:generated/portrait_skin");
        var face = Identifier.parse("immersive_library:generated/portrait_eyes");
        var hair = Identifier.parse("immersive_library:generated/portrait_hair");
        try (var manager = new TestTextureManager()) {
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(Minecraft.class, "textureManager").set(minecraft, manager);
            field(Minecraft.class, "instance").set(null, minecraft);
            try {
                manager.register(skin, new DynamicTexture(skin::toString, new NativeImage(64, 64, true)));
                var iris = new NativeImage(64, 64, true);
                iris.setPixel(10, 12, 0xFE00FF00);
                iris.setPixel(14, 12, 0xFE00FF00);
                manager.register(face, new DynamicTexture(face::toString, iris));
                var strands = new NativeImage(64, 64, true);
                strands.setPixel(12, 9, 0xFFFFFFFF);
                manager.register(hair, new DynamicTexture(hair::toString, strands));
                var definition = new EyeDefinition(face, Gender.NEUTRAL, 1, Map.of());
                var eyes = new EyeTextureLayers.Appearance(face, definition, -1,
                        0xFF112233, 0xFF336699, true, true, 0.5F);
                var visuals = new VillagerVisuals("male", false, false, 0,
                        new VillagerVisuals.Dimensions(1, 1, 0, 1), 1, 1, false, false, true,
                        0, 0, 0, 0, 0, eyes, skin.toString(), hair.toString(), "", "", "", "",
                        0xFFFFFFFF, 0xFF774422, "", 0, tick, 0, false, false, false, false);

                var id = DynamicSkinCache.getOrCreateStitchedSkin(visuals);
                var portrait = assertInstanceOf(DynamicTexture.class, GeneratedTextures.registered(manager, id)).getPixels();
                assertNotNull(portrait);
                assertAll(
                        () -> assertEquals(0xFF112233, portrait.getPixel(10, 11)),
                        () -> assertEquals(0xFF336699, portrait.getPixel(14, 11)),
                        () -> assertEquals(0xFF774422, portrait.getPixel(12, 9)));
                try (var exported = SkinExporter.createSkin(visuals, "normal")) {
                    assertNotEquals(0xFF112233, exported.getPixel(10, 11));
                    assertNotEquals(0xFF774422, exported.getPixel(12, 9));
                }
            } finally {
                DynamicSkinCache.invalidateSourceTexture(skin);
            }
        } finally {
            field(Minecraft.class, "instance").set(null, previous);
        }
    }

    @Test
    void failedStitchedUploadRecoversWithoutReloadOrRepeatedFrameRetries() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        Minecraft previous = Minecraft.getInstance();
        // timeSource() returns a forwarding lambda, not the clock that must be restored.
        var clock = (TimeSource.NanoTimeSource) field(Util.class, "timeSource").get(null);
        var now = new AtomicLong(Util.getNanos());
        var source = Identifier.parse("immersive_library:generated/portrait_retry");
        var fallback = Identifier.parse("textures/entity/player/wide/steve.png");
        try (var textures = new TestTextureManager() {
            int attempts;

            @Override
            public void register(Identifier id, AbstractTexture texture) {
                if (id.getPath().startsWith("dynamic/generated/stitched/") && ++attempts == 1) {
                    throw new IllegalStateException("First portrait upload rejected");
                }
                super.register(id, texture);
            }
        }) {
            Minecraft client = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(client, Thread.currentThread());
            field(Minecraft.class, "textureManager").set(client, textures);
            field(Minecraft.class, "instance").set(null, client);
            Util.setTimeSource(now::get);
            try {
                var skin = new NativeImage(64, 64, true);
                skin.setPixel(8, 8, 0xFF123456);
                textures.register(source, new DynamicTexture(source::toString, skin));
                // A renderer may have dynamic fallback pixels. They are not this villager's portrait.
                textures.register(fallback, new DynamicTexture(fallback::toString, new NativeImage(64, 64, true)));
                var eyes = new EyeTextureLayers.Appearance(source, null, 0,
                        0xFFFFFFFF, 0xFFFFFFFF, false, false, 0.5F);
                var visuals = new VillagerVisuals("male", false, false, 0,
                        new VillagerVisuals.Dimensions(1, 1, 0, 1), 1, 1, false, false, false,
                        0, 0, 0, 0, 0, eyes, source.toString(), "", "", "", "", "", 0xFFFFFFFF, 0,
                        "", 0, 0, 0, false, false, false, false);

                assertEquals(fallback, DynamicSkinCache.getOrCreateStitchedSkin(visuals));
                assertEquals(1, textures.attempts);
                assertNull(DynamicSkinCache.getOrCreateCroppedFace(visuals), "The fallback is not the villager's face");

                now.addAndGet(TimeUnit.SECONDS.toNanos(29));
                assertEquals(fallback, DynamicSkinCache.getOrCreateStitchedSkin(visuals));
                assertNull(DynamicSkinCache.getOrCreateCroppedFace(visuals));
                assertEquals(1, textures.attempts, "Drawing again during cooldown must not retry the upload");

                now.addAndGet(TimeUnit.SECONDS.toNanos(1));
                var recovered = DynamicSkinCache.getOrCreateStitchedSkin(visuals);
                assertNotEquals(fallback, recovered, "The next request after cooldown should recover without a reload");
                assertInstanceOf(DynamicTexture.class, GeneratedTextures.registered(textures, recovered));
                var face = DynamicSkinCache.getOrCreateCroppedFace(visuals);
                assertNotNull(face);
                var cropped = assertInstanceOf(DynamicTexture.class, GeneratedTextures.registered(textures, face));
                assertEquals(0xFF123456, cropped.getPixels().getPixel(0, 0));
                assertEquals(recovered, DynamicSkinCache.getOrCreateStitchedSkin(visuals));
                assertEquals(2, textures.attempts);
            } finally {
                DynamicSkinCache.invalidateSourceTexture(source);
            }
        } finally {
            Util.setTimeSource(clock);
            field(Minecraft.class, "instance").set(null, previous);
        }
    }

    @Test
    void rebakingTheSameOutfitWaitsForThePreviousRenderToRetire() throws Exception {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var previous = Minecraft.getInstance();
        int sourceId = uniqueTestId();
        var source = Identifier.fromNamespaceAndPath("immersive_library", Integer.toString(sourceId));
        var bake = DynamicSkinCache.class.getDeclaredMethod("getBakedPlayerSkin",
                Minecraft.class, AbstractClientPlayer.class, VillagerVisuals.class);
        bake.setAccessible(true);
        try (var textures = new TestTextureManager()) {
            var client = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(client, Thread.currentThread());
            field(Minecraft.class, "textureManager").set(client, textures);
            field(Minecraft.class, "instance").set(null, client);
            client.level = allocate(ClientLevel.class);
            var player = allocate(RemotePlayer.class);
            field(ClientLevel.class, "players").set(client.level, List.of(player));
            SkinCache.cachedVersions.put(sourceId, 1);
            SkinCache.loadedVersions.put(sourceId, 1);
            SkinCache.textureIdentifiers.put(sourceId, source);
            textures.register(source, new DynamicTexture(source::toString, NativeImage.read(createSolidPng(0xFFFFFFFF))));
            var appearance = slimAppearance(source, null, 0xFF112233);
            try {
                GeneratedTextures.beginFrame();
                var first = (DynamicSkinCache.PlayerBodySkin) bake.invoke(null, client, player, appearance);
                assertNotNull(first);
                var pixels = GeneratedTextures.registered(textures, first.texture());
                assertNotNull(pixels);
                DynamicSkinCache.invalidateSourceTexture(source);
                var inFlight = (DynamicSkinCache.PlayerBodySkin) bake.invoke(null, client, player, appearance);
                assertNotEquals(first.texture(), inFlight.texture());
                assertSame(pixels, GeneratedTextures.registered(textures, first.texture()));
                GeneratedTextures.endFrame(textures);
                assertNull(GeneratedTextures.registered(textures, first.texture()));
                assertNotNull(GeneratedTextures.registered(textures, inFlight.texture()));
                DynamicSkinCache.clear();
                assertEquals(first, bake.invoke(null, client, player, appearance));
                assertNotEquals(first, bake.invoke(null, client, player, slimAppearance(source, null, 0xFF445566)));
            } finally {
                DynamicSkinCache.clear();
                GeneratedTextures.endFrame(textures);
            }
        } finally {
            field(Minecraft.class, "instance").set(null, previous);
            cleanup(sourceId);
        }
    }

    @Test
    void portraitWorkerDoesNotReadLiveVillagerData() throws Exception {
        var previous = Minecraft.getInstance();
        var client = allocate(Minecraft.class);
        field(Minecraft.class, "gameThread").set(client, Thread.currentThread());
        field(Minecraft.class, "instance").set(null, client);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var villager = allocate(net.conczin.mca.entity.VillagerEntityMCA.class);
            assertNull(worker.submit(() -> DynamicSkinCache.getOrCreateCroppedFace(villager)).get(5, TimeUnit.SECONDS));
        } finally {
            field(Minecraft.class, "instance").set(null, previous);
        }
    }

    private static VillagerVisuals slimAppearance(Identifier skin, Identifier clothing, int dye) {
        return new VillagerVisuals("male", false, false, 0,
                new VillagerVisuals.Dimensions(1, 1, 0, 1), 1, 1, false, false, false,
                0, 0, 0, 0, 0, null, skin.toString(), "", "", "", "", "", dye, 0,
                clothing == null ? "" : clothing.toString(), 0, 0, 0, false, false, true, false);
    }

    @Test
    void slimConversionUsesRegisteredSourceRatherThanUnpublishedDiskVersion() throws Exception {
        int id = uniqueTestId();
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TestTextureManager();
        Identifier source = Identifier.fromNamespaceAndPath("immersive_library", Integer.toString(id));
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
            source = SkinCache.getTextureIdentifier(first.lite());

            Content replacement = pngContent(id, 2, 0xFF445566);
            SkinCache.store(replacement);
            // A render request can already hold the source identifier when the disk update occurs.
            DynamicTexture wide = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(source));
            assertEquals(0xFF112233, wide.getPixels().getPixel(0, 0));
            try (NativeImage exported = SkinExporter.loadTexture(source)) {
                assertNotNull(exported);
                assertEquals(0xFF112233, exported.getPixel(0, 0),
                        "Exports must see the registered library version until the replacement is published");
            }
            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            Identifier slim = DynamicSkinCache.getOrCreateSlimTexture(source);
            DynamicTexture converted = assertInstanceOf(DynamicTexture.class, textureManager.getTexture(slim));
            assertEquals(0xFF112233, converted.getPixels().getPixel(0, 0),
                    "Slim conversion must use the pixels of the registered wide texture");

            SkinCache.sync(replacement.lite());
            awaitAndDrainClientTasks(clientTasks);
            Identifier retiredSource = source;
            source = SkinCache.getTextureIdentifier(replacement.lite());
            assertNotEquals(retiredSource, source);
            assertNull(GeneratedTextures.registered(textureManager, retiredSource));
            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            DynamicTexture updated = assertInstanceOf(DynamicTexture.class,
                    textureManager.getTexture(DynamicSkinCache.getOrCreateSlimTexture(source)));
            assertEquals(0xFF445566, updated.getPixels().getPixel(0, 0));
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
        Identifier source = Identifier.fromNamespaceAndPath("immersive_library", Integer.toString(id));
        Path png = SkinCache.CACHE_DIR.resolve(id + ".png");
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TestTextureManager();
        try {
            SkinCache.writeAtomic(png, createSolidPng(0xFF123456));
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);

            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source));
            awaitAndDrainClientTasks(clientTasks);
            textureManager.register(source, new DynamicTexture(() -> "test skin", NativeImage.read(createSolidPng(0xFF123456))));

            // Advance the retry deadline without sleeping for the production cooldown.
            @SuppressWarnings("unchecked")
            Map<Identifier, Long> failures = (Map<Identifier, Long>) field(
                    Class.forName("net.conczin.mca.client.render.SlimTextureCache"), "RETRY_AFTER").get(null);
            failures.put(source, System.nanoTime() - 1);

            Identifier pending = DynamicSkinCache.getOrCreateSlimTexture(source);
            awaitClientTasks(clientTasks);
            assertNull(pending, "A wide texture must not be advertised as a ready slim texture");
            assertNull(DynamicSkinCache.getOrCreateSlimTexture(source),
                    "A decoded texture is not ready until client-thread registration");

            drain(clientTasks);
            Identifier slim = DynamicSkinCache.getOrCreateSlimTexture(source);
            assertNotNull(slim);
            assertNotEquals(source, slim, "The converted texture should be cached after registration");
            assertInstanceOf(DynamicTexture.class, textureManager.getTexture(slim));
            DynamicTexture registered = (DynamicTexture) textureManager.getTexture(slim);
            assertEquals(0xFF123456, registered.getPixels().getPixel(0, 0));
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
        Identifier source = Identifier.fromNamespaceAndPath("immersive_library", Integer.toString(id));
        Path png = SkinCache.CACHE_DIR.resolve(id + ".png");
        Minecraft formerMinecraft = (Minecraft) field(Minecraft.class, "instance").get(null);
        Queue<Runnable> clientTasks = new ConcurrentLinkedQueue<>();
        TextureManager textureManager = new TestTextureManager();
        try {
            SkinCache.writeAtomic(png, createSolidPng(0xFF123456));
            Minecraft minecraft = allocate(Minecraft.class);
            field(Minecraft.class, "gameThread").set(minecraft, Thread.currentThread());
            field(BlockableEventLoop.class, "pendingRunnables").set(minecraft, clientTasks);
            field(Minecraft.class, "textureManager").set(minecraft, textureManager);
            field(Minecraft.class, "instance").set(null, minecraft);
            textureManager.register(source, new DynamicTexture(() -> "test skin", NativeImage.read(createSolidPng(0xFF123456))));

            Identifier pending = DynamicSkinCache.getOrCreateSlimTexture(source);
            awaitClientTasks(clientTasks);
            assertNull(pending);
            Runnable staleCompletion = clientTasks.remove();
            NativeImage staleImage = capturedImage(staleCompletion);
            DynamicSkinCache.invalidateSourceTexture(source);
            staleCompletion.run();
            assertThrows(IllegalStateException.class, () -> staleImage.getPixel(0, 0),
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
            Identifier newerTexture = Identifier.fromNamespaceAndPath("mca", "version_test");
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
        byte[] payloadA = ("{\"title\":\"alpha-Å¼Ã³Å‚Ä‡\",\"pad\":\"" + "a".repeat(2048) + "\"}").getBytes(StandardCharsets.UTF_8);
        byte[] payloadB = ("{\"title\":\"beta-Ã¼mlaut\",\"pad\":\"" + "b".repeat(4096) + "\"}").getBytes(StandardCharsets.UTF_8);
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
        TextureManager textureManager = new TestTextureManager();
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
            Identifier source = SkinCache.getTextureIdentifier(first.lite());

            Files.delete(blocked);
            Files.createDirectory(blocked);
            Files.createFile(sentinel);
            Content replacement = pngContent(id, 2, 0xFF445566);
            SkinCache.store(replacement);
            assertEquals(source, SkinCache.getTextureIdentifier(replacement.lite()));
            assertEquals(0xFF112233, SkinCache.getImage(replacement.lite()).orElseThrow().getPixel(0, 0));
            assertEquals(1, SkinCache.getMeta(replacement.lite()).orElseThrow().getTemperature());

            Files.delete(sentinel);
            Files.delete(blocked);
            SkinCache.store(replacement);
            SkinCache.sync(replacement.lite());
            awaitAndDrainClientTasks(clientTasks);
            assertEquals(0xFF445566, SkinCache.getImage(replacement.lite()).orElseThrow().getPixel(0, 0));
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
        TextureManager textureManager = new TestTextureManager();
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
            assertEquals(0xFF112233, firstPixels.getPixel(0, 0));

            Content v2 = pngContent(id, 2, 0xFF445566);
            SkinCache.store(v2);
            LiteContent v2Lite = v2.lite();
            SkinCache.sync(v2Lite);
            awaitAndDrainClientTasks(clientTasks);

            assertThrows(IllegalStateException.class, () -> firstPixels.getPixel(0, 0),
                    "Replacing a DynamicTexture closes its previous NativeImage");

            NativeImage livePixels = SkinCache.getImage(v2Lite).orElseThrow();
            assertEquals(0xFF445566, livePixels.getPixel(0, 0));
            try (Workspace workspace = new Workspace(livePixels, SkinCache.getMeta(v2Lite).orElseThrow(), v2Lite)) {
                assertEquals(0xFF445566, workspace.currentImage.getPixel(0, 0));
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
        TextureManager textureManager = new TestTextureManager();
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
            Identifier identifier = SkinCache.getTextureIdentifier(v1.lite());
            var registeredTexture = textureManager.getTexture(identifier);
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
                    () -> assertSame(registeredTexture, textureManager.getTexture(identifier),
                            "An obsolete completion must leave the texture manager entry alone"),
                    () -> assertEquals(0xFF112233, firstPixels.getPixel(0, 0)),
                    () -> assertThrows(IllegalStateException.class, () -> stalePixels.getPixel(0, 0),
                            "An obsolete completion must free its unregistered image"));

            SkinCache.sync(v3.lite());
            awaitAndDrainClientTasks(clientTasks);
            assertEquals(0xFF778899, SkinCache.getImage(v3.lite()).orElseThrow().getPixel(0, 0));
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
        TestTextureManager textureManager = new TestTextureManager();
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
            var registrations = Map.copyOf(textureManager.mca$getRegisteredTextures());
            invalidatedRegistration.run();

            assertAll(
                    () -> assertEquals(registrations, textureManager.mca$getRegisteredTextures(),
                            "Cancelled decode must not change texture registrations"),
                    () -> assertFalse(SkinCache.isLoaded(id)),
                    () -> assertNull(SkinCache.metas.get(id)),
                    () -> assertThrows(IllegalStateException.class, () -> invalidatedPixels.getPixel(0, 0)),
                    () -> assertTrue(SkinCache.loading.containsKey(id), "Cancellation must leave the replacement load active"));

            awaitAndDrainClientTasks(clientTasks);
            assertEquals(0xFF445566, SkinCache.getImage(repaired.lite()).orElseThrow().getPixel(0, 0));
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
            Gui gui = allocate(Gui.class);
            field(Minecraft.class, "gui").set(minecraft, gui);
            field(Minecraft.class, "instance").set(null, minecraft);

            DropTestScreen dropScreen = allocate(DropTestScreen.class);
            initializeRequestEpoch(dropScreen);
            field(SkinLibraryScreen.class, "page").set(dropScreen, SkinLibraryScreen.Page.EDITOR_PREPARE);
            field(Gui.class, "screen").set(gui, dropScreen);

            dropScreen.onFilesDrop(List.of(localSkin));
            // If decoding finished early, Minecraft can run the completion inline on this thread.
            if (dropScreen.navigatedPage == null) {
                awaitAndDrainClientTasks(clientTasks);
            }

            importedWorkspace = (Workspace) field(SkinLibraryScreen.class, "workspace").get(dropScreen);
            assertNotNull(importedWorkspace, "onFilesDrop must load valid 64x64 Path directly into workspace");
            assertEquals(0xFFABCDEF, importedWorkspace.currentImage.getPixel(0, 0));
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
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, pixelColor);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", bytes)) {
            throw new IOException("No PNG image writer available");
        }
        return bytes.toByteArray();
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

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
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
    private static class TestTextureManager extends TextureManager implements TextureManagerAccessor {
        TestTextureManager() {
            super(null);
        }

        @Override
        @SuppressWarnings("unchecked")
        public Map<Identifier, AbstractTexture> mca$getRegisteredTextures() {
            try {
                return (Map<Identifier, AbstractTexture>) field(TextureManager.class, "byPath").get(this);
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError(exception);
            }
        }
    }

}
