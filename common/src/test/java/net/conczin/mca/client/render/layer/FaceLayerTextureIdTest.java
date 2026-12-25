package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.resources.EyeDefinition;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.thread.BlockableEventLoop;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sun.misc.Unsafe;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class FaceLayerTextureIdTest {
    private static DynamicTexture missingTexture;

    @BeforeAll
    static void bootstrapTextures() throws ReflectiveOperationException {
        FamilyTreeTestSupport.bootstrapMinecraft();
        // Vanilla release() compares against this singleton, which otherwise needs a live client on first use.
        var field = MissingTextureAtlasSprite.class.getDeclaredField("missingTexture");
        field.setAccessible(true);
        if (field.get(null) == null) {
            missingTexture = new DynamicTexture(new NativeImage(1, 1, true));
            field.set(null, missingTexture);
        }
    }

    @AfterAll
    static void restoreTextures() throws ReflectiveOperationException {
        if (missingTexture == null) return;
        var field = MissingTextureAtlasSprite.class.getDeclaredField("missingTexture");
        field.setAccessible(true);
        field.set(null, null);
        missingTexture.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "blink",
            "female/0", "female/11", "male/0", "male/11"})
    void bundledEyeMasksPreserveEveryVisiblePixel(String style) throws IOException {
        var id = ResourceLocation.parse("mca:skins/face/normal/" + style + ".png");
        var definition = new EyeDefinition(id, null, 1, Map.of());
        try (var stream = getClass().getResourceAsStream("/assets/mca/" + id.getPath());
             var image = NativeImage.read(java.util.Objects.requireNonNull(stream));
             var textures = new TextureManager(null)) {
            var bounds = EyeTextureLayers.findBounds(image);
            int split = bounds.minX() + bounds.width() / 2;
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image, bounds, textures);
            int right = 0xFF985623;
            for (int left : new int[]{right, 0xFF123456, right}) {
                int[] actual = new int[image.getWidth() * image.getHeight()];
                FaceLayer.DrawTone draw = (texture, tint) -> {
                    var mask = ((DynamicTexture) textures.getTexture(texture)).getPixels();
                    for (int y = 0; y < image.getHeight(); y++) {
                        for (int x = 0; x < image.getWidth(); x++) {
                            int pixel = mask.getPixelRGBA(x, y);
                            if ((pixel >>> 24) == 0) continue;
                            int index = y * image.getWidth() + x;
                            assertEquals(0, actual[index], "Masks must not overlap");
                            actual[index] = EyeTextureLayers.multiplyPixel(pixel, tint);
                        }
                    }
                };
                layers.renderTones(definition, left, right, 0.65F, draw);
                if (layers.fixed() != null) draw.draw(layers.fixed(), 0xFFFFFFFF);
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        var decoded = EyeTextureLayers.decodePixel(image.getPixelRGBA(x, y));
                        int expected = decoded == null ? 0 : decoded.pixel();
                        if (decoded != null && decoded.kind() == EyeTextureLayers.PixelKind.TINT) {
                            var tones = EyeTextureLayers.resolveTones(definition, x >= split ? left : right, 0.65F);
                            expected = EyeTextureLayers.multiplyPixel(expected, switch (decoded.tone()) {
                                case SHADOW -> tones.shadow();
                                case PRIMARY -> tones.primary();
                                case HIGHLIGHT -> tones.highlight();
                            });
                        }
                        assertEquals(expected, actual[y * image.getWidth() + x]);
                    }
                }
            }
            layers.release(textures);
        }
    }

    @Test
    void splitOnlyDifferentlyTintedMasksAndReleaseBothHalves() {
        var id = ResourceLocation.parse("test:eyes.png");
        var key = new FaceLayer.EyeLayerKey(id, 0);
        var full = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.FULL, 0);
        var left = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.LEFT, 0);
        var right = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.RIGHT, 0);
        var highlight = FaceLayer.eyeTextureId(id, "highlight", EyeTextureLayers.Side.FULL, 0);
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0, 0xFF112233, 0xFFFFFFFF),
                2, new EyeDefinition.Tones(0, 0xFF445566, 0xFFFFFFFF)));
        try (var textures = new TextureManager(null); var image = new NativeImage(8, 2, true)) {
            for (int x : new int[]{1, 6}) {
                image.setPixelRGBA(x, 0, 0xFE00FF00);
                image.setPixelRGBA(x, 1, 0xFEFF0000);
            }
            var layers = FaceLayer.generateLayers(key, image, EyeTextureLayers.findBounds(image), textures);
            Map<ResourceLocation, Integer> draws = new LinkedHashMap<>();
            layers.renderTones(definition, 1, 1, 0.5F, draws::put);
            assertEquals(Map.of(full, 0xFF112233, highlight, 0xFFFFFFFF), draws);
            assertNull(textures.getTexture(left, null));
            assertNull(textures.getTexture(right, null));
            assertNull(textures.getTexture(FaceLayer.eyeTextureId(id, "shadow", EyeTextureLayers.Side.FULL, 0), null));

            draws.clear();
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(left, 0xFF112233, right, 0xFF445566, highlight, 0xFFFFFFFF), draws);
            NativeImage leftPixels = ((DynamicTexture) textures.getTexture(left)).getPixels();
            NativeImage rightPixels = ((DynamicTexture) textures.getTexture(right)).getPixels();
            assertEquals(0xFFFFFFFF, leftPixels.getPixelRGBA(6, 0));
            assertEquals(0, leftPixels.getPixelRGBA(1, 0));
            assertEquals(0xFFFFFFFF, rightPixels.getPixelRGBA(1, 0));
            assertEquals(0, rightPixels.getPixelRGBA(6, 0));
            assertNotNull(textures.getTexture(full, null));
            layers.release(textures);
            for (var texture : new ResourceLocation[]{full, left, right, highlight}) {
                assertNull(textures.getTexture(texture, null));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedHalfUploadKeepsBothEyesVisibleUntilSplitCanRetry(boolean rejectRight) {
        var id = ResourceLocation.parse("test:retry_eyes.png");
        var full = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.FULL, 0);
        var left = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.LEFT, 0);
        var right = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.RIGHT, 0);
        var rejected = rejectRight ? right : left;
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0, 0xFF112233, 0),
                2, new EyeDefinition.Tones(0, 0xFF445566, 0)));
        var clock = Util.timeSource;
        var now = new AtomicLong(Util.getNanos());
        try (var textures = new TextureManager(null) {
            int attempts;

            @Override
            public void register(ResourceLocation textureId, AbstractTexture texture) {
                if (rejected.equals(textureId) && ++attempts == 1) {
                    throw new IllegalStateException("Eye mask upload rejected");
                }
                super.register(textureId, texture);
            }
        }; var image = new NativeImage(8, 2, true)) {
            Util.timeSource = now::get;
            image.setPixelRGBA(1, 0, 0xFE00FF00);
            image.setPixelRGBA(6, 0, 0xFE00FF00);
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image,
                    EyeTextureLayers.findBounds(image), textures);
            Map<ResourceLocation, Integer> draws = new LinkedHashMap<>();
            assertDoesNotThrow(() -> layers.renderTones(definition, 1, 2, 0.5F, draws::put));
            assertEquals(Map.of(full, 0xFF445566), draws);
            assertNull(textures.getTexture(left, null));
            assertNull(textures.getTexture(right, null));

            draws.clear();
            now.addAndGet(TimeUnit.SECONDS.toNanos(29));
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(full, 0xFF445566), draws);
            assertEquals(1, textures.attempts, "Rendering during cooldown must not retry the failed upload");

            draws.clear();
            now.addAndGet(TimeUnit.SECONDS.toNanos(1));
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(left, 0xFF112233, right, 0xFF445566), draws);
            layers.release(textures);
            for (var texture : new ResourceLocation[]{full, left, right}) {
                assertNull(textures.getTexture(texture, null));
            }
        } finally {
            Util.timeSource = clock;
        }
    }

    @Test
    void generatedLayersDoNotCollideWhenEyePathsContainUnderscores() {
        ResourceLocation first = ResourceLocation.fromNamespaceAndPath("addon", "skins/face/a_b/c.png");
        ResourceLocation second = ResourceLocation.fromNamespaceAndPath("addon", "skins/face/a/b_c.png");

        assertNotEquals(
                FaceLayer.eyeTextureId(first, "primary", EyeTextureLayers.Side.FULL, 0),
                FaceLayer.eyeTextureId(second, "primary", EyeTextureLayers.Side.FULL, 0)
        );
    }

    @Test
    void generatedLayersKeepNamespaceAndPathBoundariesDistinct() {
        ResourceLocation first = ResourceLocation.fromNamespaceAndPath("a_b", "c/d.png");
        ResourceLocation second = ResourceLocation.fromNamespaceAndPath("a", "b_c/d.png");

        assertNotEquals(
                FaceLayer.eyeTextureId(first, "shadow", EyeTextureLayers.Side.LEFT, 0),
                FaceLayer.eyeTextureId(second, "shadow", EyeTextureLayers.Side.LEFT, 0)
        );
    }

    @Test
    void neutralEyeHeightVariantsHaveDistinctTextureIds() {
        ResourceLocation eye = ResourceLocation.parse("mca:skins/face/normal/2.png");
        assertEquals(4, IntStream.rangeClosed(-2, 1)
                .mapToObj(height -> FaceLayer.eyeTextureId(eye, "primary", EyeTextureLayers.Side.FULL, height))
                .distinct().count());
    }

    @Test
    void staticEyesRenderInSinglePassMatchingMultiPassPixelsAndReuseCachedTexture() {
        var id = ResourceLocation.parse("test:composed_eyes.png");
        var key = new FaceLayer.EyeLayerKey(id, 0);
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0xFF102030, 0xFF405060, 0xFF708090),
                2, new EyeDefinition.Tones(0xFF203040, 0xFF506070, 0xFF8090A0)));
        try (var textures = new TextureManager(null); var image = new NativeImage(8, 2, true)) {
            image.setPixelRGBA(0, 0, 0xFFFFFFFF);
            image.setPixelRGBA(1, 0, 0xFE00FF00);
            image.setPixelRGBA(6, 0, 0xFE00FF00);
            image.setPixelRGBA(1, 1, 0xFE0000FF);
            image.setPixelRGBA(6, 1, 0xFE0000FF);
            var layers = FaceLayer.generateLayers(key, image, EyeTextureLayers.findBounds(image), textures);
            for (int left : new int[]{1, 2}) {
                int[] expected = new int[image.getWidth() * image.getHeight()];
                FaceLayer.DrawTone multiPass = (texture, tint) -> {
                    var mask = ((DynamicTexture) textures.getTexture(texture)).getPixels();
                    for (int y = 0; y < image.getHeight(); y++) {
                        for (int x = 0; x < image.getWidth(); x++) {
                            int pixel = mask.getPixelRGBA(x, y);
                            if ((pixel >>> 24) == 0) continue;
                            expected[y * image.getWidth() + x] = EyeTextureLayers.multiplyPixel(pixel, tint);
                        }
                    }
                };
                layers.renderTones(definition, left, 1, 0.5F, multiPass);
                if (layers.fixed() != null) multiPass.draw(layers.fixed(), 0xFFFFFFFF);

                Map<ResourceLocation, Integer> firstDraws = new LinkedHashMap<>();
                FaceLayer.drawEyes(textures, definition, layers, left, 1, 0.5F, false, firstDraws::put);
                assertEquals(1, firstDraws.size(), "Static eyes should render in a single draw call");
                var composedEntry = firstDraws.entrySet().iterator().next();
                assertEquals(0xFFFFFFFF, composedEntry.getValue());

                NativeImage composed = ((DynamicTexture) textures.getTexture(composedEntry.getKey())).getPixels();
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        assertEquals(expected[y * image.getWidth() + x], composed.getPixelRGBA(x, y));
                    }
                }

                Map<ResourceLocation, Integer> secondDraws = new LinkedHashMap<>();
                FaceLayer.drawEyes(textures, definition, layers, left, 1, 0.5F, false, secondDraws::put);
                assertEquals(firstDraws, secondDraws, "Repeated static eye renders should reuse the cached texture");
            }
            layers.release(textures);
        }
    }

    @Test
    void composedEyeIdsStabilizeAfterEvictionsAndSurviveUntilDrawsFinish() throws Exception {
        var id = ResourceLocation.parse("test:eye_slots.png");
        var definition = new EyeDefinition(id, null, 1, Map.of());
        var instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        var previous = instance.get(null);
        var unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        var client = (Minecraft) ((Unsafe) unsafe.get(null)).allocateInstance(Minecraft.class);
        var tasks = new ConcurrentLinkedQueue<Runnable>();
        try (var textures = new TextureManager(null); var image = new NativeImage(8, 2, true)) {
            var manager = Minecraft.class.getDeclaredField("textureManager");
            manager.setAccessible(true);
            manager.set(client, textures);
            var pending = BlockableEventLoop.class.getDeclaredField("pendingRunnables");
            pending.setAccessible(true);
            pending.set(client, tasks);
            instance.set(null, client);
            image.setPixelRGBA(1, 0, 0xFE00FF00);
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image,
                    EyeTextureLayers.findBounds(image), textures);
            var generated = new HashSet<ResourceLocation>();
            for (int pass = 0; pass < 4; pass++) {
                int before = generated.size();
                for (int i = 0; i < 257; i++) {
                    int color = 0xFF000000 | i;
                    FaceLayer.drawEyes(textures, definition, layers, color, color, 0.5F, false, (texture, tint) -> {
                        assertTrue(texture.getPath().startsWith("dynamic/eye/composed/"));
                        generated.add(texture);
                    });
                    if (i % 16 == 15) while (!tasks.isEmpty()) tasks.remove().run();
                }
                if (pass == 0) assertEquals(257, generated.stream().filter(key -> textures.getTexture(key, null) != null).count(),
                        "The first draw still needs its texture until the client drains its queue");
                if (pass == 3) assertEquals(before, generated.size(), "Repeated palettes should stop minting IDs");
            }
            tasks.clear(); // Minecraft.disconnect drops pending tasks before resetting renderer data.
            MCAClient.onLogout();
            generated.forEach(texture -> assertNull(textures.getTexture(texture, null)));
            layers.release(textures);
        } finally {
            instance.set(null, previous);
        }
    }

    @Test
    void rejectedEyeUploadUsesMasksUntilCooldownEnds() {
        var id = ResourceLocation.parse("test:eye_retry.png");
        var definition = new EyeDefinition(id, null, 1, Map.of());
        var clock = Util.timeSource;
        var now = new AtomicLong(Util.getNanos());
        try (var textures = new TextureManager(null) {
            int attempts;

            @Override
            public void register(ResourceLocation textureId, AbstractTexture texture) {
                if (textureId.getPath().startsWith("dynamic/eye/composed/") && ++attempts == 1) {
                    throw new IllegalStateException("Reject composed eyes");
                }
                super.register(textureId, texture);
            }
        }; var image = new NativeImage(8, 2, true)) {
            Util.timeSource = now::get;
            image.setPixelRGBA(0, 0, 0xFFFFFFFF);
            image.setPixelRGBA(1, 0, 0xFE00FF00);
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image,
                    EyeTextureLayers.findBounds(image), textures);
            var draws = new LinkedHashMap<ResourceLocation, Integer>();
            Runnable render = () -> {
                draws.clear();
                FaceLayer.drawEyes(textures, definition, layers, 1, 1, 0.5F, false, draws::put);
            };
            render.run();
            assertEquals(2, draws.size());
            now.addAndGet(TimeUnit.SECONDS.toNanos(29));
            render.run();
            assertEquals(1, textures.attempts);
            assertEquals(2, draws.size());
            now.addAndGet(TimeUnit.SECONDS.toNanos(1));
            render.run();
            assertEquals(2, textures.attempts);
            assertEquals(1, draws.size());
            layers.release(textures);
        } finally {
            Util.timeSource = clock;
        }
    }

    @Test
    void addonColoursAndSeparateLayersKeepIrisDistinctFromFixedArtwork() {
        var appearance = (net.conczin.mca.entity.VillagerLike<?>) java.lang.reflect.Proxy.newProxyInstance(
                net.conczin.mca.entity.VillagerLike.class.getClassLoader(),
                new Class<?>[]{net.conczin.mca.entity.VillagerLike.class}, (proxy, method, args) -> {
                    throw new AssertionError("Unexpected appearance access: " + method.getName());
                });
        var defaults = new EyeRenderCustomization.Settings(1, 1, EyeRenderCustomization.Mode.AUTO, false);
        var unregister = EyeRenderCustomization.register((villager, tickDelta, current) -> {
            assertSame(appearance, villager);
            assertEquals(0.25F, tickDelta);
            assertEquals(defaults, current);
            return new EyeRenderCustomization.Settings(2, 1, EyeRenderCustomization.Mode.SEPARATE_LAYERS, true);
        });
        try {
            var settings = EyeRenderCustomization.resolve(appearance, 0.25F, defaults);
            assertTrue(settings.requiresSeparateLayers(false));
            var id = ResourceLocation.parse("test:custom_eyes.png");
            var definition = new EyeDefinition(id, null, 1, Map.of(
                    1, new EyeDefinition.Tones(0, 0xFF112233, 0xFFFFFFFF),
                    2, new EyeDefinition.Tones(0, 0xFF445566, 0xFFFFFFFF)));
            try (var textures = new TextureManager(null); var image = new NativeImage(8, 2, true)) {
                image.setPixelRGBA(0, 0, 0xFFFFFFFF);
                image.setPixelRGBA(1, 0, 0xFE00FF00);
                image.setPixelRGBA(6, 0, 0xFE00FF00);
                var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image,
                        EyeTextureLayers.findBounds(image), textures);
                try {
                    var iris = new java.util.HashSet<Integer>();
                    var fixed = new java.util.ArrayList<ResourceLocation>();
                    FaceLayer.drawEyes(textures, definition, layers, settings.leftColor(), settings.rightColor(),
                            0.5F, settings.requiresSeparateLayers(false), (FaceLayer.DrawEyePass) (texture, tint, pass) -> {
                                switch (pass) {
                                    case IRIS -> iris.add(tint);
                                    case FIXED -> fixed.add(texture);
                                    case COMPOSED -> fail("A non-rainbow customizer explicitly requested separate layers");
                                }
                            });
                    assertEquals(java.util.Set.of(0xFF112233, 0xFF445566), iris);
                    assertEquals(java.util.List.of(layers.fixed()), fixed);
                } finally {
                    layers.release(textures);
                }
            }
        } finally {
            unregister.run();
        }
        assertEquals(defaults, EyeRenderCustomization.resolve(appearance, 0.25F, defaults));
        assertFalse(defaults.requiresSeparateLayers(false));
        assertTrue(defaults.requiresSeparateLayers(true));
        assertTrue(new EyeRenderCustomization.Settings(1, 1, EyeRenderCustomization.Mode.AUTO, true)
                .requiresSeparateLayers(false));
    }
    @Test
    void glowingTraitKeepsOriginalIrisColoursAndSelectsSeparateEmissivePasses() {
        var savedTraits = new net.minecraft.nbt.CompoundTag();
        var appearance = (net.conczin.mca.entity.VillagerLike<?>) java.lang.reflect.Proxy.newProxyInstance(
                net.conczin.mca.entity.VillagerLike.class.getClassLoader(),
                new Class<?>[]{net.conczin.mca.entity.VillagerLike.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getTrackedValue")) return savedTraits;
                    throw new AssertionError("Unexpected appearance access: " + method.getName());
                });
        var traits = new net.conczin.mca.entity.ai.Traits(appearance);
        assertNull(EyeRenderCustomization.resolveForAppearance(appearance, traits, 0.0F, 2, 1));
        savedTraits.putBoolean("mca:glowing_eyes", true);
        var settings = EyeRenderCustomization.resolveForAppearance(appearance, traits, 0.0F, 2, 1);
        assertNotNull(settings);
        assertEquals(2, settings.leftColor());
        assertEquals(1, settings.rightColor());
        assertTrue(settings.emissiveIris());
        assertTrue(settings.requiresSeparateLayers(false));
        assertTrue(settings.requiresSeparateLayers(true));

        // The trait uses the same addon policy: a colour-only customizer retains native glow.
        var unregister = EyeRenderCustomization.register((villager, tickDelta, current) ->
                new EyeRenderCustomization.Settings(3, current.rightColor(), current.mode(), current.emissiveIris()));
        try {
            var customized = EyeRenderCustomization.resolveForAppearance(appearance, traits, 0.0F, 2, 1);
            assertNotNull(customized);
            assertEquals(3, customized.leftColor());
            assertEquals(1, customized.rightColor());
            assertTrue(customized.emissiveIris());
        } finally {
            unregister.run();
        }
        savedTraits.remove("mca:glowing_eyes");
        assertNull(EyeRenderCustomization.resolveForAppearance(appearance, traits, 0.0F, 2, 1));
    }
    @Test
    void rainbowEyesKeepMultiPassRenderingInsteadOfCachingPerFrameTextures() {
        var id = ResourceLocation.parse("test:rainbow_eyes.png");
        var key = new FaceLayer.EyeLayerKey(id, 0);
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0xFF102030, 0xFF405060, 0xFF708090)));
        try (var textures = new TextureManager(null); var image = new NativeImage(8, 2, true)) {
            image.setPixelRGBA(0, 0, 0xFFFFFFFF);
            image.setPixelRGBA(1, 0, 0xFE00FF00);
            image.setPixelRGBA(6, 0, 0xFE00FF00);
            var layers = FaceLayer.generateLayers(key, image, EyeTextureLayers.findBounds(image), textures);
            Map<ResourceLocation, Integer> draws = new LinkedHashMap<>();
            FaceLayer.drawEyes(textures, definition, layers, 1, 1, 0.5F, true, draws::put);
            assertEquals(2, draws.size(), "Rainbow eyes should stay multi-pass without uploading per-frame textures");
            layers.release(textures);
        }
    }
}
