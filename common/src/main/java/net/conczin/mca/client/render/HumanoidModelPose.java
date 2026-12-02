package net.conczin.mca.client.render;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;

/**
 * Snapshot of the canonical humanoid bones for Minecraft's deferred model renderer.
 */
public record HumanoidModelPose(
        PartPose root,
        PartPose head,
        PartPose body,
        PartPose leftArm,
        PartPose rightArm,
        PartPose leftLeg,
        PartPose rightLeg
) {
    public static HumanoidModelPose capture(HumanoidModel<?> model) {
        return new HumanoidModelPose(
                capturePart(model.root()),
                capturePart(model.head),
                capturePart(model.body),
                capturePart(model.leftArm),
                capturePart(model.rightArm),
                capturePart(model.leftLeg),
                capturePart(model.rightLeg)
        );
    }

    private static PartPose capturePart(ModelPart part) {
        return new PartPose(part.x, part.y, part.z, part.xRot, part.yRot, part.zRot,
                part.xScale, part.yScale, part.zScale);
    }

    public void applyTo(HumanoidModel<?> model) {
        model.root().loadPose(root);
        model.head.loadPose(head);
        model.body.loadPose(body);
        model.leftArm.loadPose(leftArm);
        model.rightArm.loadPose(rightArm);
        model.leftLeg.loadPose(leftLeg);
        model.rightLeg.loadPose(rightLeg);
    }
}
