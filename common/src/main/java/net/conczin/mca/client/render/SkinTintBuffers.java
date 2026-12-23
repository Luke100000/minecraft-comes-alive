package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaternionf;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Applies MCA skin tint to deferred submissions sampling the matching skin texture. */
public final class SkinTintBuffers implements SubmitNodeCollector {
    private static final TintSlot SUBMISSION_TINT = new TintSlot();
    private static final TintSlot RENDER_TINT = new TintSlot();

    private final SubmitNodeCollector root;
    private final OrderedSubmitNodeCollector delegate;
    private final TintContext context;

    private SkinTintBuffers(SubmitNodeCollector root, OrderedSubmitNodeCollector delegate,
                            TintContext context) {
        this.root = root;
        this.delegate = delegate;
        this.context = context;
    }

    public static SubmitNodeCollector forBody(SubmitNodeCollector collector, DynamicSkinCache.BodyTextures wide,
                                               DynamicSkinCache.BodyTextures selected) {
        return wrap(collector, wide.skin(), selected.slim() ? selected.skin() : SlimTextureCache.ready(wide.skin()), wide.tint());
    }

    public static SubmitNodeCollector unwrap(SubmitNodeCollector collector) {
        return collector instanceof SkinTintBuffers tinted ? tinted.root : collector;
    }

    static SubmitNodeCollector wrap(SubmitNodeCollector collector, Identifier wide, Identifier slim, int tint) {
        collector = unwrap(collector);
        return wide == null || (tint | 0xFF000000) == 0xFFFFFFFF
                ? collector : new SkinTintBuffers(collector, collector, new TintContext(wide, slim, tint));
    }

    /** Skin texture identities carried through deferred model submissions. */
    public record TintContext(Identifier wide, Identifier slim, int skinTint) {
        public TintContext {
            skinTint |= 0xFF000000;
        }

        boolean matches(RenderType type) {
            if (wide == null || type.isOutline()) {
                return false;
            }
            RenderSetup.TextureBinding binding = type.state.textures.get("Sampler0");
            return binding != null && (wide.equals(binding.location()) || binding.location().equals(slim));
        }
    }

    /** Implemented by the client mixin on vanilla's immutable submission records. */
    public interface TintSubmission {
        TintContext mca$getSkinTint();
    }

    private static final class TintSlot {
        private final ThreadLocal<TintContext> value = new ThreadLocal<>();
        private final AtomicInteger activeScopes = new AtomicInteger();

        TintContext get() {
            return activeScopes.get() == 0 ? null : value.get();
        }

        void with(TintContext context, Runnable action) {
            TintContext previous = get();
            set(previous, context);
            try {
                action.run();
            } finally {
                set(context, previous);
            }
        }

        private void set(TintContext current, TintContext next) {
            if (next == null) {
                if (current != null) {
                    value.remove();
                    activeScopes.decrementAndGet();
                }
            } else {
                if (current == null) {
                    activeScopes.incrementAndGet();
                }
                value.set(next);
            }
        }
    }

    public static TintContext currentSubmissionTint() {
        return SUBMISSION_TINT.get();
    }

    public static void withRenderedTint(Object submission, RenderType type, Runnable render) {
        TintContext context = submission instanceof TintSubmission tinted ? tinted.mca$getSkinTint() : null;
        RENDER_TINT.with(type.isOutline() ? null : context, render);
    }

    public static TintContext currentRenderTint() {
        return RENDER_TINT.get();
    }

    @Override
    public OrderedSubmitNodeCollector order(int order) {
        return new SkinTintBuffers(root, root.order(order), context);
    }

    @Override
    public <S> void submitModel(Model<? super S> model, S state, PoseStack poseStack, RenderType type,
                                int light, int overlay, int color, UvMapping uvMapping, int outline) {
        SUBMISSION_TINT.with(type.isOutline() ? null : context, () -> delegate.submitModel(model, state, poseStack, type, light,
                overlay, color, uvMapping, outline));
    }



    @Override
    public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack poseStack, RenderType type,
                                           int light, int overlay, int color, ModelFeatureRenderer.CrumblingOverlay crumbling) {
        delegate.submitCrumblingOverlay(model, state, poseStack, type, light, overlay, color, crumbling);
    }

    @Override
    public void submitCustomGeometry(PoseStack poseStack, RenderType type, CustomGeometryRenderer renderer) {
        delegate.submitCustomGeometry(poseStack, type, (pose, vertices) ->
                RENDER_TINT.with(type.isOutline() ? null : context, () -> renderer.render(pose, vertices)));
    }

    @Override
    public void submitShadow(PoseStack poseStack, float radius, List<EntityRenderState.ShadowPiece> pieces) {
        delegate.submitShadow(poseStack, radius, pieces);
    }

    @Override
    public void submitNameTag(PoseStack poseStack, Vec3 attachment, int offset, Component name,
                              boolean seeThrough, int light, CameraRenderState camera) {
        delegate.submitNameTag(poseStack, attachment, offset, name, seeThrough, light, camera);
    }

    @Override
    public void submitText(PoseStack poseStack, float x, float y, FormattedCharSequence string, boolean dropShadow,
                           Font.DisplayMode displayMode, int light, int color, int background, int outline) {
        delegate.submitText(poseStack, x, y, string, dropShadow, displayMode, light, color, background, outline);
    }

    @Override
    public void submitTextBackground(PoseStack poseStack, float x0, float y0, float x1, float y1,
                                     int color, Font.DisplayMode displayMode, int light) {
        delegate.submitTextBackground(poseStack, x0, y0, x1, y1, color, displayMode, light);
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
    public void submitMovingBlock(PoseStack poseStack, MovingBlockRenderState state, int outline) {
        delegate.submitMovingBlock(poseStack, state, outline);
    }

    @Override
    public void submitBlockModel(PoseStack poseStack, RenderType type, List<BlockStateModelPart> parts,
                                 int[] tintLayers, int light, int overlay, int outline) {
        delegate.submitBlockModel(poseStack, type, parts, tintLayers, light, overlay, outline);
    }

    @Override
    public void submitBreakingBlockModel(PoseStack poseStack, List<BlockStateModelPart> parts, int progress, boolean isBlockTranslucent) {
        delegate.submitBreakingBlockModel(poseStack, parts, progress, isBlockTranslucent);
    }

    @Override
    public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext, int light, int overlay,
                           int outline, int[] tintLayers, ItemQuads quads, ItemStackRenderState.FoilType foil) {
        delegate.submitItem(poseStack, displayContext, light, overlay, outline, tintLayers, quads, foil);
    }

    @Override
    public void submitShapeOutline(PoseStack poseStack, VoxelShape shape, RenderType type, int color, float width, boolean afterTerrain) {
        delegate.submitShapeOutline(poseStack, shape, type, color, width, afterTerrain);
    }

    @Override
    public void submitQuadParticleGroup(QuadParticleRenderState particles) {
        delegate.submitQuadParticleGroup(particles);
    }

    @Override
    public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group group, CameraRenderState camera, boolean onTop) {
        delegate.submitGizmoPrimitives(group, camera, onTop);
    }

}
