package net.conczin.mca.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.block.TombstoneBlock.Data;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public class TombstoneBlockEntityRenderer implements BlockEntityRenderer<Data, TombstoneBlockEntityRenderState> {
    private final Font font;
    // A new renderer on resource reload invalidates existing font and language layout.
    private final Object textLayoutKey = new Object();

    public TombstoneBlockEntityRenderer(BlockEntityRendererProvider.Context context) {
        this.font = context.font();
    }

    @Override
    public int getViewDistance() {
        return 32;
    }

    @Override
    public TombstoneBlockEntityRenderState createRenderState() {
        return new TombstoneBlockEntityRenderState();
    }

    @Override
    public void extractRenderState(Data entity, TombstoneBlockEntityRenderState state, float partialTicks, Vec3 cameraPosition, @Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTicks, cameraPosition, breakProgress);
        BlockState blockState = entity.getBlockState();
        if (!entity.hasContent() || !(blockState.getBlock() instanceof TombstoneBlock block)) {
            state.text = null;
            return;
        }

        state.yaw = -blockState.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite().toYRot();
        state.rotation = block.getRotation();
        state.offset = block.getNameplateOffset();
        int maxHeight = block.getMaxTextHeight();
        FlowingText text = entity.getOrCreateText(textLayoutKey, I18n::get,
                raw -> FlowingText.Factory.wrapParagraphs(font, raw, block.getLineWidth(), maxHeight));
        state.text = text;
        state.textTop = (maxHeight - text.height() * text.scale()) / 2;
        var client = Minecraft.getInstance();
        boolean scoping = client.player != null && client.options.getCameraType().isFirstPerson() && client.player.isScoping();
        state.outline = shouldOutline(entity.getBlockPos().distToCenterSqr(cameraPosition), scoping);
    }

    @Override
    public void submit(TombstoneBlockEntityRenderState state, PoseStack matrices, SubmitNodeCollector collector, CameraRenderState camera) {
        FlowingText text = state.text;
        if (text == null) {
            return;
        }

        matrices.pushPose();
        matrices.translate(0.5, 0.5, 0.5);
        matrices.mulPose(Axis.YP.rotationDegrees(state.yaw));
        matrices.scale(1.0F / 96, 1.0F / 96, 1.0F / 96);
        matrices.mulPose(Axis.ZP.rotationDegrees(180));
        matrices.mulPose(Axis.XP.rotationDegrees(state.rotation));
        Vec3 offset = state.offset;
        matrices.translate(offset.x(), offset.y() + state.textTop, offset.z());
        matrices.scale(text.scale(), text.scale(), text.scale());

        submitText(state, matrices, collector);
        matrices.popPose();
    }

    static void submitText(TombstoneBlockEntityRenderState state, PoseStack matrices, SubmitNodeCollector collector) {
        for (FlowingText.Line line : state.text.lines()) {
            collector.submitText(matrices, line.x(), line.y(), line.text(), false, Font.DisplayMode.POLYGON_OFFSET,
                    state.lightCoords, 0xFFFFFFFF, 0, state.outline ? 0xFF000000 : 0);
        }
    }

    static boolean shouldOutline(double distanceSqr, boolean scoping) {
        return scoping || distanceSqr < 16 * 16;
    }
}
