package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.block.TombstoneBlock.Data;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;


public class TombstoneBlockEntityRenderer implements BlockEntityRenderer<TombstoneBlock.Data> {
    private final Font text;
    // The renderer is recreated on resource reload, when font metrics can change.
    private final Object textLayoutKey = new Object();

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
        matrices.scale(0.010416667F, 0.010416667F, 0.010416667F);
        matrices.mulPose(Axis.ZP.rotationDegrees(180));

        TombstoneBlock block = (TombstoneBlock) state.getBlock();

        matrices.mulPose(Axis.XP.rotationDegrees(block.getRotation()));

        Vec3 offset = block.getNameplateOffset();
        matrices.translate(offset.x(), offset.y(), offset.z());

        int maxLineWidth = block.getLineWidth();

        int maxHeight = block.getMaxTextHeight();
        FlowingText content = entity.getOrCreateText(textLayoutKey, I18n::get, raw -> FlowingText.Factory.wrapParagraphs(text, raw, maxLineWidth, maxHeight));

        // Centered in the space available, so a single line sits in the middle instead of at the top.
        matrices.translate(0, (maxHeight - content.height() * content.scale()) / 2, 0);
        matrices.scale(content.scale(), content.scale(), content.scale());
        Minecraft client = Minecraft.getInstance();
        var camera = client.getCameraEntity();
        double distanceSqr = camera == null ? Double.POSITIVE_INFINITY : entity.getBlockPos().distToCenterSqr(camera.position());
        boolean scoping = client.player != null && client.options.getCameraType().isFirstPerson() && client.player.isScoping();
        drawText(text, content, matrices, vertexConsumers, light, distanceSqr, scoping);

        matrices.popPose();
    }

    static void drawText(Font text, FlowingText content, PoseStack matrices, MultiBufferSource vertexConsumers,
                         int light, double distanceSqr, boolean scoping) {
        // Match SignRenderer's outline distance for white lettering.
        boolean outline = scoping || distanceSqr < 16 * 16;
        var pose = matrices.last().pose();
        for (FlowingText.Line line : content.lines()) {
            if (outline) {
                text.drawInBatch8xOutline(line.text(), line.x(), line.y(), 0xFFFFFFFF, 0xFF000000, pose, vertexConsumers, light);
            } else {
                text.drawInBatch(line.text(), line.x(), line.y(), 0xFFFFFFFF, false, pose, vertexConsumers,
                        Font.DisplayMode.POLYGON_OFFSET, 0, light);
            }
        }
    }
}
