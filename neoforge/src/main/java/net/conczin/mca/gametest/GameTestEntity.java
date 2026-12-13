package net.conczin.mca.gametest;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.TagValueOutput;

/** Saves a real entity through the 26.x value IO API for fixtures that edit the resulting snapshot. */
public final class GameTestEntity {
    private GameTestEntity() {
    }

    public static boolean save(Entity entity, CompoundTag snapshot) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, entity.registryAccess());
        if (!entity.save(output)) {
            return false;
        }
        snapshot.merge(output.buildResult());
        return true;
    }
}
