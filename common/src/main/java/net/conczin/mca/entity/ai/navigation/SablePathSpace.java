package net.conczin.mca.entity.ai.navigation;

import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Sable stores terrain in a plot. Keep the structure, never a snapshot of its moving pose. */
final class SablePathSpace {
    private final Level level;
    private final SubLevelAccess structure;

    private SablePathSpace(Level level, SubLevelAccess structure) {
        this.level = level;
        this.structure = structure;
    }

    @Nullable
    static SablePathSpace tracking(Mob mob) {
        SubLevelAccess structure = SableCompanion.INSTANCE.getTrackingSubLevel(mob);
        return structure == null ? null : new SablePathSpace(mob.level(), structure);
    }

    Vec3 local(Vec3 position) {
        return structure.logicalPose().transformPositionInverse(position);
    }

    BlockPos local(BlockPos pos) {
        return SableCompanion.INSTANCE.getContaining(level, pos) == structure ? pos : BlockPos.containing(local(pos.getCenter()));
    }

    Set<BlockPos> localTargets(Set<BlockPos> targets) {
        Set<BlockPos> result = new HashSet<>();
        for (BlockPos target : targets) result.add(local(target));
        return result;
    }

    Map<BlockPos, BlockState> localStates(Map<BlockPos, BlockState> proposed) {
        if (proposed.isEmpty()) return proposed;
        Map<BlockPos, BlockState> result = new HashMap<>();
        proposed.forEach((pos, state) -> result.put(local(pos), state));
        return result;
    }

    Vec3 world(Vec3 position) {
        return structure.logicalPose().transformPosition(position);
    }
}
