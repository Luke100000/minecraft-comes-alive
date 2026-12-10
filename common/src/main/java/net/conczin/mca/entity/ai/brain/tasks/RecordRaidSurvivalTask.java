package net.conczin.mca.entity.ai.brain.tasks;

import com.google.common.collect.ImmutableMap;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.raid.Raid;
import org.jetbrains.annotations.Nullable;

/** Records one raid-victory fact per raid while the villager is in its existing RAID activity. */
public final class RecordRaidSurvivalTask extends Behavior<VillagerEntityMCA> {
    @Nullable
    private Raid currentRaid;

    public RecordRaidSurvivalTask() {
        // Stay running through the 600-tick victory window instead of searching every tick.
        super(ImmutableMap.of(), 1_200);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, VillagerEntityMCA villager) {
        Raid raid = level.getRaidAt(villager.blockPosition());
        if (raid == null || !raid.isVictory() || villager.getRecentVillagerEvents().hasSurvivedRaid(raid)) {
            return false;
        }
        currentRaid = raid;
        return true;
    }

    @Override
    protected void start(ServerLevel level, VillagerEntityMCA villager, long gameTime) {
        villager.getRecentVillagerEvents().recordRaidVictory(currentRaid);
    }

    @Override
    protected boolean canStillUse(ServerLevel level, VillagerEntityMCA villager, long gameTime) {
        return currentRaid != null && currentRaid.isVictory() && !currentRaid.isStopped();
    }

    @Override
    protected void stop(ServerLevel level, VillagerEntityMCA villager, long gameTime) {
        currentRaid = null;
    }
}
