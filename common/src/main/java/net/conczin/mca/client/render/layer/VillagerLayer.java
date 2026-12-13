package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.ResourceLocationException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;

public abstract class VillagerLayer<T extends LivingEntity> extends RenderLayer<T, PlayerModel<T>> {
    private static final int MAX_RESOURCE_LOOKUPS = 4096;
    private static final Map<String, ResourceLocation> TEXTURE_CACHE = new MaxSizeHashMap<>(MAX_RESOURCE_LOOKUPS);
    private static final Map<ResourceLocation, Boolean> TEXTURE_EXIST_CACHE = new MaxSizeHashMap<>(MAX_RESOURCE_LOOKUPS);

    static {
        resetTextureExistenceCache();
    }

    public final VillagerOverlayModel<T> model;

    public VillagerLayer(RenderLayerParent<T, PlayerModel<T>> renderer, VillagerOverlayModel<T> model) {
        super(renderer);
        this.model = model;
    }

    protected boolean isTranslucent() {
        return false;
    }

    @Override
    public void render(PoseStack transform, MultiBufferSource provider, int light, T villager, float limbAngle, float limbDistance, float tickDelta, float animationProgress, float headYaw, float headPitch) {
        if (villager instanceof AbstractClientPlayer player && PlayerRenderState.skin(player) == null) {
            return;
        }

        VillagerLike<?> appearance = PlayerRenderState.appearance(villager);
        if (appearance == null) return;

        Minecraft client = Minecraft.getInstance();
        boolean visible = !villager.isInvisible();
        boolean translucent = !visible && client.player != null && !villager.isInvisibleTo(client.player);
        boolean glowing = !visible && !translucent && client.shouldEntityAppearGlowing(villager);
        if (!visible && !translucent && !glowing) return;
        model.copyFrom(getParentModel());
        renderLayer(transform, provider, light, villager, appearance, tickDelta, new Visibility(visible, translucent, glowing));
    }

    protected record Visibility(boolean visible, boolean translucent, boolean glowing) {
    }

    protected abstract void renderLayer(PoseStack transform, MultiBufferSource provider, int light, T villager,
                                        VillagerLike<?> appearance, float tickDelta, Visibility visibility);

    @Nullable
    protected RenderType getRenderLayer(ResourceLocation texture, Visibility visibility) {
        if (visibility.translucent()) {
            return RenderType.itemEntityTranslucentCull(texture);
        }
        if (visibility.visible()) {
            return isTranslucent() ? RenderType.itemEntityTranslucentCull(texture) : this.model.renderType(texture);
        }
        return visibility.glowing() ? RenderType.outline(texture) : null;
    }

    protected void renderModel(PoseStack transform, MultiBufferSource provider, int light, int color, ResourceLocation texture, int overlay, Visibility visibility) {
        RenderType layer = getRenderLayer(texture, visibility);
        if (layer == null) return;
        VertexConsumer buffer = provider.getBuffer(layer);
        int tint = visibility.translucent() ? FastColor.ARGB32.multiply(color, 0x26FFFFFF) : color;
        model.renderToBuffer(transform, buffer, light, overlay, tint);
    }

    /** Resource packs can add textures or replace variant textures after a reload. */
    public static void clearTextureCaches() {
        TEXTURE_CACHE.clear();
        resetTextureExistenceCache();
    }

    public static boolean canUse(ResourceLocation texture) {
        if (texture == null) {
            return false;
        }
        if (texture.getNamespace().equals("immersive_library")
                || (texture.getNamespace().equals(MCA.MOD_ID) && texture.getPath().startsWith("dynamic/"))
                || DynamicSkinCache.LIBRARY_CANVAS.equals(texture)) {
            return true;
        }
        return TEXTURE_EXIST_CACHE.computeIfAbsent(texture,
                id -> Minecraft.getInstance().getResourceManager().getResource(id).isPresent());
    }

    private static void resetTextureExistenceCache() {
        TEXTURE_EXIST_CACHE.clear();
        // The temp image is used for temporary canvases and definitely exists.
        TEXTURE_EXIST_CACHE.put(MCA.locate("temp"), true);
    }

    @Nullable
    public static ResourceLocation cached(String name, Function<String, ResourceLocation> supplier) {
        return TEXTURE_CACHE.computeIfAbsent(name, s -> {
            try {
                return supplier.apply(s);
            } catch (ResourceLocationException ignored) {
                return null;
            }
        });
    }
}
