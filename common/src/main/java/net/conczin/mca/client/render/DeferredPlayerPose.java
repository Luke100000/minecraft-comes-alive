package net.conczin.mca.client.render;

import net.conczin.mca.client.model.VillagerOverlayModel;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.jspecify.annotations.Nullable;

/** Links a skin submission to the layers that were queued for that same draw. */
public final class DeferredPlayerPose {
    private static final ThreadLocal<PrimarySubmission> PRIMARY_SUBMISSION = new ThreadLocal<>();

    private final PlayerModel parent;
    private @Nullable Snapshot fallback;
    private @Nullable Snapshot rendered;

    private DeferredPlayerPose(PlayerModel parent) {
        this.parent = parent;
    }

    public static void submitPrimary(PlayerModel parent, AvatarRenderState state, Runnable submit) {
        var previous = PRIMARY_SUBMISSION.get();
        var primary = new PrimarySubmission(state, new DeferredPlayerPose(parent));
        PRIMARY_SUBMISSION.set(primary);
        try {
            submit.run();
        } finally {
            if (previous == null) {
                PRIMARY_SUBMISSION.remove();
            } else {
                PRIMARY_SUBMISSION.set(previous);
            }
        }
    }

    public static @Nullable DeferredPlayerPose claimPrimary(PlayerModel parent, AvatarRenderState state) {
        var primary = PRIMARY_SUBMISSION.get();
        if (primary == null || primary.claimed || primary.state != state || primary.pose.parent != parent) {
            return null;
        }
        primary.claimed = true;
        VillagerStateHolder.require(state).mca$setDeferredPlayerPose(primary.pose);
        return primary.pose;
    }

    private static final class PrimarySubmission {
        private final AvatarRenderState state;
        private final DeferredPlayerPose pose;
        private boolean claimed;

        private PrimarySubmission(AvatarRenderState state, DeferredPlayerPose pose) {
            this.state = state;
            this.pose = pose;
        }
    }

    public static @Nullable DeferredPlayerPose forParent(AvatarRenderState state, PlayerModel parent) {
        DeferredPlayerPose pose = VillagerStateHolder.require(state).mca$getDeferredPlayerPose();
        return pose != null && pose.parent == parent ? pose : null;
    }

    public static void render(ModelFeatureRenderer.Submit<?> submit, Runnable draw) {
        if (submit.model() instanceof VillagerOverlayModel overlay && submit.state() instanceof AvatarRenderState state) {
            overlay.applyRenderedPose(state);
        }
        DeferredPlayerPose pose = (Object) submit instanceof Submission submission
                ? submission.mca$getDeferredPlayerPose() : null;
        draw.run();
        if (pose != null) {
            pose.captureRendered();
        }
    }

    public void captureRendered() {
        rendered = Snapshot.capture(parent);
    }

    public Snapshot fallback() {
        if (fallback == null) {
            fallback = Snapshot.capture(parent);
        }
        return fallback;
    }

    public @Nullable Snapshot rendered() {
        return rendered;
    }

    public record Snapshot(HumanoidModelPose bones, PartPose hat) {
        public static Snapshot capture(PlayerModel model) {
            return new Snapshot(HumanoidModelPose.capture(model), HumanoidModelPose.capturePart(model.hat));
        }

        public void applyTo(PlayerModel model) {
            bones.applyTo(model);
            model.hat.loadPose(hat);
        }
    }

    public interface Submission {
        @Nullable DeferredPlayerPose mca$getDeferredPlayerPose();
    }
}
