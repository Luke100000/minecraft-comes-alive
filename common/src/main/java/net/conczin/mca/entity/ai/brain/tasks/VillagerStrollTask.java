package net.conczin.mca.entity.ai.brain.tasks;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.OneShot;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;

import java.util.Set;

/** Keep vanilla destination selection, but distinguish a casual stroll from a directed journey. */
public final class VillagerStrollTask extends OneShot<PathfinderMob> {
    private final OneShot<PathfinderMob> stroll;

    public VillagerStrollTask(OneShot<PathfinderMob> stroll) {
        this.stroll = stroll;
    }

    @Override
    public boolean trigger(ServerLevel level, PathfinderMob mob, long time) {
        var brain = mob.getBrain();
        WalkTarget previous = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (!stroll.trigger(level, mob, time)) return false;

        // StrollAroundPoi can succeed on cooldown without publishing a new target.
        WalkTarget target = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (target != null && target != previous) {
            brain.setMemory(MemoryModuleType.WALK_TARGET, new StrollWalkTarget(target));
        }
        return true;
    }

    @Override
    public Set<MemoryModuleType<?>> getRequiredMemories() {
        return stroll.getRequiredMemories();
    }

    public static final class StrollWalkTarget extends WalkTarget {
        private StrollWalkTarget(WalkTarget target) {
            super(target.getTarget(), target.getSpeedModifier(), target.getCloseEnoughDist());
        }
    }
}
