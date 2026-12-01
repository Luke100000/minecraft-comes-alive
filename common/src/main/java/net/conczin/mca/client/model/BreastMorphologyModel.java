package net.conczin.mca.client.model;

import net.conczin.mca.client.render.HumanoidModelPose;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartNames;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.rendertype.RenderTypes;

import static net.conczin.mca.client.model.MCAModelGeometry.BREASTPLATE;
import static net.conczin.mca.client.model.MCAModelGeometry.BREAST_TRANSFORM;

public final class BreastMorphologyModel extends Model<BreastMorphologyModel.State> {
    private final ModelPart body;
    private final ModelPart breastTransform;
    private final ModelPart breastsWear;

    public record State(HumanoidModelPose pose, VillagerVisuals visuals, boolean bodyVisible, boolean showWear) {}

    public BreastMorphologyModel(ModelPart root) {
        super(root, RenderTypes::entityTranslucent);
        body = root.getChild(PartNames.BODY);
        breastTransform = body.getChild(BREAST_TRANSFORM);
        breastsWear = breastTransform.getChild(BREASTPLATE);
    }

    public State capture(PlayerModel parent, VillagerVisuals visuals, boolean showWear) {
        return new State(HumanoidModelPose.capture(parent), visuals, parent.root().visible && parent.body.visible, showWear);
    }

    @Override
    public void setupAnim(State state) {
        resetPose();
        root().loadPose(state.pose().root());
        body.loadPose(state.pose().body());
        body.visible = state.bodyVisible();
        MCAModelMorphology.applyBreastDimensions(state.visuals(), breastTransform);
        breastsWear.visible = state.showWear() && breastTransform.visible;
    }
}
