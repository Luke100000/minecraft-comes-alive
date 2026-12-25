package net.conczin.mca.client.render.layer;

import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Traits;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Client-side extension point for MCA's generated, open eye layers. This affects the live renderer,
 * not permanent dyes, genetics, blink art or baked/exported player skins.
 */
public final class EyeRenderCustomization {
    private static final CopyOnWriteArrayList<Customizer> CUSTOMIZERS = new CopyOnWriteArrayList<>();

    private EyeRenderCustomization() {}

    public enum Mode { AUTO, SEPARATE_LAYERS }

    /** ARGB iris base colours; brightness and tone mapping still belong to MCA. */
    public record Settings(int leftColor, int rightColor, Mode mode, boolean emissiveIris) {
        public Settings {
            Objects.requireNonNull(mode, "mode");
        }

        boolean requiresSeparateLayers(boolean rainbow) {
            return rainbow || mode == Mode.SEPARATE_LAYERS || emissiveIris;
        }
    }

    @FunctionalInterface
    public interface Customizer {
        /** Return the supplied settings unchanged for appearances this addon does not customize. */
        Settings customize(VillagerLike<?> appearance, float tickDelta, Settings current);
    }

    /**
     * Register during physical-client setup. Customizers run in registration order on the render thread;
     * keep them cheap and use separate layers for animated colours. Emissive iris rendering is only
     * used for normally visible eyes, and never illuminates fixed artwork (for example the whites).
     * The returned action unregisters this registration.
     */
    public static Runnable register(Customizer customizer) {
        Customizer callback = Objects.requireNonNull(customizer, "customizer")::customize;
        CUSTOMIZERS.add(callback);
        return () -> CUSTOMIZERS.remove(callback);
    }

    /** Null keeps the untraited, uncustomized render path allocation-free. */
    static @Nullable Settings resolveForAppearance(VillagerLike<?> appearance, Traits traits, float tickDelta,
                                                   int leftColor, int rightColor) {
        boolean glowing = traits.hasTrait(Traits.GLOWING_EYES);
        if (!glowing && CUSTOMIZERS.isEmpty()) return null;
        return resolve(appearance, tickDelta, new Settings(leftColor, rightColor, Mode.AUTO, glowing));
    }

    static Settings resolve(VillagerLike<?> appearance, float tickDelta, Settings defaults) {
        Settings settings = defaults;
        for (var customizer : CUSTOMIZERS) {
            settings = Objects.requireNonNull(customizer.customize(appearance, tickDelta, settings), "eye settings");
        }
        return settings;
    }
}
