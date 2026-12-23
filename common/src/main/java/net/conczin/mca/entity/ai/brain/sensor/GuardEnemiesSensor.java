package net.conczin.mca.entity.ai.brain.sensor;

import com.google.common.collect.ImmutableSet;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.RangedWeaponHelper;
import net.conczin.mca.entity.ai.brain.UnreachableCombatTargets;
import net.conczin.mca.registry.ProfessionsMCA;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.ai.sensing.Sensor;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Villager nearby-entity sensor with dedicated long-range guard enemy acquisition.
 * <p>
 * Non-combat villagers keep vanilla's 16-block query. Guards, followed-player defenders, and villagers already
 * in combat query once or twice at guard range, then derive the normal 16-block nearby memories from that result.
 */
public class GuardEnemiesSensor extends Sensor<LivingEntity> {
    private static final double VANILLA_NEARBY_RANGE = 16.0;
    private static final double GUARD_ENEMY_RANGE = 32.0;
    private static final double GUARD_ENEMY_RANGE_SQR = GUARD_ENEMY_RANGE * GUARD_ENEMY_RANGE;
    // LivingEntity.hasLineOfSight stops checking targets beyond 128 blocks.
    private static final double MAX_FOLLOWED_PLAYER_SCAN_DISTANCE_SQR = (128.0 + GUARD_ENEMY_RANGE)
            * (128.0 + GUARD_ENEMY_RANGE);
    private static final double MAX_COMBINED_SCAN_VOLUME_FACTOR = 2.0;
    private static final TargetingConditions TARGET_CONDITIONS = TargetingConditions.forNonCombat()
            .range(GUARD_ENEMY_RANGE)
            .ignoreLineOfSight();
    private static final TargetingConditions TARGET_CONDITIONS_IGNORE_INVISIBILITY = TargetingConditions.forNonCombat()
            .range(GUARD_ENEMY_RANGE)
            .ignoreLineOfSight()
            .ignoreInvisibilityTesting();

    @Override
    public Set<MemoryModuleType<?>> requires() {
        return ImmutableSet.of(
                MemoryModuleType.NEAREST_LIVING_ENTITIES,
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                MemoryModuleType.ATTACK_TARGET,
                MemoryModuleTypeMCA.PLAYER_FOLLOWING,
                MemoryModuleTypeMCA.UNREACHABLE_COMBAT_TARGETS,
                MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY
        );
    }

    @Override
    protected void doTick(ServerLevel world, LivingEntity entity) {
        if (entity instanceof VillagerEntityMCA villager) {
            refreshNearbyEntities(world, villager);
        }
    }

    /** Uses the normal sensor query once when a live villager becomes an archer. */
    public static void refreshNearbyEntities(ServerLevel world, VillagerEntityMCA villager) {
        Optional<Player> followedPlayer = getFollowedPlayer(villager)
                .filter(player -> player.level() == world && player.isAlive());
        boolean shouldScan = villager.isGuard()
                || followedPlayer.isPresent()
                || villager.getBrain().getMemoryInternal(MemoryModuleType.ATTACK_TARGET).isPresent();

        AABB vanillaBounds = villager.getBoundingBox().inflate(VANILLA_NEARBY_RANGE);
        AABB guardBounds = shouldScan ? villager.getBoundingBox().inflate(GUARD_ENEMY_RANGE) : vanillaBounds;
        Optional<AABB> followedPlayerBounds = followedPlayer.map(player -> player.getBoundingBox().inflate(GUARD_ENEMY_RANGE));
        AABB scanBounds = shouldScan ? getGuardScanBounds(guardBounds, followedPlayerBounds) : vanillaBounds;
        List<LivingEntity> candidates = world.getEntitiesOfClass(
                LivingEntity.class,
                scanBounds,
                target -> target != villager && target.isAlive()
        );
        if (followedPlayerBounds.isPresent()
                && villager.distanceToSqr(followedPlayer.orElseThrow()) <= MAX_FOLLOWED_PLAYER_SCAN_DISTANCE_SQR) {
            AABB playerBounds = followedPlayerBounds.orElseThrow();
            if (!scanBounds.minmax(playerBounds).equals(scanBounds)) {
                // A distant player must not expand one world query across the empty
                // space between them and the guard. Still scan their defense area
                // independently, excluding the already scanned overlap.
                candidates.addAll(world.getEntitiesOfClass(
                        LivingEntity.class,
                        playerBounds,
                        target -> target != villager && target.isAlive()
                                && !scanBounds.intersects(target.getBoundingBox())
                ));
            }
        }

        List<LivingEntity> nearbyEntities = candidates;
        if (shouldScan) {
            nearbyEntities = new ArrayList<>();
            for (LivingEntity candidate : candidates) {
                if (vanillaBounds.intersects(candidate.getBoundingBox())) {
                    nearbyEntities.add(candidate);
                }
            }
        }
        nearbyEntities.sort(Comparator.comparingDouble(villager::distanceToSqr));
        villager.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, nearbyEntities);
        villager.getBrain().setMemory(
                MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                new NearbyEntities(world, villager, nearbyEntities)
        );

        if (!shouldScan) {
            villager.getBrain().eraseMemory(MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY);
            return;
        }

        villager.getBrain().setMemory(
                MemoryModuleTypeMCA.NEAREST_GUARD_ENEMY,
                selectBestGuardEnemy(villager, candidates, followedPlayer)
        );
    }

    private static Optional<LivingEntity> selectBestGuardEnemy(
            VillagerEntityMCA entity,
            List<LivingEntity> candidates,
            Optional<Player> followedPlayer
    ) {
        ConfiguredPriorityLookup configuredPriorities = ConfiguredPriorityLookup.get();
        Map<EntityType<?>, Optional<Integer>> configuredPriorityByType = new IdentityHashMap<>();
        LivingEntity best = null;
        int bestPriority = Integer.MIN_VALUE;
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        boolean bestWaitingForFlyer = false;
        double attackRangeSquared = entity.getProfession() == ProfessionsMCA.ARCHER
                ? RangedWeaponHelper.getAttackRangeSquared(entity,
                        RangedWeaponHelper.GUARD_ATTACK_RANGE * RangedWeaponHelper.GUARD_ATTACK_RANGE)
                : 0;
        for (LivingEntity target : candidates) {
            EntityType<?> type = target.getType();
            Optional<Integer> configuredPriority = configuredPriorityByType.computeIfAbsent(
                    type,
                    configuredPriorities::getPriority
            );
            int priority = getPriority(
                    target,
                    entity,
                    followedPlayer,
                    configuredPriority
            );
            if (priority < 0
                    || UnreachableCombatTargets.contains(entity, target)
                    || !isWithinGuardEnemyRange(entity, target, followedPlayer)
                    || !isVisibleToGuard(entity, target, followedPlayer)) {
                continue;
            }

            double distanceSquared = target.distanceToSqr(entity);
            boolean waitingForFlyer = RangedWeaponHelper.isFlyingTargetAboveRange(entity, target, attackRangeSquared);
            if (best == null || bestWaitingForFlyer && !waitingForFlyer
                    || bestWaitingForFlyer == waitingForFlyer && (priority > bestPriority
                        || priority == bestPriority && distanceSquared < bestDistanceSquared)) {
                best = target;
                bestPriority = priority;
                bestDistanceSquared = distanceSquared;
                bestWaitingForFlyer = waitingForFlyer;
            }
        }
        return Optional.ofNullable(best);
    }

    private static int getPriority(
            LivingEntity entity,
            LivingEntity guard,
            Optional<Player> followedPlayer,
            Optional<Integer> configuredPriority
    ) {
        if (entity instanceof Creeper) {
            return canAttackCreeper((Creeper) entity) ? 9 : -1;
        }
        if (entity instanceof VillagerEntityMCA villager) {
            return villager.isHostile() ? 10 : -1;
        }
        if (guard != null && entity instanceof Mob mob && mob.getTarget() == guard) {
            return 9;
        }
        if (configuredPriority.isPresent()) {
            return configuredPriority.get();
        }

        if (followedPlayer.isPresent()) {
            Player player = followedPlayer.get();
            if (entity instanceof Mob mob && mob.getTarget() == player) {
                return 9;
            }
            if (isFollowingDefenseEnemy(entity, player)) {
                return 3;
            }
        }

        if (Config.getInstance().guardsTargetMonsters && entity instanceof Enemy) {
            return 3;
        }
        return -1;
    }

    public static boolean canAttackCreeper(Creeper creeper) {
        return creeper.getTarget() instanceof Villager;
    }

    private static AABB getGuardScanBounds(AABB guardBounds, Optional<AABB> followedPlayerBounds) {
        if (followedPlayerBounds.isPresent()) {
            AABB combined = guardBounds.minmax(followedPlayerBounds.get());
            double maxVolume = guardBounds.getXsize() * guardBounds.getYsize() * guardBounds.getZsize()
                    * MAX_COMBINED_SCAN_VOLUME_FACTOR;
            if (combined.getXsize() * combined.getYsize() * combined.getZsize() <= maxVolume) {
                return combined;
            }
        }
        return guardBounds;
    }

    private static boolean isWithinGuardEnemyRange(
            VillagerEntityMCA guard,
            LivingEntity target,
            Optional<Player> followedPlayer
    ) {
        if (target.distanceToSqr(guard) <= GUARD_ENEMY_RANGE_SQR) {
            return true;
        }
        return followedPlayer
                .filter(player -> target.distanceToSqr(player) <= GUARD_ENEMY_RANGE_SQR)
                .isPresent();
    }

    private static boolean isVisibleToGuard(
            VillagerEntityMCA guard,
            LivingEntity target,
            Optional<Player> followedPlayer
    ) {
        LivingEntity rangeAnchor = target.distanceToSqr(guard) <= GUARD_ENEMY_RANGE_SQR
                ? guard
                : followedPlayer.map(player -> (LivingEntity) player).orElse(guard);
        TargetingConditions conditions = guard.getBrain().isMemoryValue(MemoryModuleType.ATTACK_TARGET, target)
                ? TARGET_CONDITIONS_IGNORE_INVISIBILITY
                : TARGET_CONDITIONS;
        return conditions.test((ServerLevel) guard.level(), rangeAnchor, target)
                && guard.getSensing().hasLineOfSight(target);
    }

    // Index the exact snapshot vanilla uses. A separately timed player sensor can be
    // stale, and a player can move into interaction range between sensor updates.
    private static final class NearbyEntities extends NearestVisibleLivingEntities {
        private final List<LivingEntity> players;

        NearbyEntities(ServerLevel level, LivingEntity observer, List<LivingEntity> nearby) {
            super(level, observer, nearby);
            List<LivingEntity> found = List.of();
            for (var candidate : nearby) {
                if (candidate.getType() != EntityTypes.PLAYER) continue;
                if (found.isEmpty()) found = new ArrayList<>(1);
                found.add(candidate);
            }
            players = found;
        }
    }

    public static boolean hasPlayerInRange(VillagerEntityMCA villager, int range) {
        var visible = villager.getBrain().getMemoryInternal(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElse(null);
        if (!(visible instanceof NearbyEntities nearby)) return visible != null;
        for (var player : nearby.players) {
            if (player.distanceToSqr(villager) <= range * range) return true;
        }
        return false;
    }

    public static boolean isGuardEnemy(LivingEntity entity, LivingEntity guard) {
        return entity.isAlive()
               && !entity.isRemoved()
               && (guard == null || entity.level() == guard.level())
               && getPriority(
                       entity,
                       guard,
                       getFollowedPlayer(guard),
                       ConfiguredPriorityLookup.get().getPriority(entity.getType())
               ) >= 0;
    }

    private static Optional<Player> getFollowedPlayer(LivingEntity guard) {
        if (guard instanceof VillagerEntityMCA villager) {
            return villager.getBrain().getMemoryInternal(MemoryModuleTypeMCA.PLAYER_FOLLOWING);
        }
        return Optional.empty();
    }

    private static boolean isFollowingDefenseEnemy(LivingEntity entity, Player player) {
        return entity instanceof Enemy
               && entity.distanceToSqr(player) <= GUARD_ENEMY_RANGE_SQR;
    }

    private record ConfiguredTagPriority(TagKey<EntityType<?>> tag, int priority) {
    }

    private record ConfiguredPriorityLookup(
            Map<String, Integer> sourcePriorities,
            Map<EntityType<?>, Integer> entityPriorities,
            List<ConfiguredTagPriority> tagPriorities
    ) {
        private static ConfiguredPriorityLookup get() {
            Map<String, Integer> configuredPriorities = Config.getInstance().guardsTargetEntities;
            ConfiguredPriorityLookup lookup = Holder.INSTANCE;
            if (!lookup.matches(configuredPriorities)) {
                lookup = compile(configuredPriorities);
                Holder.INSTANCE = lookup;
            }
            return lookup;
        }

        private boolean matches(Map<String, Integer> configuredPriorities) {
            if (!sourcePriorities.equals(configuredPriorities)) {
                return false;
            }
            Iterator<String> cachedKeys = sourcePriorities.keySet().iterator();
            Iterator<String> configuredKeys = configuredPriorities.keySet().iterator();
            while (cachedKeys.hasNext()) {
                if (!cachedKeys.next().equals(configuredKeys.next())) {
                    return false;
                }
            }
            return true;
        }

        private static ConfiguredPriorityLookup compile(Map<String, Integer> configuredPriorities) {
            Map<String, Integer> sourcePriorities = Collections.unmodifiableMap(
                    new LinkedHashMap<>(configuredPriorities));
            Map<EntityType<?>, Integer> entityPriorities = new HashMap<>();
            List<ConfiguredTagPriority> tagPriorities = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : sourcePriorities.entrySet()) {
                String key = entry.getKey();
                boolean tag = key.startsWith("#");
                Identifier id = Identifier.tryParse(tag ? key.substring(1) : key);
                if (id == null) {
                    continue;
                }

                if (tag) {
                    tagPriorities.add(new ConfiguredTagPriority(
                            TagKey.create(Registries.ENTITY_TYPE, id),
                            entry.getValue()
                    ));
                } else {
                    BuiltInRegistries.ENTITY_TYPE.getOptional(id)
                            .ifPresent(type -> entityPriorities.put(type, entry.getValue()));
                }
            }
            return new ConfiguredPriorityLookup(
                    sourcePriorities,
                    Map.copyOf(entityPriorities),
                    List.copyOf(tagPriorities)
            );
        }

        private Optional<Integer> getPriority(EntityType<?> type) {
            Integer priority = this.entityPriorities.get(type);
            if (priority != null) {
                return Optional.of(priority);
            }
            for (ConfiguredTagPriority configuredTag : this.tagPriorities) {
                if (BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(type).is(configuredTag.tag())) {
                    return Optional.of(configuredTag.priority());
                }
            }
            return Optional.empty();
        }

        private static final class Holder {
            private static ConfiguredPriorityLookup INSTANCE = compile(Config.getInstance().guardsTargetEntities);
        }
    }
}
