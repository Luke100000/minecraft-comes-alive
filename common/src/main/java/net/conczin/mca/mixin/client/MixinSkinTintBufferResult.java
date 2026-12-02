package net.conczin.mca.mixin.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.conczin.mca.client.render.SkinTintRanges;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ByteBufferBuilder.Result.class)
abstract class MixinSkinTintBufferResult implements SkinTintRanges.Result {
    @Unique private SkinTintRanges mca$skinTintRanges;

    @Override
    public void mca$setSkinTintRanges(SkinTintRanges ranges) {
        mca$skinTintRanges = ranges;
    }

    @Override
    public SkinTintRanges mca$takeSkinTintRanges() {
        SkinTintRanges ranges = mca$skinTintRanges;
        mca$skinTintRanges = null;
        return ranges;
    }
}
