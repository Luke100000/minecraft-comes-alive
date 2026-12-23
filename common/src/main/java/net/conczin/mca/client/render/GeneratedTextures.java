package net.conczin.mca.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.MCA;
import net.conczin.mca.mixin.client.TextureManagerAccessor;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/** Client-thread owner of generated resources that can outlive a cache entry. */
public final class GeneratedTextures {
    private static final String GENERATED_MCA_PREFIX = "dynamic/generated/";
    private static final String GENERATED_LIBRARY_PREFIX = "generated/";
    private static final String LIBRARY_NAMESPACE = "immersive_library";
    private static final int MAX_RENDER_TYPES_PER_TEXTURE = 32;
    private static final Map<Identifier, OwnedTexture> OWNED = new HashMap<>();
    private static final DeferredTextureRetirement RETIREMENT = new DeferredTextureRetirement();
    private static long generation;

    private GeneratedTextures() {
    }

    /** Takes ownership of the image, including when construction fails. */
    public static Identifier register(Identifier baseId, NativeImage image) {
        return register(baseId, image, false);
    }

    /** Public skin identities may be reused only after the previous draw has retired. */
    static Identifier registerPlayerAppearance(Identifier baseId, NativeImage image) {
        return register(baseId, image, true);
    }

    private static Identifier register(Identifier baseId, NativeImage image, boolean stableAppearance) {
        DynamicTexture texture = null;
        boolean registered = false;
        try {
            String path = baseId.getPath();
            String generatedPath = LIBRARY_NAMESPACE.equals(baseId.getNamespace())
                    ? GENERATED_LIBRARY_PREFIX + path
                    : GENERATED_MCA_PREFIX + path.substring("dynamic/".length());
            Identifier id;
            if (stableAppearance) {
                id = baseId.withPath(generatedPath);
                for (int variant = 1; OWNED.containsKey(id); variant++) {
                    id = baseId.withPath(generatedPath + "_" + variant);
                }
            } else {
                id = baseId.withPath(generatedPath + "/" + Long.toUnsignedString(generation++));
            }
            texture = new DynamicTexture(id::toString, image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            registered = true;
            OWNED.put(id, new OwnedTexture(texture));
            return id;
        } finally {
            if (!registered) {
                if (texture != null) {
                    texture.close();
                } else {
                    image.close();
                }
            }
        }
    }

    public static @Nullable AbstractTexture registered(TextureManager manager, Identifier id) {
        return ((TextureManagerAccessor) manager).mca$getRegisteredTextures().get(id);
    }

    public static boolean isGenerated(Identifier id) {
        return MCA.MOD_ID.equals(id.getNamespace()) && id.getPath().startsWith(GENERATED_MCA_PREFIX)
                || LIBRARY_NAMESPACE.equals(id.getNamespace()) && id.getPath().startsWith(GENERATED_LIBRARY_PREFIX);
    }

    public static Function<Identifier, RenderType> memoizeRenderTypes(
            Function<Identifier, RenderType> factory, Function<Identifier, RenderType> vanillaCache) {
        return texture -> isGenerated(texture)
                ? renderType(texture, new RenderTypeKey(factory, null, true), () -> factory.apply(texture))
                : vanillaCache.apply(texture);
    }

    public static <T> BiFunction<Identifier, T, RenderType> memoizeRenderTypes(
            BiFunction<Identifier, T, RenderType> factory, BiFunction<Identifier, T, RenderType> vanillaCache) {
        return (primary, secondary) -> {
            boolean generatedPrimary = isGenerated(primary);
            Identifier generatedSecondary = secondary instanceof Identifier other && isGenerated(other) ? other : null;
            if (!generatedPrimary && generatedSecondary == null) {
                return vanillaCache.apply(primary, secondary);
            }
            if (generatedPrimary && generatedSecondary != null && !primary.equals(generatedSecondary)) {
                // An independent second owner can retire first.
                return factory.apply(primary, secondary);
            }
            Identifier owner = generatedPrimary ? primary : generatedSecondary;
            Object variant = generatedPrimary ? secondary : primary;
            return renderType(owner, new RenderTypeKey(factory, variant, generatedPrimary),
                    () -> factory.apply(primary, secondary));
        };
    }

    private static RenderType renderType(Identifier id, RenderTypeKey key, Supplier<RenderType> factory) {
        Minecraft client = Minecraft.getInstance();
        OwnedTexture owner = client != null && client.isSameThread() ? OWNED.get(id) : null;
        if (owner == null) {
            return factory.get();
        }
        RenderType type = owner.renderTypes.get(key);
        if (type == null) {
            // A vanilla factory can look up its outline in the same texture's cache.
            type = factory.get();
            owner.renderTypes.put(key, type);
        }
        return type;
    }

    public static void retire(Identifier id) {
        OwnedTexture owner = OWNED.get(id);
        if (owner != null && !owner.retiring) {
            owner.retiring = true;
            TextureManager manager = Minecraft.getInstance().getTextureManager();
            RETIREMENT.retire(id, owner.texture, key -> registered(manager, key), manager::release, OWNED::remove);
        }
    }

    public static void beginFrame() {
        RETIREMENT.beginFrame();
    }

    public static void endFrame(TextureManager manager) {
        RETIREMENT.endFrame(id -> registered(manager, id), manager::release, OWNED::remove);
    }

    private static final class OwnedTexture {
        private final DynamicTexture texture;
        private final Map<RenderTypeKey, RenderType> renderTypes = new MaxSizeHashMap<>(MAX_RENDER_TYPES_PER_TEXTURE, true);
        private boolean retiring;

        private OwnedTexture(DynamicTexture texture) {
            this.texture = texture;
        }
    }

    private record RenderTypeKey(Object factory, @Nullable Object variant, boolean generatedPrimary) {
    }
}
