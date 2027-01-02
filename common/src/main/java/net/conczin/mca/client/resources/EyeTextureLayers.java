package net.conczin.mca.client.resources;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.render.RainbowColor;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.EyeStyles;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class EyeTextureLayers {
    public static final Identifier BLINK_TEXTURE = EyeStyles.CLOSED_EYES;
    private static final int NATURAL_DYE = 0xFFFFFFFF;
    private static final int IRIS_MARKER_ALPHA = 254;
    private static final Map<Identifier, HeightRange> HEIGHT_RANGES = new ConcurrentHashMap<>();
    private static final Map<Identifier, Boolean> TEXTURE_EXISTS = new ConcurrentHashMap<>();
    private static final Map<Identifier, Identifier> HETEROCHROMIA_IMAGES = new ConcurrentHashMap<>();

    private EyeTextureLayers() {
    }

    public static boolean shouldRenderBlink(Identifier style, int time, boolean sleeping, boolean dying) {
        return !EyeStyles.CLOSED_EYES.equals(style) && (time % 50 == 1 || time % 57 == 1 || sleeping || dying);
    }

    public static Identifier resolveTexture(VillagerLike<?> villager) {
        var client = Minecraft.getInstance();
        if (client == null) {
            return ClientAppearanceCatalog.resolveEye(villager.getEyeTexture(), villager.getGenetics().getGender());
        }
        var player = client.player;
        return ClientAppearanceCatalog.resolveEyeForRendering(
                villager.getEyeTexture(), villager.getGenetics().getGender(),
                id -> textureExists(id, client.getResourceManager()),
                player == null ? null : id -> player.sendSystemMessage(
                        Component.translatable("chat.mca.missing_eye_texture", id.toString()).withStyle(ChatFormatting.YELLOW)));
    }

    private static boolean textureExists(Identifier id, ResourceProvider resources) {
        return TEXTURE_EXISTS.computeIfAbsent(id, path -> resources.getResource(path).isPresent());
    }

    public record Artwork(Identifier texture, @Nullable EyeDefinition definition, int height, boolean heterochromia) {}

    public static Artwork resolveArtwork(Identifier style, VillagerLike<?> villager) {
        EyeDefinition definition = ClientAppearanceCatalog.eyeDefinition(style);
        boolean heterochromia = villager.getTraits().hasTrait(Traits.HETEROCHROMIA);
        Identifier texture = openEyeImage(style, villager, heterochromia);
        return new Artwork(texture, definition, effectiveHeight(texture, definition, villager), heterochromia);
    }

    /** Keep the selected style for identity and tones; only the image and its bounds can vary. */
    public static Identifier openEyeImage(Identifier style, VillagerLike<?> villager) {
        return openEyeImage(style, villager, villager.getTraits().hasTrait(Traits.HETEROCHROMIA));
    }

    private static Identifier openEyeImage(Identifier style, VillagerLike<?> villager, boolean heterochromia) {
        if (EyeStyles.CLOSED_EYES.equals(style) || !heterochromia
                || !style.equals(villager.getEyeTexture())) {
            return style;
        }
        return findHeterochromiaImage(style, Minecraft.getInstance().getResourceManager());
    }

    static Identifier findHeterochromiaImage(Identifier style, ResourceProvider resources) {
        if (!ClientAppearanceCatalog.containsEye(style)) {
            return style;
        }
        return HETEROCHROMIA_IMAGES.computeIfAbsent(style, id -> loadHeterochromiaImage(id, resources));
    }

    private static Identifier loadHeterochromiaImage(Identifier style, ResourceProvider resources) {
        String path = style.getPath();
        if (!path.endsWith(".png") || path.endsWith("_hetero.png") || !textureExists(style, resources)) {
            return style;
        }
        Identifier alternate = style.withPath(path.substring(0, path.length() - 4) + "_hetero.png");
        if (ClientAppearanceCatalog.containsEye(alternate)) {
            return style;
        }
        var resource = resources.getResource(alternate);
        if (resource.isEmpty()) {
            return style;
        }
        try (var stream = resource.get().open(); var image = NativeImage.read(stream)) {
            if (skinScale(image) == 0) {
                throw new IOException("Expected a square multiple of 64 pixels");
            }
            findBounds(image);
            return alternate;
        } catch (IOException | RuntimeException e) {
            MCA.LOGGER.warn("Ignoring invalid eye artwork {} for {}", alternate, style, e);
            return style;
        }
    }

    public static int getStaticEyeColor(VillagerLike<?> villager, boolean left) {
        return getBaseEyeColor(villager, left, 0, villager.getTraits().hasTrait(Traits.HETEROCHROMIA), false);
    }

    public static Appearance capture(VillagerLike<?> villager) {
        Identifier style = resolveTexture(villager);
        var artwork = resolveArtwork(style, villager);
        return capture(villager, style, artwork.texture(), artwork.definition(), artwork.height(), artwork.heterochromia());
    }

    static Appearance capture(VillagerLike<?> villager, Identifier texture, EyeDefinition definition, int height) {
        return capture(villager, texture, texture, definition, height, villager.getTraits().hasTrait(Traits.HETEROCHROMIA));
    }

    private static Appearance capture(VillagerLike<?> villager, Identifier style, Identifier texture,
                                      EyeDefinition definition, int height, boolean heterochromia) {
        var traits = villager.getTraits();
        int right = getBaseEyeColor(villager, false, 0, heterochromia, false);
        return new Appearance(style, texture, definition, height, right,
                heterochromia ? getBaseEyeColor(villager, true, 0, true, false) : right, heterochromia,
                traits.hasTrait(Traits.RAINBOW_EYES), villager.getGenetics().getGene(Genetics.EYE_BRIGHTNESS), traits.hasTrait(Traits.GLOWING_EYES));
    }

    public static Appearance captureStatic(VillagerLike<?> villager) {
        return capture(villager).withStaticColors();
    }

    public record Appearance(Identifier style, Identifier texture, EyeDefinition definition, int height,
                             int rightColor, int leftColor, boolean heterochromia,
                             boolean rainbow, float brightness, boolean emissiveIris) {
        public Appearance(Identifier texture, EyeDefinition definition, int height, int rightColor,
                          int leftColor, boolean heterochromia, boolean rainbow, float brightness) {
            this(texture, texture, definition, height, rightColor, leftColor, heterochromia, rainbow, brightness, false);
        }

        public Appearance withStaticColors() {
            if (!rainbow) return this;
            return new Appearance(style, texture, definition, height, rightColor, leftColor, heterochromia, false, brightness, emissiveIris);
        }

        public int staticColor(boolean left) {
            return left ? leftColor : rightColor;
        }

        public int color(float time, boolean left) {
            if (!rainbow) {
                return staticColor(left);
            }
            int offset = left && heterochromia ? RainbowColor.CYCLE_DURATION / 2 : 0;
            return RainbowColor.sheep(time + offset);
        }

        public EyeDefinition.Tones tones(float time, boolean left) {
            return resolveTones(definition, color(time, left), brightness);
        }
    }

    public static int getBaseEyeColor(VillagerLike<?> villager, boolean left, float tickDelta,
                                      boolean heterochromia, boolean rainbow) {
        if (rainbow) {
            int offset = left && heterochromia ? RainbowColor.CYCLE_DURATION / 2 : 0;
            return RainbowColor.sheep(villager.asEntity().tickCount + tickDelta + offset);
        }
        int dye = left && heterochromia ? villager.getEyeLeftDye() : villager.getEyeDye();
        return dye != NATURAL_DYE ? dye : villager.getGenetics().getNaturalEyeColor(left && heterochromia, heterochromia);
    }

    public static DecodedPixel decodePixel(int pixel) {
        int alpha = ARGB.alpha(pixel);
        if (alpha == 0) {
            return null;
        }
        if (alpha != IRIS_MARKER_ALPHA) {
            return DecodedPixel.fixed(pixel);
        }

        int red = ARGB.red(pixel);
        int green = ARGB.green(pixel);
        int blue = ARGB.blue(pixel);
        if (activeChannels(red, green, blue) != 1) {
            return DecodedPixel.fixed(pixel);
        }

        Tone tone;
        int intensity;
        if (red > 0) {
            tone = Tone.SHADOW;
            intensity = red;
        } else if (green > 0) {
            tone = Tone.PRIMARY;
            intensity = green;
        } else {
            tone = Tone.HIGHLIGHT;
            intensity = blue;
        }
        int neutralPixel = 0xFF000000 | (intensity << 16) | (intensity << 8) | intensity;
        return DecodedPixel.tint(tone, neutralPixel);
    }

    public static EyeDefinition.Tones resolveTones(EyeDefinition definition, int selectedArgb, float brightness) {
        EyeDefinition.Tones tones = definition.tones(selectedArgb);
        return new EyeDefinition.Tones(
                applyBrightness(tones.shadow(), brightness),
                applyBrightness(tones.primary(), brightness),
                applyBrightness(tones.highlight(), brightness)
        );
    }

    private static int activeChannels(int red, int green, int blue) {
        return (red > 0 ? 1 : 0) + (green > 0 ? 1 : 0) + (blue > 0 ? 1 : 0);
    }

    public static int applyBrightness(int argb, float brightness) {
        float factor = 0.5F + Mth.clamp(brightness, 0.0F, 1.0F);
        int alpha = (argb >>> 24) & 0xFF;
        int red = scaleChannel((argb >>> 16) & 0xFF, factor);
        int green = scaleChannel((argb >>> 8) & 0xFF, factor);
        int blue = scaleChannel(argb & 0xFF, factor);
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    private static int scaleChannel(int channel, float factor) {
        return Mth.clamp(Math.round(channel * factor), 0, 255);
    }

    public static Bounds findBounds(NativeImage image) {
        int minX = image.getWidth();
        int minY = image.getHeight();
        int maxX = -1;
        int maxY = -1;

        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                int pixel = image.getPixel(x, y);
                int alpha = ARGB.alpha(pixel);
                if (alpha == 0) {
                    continue;
                }
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }

        if (maxX < minX || maxY < minY) {
            throw new IllegalStateException("Face eye texture has no visible pixels");
        }
        return new Bounds(minX, minY, maxX, maxY);
    }

    public static int defaultHeight(EyeDefinition definition, Gender gender) {
        return definition != null && definition.gender() == Gender.NEUTRAL && gender == Gender.MALE ? -1 : 0;
    }

    public static int effectiveHeight(Identifier eye, EyeDefinition definition, VillagerLike<?> villager) {
        return effectiveHeight(eye, definition, villager.getGenetics().getGender(), villager.getEyeHeightOffset());
    }

    public static int effectiveHeight(Identifier eye, EyeDefinition definition, Gender gender, int offset) {
        if (definition == null) {
            return 0;
        }
        int defaultHeight = defaultHeight(definition, gender);
        int requested = VillagerLike.normalizeEyeHeight(offset);
        if (defaultHeight + requested == 0) {
            return 0;
        }
        return effectiveHeight(heightRange(eye), heightRange(BLINK_TEXTURE), defaultHeight, requested);
    }

    public static int effectiveHeight(NativeImage open, NativeImage blink, int defaultHeight, int requested) {
        return effectiveHeight(heightRange(open), heightRange(blink), defaultHeight, requested);
    }

    public static int displayedHeightOffset(int defaultHeight, int requestedOffset, int effectiveHeight) {
        return effectiveHeight == defaultHeight + requestedOffset ? requestedOffset : 0;
    }

    private static int effectiveHeight(HeightRange open, HeightRange blink, int defaultHeight, int requested) {
        int height = defaultHeight + VillagerLike.normalizeEyeHeight(requested);
        if (open.contains(height) && blink.contains(height)) {
            return height;
        }
        return open.contains(defaultHeight) && blink.contains(defaultHeight) ? defaultHeight : 0;
    }

    public static void clearTextureCaches() {
        HEIGHT_RANGES.clear();
        TEXTURE_EXISTS.clear();
        HETEROCHROMIA_IMAGES.clear();
    }

    private static HeightRange heightRange(Identifier id) {
        return HEIGHT_RANGES.computeIfAbsent(id, key -> {
            try (NativeImage source = SkinExporter.loadTexture(key)) {
                return heightRange(source);
            }
        });
    }

    static int skinScale(NativeImage image) {
        int size = image.getWidth();
        return size == image.getHeight() && size >= 64 && size % 64 == 0 ? size / 64 : 0;
    }

    private static HeightRange heightRange(NativeImage source) {
        int scale = source == null ? 0 : skinScale(source);
        if (scale == 0) {
            return new HeightRange(0, 0);
        }
        int top = 8 * scale;
        int bottom = 16 * scale;
        int minY = bottom;
        int maxY = top - 1;
        for (int x = top; x < bottom; x++) {
            for (int y = top; y < bottom; y++) {
                if (ARGB.alpha(source.getPixel(x, y)) != 0) {
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return maxY < minY ? new HeightRange(0, 0)
                : new HeightRange(-(minY - top) / scale, (bottom - 1 - maxY) / scale);
    }

    /** Translate front-head artwork without altering other UV faces or the authored pixel values. */
    public static NativeImage translate(NativeImage source, int height) {
        int scale = skinScale(source);
        int offset = height * scale;
        int start = 8 * scale;
        int end = 16 * scale;
        NativeImage translated = new NativeImage(source.getWidth(), source.getHeight(), true);
        boolean completed = false;
        try {
            for (int x = 0; x < source.getWidth(); x++) {
                for (int y = 0; y < source.getHeight(); y++) {
                    boolean onFrontFace = x >= start && x < end && y >= start && y < end;
                    int sourceY = onFrontFace ? y - offset : y;
                    if (!onFrontFace || (sourceY >= start && sourceY < end)) {
                        translated.setPixel(x, y, source.getPixel(x, sourceY));
                    }
                }
            }
            completed = true;
            return translated;
        } finally {
            if (!completed) {
                translated.close();
            }
        }
    }

    private record HeightRange(int min, int max) {
        boolean contains(int height) {
            return height >= min && height <= max;
        }
    }

    public enum Side {
        FULL,
        LEFT,
        RIGHT
    }

    public enum PixelKind {
        FIXED,
        TINT
    }

    public enum Tone {
        SHADOW,
        PRIMARY,
        HIGHLIGHT
    }

    public record DecodedPixel(PixelKind kind, Tone tone, int pixel) {
        private static DecodedPixel fixed(int pixel) {
            return new DecodedPixel(PixelKind.FIXED, null, pixel);
        }

        private static DecodedPixel tint(Tone tone, int pixel) {
            return new DecodedPixel(PixelKind.TINT, tone, pixel);
        }
    }

    public record Bounds(int minX, int minY, int maxX, int maxY) {
        public int width() {
            return maxX - minX + 1;
        }
    }
}
