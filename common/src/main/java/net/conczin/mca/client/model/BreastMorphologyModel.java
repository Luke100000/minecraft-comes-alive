package net.conczin.mca.client.model;

import net.conczin.mca.client.render.DeferredPlayerPose;
import net.conczin.mca.client.render.HumanoidModelPose;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartNames;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.jspecify.annotations.Nullable;

import static net.conczin.mca.client.model.MCAModelGeometry.BREASTPLATE;
import static net.conczin.mca.client.model.MCAModelGeometry.BREAST_TRANSFORM;

public final class BreastMorphologyModel extends Model<BreastMorphologyModel.State> {
    private final ModelPart body;
    private final ModelPart breastTransform;
    private final ModelPart breastsWear;

    public record State(HumanoidModelPose pose, @Nullable DeferredPlayerPose deferredPose,
                        VillagerVisuals visuals, boolean bodyVisible, boolean showWear) {}

    public BreastMorphologyModel(ModelPart root) {
        super(root, RenderTypes::entityTranslucent);
        body = root.getChild(PartNames.BODY);
        breastTransform = body.getChild(BREAST_TRANSFORM);
        breastsWear = breastTransform.getChild(BREASTPLATE);
    }

    public @Nullable State capture(PlayerModel parent, AvatarRenderState state, VillagerVisuals visuals, boolean showWear) {
        if (!parent.root().visible || !parent.body.visible || !MCAModelMorphology.hasVisibleBreasts(visuals)) {
            return null;
        }
        var deferredPose = DeferredPlayerPose.forParent(state, parent);
        return new State(deferredPose == null ? HumanoidModelPose.capture(parent) : deferredPose.fallback().bones(), deferredPose,
                visuals, parent.root().visible && parent.body.visible, showWear);
    }

    @Override
    public void setupAnim(State state) {
        resetPose();
        var rendered = state.deferredPose() == null ? null : state.deferredPose().rendered();
        HumanoidModelPose pose = rendered == null ? state.pose() : rendered.bones();
        root().loadPose(pose.root());
        body.loadPose(pose.body());
        body.visible = state.bodyVisible();
        MCAModelMorphology.applyBreastDimensions(state.visuals(), breastTransform);
        breastsWear.visible = state.showWear() && breastTransform.visible;
    }
}
