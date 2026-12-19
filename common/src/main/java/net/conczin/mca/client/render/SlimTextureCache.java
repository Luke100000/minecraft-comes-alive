package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.SkinCache;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Only the client publishes converted pixels. Invalidation retires the pending request token. */
final class SlimTextureCache {
    private static final Map<ResourceLocation, Object> PENDING = new HashMap<>();
    private static final Map<ResourceLocation, Long> RETRY_AFTER = new MaxSizeHashMap<>(256);
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final Map<ResourceLocation, ResourceLocation> READY = new MaxSizeHashMap<>(256) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ResourceLocation, ResourceLocation> eldest) {
            boolean remove = super.removeEldestEntry(eldest);
            if (remove) {
                DynamicSkinCache.releaseAfterRender(eldest.getValue());
            }
            return remove;
        }
    };

    private SlimTextureCache() {}

    static void clear() {
        READY.values().forEach(DynamicSkinCache::releaseDynamicTexture);
        READY.clear();
        PENDING.clear();
        RETRY_AFTER.clear();
    }

    static void invalidate(ResourceLocation source) {
        ResourceLocation converted = READY.remove(source);
        if (converted != null) DynamicSkinCache.releaseAfterRender(converted);
        PENDING.remove(source);
        RETRY_AFTER.remove(source);
    }

    /** Returns a registered slim texture, or null while conversion is unavailable. */
    static @Nullable ResourceLocation getOrCreate(ResourceLocation source) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || source == null || DynamicSkinCache.EMPTY_LIBRARY_TEXTURE.equals(source)) {
            return null;
        }
        ResourceLocation cached = READY.get(source);
        if (cached != null) {
            return cached;
        }
        Long retryAfter = RETRY_AFTER.get(source);
        if (retryAfter != null) {
            if (System.nanoTime() - retryAfter < 0) {
                return null;
            }
            RETRY_AFTER.remove(source);
        }
        if (PENDING.containsKey(source)) {
            return null;
        }
        Object request = new Object();
        PENDING.put(source, request);
        try {
            SkinCache.loadSlimTextureAsync(source, image -> finish(source, request, image));
        } catch (RuntimeException e) {
            PENDING.remove(source, request);
            RETRY_AFTER.put(source, System.nanoTime() + RETRY_NANOS);
            MCA.LOGGER.error("Failed to schedule slim MCA texture {}", source, e);
        }
        return null;
    }

    static @Nullable ResourceLocation ready(ResourceLocation source) {
        Minecraft client = Minecraft.getInstance();
        return client != null && client.isSameThread() ? READY.get(source) : null;
    }

    private static void finish(ResourceLocation source, Object request, @Nullable NativeImage image) {
        if (PENDING.get(source) != request) {
            if (image != null) image.close();
            return;
        }
        try {
            if (image == null) {
                RETRY_AFTER.put(source, System.nanoTime() + RETRY_NANOS);
                return;
            }
            ResourceLocation id = MCA.locate("dynamic/slim/" + UUID.nameUUIDFromBytes(
                    source.toString().getBytes(StandardCharsets.UTF_8)));
            DynamicSkinCache.registerTexture(id, image);
            READY.put(source, id);
        } catch (Exception exception) {
            if (PENDING.get(source) == request) {
                RETRY_AFTER.put(source, System.nanoTime() + RETRY_NANOS);
            }
            MCA.LOGGER.error("Failed to generate slim MCA texture {}", source, exception);
        } finally {
            PENDING.remove(source, request);
        }
    }
}
