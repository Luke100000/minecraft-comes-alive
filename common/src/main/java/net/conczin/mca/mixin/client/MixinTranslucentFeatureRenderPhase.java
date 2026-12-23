package net.conczin.mca.mixin.client;

import it.unimi.dsi.fastutil.ints.IntComparator;
import net.minecraft.client.renderer.feature.phase.TranslucentFeatureRenderPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(TranslucentFeatureRenderPhase.class)
abstract class MixinTranslucentFeatureRenderPhase {
    // Match vanilla 26.3: keep submission order at equal distances while retaining depth sorting.
    @ModifyArg(method = "sortIndices", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/ints/IntArrays;unstableSort([ILit/unimi/dsi/fastutil/ints/IntComparator;)V"), index = 1)
    private IntComparator mca$preserveSubmissionOrder(IntComparator comparator) {
        return (first, second) -> {
            int byDistance = comparator.compare(first, second);
            return byDistance != 0 ? byDistance : Integer.compare(first, second);
        };
    }
}
