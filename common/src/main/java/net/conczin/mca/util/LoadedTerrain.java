package net.conczin.mca.util;

import net.conczin.mca.MCA;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Non-loading terrain reads for repeated block scans on the game thread. */
public final class LoadedTerrain {
    private static final boolean EARTH_PLATFORM = MCA.platformHelper.isModLoaded("earthplatform");

    private LoadedTerrain() {}

    @Nullable
    public static BlockGetter at(Level level, BlockPos pos) {
        // Earth can store cubes even inside the carrier's normal height range.
        if (EARTH_PLATFORM || level.isOutsideBuildHeight(pos)) {
            return WorldUtils.isBlockLoaded(level, pos) ? level : null;
        }
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }
}
