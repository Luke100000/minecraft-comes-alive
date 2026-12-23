package net.conczin.mca.client.model;

import net.conczin.mca.client.render.VillagerStateHolder;
import net.conczin.mca.client.render.VillagerVisuals;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import org.jspecify.annotations.Nullable;

import static net.conczin.mca.client.model.MCAModelGeometry.BREAST_TRANSFORM;

/** Shared MCA humanoid armour model for villagers and genetics-enabled players. */
public class MCAArmorModel<S extends HumanoidRenderState> extends HumanoidModel<S> {
    private final @Nullable ModelPart breastTransform;

    public MCAArmorModel(ModelPart root) {
        super(root);
        breastTransform = body.hasChild(BREAST_TRANSFORM) ? body.getChild(BREAST_TRANSFORM) : null;
    }

    @Override
    public void setupAnim(S state) {
        super.setupAnim(state);
        if (state instanceof VillagerStateHolder holder && holder.mca$getVisuals() != null) {
            var pose = holder.mca$getHumanoidModelPose();
            if (pose != null) {
                pose.applyTo(this);
            } else {
                MCAModelMorphology.applyHeadScale(head, hat, holder.mca$getVisuals().dimensions().getHead());
            }
            applyMorphology(holder.mca$getVisuals());
        } else {
            hideMorphology();
        }
    }

    public void applyMorphology(VillagerVisuals visuals) {
        if (breastTransform != null) {
            MCAModelMorphology.applyBreastDimensions(visuals, breastTransform);
        }
    }

    public void hideMorphology() {
        if (breastTransform != null) {
            breastTransform.visible = false;
        }
    }
}
