package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.ResourceLocationException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.List;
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

    /** Attachments precede armor. Only NPCs need separate clothing between the face and hair. */
    @SafeVarargs
    public static <T extends LivingEntity> void install(EntityRendererProvider.Context context,
            RenderLayerParent<T, PlayerModel<T>> parent, List<RenderLayer<T, PlayerModel<T>>> layers,
            ModelLayerLocation face, ModelLayerLocation hair, boolean slim,
            VillagerLayer<T>... clothing) {
        layers.add(0, new MorphologyLayer<>(parent, context.bakeLayer(MCAModelLayers.PLAYER_ATTACHMENTS)));
        layers.add(new FaceLayer<>(parent, new VillagerOverlayModel<T>(context.bakeLayer(face), slim).hideWears()));
        for (var layer : clothing) layers.add(layer);
        layers.add(new HairLayer<>(parent, new VillagerOverlayModel<>(context.bakeLayer(hair), false)));
    }

    protected boolean cullBackFaces() {
        return false;
    }

    /**
     * Material for a normally visible villager layer. Addon overlays may override this to blend
     * translucent pixels without replacing rendering or changing invisibility and outline rules.
     */
    protected RenderType visibleRenderType(ResourceLocation texture) {
        return Visibility.VISIBLE.renderType(model, texture, cullBackFaces());
    }

    @Override
    public void render(PoseStack transform, MultiBufferSource provider, int light, T villager, float limbAngle, float limbDistance, float tickDelta, float animationProgress, float headYaw, float headPitch) {
        if (villager instanceof AbstractClientPlayer player && PlayerRenderState.skin(player) == null) {
            return;
        }

        VillagerLike<?> appearance = PlayerRenderState.appearance(villager);
        if (appearance == null) return;

        Visibility visibility = Visibility.of(villager);
        if (visibility == Visibility.HIDDEN) return;
        model.copyFrom(getParentModel());
        renderLayer(transform, provider, light, villager, appearance, tickDelta, visibility);
    }

    protected enum Visibility {
        VISIBLE, TRANSLUCENT, OUTLINE, HIDDEN;

        static Visibility of(LivingEntity entity) {
            if (!entity.isInvisible()) return VISIBLE;
            Minecraft client = Minecraft.getInstance();
            if (client.player != null && !entity.isInvisibleTo(client.player)) return TRANSLUCENT;
            return client.shouldEntityAppearGlowing(entity) ? OUTLINE : HIDDEN;
        }

        @Nullable RenderType renderType(PlayerModel<?> model, ResourceLocation texture, boolean cullBackFaces) {
            return switch (this) {
                case VISIBLE -> cullBackFaces
                        ? RenderType.entityCutout(texture)
                        : model instanceof VillagerPlayerModel<?>
                        ? RenderType.entityCutoutNoCull(texture)
                        : model.renderType(texture);
                case TRANSLUCENT -> RenderType.itemEntityTranslucentCull(texture);
                case OUTLINE -> RenderType.outline(texture);
                case HIDDEN -> null;
            };
        }

        int tint(int color) {
            return this == TRANSLUCENT ? FastColor.ARGB32.multiply(color, 0x26FFFFFF) : color;
        }
    }

    protected abstract void renderLayer(PoseStack transform, MultiBufferSource provider, int light, T villager,
                                        VillagerLike<?> appearance, float tickDelta, Visibility visibility);

    protected void renderModel(PoseStack transform, MultiBufferSource provider, int light, int color, ResourceLocation texture, int overlay, Visibility visibility) {
        renderModelWithVisibleType(transform, provider, light, color, texture, overlay, visibility,
                visibility == Visibility.VISIBLE ? visibleRenderType(texture) : null);
    }

    /** Draw using a special visible material while retaining MCA's other visibility policies. */
    protected final void renderModelWithVisibleType(PoseStack transform, MultiBufferSource provider, int light,
            int color, ResourceLocation texture, int overlay, Visibility visibility, @Nullable RenderType visibleType) {
        RenderType layer = visibility == Visibility.VISIBLE ? visibleType : visibility.renderType(model, texture, cullBackFaces());
        if (layer == null) return;
        VertexConsumer buffer = provider.getBuffer(layer);
        model.renderToBuffer(transform, buffer, light, overlay, visibility.tint(color));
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
