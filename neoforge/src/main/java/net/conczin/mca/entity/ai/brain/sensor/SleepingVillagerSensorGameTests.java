package net.conczin.mca.entity.ai.brain.sensor;

import net.conczin.mca.gametest.GameTestBrain;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.entity.ai.brain.tasks.WanderOrTeleportToTargetTask;
import net.conczin.mca.entity.ai.navigation.PathRequestDiagnostics;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.gametest.SensorTestFixtures;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.behavior.GoToWantedItem;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.ai.sensing.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;

@PrefixGameTestTemplate(false)
public final class SleepingVillagerSensorGameTests {
    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void villagerWalksToBreadAndCollectsIt(GameTestHelper helper) {
        var villager = villager(helper);
        var item = nearbyBread(helper, villager);
        int before = villager.getInventory().countItem(Items.BREAD);
        var brain = villager.getMCABrain();
        brain.removeAllBehaviors();
        brain.addActivity(Activity.CORE, VillagerTasksMCA.getCorePackage(0.5F), Set.of(), Set.of());
        GameTestBrain.addActivity(brain, Activity.CORE, 1, List.of(new WanderOrTeleportToTargetTask()));
        villager.setNoAi(false);
        helper.runAfterDelay(80, () -> {
            try {
                helper.assertTrue(item.isRemoved() && villager.getInventory().countItem(Items.BREAD) == before + 1,
                        "villager must walk to the bread and collect it");
                helper.succeed();
            } finally { SensorTestFixtures.restore(helper); villager.discard(); item.discard(); }
        });
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void wantedItemStartsApproachOnlyAfterCooldown(GameTestHelper helper) {
        var villager = villager(helper);
        var level = helper.getLevel();
        var item = nearbyBread(helper, villager);
        try {
            var brain = villager.getBrain();
            scans(sensor(NearestItemSensor.class), helper, villager);
            helper.assertTrue(brain.getMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM).orElse(null) == item,
                    "fixture must see nearby bread");
            var pickup = GoToWantedItem.create(0.5F, false, 4);
            brain.setMemory(MemoryModuleType.ITEM_PICKUP_COOLDOWN_TICKS, 10);
            helper.assertTrue(!pickup.tryStart(level, villager, level.getGameTime()), "cooldown must prevent pursuit");
            brain.eraseMemory(MemoryModuleType.ITEM_PICKUP_COOLDOWN_TICKS);
            helper.assertTrue(pickup.tryStart(level, villager, level.getGameTime())
                            && brain.getMemory(MemoryModuleType.WALK_TARGET)
                            .map(walk -> walk.getTarget() instanceof EntityTracker tracker && tracker.getEntity() == item).orElse(false),
                    "villager must target the bread once the cooldown clears");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); item.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void wantedItemScanDropsOutOfRangeItems(GameTestHelper helper) {
        var villager = villager(helper);
        var item = nearbyBread(helper, villager);
        try {
            var sensor = sensor(NearestItemSensor.class);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM),
                    "nearby bread must be detected");
            item.setPos(villager.position().add(4, 0, 0));
            scans(sensor, helper, villager);
            helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM),
                    "bread at the excluded four-block boundary must be forgotten");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); item.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void stayingVillagerDropsWantedItemUntilReleased(GameTestHelper helper) {
        var villager = villager(helper);
        var item = nearbyBread(helper, villager);
        try {
            var sensor = sensor(NearestItemSensor.class);
            scans(sensor, helper, villager);
            villager.getBrain().setMemory(MemoryModuleTypeMCA.STAYING, true);
            villager.refreshBrain(helper.getLevel());
            scans(sensor, helper, villager);
            helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM),
                    "staying villager retained a pickup target");
            villager.getBrain().eraseMemory(MemoryModuleTypeMCA.STAYING);
            villager.refreshBrain(helper.getLevel());
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM).orElse(null) == item,
                    "released villager must find the bread");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); item.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void sleepingWantedItemsPauseAndResume(GameTestHelper helper) {
        var villager = villager(helper);
        var item = nearbyBread(helper, villager);
        try {
            villager.getBrain().setActiveActivityIfPossible(net.minecraft.world.entity.schedule.Activity.REST);
            helper.assertTrue(villager.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.REST)
                    && !villager.isSleeping(), "awake REST control must not count as sleeping");
            helper.assertTrue(villager.wantsToPickUp(helper.getLevel(), item.getItem()), "awake fixture must want bread");
            var sensor = sensor(NearestItemSensor.class);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM).orElse(null) == item,
                    "awake positive control must see wanted item");
            villager.getBrain().eraseMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM);
            sleep(helper, villager);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM).isEmpty(),
                    "sleeping item sensor must not rebuild item memory");
            villager.stopSleeping();
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM).orElse(null) == item,
                    "wanted item sensing must resume after wake");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); item.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void sleepingSecondaryPoisRetainOldMemoryUntilWake(GameTestHelper helper) {
        var villager = villager(helper);
        try {
            villager.setProfession(net.minecraft.core.registries.BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.FARMER).value());
            var farmland = villager.blockPosition().east(3);
            helper.getLevel().setBlock(farmland, Blocks.FARMLAND.defaultBlockState(), 3);
            var sensor = sensor(SecondaryPoiSensor.class);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.SECONDARY_JOB_SITE),
                    "awake farmer control must find farmland");
            var old = villager.getBrain().getMemory(MemoryModuleType.SECONDARY_JOB_SITE).orElseThrow();
            helper.getLevel().setBlock(farmland, Blocks.AIR.defaultBlockState(), 3);
            sleep(helper, villager);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.SECONDARY_JOB_SITE).orElse(List.of()).equals(old),
                    "sleep must retain existing secondary POIs without scanning");
            villager.stopSleeping();
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.SECONDARY_JOB_SITE).isEmpty(),
                    "awake POI sensing must clear removed farmland");
            helper.getLevel().setBlock(farmland, Blocks.FARMLAND.defaultBlockState(), 3);
            scans(sensor, helper, villager);
            villager.setProfession(net.minecraft.core.registries.BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.SECONDARY_JOB_SITE),
                    "fixture must carry the old farmland memory across the profession change");
            scans(sensor, helper, villager);
            helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.SECONDARY_JOB_SITE),
                    "a former farmer must forget farmland even while the block remains");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void sleepingGolemSensorDoesNotRenewExpiry(GameTestHelper helper) {
        var villager = villager(helper);
        var golem = helper.spawn(EntityTypes.IRON_GOLEM, new BlockPos(59, 2, 56));
        try {
            villager.getBrain().setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, List.of(golem));
            var sensor = sensor(GolemSensor.class);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getTimeUntilExpiry(MemoryModuleType.GOLEM_DETECTED_RECENTLY) == 599,
                    "awake golem control must set vanilla TTL");
            sleep(helper, villager);
            villager.getBrain().setMemoryWithExpiry(MemoryModuleType.GOLEM_DETECTED_RECENTLY, true, 100);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getTimeUntilExpiry(MemoryModuleType.GOLEM_DETECTED_RECENTLY) == 100,
                    "sleeping golem scan must not renew TTL");
            villager.stopSleeping();
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getTimeUntilExpiry(MemoryModuleType.GOLEM_DETECTED_RECENTLY) == 599,
                    "awake golem TTL refresh must resume");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); golem.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void sleepingBabySensorRetainsMemoryUntilWake(GameTestHelper helper) {
        var villager = villager(helper);
        villager.setAge(AgeState.CHILD.toAge());
        var baby = VillagerFactory.newVillager(helper.getLevel()).withAge(AgeState.BABY.toAge())
                .withPosition(villager.position().add(3, 0, 0)).spawn(EntitySpawnReason.STRUCTURE);
        try {
            villager.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                    new NearestVisibleLivingEntities(helper.getLevel(), villager, List.of(baby)));
            var sensor = sensor(VillagerMCABabiesSensor.class);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.VISIBLE_VILLAGER_BABIES).orElse(List.of()).contains(baby),
                    "awake baby control must see baby");
            villager.getBrain().eraseMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES);
            sleep(helper, villager);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.VISIBLE_VILLAGER_BABIES).orElse(List.of()).contains(baby),
                    "sleeping baby scan must retain existing memory");
            villager.stopSleeping();
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.VISIBLE_VILLAGER_BABIES).orElse(List.of()).isEmpty(),
                    "awake baby scan must clear absent candidates");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); baby.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void bedSearchStartsAtToddlerStage(GameTestHelper helper) {
        var villager = villager(helper);
        try {
            villager.setAge(AgeState.BABY.toAge());
            sleep(helper, villager);
            villager.stopSleeping();
            var sensor = sensor(NearestBedSensor.class);
            int searches = PathRequestDiagnostics.snapshot(villager).ordinarySearches();
            scans(sensor, helper, villager);
            helper.assertTrue(PathRequestDiagnostics.snapshot(villager).ordinarySearches() == searches
                            && !villager.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_BED),
                    "awake MCA baby must skip bed pathfinding");
            villager.setAge(AgeState.TODDLER.toAge());
            scans(sensor, helper, villager);
            helper.assertTrue(PathRequestDiagnostics.snapshot(villager).ordinarySearches() > searches
                            && villager.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_BED),
                    "the same villager must find the bed after growing into a toddler");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); }
    }

    @GameTest(templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void sleepingToddlerBedSensorPausesAndResumes(GameTestHelper helper) {
        var villager = villager(helper);
        try {
            villager.setAge(AgeState.TODDLER.toAge());
            sleep(helper, villager);
            var sensor = sensor(NearestBedSensor.class);
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.NEAREST_BED).isEmpty(),
                    "sleeping toddler must not run bed search");
            villager.stopSleeping();
            scans(sensor, helper, villager);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.NEAREST_BED),
                    "awake toddler positive control must find real bed");
            helper.succeed();
        } finally { SensorTestFixtures.restore(helper); villager.discard(); }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void scans(Sensor sensor, GameTestHelper helper, VillagerEntityMCA villager) {
        // Drive each inherited countdown through at least one full scan interval.
        // The level does not advance: these tests isolate scan bodies from behavior ticks.
        for (int i = 0; i < 201; i++) sensor.tick(helper.getLevel(), villager);
    }

    private static Sensor<?> sensor(Class<?> parent) {
        return VillagerTasksMCA.SENSOR_TYPES.stream().map(SensorType::create)
                .filter(parent::isInstance).findFirst().orElseThrow();
    }

    private static VillagerEntityMCA villager(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(56, 2, 56));
        SensorTestFixtures.prepare(helper, pos, 7);
        var villager = VillagerFactory.newVillager(helper.getLevel()).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(pos)).spawn(EntitySpawnReason.STRUCTURE);
        villager.setNoAi(true);
        villager.setOnGround(true);
        return villager;
    }

    private static ItemEntity nearbyBread(GameTestHelper helper, VillagerEntityMCA villager) {
        var item = new ItemEntity(helper.getLevel(), villager.getX() + 3, villager.getY(), villager.getZ(), new ItemStack(Items.BREAD));
        item.setDeltaMovement(Vec3.ZERO);
        helper.getLevel().addFreshEntity(item);
        return item;
    }

    private static void sleep(GameTestHelper helper, VillagerEntityMCA villager) {
        BlockPos foot = villager.blockPosition();
        var bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState().setValue(BedBlock.FACING, Direction.EAST)
                .setValue(BedBlock.PART, BedPart.FOOT);
        helper.getLevel().setBlock(foot, bed, 3);
        helper.getLevel().setBlock(foot.east(), bed.setValue(BedBlock.PART, BedPart.HEAD), 3);
        villager.startSleeping(foot.east());
        helper.assertTrue(villager.isSleeping(), "fixture must actually be sleeping");
    }
}
