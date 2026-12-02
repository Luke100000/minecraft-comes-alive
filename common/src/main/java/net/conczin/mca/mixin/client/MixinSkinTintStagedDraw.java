package net.conczin.mca.mixin.client;

import com.mojang.blaze3d.vertex.MeshData;
import net.conczin.mca.client.render.SkinTintRanges;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(StagedVertexBuffer.Draw.class)
abstract class MixinSkinTintStagedDraw implements SkinTintRanges.DrawType {
    @Unique
    private RenderType mca$renderType;

    @Override
    public void mca$setRenderType(RenderType type) {
        mca$renderType = type;
    }

    @Inject(method = "append", at = @At("HEAD"))
    private void mca$tintSkinMesh(MeshData mesh, CallbackInfo ci) {
        SkinTintRanges.Result result = (SkinTintRanges.Result) (Object) mesh.vertexBufferSlice();
        SkinTintRanges ranges = result.mca$takeSkinTintRanges();
        if (ranges != null && mca$renderType != null) {
            ranges.apply(mca$renderType, mesh.vertexBuffer(), mesh.drawState().format());
        }
    }
}
