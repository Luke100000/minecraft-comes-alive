package net.conczin.mca.mixin.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MeshData.class)
public interface MixinSkinTintMesh {
    @Accessor("vertexBuffer")
    ByteBufferBuilder.Result mca$getVertexBuffer();
}
