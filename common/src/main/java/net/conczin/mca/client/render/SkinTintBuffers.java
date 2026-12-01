package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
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
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;
import java.util.function.IntConsumer;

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

    /** Skin texture identities carried through deferred model submissions. */
    public record TintContext(Identifier wide, Identifier slim, int skinTint) {
        boolean matches(RenderType type) {
            return SkinTintBuffers.matches(type, wide, slim);
        }
    }

    /** Implemented by the client mixin on vanilla's immutable submission records. */
    public interface TintSubmission {
        TintContext mca$getSkinTint();
    }

    public static TintContext currentSubmissionTint() {
        return SUBMISSION_TINT.get();
    }

    public static void withRenderedTint(Object submission, RenderType type, int color, IntConsumer render) {
        TintContext context = submission instanceof TintSubmission tinted ? tinted.mca$getSkinTint() : null;
        withTint(RENDER_TINT, type.isOutline() ? null : context, () -> render.accept(color));
    }

    public static TintContext currentRenderTint() {
        return RENDER_TINT.get();
    }

    private static <T> void withTint(ThreadLocal<T> slot, T context, Runnable action) {
        T previous = slot.get();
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
        TintContext context = new TintContext(wideTexture, slimTexture, tint);
        withTint(SUBMISSION_TINT, type.isOutline() ? null : context, () -> delegate.submitModel(model, state, poseStack, type, light,
                overlay, color, sprite, outline, crumbling));
    }

    @Override
    public void submitModelPart(ModelPart part, PoseStack poseStack, RenderType type, int light, int overlay,
                                TextureAtlasSprite sprite, boolean sheeted, boolean hasFoil, int color,
                                ModelFeatureRenderer.CrumblingOverlay crumbling, int outline) {
        TintContext context = new TintContext(wideTexture, slimTexture, tint);
        withTint(SUBMISSION_TINT, type.isOutline() ? null : context, () -> delegate.submitModelPart(part, poseStack, type, light,
                overlay, sprite, sheeted, hasFoil, color, crumbling, outline));
    }

    @Override
    public void submitCustomGeometry(PoseStack poseStack, RenderType type, CustomGeometryRenderer renderer) {
        TintContext context = new TintContext(wideTexture, slimTexture, tint);
        delegate.submitCustomGeometry(poseStack, type, (pose, vertices) ->
                withTint(RENDER_TINT, type.isOutline() ? null : context, () -> renderer.render(pose, vertices)));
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

}
