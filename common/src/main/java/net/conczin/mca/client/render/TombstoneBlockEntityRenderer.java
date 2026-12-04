package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.block.TombstoneBlock.Data;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;


public class TombstoneBlockEntityRenderer implements BlockEntityRenderer<TombstoneBlock.Data> {
    private final Font text;

    public TombstoneBlockEntityRenderer(BlockEntityRendererProvider.Context context) {
        text = context.getFont();
    }

    @Override
    public int getViewDistance() {
        return 32;
    }

    @Override
    public void render(Data entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        if (!entity.hasContent()) {
            return;
        }

        BlockState state = entity.getBlockState();

        matrices.pushPose();
        matrices.translate(0.5, 0.5, 0.5);

        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();

        matrices.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        matrices.translate(0, 0, 0);
        matrices.scale(0.010416667F, 0.010416667F, 0.010416667F);
        matrices.mulPose(Axis.ZP.rotationDegrees(180));

        TombstoneBlock block = (TombstoneBlock) state.getBlock();

        matrices.mulPose(Axis.XP.rotationDegrees(block.getRotation()));

        Vec3 offset = block.getNameplateOffset();
        matrices.translate(offset.x(), offset.y(), offset.z());

        int maxLineWidth = block.getLineWidth();

        int maxHeight = block.getMaxTextHeight();
        FlowingText content = entity.getOrCreateText(I18n::get, raw -> FlowingText.Factory.wrapParagraphs(text, raw, maxLineWidth, maxHeight));

        // Centered in the space available, so a single line sits in the middle instead of at the top.
        matrices.translate(0, (maxHeight - content.height() * content.scale()) / 2, 0);
        matrices.scale(content.scale(), content.scale(), content.scale());
        drawText(text, content, matrices, vertexConsumers, light);

        matrices.popPose();
    }

    private void drawText(Font text, FlowingText content, PoseStack matrices, MultiBufferSource vertexConsumers, int light) {
        for (int i = 0; i < content.lines().size(); i++) {
            FormattedCharSequence line = content.lines().get(i);
            float x = -text.width(line) / 2F;

            text.drawInBatch8xOutline(line, x, content.offsets().get(i), 0xFFFFFFFF, 0xFF000000, matrices.last().pose(), vertexConsumers, light);
        }
    }
}
