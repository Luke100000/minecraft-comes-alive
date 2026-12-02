package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.conczin.mca.client.render.SkinTintRanges;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer$Group")
abstract class MixinSkinTintDrawGroup {
    @ModifyReturnValue(method = "getOrAddDraw", at = @At("RETURN"))
    private StagedVertexBuffer.Draw mca$captureDrawType(StagedVertexBuffer.Draw draw, RenderType type) {
        ((SkinTintRanges.DrawType) (Object) draw).mca$setRenderType(type);
        return draw;
    }
}
