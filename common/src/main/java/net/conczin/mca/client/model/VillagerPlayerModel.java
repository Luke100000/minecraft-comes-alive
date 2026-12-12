package net.conczin.mca.client.model;

import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;

public class VillagerPlayerModel<T extends LivingEntity> extends PlayerModel<T> {
    private final boolean overlay;
    private HeadScale undistortedHead;
    private HeadScale undistortedHat;

    public VillagerPlayerModel(ModelPart root, boolean slim) {
        this(root, slim, false);
    }

    protected VillagerPlayerModel(ModelPart root, boolean slim, boolean overlay) {
        super(root, slim);
        this.overlay = overlay;
        if (!overlay) {
            hidePlayerWears();
        }
    }

    @Override
    public void prepareMobModel(T entity, float limbAngle, float limbDistance, float tickDelta) {
        if (overlay || !(entity instanceof VillagerLike<?> villager)) {
            super.prepareMobModel(entity, limbAngle, limbDistance, tickDelta);
            return;
        }

        updateArmPoses(entity);
        super.prepareMobModel(entity, limbAngle, limbDistance, tickDelta);
        // MCA owns villager age proportions through VillagerDimensions. Keep vanilla's
        // AgeableListModel baby transform disabled for the base model and every layer
        // that copies render state from it.
        young = false;
        riding |= villager.getAgeState() == AgeState.BABY;
    }

    private void updateArmPoses(T entity) {
        leftArmPose = ArmPose.EMPTY;
        rightArmPose = ArmPose.EMPTY;

        applyArmPose(entity, InteractionHand.MAIN_HAND, getArmPose(entity, InteractionHand.MAIN_HAND));
        applyArmPose(entity, InteractionHand.OFF_HAND, getArmPose(entity, InteractionHand.OFF_HAND));
    }

    private HumanoidModel.ArmPose getArmPose(T entity, InteractionHand hand) {
        ItemStack stack = entity.getItemInHand(hand);
        if (stack.isEmpty()) {
            return ArmPose.EMPTY;
        }

        if (entity.isUsingItem() && entity.getUsedItemHand() == hand && entity.getUseItemRemainingTicks() > 0) {
            UseAnim useAnimation = stack.getUseAnimation();
            if (useAnimation == UseAnim.BOW) {
                return ArmPose.BOW_AND_ARROW;
            }
            if (useAnimation == UseAnim.CROSSBOW) {
                return ArmPose.CROSSBOW_CHARGE;
            }
        } else if (!entity.swinging && stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack)) {
            return ArmPose.CROSSBOW_HOLD;
        }

        return ArmPose.EMPTY;
    }

    private void applyArmPose(T entity, InteractionHand hand, HumanoidModel.ArmPose pose) {
        if (pose == ArmPose.EMPTY) {
            return;
        }

        if ((hand == InteractionHand.MAIN_HAND) == (entity.getMainArm() == HumanoidArm.RIGHT)) {
            rightArmPose = pose;
        } else {
            leftArmPose = pose;
        }
    }

    @Override
    public void setupAnim(
            T entity,
            float limbAngle,
            float limbDistance,
            float animationProgress,
            float headYaw,
            float headPitch
    ) {
        restoreHeadScale();
        if (overlay || !(entity instanceof VillagerLike<?> villager)) {
            super.setupAnim(entity, limbAngle, limbDistance, animationProgress, headYaw, headPitch);
            return;
        }

        if (villager.getAgeState() == AgeState.BABY && !entity.isPassenger()) {
            limbDistance = (float) Math.sin(animationProgress / 12F);
            limbAngle = (float) Math.cos(animationProgress / 9F) * 3;
            headYaw += (float) Math.sin(animationProgress / 2F);
        }

        if (entity.isBaby()) {
            limbAngle /= 3.0F;
        }
        limbAngle /= 0.2F + villager.getVisualVerticalScaleFactor();

        float headScale = villager.getVillagerDimensions().getHead();
        if (headScale != 1.0F) {
            undistortedHead = HeadScale.capture(head);
            undistortedHat = HeadScale.capture(hat);
        }
        super.setupAnim(entity, limbAngle, limbDistance, animationProgress, headYaw, headPitch);
        applyPanicAnimation(villager, animationProgress);
        MCAModelMorphology.applyHeadScale(head, hat, headScale);
        hidePlayerWears();
        if (entity instanceof ZombieVillagerEntityMCA) {
            AnimationUtils.animateZombieArms(leftArm, rightArm, false, attackTime, animationProgress);
        }
    }

    /** Discards only the temporary scale introduced by the previous MCA pose. */
    public void restoreHeadScale() {
        if (undistortedHead == null) return;

        undistortedHead.restore(head);
        undistortedHat.restore(hat);
        undistortedHead = null;
        undistortedHat = null;
    }

    private record HeadScale(float x, float y, float z) {
        static HeadScale capture(ModelPart part) {
            return new HeadScale(part.xScale, part.yScale, part.zScale);
        }

        void restore(ModelPart part) {
            part.xScale = x;
            part.yScale = y;
            part.zScale = z;
        }
    }

    private void applyPanicAnimation(VillagerLike<?> villager, float animationProgress) {
        if (!villager.getVillagerBrain().isPanicking()) {
            return;
        }

        float toRadians = (float) Math.PI / 180;
        float armRaise = (((float) Math.sin(animationProgress / 5) * 30 - 180)
                          + ((float) Math.sin(animationProgress / 3) * 3))
                         * toRadians;
        float waveSideways = ((float) Math.sin(animationProgress / 2) * 12 - 17) * toRadians;

        leftArm.xRot = armRaise;
        leftArm.zRot = -waveSideways;
        rightArm.xRot = -armRaise;
        rightArm.zRot = waveSideways;
    }

    private void hidePlayerWears() {
        jacket.visible = false;
        leftSleeve.visible = false;
        rightSleeve.visible = false;
        leftPants.visible = false;
        rightPants.visible = false;
    }

    @Override
    public void setAllVisible(boolean visible) {
        super.setAllVisible(visible);
        if (visible && !overlay) {
            hidePlayerWears();
        }
    }

}
