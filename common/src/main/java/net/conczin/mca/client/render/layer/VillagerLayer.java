package net.conczin.mca.client.render.layer;

import com.google.common.collect.Maps;
import com.mojang.blaze3d.vertex.PoseStack;
import net.conczin.mca.MCA;
import net.conczin.mca.client.model.VillagerOverlayModel;
import net.conczin.mca.client.render.GeneratedTextures;
import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.IdentifierException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

public abstract class VillagerLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
    private static final Map<String, Identifier> TEXTURE_CACHE = Maps.newHashMap();
    private static final Map<Identifier, Boolean> TEXTURE_EXIST_CACHE = Maps.newHashMap();

    static {
        TEXTURE_EXIST_CACHE.put(MCA.locate("temp"), true);
    }

    public final VillagerOverlayModel model;

    public VillagerLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer, VillagerOverlayModel model) {
        super(renderer);
        this.model = model;
    }

    @Nullable
    public abstract Identifier getSkin(VillagerVisuals visuals);

    @Nullable
    protected Identifier getOverlay(VillagerVisuals visuals) {
        return null;
    }

    public int getColor(VillagerVisuals visuals, float tickDelta) {
        return 0xFFFFFFFF;
    }

    protected boolean isTranslucent() {
        return false;
    }

    protected boolean accepts(AvatarRenderState state) {
        return true;
    }

    protected abstract AvatarRenderState captureModel(AvatarRenderState state, VillagerVisuals visuals);

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
        if (!(state instanceof VillagerStateHolder holder) || !holder.mca$isVillagerRendererActive() || !accepts(state)) {
            return;
        }

        VillagerVisuals visuals = VillagerVisuals.require(state);
        AvatarRenderState modelState = captureModel(state, visuals);
        Visibility visibility = Visibility.of(state);
        float tickDelta = state.ageInTicks - (float)Math.floor(state.ageInTicks);
        renderFinal(poseStack, collector, light, state, modelState, visuals, tickDelta, visibility);
    }

    protected record Visibility(boolean visible, boolean translucent, boolean glowing) {
        static Visibility of(AvatarRenderState state) {
            return new Visibility(!state.isInvisible, state.isInvisible && !state.isInvisibleToPlayer, state.appearsGlowing());
        }
    }

    protected void renderFinal(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               AvatarRenderState modelState, VillagerVisuals visuals, float tickDelta, Visibility visibility) {
        int overlayCoords = LivingEntityRenderer.getOverlayCoords(state, 0.0F);
        Identifier skin = getSkin(visuals);
        if (canUse(skin)) {
            renderModel(poseStack, collector, light, state, modelState, getColor(visuals, tickDelta), skin, overlayCoords, visibility);
        }
        Identifier overlay = getOverlay(visuals);
        if (!Objects.equals(skin, overlay) && canUse(overlay)) {
            renderModel(poseStack, collector, light, state, modelState, 0xFFFFFFFF, overlay, overlayCoords, visibility);
        }
    }

    protected void renderModel(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state,
                               AvatarRenderState modelState, int color, Identifier texture, int overlay, Visibility visibility) {
        RenderType layer;
        if (visibility.translucent()) {
            layer = RenderTypes.entityTranslucentCullItemTarget(texture);
        } else if (visibility.visible()) {
            layer = isTranslucent() ? RenderTypes.entityTranslucentCullItemTarget(texture) : model.renderType(texture);
        } else if (visibility.glowing()) {
            layer = RenderTypes.outline(texture);
        } else {
            return;
        }
        int tint = visibility.translucent() ? ARGB.multiply(color, 0x26FFFFFF) : color;
        // Solid outline buckets have no guaranteed texture order. Draw dependent
        // outlines after the skin without changing translucent depth sorting.
        var orderedCollector = layer.isOutline() ? collector.order(1) : collector;
        orderedCollector.submitModel(model, modelState, poseStack, layer, light, overlay, tint, null, state.outlineColor, null);
    }

    /** Resource packs can add textures or replace variant textures after a reload. */
    public static void clearTextureCaches() {
        TEXTURE_CACHE.clear();
        TEXTURE_EXIST_CACHE.clear();
        TEXTURE_EXIST_CACHE.put(MCA.locate("temp"), true);
    }

    public static boolean canUse(@Nullable Identifier texture) {
        if (texture == null || MCA.isBlankString(texture.getPath())) {
            return false;
        }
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
