package net.conczin.mca.client.render.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.MCAModelLayers;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.model.VillagerPlayerModel;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.GeneratedTextures;
import net.conczin.mca.client.render.VillagerRenderState;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.IdentifierException;
import net.minecraft.client.Minecraft;
import net.conczin.mca.util.MaxSizeHashMap;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

public abstract class VillagerLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
    private static final int MAX_RESOURCE_LOOKUPS = 4096;
    private static final Map<String, Identifier> TEXTURE_CACHE = new MaxSizeHashMap<>(MAX_RESOURCE_LOOKUPS);
    private static final Map<Identifier, Boolean> TEXTURE_EXIST_CACHE = new MaxSizeHashMap<>(MAX_RESOURCE_LOOKUPS);

    public final VillagerOverlayModel model;

    public VillagerLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model) {
        super(renderer);
        this.model = model;
    }

    /** Attachments precede armor; NPC clothing sits between the face and hair. */
    public static void install(EntityRendererProvider.Context context,
                               LivingEntityRenderer<?, AvatarRenderState, PlayerModel> renderer,
                               List<RenderLayer<AvatarRenderState, PlayerModel>> layers,
                               ModelLayerLocation face, ModelLayerLocation hair, boolean slim,
                               VillagerLayer... clothing) {
        layers.add(0, new MorphologyLayer(renderer, context.bakeLayer(MCAModelLayers.PLAYER_ATTACHMENTS)));
        layers.add(new FaceLayer(renderer, new VillagerOverlayModel(context.bakeLayer(face), slim).hideWears()));
        for (var layer : clothing) layers.add(layer);
        layers.add(new HairLayer(renderer, new VillagerOverlayModel(context.bakeLayer(hair), false)));
    }

    protected boolean cullBackFaces() {
        return false;
    }

    protected boolean accepts(AvatarRenderState state) {
        return true;
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
        if (!(state instanceof VillagerStateHolder holder) || !holder.mca$isVillagerRendererActive() || !accepts(state)) {
            return;
        }

        if (!(state instanceof VillagerRenderState)
                && (state.skin == null || !DynamicSkinCache.isBakedPlayerTexture(state.skin.body().texturePath()))) {
            return;
        }
        Visibility visibility = Visibility.of(state);
        if (visibility == Visibility.HIDDEN) return;
        VillagerVisuals visuals = VillagerVisuals.require(state);
        float tickDelta = state.ageInTicks - (float)Math.floor(state.ageInTicks);
        renderFinal(poseStack, collector, light, state, visuals, tickDelta, visibility);
    }

    protected enum Visibility {
        VISIBLE, TRANSLUCENT, OUTLINE, HIDDEN;

        static Visibility of(AvatarRenderState state) {
            if (!state.isInvisible) return VISIBLE;
            if (!state.isInvisibleToPlayer) return TRANSLUCENT;
            return state.appearsGlowing() ? OUTLINE : HIDDEN;
        }

        @Nullable RenderType renderType(PlayerModel model, Identifier texture, boolean cullBackFaces) {
            return switch (this) {
                case VISIBLE -> cullBackFaces
                        ? RenderTypes.entityCutoutCull(texture)
                        : model instanceof VillagerPlayerModel ? RenderTypes.entityCutout(texture) : model.renderType(texture);
                case TRANSLUCENT -> RenderTypes.entityTranslucentCullItemTarget(texture);
                case OUTLINE -> RenderTypes.outline(texture);
                case HIDDEN -> null;
            };
        }

        int tint(int color) {
            return this == TRANSLUCENT ? ARGB.multiply(color, 0x26FFFFFF) : color;
        }
    }

    protected abstract void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                                        VillagerVisuals visuals, float tickDelta, Visibility visibility);
    protected void renderModel(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               AvatarRenderState modelState, int color, Identifier texture, int overlay, Visibility visibility) {
        renderModelWithVisibleType(poseStack, collector, light, state, modelState, color, texture, overlay, visibility,
                visibility == Visibility.VISIBLE ? visibleRenderType(state, texture) : null);
    }

    /** Addon overlays may override the material for a visible layer without changing visibility rules. */
    protected RenderType visibleRenderType(AvatarRenderState state, Identifier texture) {
        if (!(state instanceof VillagerRenderState)) {
            // Player skins use the vanilla translucent submission, where their pose is ready.
            return cullBackFaces() ? RenderTypes.entityTranslucentCullItemTarget(texture) : model.renderType(texture);
        }
        return Visibility.VISIBLE.renderType(model, texture, cullBackFaces());
    }

    @Nullable RenderType resolveRenderType(Identifier texture, Visibility visibility, @Nullable RenderType visibleType) {
        return visibility == Visibility.VISIBLE ? visibleType : visibility.renderType(model, texture, cullBackFaces());
    }

    /** Draw with a special visible material while retaining MCA's invisibility and outline policy. */
    protected final void renderModelWithVisibleType(PoseStack poseStack, SubmitNodeCollector collector, int light,
            AvatarRenderState state, AvatarRenderState modelState, int color, Identifier texture, int overlay,
            Visibility visibility, @Nullable RenderType visibleType) {
        boolean villagerBody = state instanceof VillagerRenderState;
        RenderType layer = resolveRenderType(texture, visibility, visibleType);
        if (layer == null) return;
        int tint = visibility.tint(color);
        // Solid texture buckets have no guaranteed order. Consume the primary pose after
        // the skin for opaque villagers and outlines, leaving translucent depth sorting intact.
        boolean dependsOnSolidSkin = villagerBody && visibility == Visibility.VISIBLE || layer.isOutline();
        var orderedCollector = dependsOnSolidSkin ? collector.order(1) : collector;
        orderedCollector.submitModel(model, modelState, poseStack, layer, light, overlay, tint, null, state.outlineColor, null);
    }

    /** Resource packs can add textures or replace variant textures after a reload. */
    public static void clearTextureCaches() {
        TEXTURE_CACHE.clear();
        TEXTURE_EXIST_CACHE.clear();
    }

    public static boolean canUse(@Nullable Identifier texture) {
        if (texture == null || MCA.isBlankString(texture.getPath())) {
            return false;
        }
        if (DynamicSkinCache.LIBRARY_CANVAS.equals(texture)) return true;
        Minecraft client = Minecraft.getInstance();
        if (texture.getNamespace().equals("immersive_library")
                || (texture.getNamespace().equals(MCA.MOD_ID) && texture.getPath().startsWith("dynamic/"))) {
            return GeneratedTextures.registered(client.getTextureManager(), texture) != null;
        }
        return TEXTURE_EXIST_CACHE.computeIfAbsent(texture, id -> client.getResourceManager().getResource(id).isPresent());
    }

    @Nullable
    public static Identifier cached(String name, Function<String, Identifier> supplier) {
        return TEXTURE_CACHE.computeIfAbsent(name, s -> {
            try {
                return supplier.apply(s);
            } catch (IdentifierException ignored) {
                return null;
            }
        });
    }
}
