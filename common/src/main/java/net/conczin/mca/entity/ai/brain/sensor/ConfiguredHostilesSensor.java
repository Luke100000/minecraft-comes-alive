package net.conczin.mca.entity.ai.brain.sensor;

import net.conczin.mca.Config;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.sensing.VillagerHostilesSensor;

import java.util.Map;

/**
 * Extends the hard-coded vanilla list of threats with the configured entities.
 */
public class ConfiguredHostilesSensor extends VillagerHostilesSensor {
    @Override
    public boolean isMatchingEntity(ServerLevel level, LivingEntity entity, LivingEntity target) {
        Map<String, Integer> configured = Config.getInstance().villagersFleeFromEntities;
        Integer distance = configured.isEmpty() ? null
                : configured.get(BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString());
        return distance == null ? super.isMatchingEntity(level, entity, target)
                : distance > 0 && target.closerThan(entity, distance);
    }
}
