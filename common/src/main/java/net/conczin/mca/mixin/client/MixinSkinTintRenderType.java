package net.conczin.mca.mixin.client;

import com.mojang.blaze3d.vertex.MeshData;
import net.conczin.mca.client.render.SkinTintRanges;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderType.class)
abstract class MixinSkinTintRenderType {
    @Inject(method = "draw", at = @At("HEAD"))
    private void mca$tintSkinMesh(MeshData mesh, CallbackInfo ci) {
        SkinTintRanges.Result result = (SkinTintRanges.Result) (Object)
                ((MixinSkinTintMesh) (Object) mesh).mca$getVertexBuffer();
        SkinTintRanges ranges = result.mca$takeSkinTintRanges();
        if (ranges != null) {
            ranges.apply((RenderType) (Object) this, mesh.vertexBuffer(), mesh.drawState().format());
        }
    }
}
