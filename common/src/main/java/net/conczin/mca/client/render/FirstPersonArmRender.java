package net.conczin.mca.client.render;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import org.jspecify.annotations.Nullable;

/** Associates the first-person skin and clothing submissions for a single hand draw. */
public final class FirstPersonArmRender {
    private static final ThreadLocal<FirstPersonArmRender> SUBMITTING = new ThreadLocal<>();

    private final ModelPart skinArm;
    private final Clothing clothing;
    private PartPose skinPose;

    private FirstPersonArmRender(ModelPart skinArm, Clothing clothing) {
        this.skinArm = skinArm;
        this.clothing = clothing;
        this.skinPose = capturePose(skinArm);
    }

    public record Clothing(ModelPart arm, ModelPart sleeve) {
        private void applyPose(PartPose pose) {
            arm.loadPose(pose);
            sleeve.resetPose();
            arm.visible = true;
            sleeve.visible = true;
        }
    }

    public interface Submission {
        @Nullable FirstPersonArmRender mca$getFirstPersonArm();
    }

    public static void submit(ModelPart skinArm, ModelPart skinSleeve, Runnable submitSkin,
                              @Nullable Clothing clothing, Runnable submitClothing) {
        skinSleeve.visible = false;
        FirstPersonArmRender previous = SUBMITTING.get();
        FirstPersonArmRender pair = clothing == null ? null : new FirstPersonArmRender(skinArm, clothing);
        if (pair == null) {
            SUBMITTING.remove();
        } else {
            SUBMITTING.set(pair);
        }
        try {
            submitSkin.run();
            if (clothing != null) {
                submitClothing.run();
            }
        } finally {
            if (previous == null) {
                SUBMITTING.remove();
            } else {
                SUBMITTING.set(previous);
            }
        }
    }

    @Nullable
    public static FirstPersonArmRender currentSubmission(ModelPart part) {
        FirstPersonArmRender pair = SUBMITTING.get();
        return pair != null && (part == pair.skinArm || part == pair.clothing.arm()) ? pair : null;
    }

    public static void render(Object submission, ModelPart part, Runnable draw) {
        FirstPersonArmRender pair = submission instanceof Submission arm ? arm.mca$getFirstPersonArm() : null;
        // Solid skin is rendered before translucent clothing. Keep a snapshot for each
        // submission because another draw can mutate the shared player model in between.
        if (pair != null && part == pair.clothing.arm()) {
            pair.clothing.applyPose(pair.skinPose);
        }
        draw.run();
        if (pair != null && part == pair.skinArm) {
            pair.skinPose = capturePose(part);
        }
    }

    private static PartPose capturePose(ModelPart part) {
        return new PartPose(part.x, part.y, part.z, part.xRot, part.yRot, part.zRot,
                part.xScale, part.yScale, part.zScale);
    }
}
