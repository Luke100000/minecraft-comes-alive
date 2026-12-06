package net.conczin.mca.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.conczin.mca.block.TombstoneBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(ServerPlayerGameMode.class)
abstract class MixinServerPlayerGameMode {
    @Shadow
    protected ServerLevel level;

    @WrapMethod(method = "destroyBlock")
    private boolean mca$finishTombstoneBreak(BlockPos pos, Operation<Boolean> original) {
        if (level.getBlockEntity(pos) instanceof TombstoneBlock.Data grave) {
            return grave.breakByPlayer(level, () -> original.call(pos));
        }
        return original.call(pos);
    }
}
