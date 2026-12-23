package net.conczin.mca.entity.ai.brain.sensor;

import com.google.common.collect.Iterables;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.gametest.GameTestTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

@PrefixGameTestTemplate(false)
public final class VillagerMCABabiesSensorGameTests {
    private static final List<Entity> TEST_ENTITIES = new ArrayList<>();

    private VillagerMCABabiesSensorGameTests() {
    }

    @GameTest(batch = "mca_villager_babies_sensor", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void sensorKeepsVisibleMcaBabiesInNearestOrder(GameTestHelper helper) {
        cleanupTestEntities();
        try {
            BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
            GameTestTerrain.prepareFlatArea(helper, origin.east(2), 8, 3);
            VillagerEntityMCA observer = spawnMcaVillager(helper, origin, Gender.MALE, AgeState.TEEN.toAge());
            VillagerEntityMCA nearestBaby = spawnMcaVillager(
                    helper, origin.east(2), Gender.FEMALE, AgeState.BABY.toAge());
            VillagerEntityMCA adult = spawnMcaVillager(helper, origin.east(3), Gender.MALE, 0);
            Villager vanillaBaby = spawnVanillaBaby(helper, origin.east(4));
            VillagerEntityMCA fartherBaby = spawnMcaVillager(
                    helper, origin.east(5), Gender.MALE, AgeState.CHILD.toAge());

            observer.refreshBrain(helper.getLevel());
            observer.getBrain().setMemory(
                    MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                    new NearestVisibleLivingEntities(
                            helper.getLevel(),
                            observer,
                            List.<LivingEntity>of(nearestBaby, adult, vanillaBaby, fartherBaby)
                    )
            );
            helper.assertTrue(Iterables.size(observer.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES)
                            .orElseThrow().findAll(entity -> true)) == 4,
                    "baby sensor fixture must have four visible candidates");

            new VillagerMCABabiesSensor().doTick(helper.getLevel(), observer);

            List<LivingEntity> babies = observer.getBrain()
                    .getMemory(MemoryModuleType.VISIBLE_VILLAGER_BABIES)
                    .orElse(List.of());
            helper.assertTrue(
                    babies.equals(List.of(nearestBaby, fartherBaby)),
                    "baby sensor must keep only visible MCA babies in nearest-first order; actual=" + babies
            );

            var visible = observer.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES).orElseThrow();
            observer.getBrain().eraseMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES);
            new VillagerMCABabiesSensor().doTick(helper.getLevel(), observer);
            helper.assertTrue(
                    observer.getBrain().getMemory(MemoryModuleType.VISIBLE_VILLAGER_BABIES).orElse(List.of()).isEmpty(),
                    "baby sensor must publish an empty list when nearest-visible memory is absent"
            );
            observer.setAge(0);
            observer.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, visible);
            observer.getBrain().setMemory(MemoryModuleType.VISIBLE_VILLAGER_BABIES, babies);
            new VillagerMCABabiesSensor().doTick(helper.getLevel(), observer);
            helper.assertTrue(!observer.getBrain().hasMemoryValue(MemoryModuleType.VISIBLE_VILLAGER_BABIES),
                    "adult must drop the playmate list after growing up");
            helper.succeed();
        } finally {
            cleanupTestEntities();
        }
    }

    private static VillagerEntityMCA spawnMcaVillager(
            GameTestHelper helper,
            BlockPos position,
            Gender gender,
            int age
    ) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withGender(gender)
                .withAge(age)
                .withPosition(Vec3.atBottomCenterOf(position))
                .spawn(EntitySpawnReason.STRUCTURE);
        TEST_ENTITIES.add(villager);
        return villager;
    }

    private static Villager spawnVanillaBaby(GameTestHelper helper, BlockPos position) {
        Villager villager = EntityTypes.VILLAGER.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (villager == null) {
            throw new IllegalStateException("failed to create vanilla villager");
        }
        villager.setAge(-24000);
        villager.snapTo(position.getX() + 0.5D, position.getY(), position.getZ() + 0.5D);
        helper.getLevel().addFreshEntity(villager);
        TEST_ENTITIES.add(villager);
        return villager;
    }

    private static void cleanupTestEntities() {
        TEST_ENTITIES.forEach(Entity::discard);
        TEST_ENTITIES.clear();
    }
}
