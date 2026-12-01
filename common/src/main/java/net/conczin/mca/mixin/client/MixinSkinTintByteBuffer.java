package net.conczin.mca.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.conczin.mca.client.render.SkinTintBuffers;
import net.conczin.mca.client.render.SkinTintRanges;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ByteBufferBuilder.class)
abstract class MixinSkinTintByteBuffer {
    @Shadow private long writeOffset;
    @Shadow private long nextResultOffset;
    @Unique private SkinTintRanges mca$skinTintRanges;

    @ModifyReturnValue(method = "reserve", at = @At("RETURN"))
    private long mca$recordSkinVertices(long pointer, int size) {
        SkinTintBuffers.TintContext context = SkinTintBuffers.currentRenderTint();
        if (context != null && size > 0) {
            if (mca$skinTintRanges == null) {
                mca$skinTintRanges = new SkinTintRanges();
            }
            mca$skinTintRanges.record(writeOffset - size, writeOffset, context);
        }
        return pointer;
    }

    @WrapMethod(method = "build")
    private ByteBufferBuilder.Result mca$transferSkinTintRanges(Operation<ByteBufferBuilder.Result> original) {
        long start = nextResultOffset;
        ByteBufferBuilder.Result result = original.call();
        if (result != null && mca$skinTintRanges != null) {
            mca$skinTintRanges.rebase(start);
            ((SkinTintRanges.Result) (Object) result).mca$setSkinTintRanges(mca$skinTintRanges);
            mca$skinTintRanges = null;
        }
        return result;
    }

    @Inject(method = "discardResults", at = @At("HEAD"))
    private void mca$rebaseSkinTintRanges(CallbackInfo ci) {
        if (mca$skinTintRanges != null) {
            mca$skinTintRanges.rebase(nextResultOffset);
        }
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void mca$clearSkinTintRanges(CallbackInfo ci) {
        mca$skinTintRanges = null;
    }
}
