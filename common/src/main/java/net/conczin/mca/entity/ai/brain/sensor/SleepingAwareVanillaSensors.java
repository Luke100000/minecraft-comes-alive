package net.conczin.mca.entity.ai.brain.sensor;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.sensing.GolemSensor;
import net.minecraft.world.entity.ai.sensing.NearestBedSensor;
import net.minecraft.world.entity.ai.sensing.NearestItemSensor;
import net.minecraft.world.entity.ai.sensing.SecondaryPoiSensor;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;

import java.util.Comparator;

import static net.conczin.mca.entity.ai.brain.VillagerTasksMCA.WANTED_ITEM_RANGE;

/** MCA-only scan suppression; vanilla countdowns and memory expiry keep running. */
public final class SleepingAwareVanillaSensors {
    private SleepingAwareVanillaSensors() {
    }

    public static class NearestItems extends NearestItemSensor {
        @Override
        protected void doTick(ServerLevel level, Mob entity) {
            if (entity.isSleeping()) return;
            if (entity instanceof VillagerEntityMCA villager && !VillagerTasksMCA.usesDefaultActivities(villager)) {
                entity.getBrain().eraseMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM);
                return;
            }
            // Match GoToWantedItem's strict distance limit before checking visibility.
            var items = level.getEntitiesOfClass(ItemEntity.class, entity.getBoundingBox().inflate(WANTED_ITEM_RANGE),
                    item -> item.closerThan(entity, WANTED_ITEM_RANGE) && entity.wantsToPickUp(level, item.getItem()));
            items.sort(Comparator.comparingDouble(entity::distanceToSqr));
            for (ItemEntity item : items) {
                if (entity.hasLineOfSight(item)) {
                    entity.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM, item);
                    return;
                }
            }
            entity.getBrain().eraseMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM);
        }
    }

    public static class NearestBed extends NearestBedSensor {
        @Override
        protected void doTick(ServerLevel level, Mob entity) {
            if (entity.isSleeping()) return;
            if (entity instanceof VillagerEntityMCA villager && !VillagerTasksMCA.usesDefaultActivities(villager)) {
                entity.getBrain().eraseMemory(MemoryModuleType.NEAREST_BED);
                return;
            }
            super.doTick(level, entity);
        }
    }

    public static class SecondaryPois extends SecondaryPoiSensor {
        @Override
        protected void doTick(ServerLevel level, Villager entity) {
            if (entity.isSleeping()) return;
            if (entity.getVillagerData().profession().value().secondaryPoi().isEmpty()) {
                entity.getBrain().eraseMemory(MemoryModuleType.SECONDARY_JOB_SITE);
                return;
            }
            super.doTick(level, entity);
        }
    }

    public static class GolemDetected extends GolemSensor {
        @Override
        protected void doTick(ServerLevel level, LivingEntity entity) {
            if (!entity.isSleeping()) super.doTick(level, entity);
        }
    }
}
