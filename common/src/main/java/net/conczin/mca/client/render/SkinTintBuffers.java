package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.resources.SkinExporter;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;

/** Applies MCA skin tint to deferred submissions sampling the matching skin texture. */
public final class SkinTintBuffers implements SubmitNodeCollector {
    private static final ThreadLocal<TintContext> SUBMISSION_TINT = new ThreadLocal<>();
    private static final ThreadLocal<TintContext> RENDER_TINT = new ThreadLocal<>();

    private final SubmitNodeCollector root;
    private final OrderedSubmitNodeCollector delegate;
    private final Identifier wideTexture;
    private final Identifier slimTexture;
    private final int tint;

    private SkinTintBuffers(SubmitNodeCollector root, OrderedSubmitNodeCollector delegate,
                            Identifier wideTexture, Identifier slimTexture, int tint) {
        this.root = root;
        this.delegate = delegate;
        this.wideTexture = wideTexture;
        this.slimTexture = slimTexture;
        this.tint = tint | 0xFF000000;
    }

    public static SubmitNodeCollector forEntity(SubmitNodeCollector collector, Entity entity) {
        VillagerLike<?> villager = entity instanceof VillagerLike<?> data ? data
                : entity instanceof AbstractClientPlayer player && MCAClient.useVillagerRenderer(player.getUUID())
                ? MCAClient.resolveVillager(player) : null;
        return forVisuals(collector, villager == null ? null : VillagerVisuals.capture(villager));
    }

    public static SubmitNodeCollector forVisuals(SubmitNodeCollector collector, VillagerVisuals visuals) {
        if (collector instanceof SkinTintBuffers tinted) {
            collector = tinted.root;
        }
        if (visuals == null) {
            return collector;
        }
        Identifier wide = DynamicSkinCache.getSkinTexture(visuals, false);
        return wrap(collector, wide, DynamicSkinCache.getReadySlimTexture(wide), SkinExporter.getSkinColor(visuals));
    }

    static SubmitNodeCollector wrap(SubmitNodeCollector collector, Identifier wide, Identifier slim, int tint) {
        if (collector instanceof SkinTintBuffers tinted) {
            collector = tinted.root;
        }
        return wide == null || (tint | 0xFF000000) == 0xFFFFFFFF
                ? collector : new SkinTintBuffers(collector, collector, wide, slim, tint);
    }

    private static boolean matches(RenderType type, Identifier wide, Identifier slim) {
        if (wide == null || type.isOutline()) {
            return false;
        }
        RenderSetup.TextureBinding binding = type.state.textures.get("Sampler0");
        return binding != null && (wide.equals(binding.location()) || binding.location().equals(slim));
    }

    public static int tintColor(RenderType type, Identifier wide, Identifier slim, int skinTint, int color) {
        return matches(type, wide, slim) ? ARGB.multiply(color, skinTint | 0xFF000000) : color;
    }

    /** Original untinted color and skin texture identities for EMF's deferred texture overrides. */
    public record TintContext(Identifier wide, Identifier slim, int skinTint, int originalColor) {
        int colorFor(RenderType type) {
            return tintColor(type, wide, slim, skinTint, originalColor);
        }
    }

    /** Implemented by the optional EMF mixin on vanilla's immutable submission records. */
    public interface TintSubmission {
        TintContext mca$getSkinTint();
    }

    public static TintContext currentSubmissionTint() {
        return SUBMISSION_TINT.get();
    }

    public static void withRenderedTint(Object submission, Runnable render) {
        TintContext context = submission instanceof TintSubmission tinted ? tinted.mca$getSkinTint() : null;
        withTint(RENDER_TINT, context, render);
    }

    public static int colorForTextureOverride(RenderType type, int incomingColor) {
        TintContext context = RENDER_TINT.get();
        return context == null ? incomingColor : context.colorFor(type);
    }

    private static void withTint(ThreadLocal<TintContext> slot, TintContext context, Runnable action) {
        TintContext previous = slot.get();
        if (context == null) {
            slot.remove();
        } else {
            slot.set(context);
        }
        try {
            action.run();
        } finally {
            if (previous == null) {
                slot.remove();
            } else {
                slot.set(previous);
            }
        }
    }

    @Override
    public OrderedSubmitNodeCollector order(int order) {
        return new SkinTintBuffers(root, root.order(order), wideTexture, slimTexture, tint);
    }

    @Override
    public <S> void submitModel(Model<? super S> model, S state, PoseStack poseStack, RenderType type,
                                int light, int overlay, int color, TextureAtlasSprite sprite, int outline,
                                ModelFeatureRenderer.CrumblingOverlay crumbling) {
        TintContext context = new TintContext(wideTexture, slimTexture, tint, color);
        withTint(SUBMISSION_TINT, type.isOutline() ? null : context, () -> delegate.submitModel(model, state, poseStack, type, light,
                overlay, context.colorFor(type), sprite, outline, crumbling));
    }

    @Override
    public void submitModelPart(ModelPart part, PoseStack poseStack, RenderType type, int light, int overlay,
                                TextureAtlasSprite sprite, boolean sheeted, boolean hasFoil, int color,
                                ModelFeatureRenderer.CrumblingOverlay crumbling, int outline) {
        TintContext context = new TintContext(wideTexture, slimTexture, tint, color);
        withTint(SUBMISSION_TINT, type.isOutline() ? null : context, () -> delegate.submitModelPart(part, poseStack, type, light,
                overlay, sprite, sheeted, hasFoil, context.colorFor(type), crumbling, outline));
    }

    @Override
    public void submitCustomGeometry(PoseStack poseStack, RenderType type, CustomGeometryRenderer renderer) {
        delegate.submitCustomGeometry(poseStack, type, matches(type, wideTexture, slimTexture)
                ? (pose, vertices) -> renderer.render(pose, new TintedVertices(vertices, tint)) : renderer);
    }

    @Override
    public void submitShadow(PoseStack poseStack, float radius, List<EntityRenderState.ShadowPiece> pieces) {
        delegate.submitShadow(poseStack, radius, pieces);
    }

    @Override
    public void submitNameTag(PoseStack poseStack, Vec3 attachment, int offset, Component name,
                              boolean seeThrough, int light, double distance, CameraRenderState camera) {
        delegate.submitNameTag(poseStack, attachment, offset, name, seeThrough, light, distance, camera);
    }

    @Override
    public void submitText(PoseStack poseStack, float x, float y, FormattedCharSequence string, boolean dropShadow,
                           Font.DisplayMode displayMode, int light, int color, int background, int outline) {
        delegate.submitText(poseStack, x, y, string, dropShadow, displayMode, light, color, background, outline);
    }

    @Override
    public void submitFlame(PoseStack poseStack, EntityRenderState state, Quaternionf rotation) {
        delegate.submitFlame(poseStack, state, rotation);
    }

    @Override
    public void submitLeash(PoseStack poseStack, EntityRenderState.LeashState state) {
        delegate.submitLeash(poseStack, state);
    }

    @Override
    public void submitMovingBlock(PoseStack poseStack, MovingBlockRenderState state) {
        delegate.submitMovingBlock(poseStack, state);
    }

    @Override
    public void submitBlockModel(PoseStack poseStack, RenderType type, List<BlockStateModelPart> parts,
                                 int[] tintLayers, int light, int overlay, int outline) {
        delegate.submitBlockModel(poseStack, type, parts, tintLayers, light, overlay, outline);
    }

    @Override
    public void submitBreakingBlockModel(PoseStack poseStack, BlockStateModel model, long seed, int progress) {
        delegate.submitBreakingBlockModel(poseStack, model, seed, progress);
    }

    @Override
    public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext, int light, int overlay,
                           int outline, int[] tintLayers, List<BakedQuad> quads, ItemStackRenderState.FoilType foil) {
        delegate.submitItem(poseStack, displayContext, light, overlay, outline, tintLayers, quads, foil);
    }

    @Override
    public void submitParticleGroup(ParticleGroupRenderer renderer) {
        delegate.submitParticleGroup(renderer);
    }

    private record TintedVertices(VertexConsumer delegate, int tint) implements VertexConsumer {
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return setColor(ARGB.color(alpha, red, green, blue));
        }

        @Override
        public VertexConsumer setColor(int color) {
            delegate.setColor(ARGB.multiply(color, tint));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            delegate.setNormal(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            delegate.setLineWidth(width);
            return this;
        }

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v, int overlay,
                              int light, float normalX, float normalY, float normalZ) {
            delegate.addVertex(x, y, z, ARGB.multiply(color, tint), u, v, overlay, light, normalX, normalY, normalZ);
        }
    }
}
