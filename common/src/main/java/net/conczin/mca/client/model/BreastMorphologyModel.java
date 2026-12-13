package net.conczin.mca.client.model;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.conczin.mca.entity.VillagerLike;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartNames;
import net.minecraft.world.entity.LivingEntity;

import static net.conczin.mca.client.model.MCAModelGeometry.BREASTPLATE;
import static net.conczin.mca.client.model.MCAModelGeometry.BREAST_TRANSFORM;

public final class BreastMorphologyModel {
    private final ModelPart breastTransform;
    private final ModelPart breastsWear;

    public BreastMorphologyModel(ModelPart root) {
        ModelPart body = root.getChild(PartNames.BODY);
        breastTransform = body.getChild(BREAST_TRANSFORM);
        breastsWear = breastTransform.getChild(BREASTPLATE);
    }

    public boolean apply(VillagerLike<?> villager, boolean showWear) {
        MCAModelMorphology.applyBreastDimensions(villager, breastTransform);
        breastsWear.visible = showWear && breastTransform.visible;
        return breastTransform.visible;
    }

    public <T extends LivingEntity> void render(
            PlayerModel<T> parent,
            PoseStack matrices,
            VertexConsumer vertices,
            int light,
            int overlay,
            int color
    ) {
        if (!parent.body.visible || !breastTransform.visible) {
            return;
        }

        matrices.pushPose();
        try {
            parent.body.translateAndRotate(matrices);
            breastTransform.render(matrices, vertices, light, overlay, color);
        } finally {
            matrices.popPose();
        }
    }
}
