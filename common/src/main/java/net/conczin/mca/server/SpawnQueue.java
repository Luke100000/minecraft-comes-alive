package net.conczin.mca.server;

import net.conczin.mca.Config;
import net.conczin.mca.ducks.ConversionCandidate;
import net.conczin.mca.ducks.IVillagerEntity;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.entity.ZombieVillagerFactory;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.Nationality;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.npc.villager.VillagerType;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class SpawnQueue {
    private static final SpawnQueue INSTANCE = new SpawnQueue();
    private enum Kind { VILLAGER, ZOMBIE_VILLAGER, ZOMBIE }

    // Only the owning server thread schedules/drains UUIDs. Values do not retain levels or entities.
    // Generation workers only mark their own source mob; vanilla persists that mark with the entity.
    private final Map<ServerLevel, EnumMap<Kind, LinkedHashSet<UUID>>> ready = new WeakHashMap<>();

    public static SpawnQueue getInstance() { return INSTANCE; }

    public static boolean shouldGetConverted(Entity entity) {
        if (Config.getInstance().fractionOfVanillaVillages <= 0) return true;
        int region = Nationality.get((ServerLevel) entity.level()).getRegionId(entity.blockPosition());
        return Math.floorMod(region, 100) >= Config.getInstance().fractionOfVanillaVillages * 100.0;
    }

    public void prepare(Entity entity) {
        if (!(entity instanceof ConversionCandidate candidate) || !(entity.level() instanceof ServerLevel)) return;
        EntitySpawnReason reason = entity instanceof IVillagerEntity source ? source.mca$getSpawnReason() : EntitySpawnReason.NATURAL;
        if (canConvertAutomatically(entity, reason)) {
            candidate.mca$requestConversion(reason, false);
        }
    }

    private static boolean isAllowedSpawnReason(List<String> allowed, EntitySpawnReason reason) {
        // Keep 1.21.1 allowlists valid after the vanilla spawn egg reason was renamed.
        return allowed.contains(reason.name().toLowerCase(Locale.ROOT))
                || reason == EntitySpawnReason.SPAWN_ITEM_USE && allowed.contains("spawn_egg");
    }

    private static boolean canConvertAutomatically(Entity entity, EntitySpawnReason reason) {
        if (entity instanceof VillagerEntityMCA || entity instanceof ZombieVillagerEntityMCA) return false;
        var config = Config.getInstance();
        if (config.villagerDimensionBlacklist.contains(entity.level().dimension().identifier().toString())
                || entity instanceof IVillagerEntity && !isAllowedSpawnReason(config.allowedSpawnReasons, reason)) {
            return false;
        }
        if (entity instanceof Villager) {
            return config.overwriteOriginalVillagers && (entity.getClass() == Villager.class
                    || config.moddedVillagerWhitelist.contains(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString()))
                    && config.villagerTagBlacklist.stream().noneMatch(entity.entityTags()::contains);
        }
        if (entity instanceof ZombieVillager) {
            return config.overwriteOriginalZombieVillagers && (entity.getClass() == ZombieVillager.class
                    || config.moddedZombieVillagerWhitelist.contains(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString()));
        }
        return config.overwriteAllZombiesWithZombieVillagers && entity.getClass() == Zombie.class;
    }

    public void convert(Villager source) {
        if (!(source.level() instanceof ServerLevel level) || !source.isAlive() || level.getEntity(source.getUUID()) != source) return;
        ((ConversionCandidate) source).mca$requestConversion(((IVillagerEntity) source).mca$getSpawnReason(), true);
        schedule(source);
    }

    private static Kind kind(Mob mob) {
        return mob instanceof Villager ? Kind.VILLAGER : mob instanceof ZombieVillager ? Kind.ZOMBIE_VILLAGER : Kind.ZOMBIE;
    }

    public void schedule(Mob mob) {
        if (!(mob.level() instanceof ServerLevel level)) return;
        ready.computeIfAbsent(level, key -> new EnumMap<>(Kind.class))
                .computeIfAbsent(kind(mob), key -> new LinkedHashSet<>()).add(mob.getUUID());
    }

    public void unschedule(Mob mob) {
        var queues = ready.get(mob.level());
        if (queues == null) return;
        var queue = queues.get(kind(mob));
        if (queue != null) queue.remove(mob.getUUID());
    }

    public void tick(ServerLevel level) {
        var queues = ready.get(level);
        if (queues == null) return;
        for (var queue : queues.values()) {
            if (queue.isEmpty()) continue;
            // Keep the existing per-kind budget. Unloaded sources retain the mark in their own NBT.
            if (level.getEntity(queue.removeFirst()) instanceof ConversionCandidate source) source.mca$runPendingConversion();
        }
        if (queues.values().stream().allMatch(LinkedHashSet::isEmpty)) ready.remove(level);
    }

    public void attempt(Mob mob, EntitySpawnReason reason, boolean explicit) {
        if (!(mob.level() instanceof ServerLevel level) || !mob.isAlive() || level.getEntity(mob.getUUID()) != mob) return;
        // Saved automatic work can outlive the configuration or tags that first allowed it.
        if (!explicit && !canConvertAutomatically(mob, reason)) return;
        PathfinderMob replacement;
        if (mob instanceof Villager source && !(mob instanceof VillagerEntityMCA)) {
            if (!explicit && !shouldGetConverted(source)) return;
            replacement = VillagerFactory.newVillager(level)
                    .withName(source.hasCustomName() ? source.getName().getString() : null)
                    .withGender(Gender.getRandom()).withAge(source.getAge()).withPosition(source)
                    .withType(source.getVillagerData().type().value())
                    .withProfession(source.getVillagerData().profession().value(), source.getVillagerData().level())
                    .build(reason);
        } else if (mob instanceof ZombieVillager source && !(mob instanceof ZombieVillagerEntityMCA)) {
            // The player has already spent the apple. Vanilla owns the timer and cure credit.
            if (source.isConverting() || Config.getInstance().fractionOfVanillaZombies >= source.getRandom().nextFloat()) return;
            replacement = ZombieVillagerFactory.newVillager(level)
                    .withName(source.hasCustomName() ? source.getName().getString() : null)
                    .withGender(Gender.getRandom()).withPosition(source).withType(source.getVillagerData().type().value())
                    .withProfession(source.getVillagerData().profession().value(), source.getVillagerData().level()).build(reason);
        } else if (mob.getClass() == Zombie.class) {
            replacement = ZombieVillagerFactory.newVillager(level)
                    .withName(mob.hasCustomName() ? mob.getName().getString() : null).withGender(Gender.getRandom())
                    .withPosition(mob)
                    .withType(BuiltInRegistries.VILLAGER_TYPE.getOrThrow(
                            VillagerType.byBiome(level.getBiome(mob.blockPosition()))).value())
                    .withProfession(BuiltInRegistries.VILLAGER_PROFESSION.getRandom(mob.getRandom()).map(Holder::value)
                            .orElseGet(() -> BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value()))
                    .build(reason);
        } else return;

        // Keep the original if a modded villager has items beyond MCA's last slot.
        if (mob instanceof Villager original && replacement instanceof VillagerEntityMCA target
                && !target.getInventory().canCopyFrom(original.getInventory())) {
            FamilyTree.get(level).removeUnspawnedChild(target.getUUID());
            return;
        }
        if (!WorldUtils.trySpawnEntity(level, replacement, reason)) {
            if (replacement instanceof VillagerEntityMCA) FamilyTree.get(level).removeUnspawnedChild(replacement.getUUID());
            return;
        }
        copySpawnProperties(replacement, (PathfinderMob) mob);
        if (mob instanceof Villager source) {
            if (source.isSleeping()) source.stopSleeping();
            source.releasePoi(MemoryModuleType.HOME);
            source.releasePoi(MemoryModuleType.JOB_SITE);
            source.releasePoi(MemoryModuleType.POTENTIAL_JOB_SITE);
            source.releasePoi(MemoryModuleType.MEETING_POINT);
        }
        mob.discard();
    }

    private void copySpawnProperties(PathfinderMob villager, PathfinderMob entity) {
        if (villager instanceof VillagerEntityMCA replacement && entity instanceof Villager original) {
            replacement.getInventory().copyFrom(original.getInventory());
            // getOffers() can generate trades. Only touch the source after admission succeeds.
            replacement.setOffers(original.getOffers().copy());
            replacement.setGossips(original.getGossips().copy());
            replacement.setVillagerXp(original.getVillagerXp());
        } else if (villager instanceof ZombieVillager replacement && entity instanceof ZombieVillager original) {
            if (original.gossips != null) replacement.setGossips(original.gossips.copy());
            if (original.tradeOffers != null) replacement.setTradeOffers(original.tradeOffers.copy());
            replacement.setVillagerXp(original.getVillagerXp());
        }

        if (villager instanceof ZombieVillagerEntityMCA zombieVillager && entity instanceof Zombie zombie && zombie.isBaby()) {
            zombieVillager.setBaby(true);
            zombieVillager.setAgeState(AgeState.TODDLER);
        }

        if (entity.isPersistenceRequired()) {
            villager.setPersistenceRequired();
        }
        if (entity.isPermanentlyInvulnerable()) {
            villager.setPermanentlyInvulnerable(true);
        }
        if (entity.isNoAi()) {
            villager.setNoAi(true);
        }

        for (String tag : entity.entityTags()) {
            villager.addTag(tag);
        }
    }
}
