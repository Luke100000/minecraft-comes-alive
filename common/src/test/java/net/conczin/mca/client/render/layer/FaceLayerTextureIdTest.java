package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.FamilyTreeTestSupport;

import net.conczin.mca.client.resources.EyeTextureLayers;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.TimeSource;
import net.minecraft.util.Util;
import net.conczin.mca.resources.EyeDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;


import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaceLayerTextureIdTest {
    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "blink",
            "female/0", "female/11", "male/0", "male/11"})
    void bundledEyeMasksPreserveEveryVisiblePixel(String style) throws IOException {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var id = Identifier.parse("mca:skins/face/normal/" + style + ".png");
        var definition = new EyeDefinition(id, null, 1, Map.of());
        try (var stream = getClass().getResourceAsStream("/assets/mca/" + id.getPath());
             var image = NativeImage.read(java.util.Objects.requireNonNull(stream));
             var textures = new TestTextures()) {
            var bounds = EyeTextureLayers.findBounds(image);
            int split = bounds.minX() + bounds.width() / 2;
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image, bounds, textures);
            int right = 0xFF985623;
            for (int left : new int[]{right, 0xFF123456, right}) {
                int[] actual = new int[image.getWidth() * image.getHeight()];
                FaceLayer.DrawTone draw = (texture, tint) -> {
                    var mask = textures.pixels(texture);
                    for (int y = 0; y < image.getHeight(); y++) {
                        for (int x = 0; x < image.getWidth(); x++) {
                            int pixel = mask.getPixel(x, y);
                            if ((pixel >>> 24) == 0) continue;
                            int index = y * image.getWidth() + x;
                            assertEquals(0, actual[index], "Masks must not overlap");
                            actual[index] = ARGB.multiply(pixel, tint);
                        }
                    }
                };
                layers.renderTones(definition, left, right, 0.65F, draw);
                if (layers.fixed() != null) draw.draw(layers.fixed(), 0xFFFFFFFF);
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        var decoded = EyeTextureLayers.decodePixel(image.getPixel(x, y));
                        int expected = decoded == null ? 0 : decoded.pixel();
                        if (decoded != null && decoded.kind() == EyeTextureLayers.PixelKind.TINT) {
                            var tones = EyeTextureLayers.resolveTones(definition, x >= split ? left : right, 0.65F);
                            expected = ARGB.multiply(expected, switch (decoded.tone()) {
                                case SHADOW -> tones.shadow();
                                case PRIMARY -> tones.primary();
                                case HIGHLIGHT -> tones.highlight();
                            });
                        }
                        assertEquals(expected, actual[y * image.getWidth() + x]);
                    }
                }
            }
            layers.release();
        }
    }

    @Test
    void splitOnlyDifferentlyTintedMasksAndReleaseBothHalves() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var id = Identifier.parse("test:eyes.png");
        var key = new FaceLayer.EyeLayerKey(id, 0);
        var full = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.FULL, 0);
        var left = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.LEFT, 0);
        var right = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.RIGHT, 0);
        var highlight = FaceLayer.eyeTextureId(id, "highlight", EyeTextureLayers.Side.FULL, 0);
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0, 0xFF112233, 0xFFFFFFFF),
                2, new EyeDefinition.Tones(0, 0xFF445566, 0xFFFFFFFF)));
        try (var textures = new TestTextures(); var image = new NativeImage(8, 2, true)) {
            for (int x : new int[]{1, 6}) {
                image.setPixel(x, 0, 0xFE00FF00);
                image.setPixel(x, 1, 0xFE0000FF); // NativeImage uses ARGB: blue marks highlights.
            }
            var layers = FaceLayer.generateLayers(key, image, EyeTextureLayers.findBounds(image), textures);
            Map<Identifier, Integer> draws = new LinkedHashMap<>();
            layers.renderTones(definition, 1, 1, 0.5F, draws::put);
            assertEquals(Map.of(full, 0xFF112233, highlight, 0xFFFFFFFF), draws);
            assertNull(textures.pixels(left));
            assertNull(textures.pixels(right));
            assertNull(textures.pixels(FaceLayer.eyeTextureId(id, "shadow", EyeTextureLayers.Side.FULL, 0)));

            draws.clear();
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(left, 0xFF112233, right, 0xFF445566, highlight, 0xFFFFFFFF), draws);
            NativeImage leftPixels = textures.pixels(left);
            NativeImage rightPixels = textures.pixels(right);
            assertEquals(0xFFFFFFFF, leftPixels.getPixel(6, 0));
            assertEquals(0, leftPixels.getPixel(1, 0));
            assertEquals(0xFFFFFFFF, rightPixels.getPixel(1, 0));
            assertEquals(0, rightPixels.getPixel(6, 0));
            assertNotNull(textures.pixels(full));
            layers.release();
            for (var texture : new Identifier[]{full, left, right, highlight}) {
                assertNull(textures.pixels(texture));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedHalfUploadKeepsBothEyesVisibleUntilSplitCanRetry(boolean rejectRight) throws ReflectiveOperationException {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var id = Identifier.parse("test:retry_eyes.png");
        var full = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.FULL, 0);
        var left = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.LEFT, 0);
        var right = FaceLayer.eyeTextureId(id, "primary", EyeTextureLayers.Side.RIGHT, 0);
        var rejected = rejectRight ? right : left;
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0, 0xFF112233, 0),
                2, new EyeDefinition.Tones(0, 0xFF445566, 0)));
        var clock = currentClock();
        var now = new AtomicLong(Util.getNanos());
        try (var textures = new TestTextures() {
            int attempts;

            @Override
            public Identifier register(Identifier textureId, NativeImage texture) {
                if (rejected.equals(textureId) && ++attempts == 1) {
                    texture.close(); // The store owns the pixels even on failure.
                    throw new IllegalStateException("Eye mask upload rejected");
                }
                return super.register(textureId, texture);
            }
        }; var image = new NativeImage(8, 2, true)) {
            Util.setTimeSource(now::get);
            image.setPixel(1, 0, 0xFE00FF00);
            image.setPixel(6, 0, 0xFE00FF00);
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image,
                    EyeTextureLayers.findBounds(image), textures);
            Map<Identifier, Integer> draws = new LinkedHashMap<>();
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(full, 0xFF445566), draws);
            assertNull(textures.pixels(left));
            assertNull(textures.pixels(right));

            draws.clear();
            now.addAndGet(TimeUnit.SECONDS.toNanos(29));
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(full, 0xFF445566), draws);
            assertEquals(1, textures.attempts, "Rendering during cooldown must not retry the failed upload");

            draws.clear();
            now.addAndGet(TimeUnit.SECONDS.toNanos(1));
            layers.renderTones(definition, 1, 2, 0.5F, draws::put);
            assertEquals(Map.of(left, 0xFF112233, right, 0xFF445566), draws);
            assertEquals(2, textures.attempts);
            layers.release();
            for (var texture : new Identifier[]{full, left, right}) {
                assertNull(textures.pixels(texture));
            }
        } finally {
            Util.setTimeSource(clock);
        }
    }

    @Test
    void generatedLayersDoNotCollideWhenEyePathsContainUnderscores() {
        Identifier first = Identifier.fromNamespaceAndPath("addon", "skins/face/a_b/c.png");
        Identifier second = Identifier.fromNamespaceAndPath("addon", "skins/face/a/b_c.png");

        assertNotEquals(
                FaceLayer.eyeTextureId(first, "primary", EyeTextureLayers.Side.FULL, 0),
                FaceLayer.eyeTextureId(second, "primary", EyeTextureLayers.Side.FULL, 0)
        );
    }

    @Test
    void generatedLayersKeepNamespaceAndPathBoundariesDistinct() {
        Identifier first = Identifier.fromNamespaceAndPath("a_b", "c/d.png");
        Identifier second = Identifier.fromNamespaceAndPath("a", "b_c/d.png");

        assertNotEquals(
                FaceLayer.eyeTextureId(first, "shadow", EyeTextureLayers.Side.LEFT, 0),
                FaceLayer.eyeTextureId(second, "shadow", EyeTextureLayers.Side.LEFT, 0)
        );
    }

    @Test
    void neutralEyeHeightVariantsHaveDistinctTextureIds() {
        Identifier eye = Identifier.parse("mca:skins/face/normal/2.png");
        assertEquals(4, IntStream.rangeClosed(-2, 1)
                .mapToObj(height -> FaceLayer.eyeTextureId(eye, "primary", EyeTextureLayers.Side.FULL, height))
                .distinct().count());
    }

    @Test
    void staticEyesDrawOnceWithUnchangedPixelsAndReuseThePalette() {
        var id = Identifier.parse("test:composed_eyes.png");
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0xFF102030, 0xFF405060, 0xFF708090),
                2, new EyeDefinition.Tones(0xFF203040, 0xFF506070, 0xFF8090A0)));
        try (var textures = new TestTextures(); var image = faceImage()) {
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image, EyeTextureLayers.findBounds(image), textures);
            try {
                for (int left : new int[]{1, 2}) {
                    int[] expected = new int[16];
                    layers.renderTones(definition, left, 1, 0.5F,
                            (texture, tint) -> drawPixels(expected, textures.pixels(texture), tint));
                    if (layers.fixed() != null) drawPixels(expected, textures.pixels(layers.fixed()), 0xFFFFFFFF);
                    var first = new LinkedHashMap<Identifier, Integer>();
                    FaceLayer.drawEyes(definition, layers, left, 1, 0.5F, false, first::put);
                    assertEquals(1, first.size());
                    var entry = first.firstEntry();
                    int[] actual = new int[16];
                    drawPixels(actual, textures.pixels(entry.getKey()), entry.getValue());
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual);
                    var second = new LinkedHashMap<Identifier, Integer>();
                    FaceLayer.drawEyes(definition, layers, left, 1, 0.5F, false, second::put);
                    assertEquals(first, second);
                }
            } finally {
                layers.release();
            }
        }
    }

    @Test
    void eyeCacheBoundsQueuedPalettesAndKeepsEvictedSubmissionsThroughTheFrame() {
        var id = Identifier.parse("test:palette_bound.png");
        var definition = new EyeDefinition(id, null, 1, Map.of());
        try (var textures = new DeferredTestTextures(); var image = faceImage()) {
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image, EyeTextureLayers.findBounds(image), textures);
            var submitted = new HashSet<Identifier>();
            try {
                for (int color = 0; color < 700; color++) {
                    FaceLayer.drawEyes(definition, layers, 0xFF000000 | color, 0xFF000000 | color, 0.5F, false,
                            (texture, tint) -> {
                                if (texture.getPath().contains("/composed/")) submitted.add(texture);
                            });
                }
                assertTrue(submitted.size() > 256 && submitted.size() <= 512);
                assertTrue(submitted.stream().allMatch(key -> textures.pixels(key) != null));
                textures.finishFrame();
                assertTrue(submitted.stream().filter(key -> textures.pixels(key) != null).count() <= 256);
            } finally {
                layers.release();
                textures.finishFrame();
            }
        }
    }

    @Test
    void failedCompositionFallsBackUntilRetryAndRainbowKeepsSeparatePasses() throws ReflectiveOperationException {
        var id = Identifier.parse("test:composition_retry.png");
        var definition = new EyeDefinition(id, null, 1, Map.of());
        var clock = currentClock();
        var now = new AtomicLong(Util.getNanos());
        try (var textures = new TestTextures() {
            int attempts;

            @Override
            public Identifier register(Identifier base, NativeImage pixels) {
                if (base.getPath().contains("/composed/") && ++attempts == 1) {
                    pixels.close();
                    throw new IllegalStateException("Reject first composition");
                }
                return super.register(base, pixels);
            }
        }; var image = faceImage()) {
            Util.setTimeSource(now::get);
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image, EyeTextureLayers.findBounds(image), textures);
            try {
                var draws = new LinkedHashMap<Identifier, Integer>();
                FaceLayer.drawEyes(definition, layers, 1, 1, 0.5F, true, draws::put);
                assertTrue(draws.size() > 1);
                assertEquals(0, textures.attempts);
                draws.clear();
                FaceLayer.drawEyes(definition, layers, 1, 1, 0.5F, false, draws::put);
                assertTrue(draws.size() > 1);
                now.addAndGet(TimeUnit.SECONDS.toNanos(29));
                FaceLayer.drawEyes(definition, layers, 1, 1, 0.5F, false, draws::put);
                assertEquals(1, textures.attempts);
                draws.clear();
                now.addAndGet(TimeUnit.SECONDS.toNanos(1));
                FaceLayer.drawEyes(definition, layers, 1, 1, 0.5F, false, draws::put);
                assertEquals(2, textures.attempts);
                assertEquals(1, draws.size());
            } finally {
                layers.release();
            }
        } finally {
            Util.setTimeSource(clock);
        }
    }

    private static TimeSource.NanoTimeSource currentClock() throws ReflectiveOperationException {
        // timeSource() returns a forwarding lambda, not the clock that must be restored.
        var clockField = Util.class.getDeclaredField("timeSource");
        clockField.setAccessible(true);
        return (TimeSource.NanoTimeSource) clockField.get(null);
    }

    @Test
    void separateEyeRenderingKeepsDistinctIrisColoursAndFixedArtwork() {
        FamilyTreeTestSupport.bootstrapMinecraft();
        var id = Identifier.parse("test:custom_eyes.png");
        var definition = new EyeDefinition(id, null, 1, Map.of(
                1, new EyeDefinition.Tones(0, 0xFF112233, 0xFFFFFFFF),
                2, new EyeDefinition.Tones(0, 0xFF445566, 0xFFFFFFFF)));
        try (var textures = new TestTextures(); var image = new NativeImage(8, 2, true)) {
            image.setPixel(0, 0, 0xFFFFFFFF);
            image.setPixel(1, 0, 0xFE00FF00);
            image.setPixel(6, 0, 0xFE00FF00);
            var layers = FaceLayer.generateLayers(new FaceLayer.EyeLayerKey(id, 0), image,
                    EyeTextureLayers.findBounds(image), textures);
            try {
                var iris = new java.util.HashSet<Integer>();
                var fixed = new java.util.ArrayList<Identifier>();
                FaceLayer.drawEyes(definition, layers, 2, 1, 0.5F, true,
                        (FaceLayer.DrawEyePass) (texture, tint, pass) -> {
                            switch (pass) {
                                case IRIS -> iris.add(tint);
                                case FIXED -> fixed.add(texture);
                                case COMPOSED -> throw new AssertionError("Separate iris rendering must not compose the fixed artwork");
                            }
                        });
                assertEquals(java.util.Set.of(0xFF112233, 0xFF445566), iris);
                assertEquals(java.util.List.of(layers.fixed()), fixed);
            } finally {
                layers.release();
            }
        }
    }

    private static NativeImage faceImage() {
        var image = new NativeImage(8, 2, true);
        image.setPixel(0, 0, 0xFFFFFFFF);
        image.setPixel(1, 0, 0xFE00FF00);
        image.setPixel(6, 0, 0xFE00FF00);
        image.setPixel(1, 1, 0xFE0000FF);
        image.setPixel(6, 1, 0xFE0000FF);
        return image;
    }

    private static void drawPixels(int[] result, NativeImage image, int tint) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getPixel(x, y);
                if ((pixel >>> 24) != 0) result[y * image.getWidth() + x] = ARGB.multiply(pixel, tint);
            }
        }
    }

    private static final class DeferredTestTextures extends TestTextures {
        private final ArrayList<Identifier> pending = new ArrayList<>();

        @Override
        public void retire(Identifier id) {
            pending.add(id);
        }

        void finishFrame() {
            pending.forEach(super::retire);
            pending.clear();
        }
    }

    private static class TestTextures implements FaceLayer.TextureStore, AutoCloseable {
        private long generation;
        private final Map<Identifier, NativeImage> images = new LinkedHashMap<>();

        @Override
        public Identifier register(Identifier base, NativeImage pixels) {
            if (base.getPath().contains("/composed/")) base = base.withSuffix("/" + generation++);
            assertNull(images.putIfAbsent(base, pixels), "Texture registered twice: " + base);
            return base;
        }

        @Override
        public NativeImage pixels(Identifier id) {
            return images.get(id);
        }

        @Override
        public void retire(Identifier id) {
            images.remove(id).close();
        }

        @Override
        public void close() {
            images.values().forEach(NativeImage::close);
            images.clear();
        }
    }
}
