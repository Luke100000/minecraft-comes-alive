package net.conczin.mca.entity.ai.brain.tasks;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.brain.WalkTargetFailureMemory;
import net.conczin.mca.entity.ai.navigation.PersistentPathTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.behavior.MoveToTargetSink;
import net.minecraft.world.entity.ai.behavior.OneShot;
import net.minecraft.world.entity.ai.behavior.SetWalkTargetFromBlockMemory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Optional;
import java.util.function.Predicate;

import static net.conczin.mca.gametest.GameTestTerrain.prepareFlatArea;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class ExtendedWalkTowardsTaskGameTests {
    private static final int TEST_TIMEOUT = 1200;
    private static final int TEST_AREA_RADIUS = 16;

    private ExtendedWalkTowardsTaskGameTests() {
    }

    @GameTest(batch = "mca_persistent_poi_target", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void vanillaPoiProducerKeepsRealDestinationForMcaVillager(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos target = villager.blockPosition().east(180);

        assertFactoryKeepsRealDestination(helper, villager, MemoryModuleType.HOME, target, 1, 150, "HOME");
        assertFactoryKeepsRealDestination(helper, villager, MemoryModuleType.JOB_SITE, target, 9, 100, "JOB_SITE");
        assertFactoryKeepsRealDestination(helper, villager, MemoryModuleType.MEETING_POINT, target, 6, 100, "MEETING_POINT");

        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_poi_target", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void vanillaVillagerStillUsesVanillaIntermediatePoiTarget(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(2, 1, 2));
        prepareFlatArea(helper, feet, TEST_AREA_RADIUS, 2);
        Villager villager = EntityTypes.VILLAGER.create(helper.getLevel(), EntitySpawnReason.STRUCTURE);
        if (villager == null) {
            throw new IllegalStateException("failed to create vanilla villager");
        }
        villager.snapTo(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);
        villager.setNoAi(true);
        helper.getLevel().addFreshEntity(villager);

        BlockPos jobSite = feet.east(180);
        villager.getBrain().setMemory(MemoryModuleType.JOB_SITE,
                GlobalPos.of(helper.getLevel().dimension(), jobSite));
        villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        villager.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);

        OneShot<Villager> task = SetWalkTargetFromBlockMemory.create(
                MemoryModuleType.JOB_SITE, 0.5F, 9, 100, TEST_TIMEOUT);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        WalkTarget walkTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("vanilla JOB_SITE producer did not publish a walk target"));
        helper.assertTrue(!walkTarget.getTarget().currentBlockPosition().equals(jobSite),
                "vanilla villager unexpectedly received MCA's persistent POI target policy");

        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_poi_target", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void vanillaPoiProducerDoesNotReplaceExistingMcaWalkTarget(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos existingTarget = villager.blockPosition().north(4);
        BlockPos jobSite = villager.blockPosition().east(180);
        WalkTarget existingWalkTarget = new WalkTarget(existingTarget, 0.5F, 1);
        villager.getBrain().setMemory(MemoryModuleType.JOB_SITE,
                GlobalPos.of(helper.getLevel().dimension(), jobSite));
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, existingWalkTarget);

        OneShot<Villager> task = SetWalkTargetFromBlockMemory.create(
                MemoryModuleType.JOB_SITE, 0.5F, 9, 100, TEST_TIMEOUT);
        boolean started = task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        helper.assertTrue(!started,
                "MCA wrapper started even though vanilla requires WALK_TARGET to be absent");
        WalkTarget retained = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("MCA wrapper erased an existing walk target"));
        helper.assertTrue(retained == existingWalkTarget,
                "MCA wrapper replaced an existing walk target instead of preserving vanilla absence semantics");

        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_poi_owned_active", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void jobSiteProducerTracksProgressWhileItsOwnWalkTargetIsActive(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            BlockPos start = villager.blockPosition();
            BlockPos jobSite = start.east(12);
            long time = helper.getLevel().getGameTime();
            villager.getBrain().setMemory(MemoryModuleType.JOB_SITE,
                    GlobalPos.of(helper.getLevel().dimension(), jobSite));
            OneShot<Villager> task = SetWalkTargetFromBlockMemory.create(
                    MemoryModuleType.JOB_SITE, 0.5F, 1, 100, TEST_TIMEOUT);
            helper.assertTrue(task.tryStart(helper.getLevel(), villager, time),
                    "JOB_SITE producer never published its movement");
            WalkTarget original = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).orElseThrow();

            WalkTargetFailureMemory.record(villager, jobSite, time - 20);
            villager.setPos(Vec3.atBottomCenterOf(start.east(5)));
            helper.assertTrue(task.tryStart(helper.getLevel(), villager, time + 1L),
                    "JOB_SITE producer did not inspect its own active walk target");
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                            .filter(target -> target == original).isPresent(),
                    "JOB_SITE progress replaced its existing owned walk target");
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                    "walking five blocks toward JOB_SITE did not clear the destination failure");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_poi_owned_active", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void meetingPointProducerRetractsActiveWalkTargetOnPoiErasureOrChange(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            BlockPos start = villager.blockPosition();
            BlockPos oldMeetingPoint = start.east(12);
            BlockPos newMeetingPoint = start.north(12);
            long time = helper.getLevel().getGameTime();
            villager.getBrain().setMemory(MemoryModuleType.MEETING_POINT,
                    GlobalPos.of(helper.getLevel().dimension(), oldMeetingPoint));
            OneShot<Villager> task = SetWalkTargetFromBlockMemory.create(
                    MemoryModuleType.MEETING_POINT, 0.5F, 1, 100, TEST_TIMEOUT);
            task.tryStart(helper.getLevel(), villager, time);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "MEETING_POINT producer did not publish its movement");

            villager.getBrain().setMemory(MemoryModuleType.MEETING_POINT,
                    GlobalPos.of(helper.getLevel().dimension(), newMeetingPoint));
            helper.assertTrue(task.tryStart(helper.getLevel(), villager, time + 1L),
                    "MEETING_POINT producer did not inspect its changed POI");
            helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "changing MEETING_POINT left the obsolete owned movement active");

            task.tryStart(helper.getLevel(), villager, time + 2L);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "MEETING_POINT failed to publish movement for the replacement POI");
            villager.getBrain().eraseMemory(MemoryModuleType.MEETING_POINT);
            helper.assertTrue(task.tryStart(helper.getLevel(), villager, time + 3L),
                    "MEETING_POINT producer did not process erased POI memory");
            helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "erasing MEETING_POINT left its owned movement active");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void targetBeyondFollowRangeKeepsRealDestination(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        double followRange = villager.getAttributeValue(Attributes.FOLLOW_RANGE);
        int targetDistance = (int)Math.floor(followRange) + 32;
        BlockPos home = villager.blockPosition().east(targetDistance);
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        var walkTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("long-distance HOME did not publish a walk target"));
        helper.assertTrue(walkTarget.getTarget() instanceof PersistentPathTarget,
                "HOME beyond FOLLOW_RANGE did not use the long-distance path policy");
        PersistentPathTarget target = (PersistentPathTarget)walkTarget.getTarget();
        helper.assertTrue(target.currentBlockPosition().equals(home),
                "long-distance HOME replaced the real destination with an intermediate point");

        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void diagonalTargetWithinFollowRangeRemainsDirect(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        villager.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48.0D);
        double followRange = villager.getAttributeValue(Attributes.FOLLOW_RANGE);
        BlockPos home = villager.blockPosition().offset(30, 0, 30);
        helper.assertTrue(villager.blockPosition().distSqr(home) < followRange * followRange,
                "fixture diagonal target must fit within FOLLOW_RANGE geometrically");
        helper.assertTrue(villager.blockPosition().distManhattan(home) > followRange,
                "fixture diagonal target must exceed FOLLOW_RANGE by Manhattan distance");
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        var walkTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("diagonal HOME did not publish a walk target"));
        helper.assertTrue(walkTarget.getTarget().currentBlockPosition().equals(home),
                "geometrically reachable diagonal HOME was unnecessarily segmented");

        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void targetInsideOrdinaryNavigationRangeRemainsDirectWhenFollowRangeIsLowered(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        villager.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(8.0D);
        double followRangeBefore = villager.getAttributeValue(Attributes.FOLLOW_RANGE);
        BlockPos home = villager.blockPosition().east(30);
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        var walkTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("ordinary HOME did not publish a walk target"));
        helper.assertTrue(walkTarget.getTarget() instanceof PersistentPathTarget,
                "persistent HOME inside ordinary navigation range lost its recovery intent");
        helper.assertTrue(walkTarget.getTarget().currentBlockPosition().equals(home),
                "ordinary HOME did not retain its real destination");
        helper.assertTrue(villager.getAttributeValue(Attributes.FOLLOW_RANGE) == followRangeBefore,
                "destination classification mutated FOLLOW_RANGE");

        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void matchingDirectWalkTargetSurvivesRepeatedProducerTick(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos home = villager.blockPosition().east(6);
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        long gameTime = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, gameTime);
        WalkTarget first = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("initial nearby HOME did not publish a walk target"));
        helper.assertTrue(first.getTarget() instanceof PersistentPathTarget,
                "nearby HOME did not publish persistent navigation intent");
        helper.assertTrue(first.getTarget().currentBlockPosition().equals(home),
                "initial nearby HOME walk target did not match the logical destination");

        task.tryStart(helper.getLevel(), villager, gameTime + 1L);

        WalkTarget second = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("matching nearby walk target was erased on the next producer tick"));
        helper.assertTrue(second.getTarget().currentBlockPosition().equals(home),
                "repeated producer tick replaced the matching nearby destination");

        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void emptyFinalTargetResolverRetainsItsPersistentJourney(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        setHome(villager, villager.blockPosition().east(6));
        OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                MemoryModuleType.HOME, 0.5F, 1, TEST_TIMEOUT, ignored -> false, ignored -> { },
                (world, entity, destination) -> Optional.empty());
        long time = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, time);
        WalkTarget first = villager.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
        helper.assertTrue(first.getTarget() instanceof PersistentPathTarget,
                "An absent semantic override must retain the ordinary persistent target");
        task.tryStart(helper.getLevel(), villager, time + 1);
        helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                        .filter(target -> target == first).isPresent(),
                "An empty final-target resolver erased its still-owned persistent journey");
        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void unreachableTimestampStillAllowsRetryBeforeTimeout(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos home = villager.blockPosition().east((int)villager.getAttributeValue(Attributes.FOLLOW_RANGE) + 16);
        setHome(villager, home);
        long firstFailure = helper.getLevel().getGameTime() - 40L;
        WalkTargetFailureMemory.record(villager, home, firstFailure);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        var walkTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("retry before timeout did not republish the destination"));
        helper.assertTrue(walkTarget.getTarget() instanceof PersistentPathTarget,
                "retry before timeout did not preserve long-distance path intent");
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                        .filter(timestamp -> timestamp == firstFailure)
                        .isPresent(),
                "destination producer rewrote the original unreachable timestamp");

        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void unreachableTimestampDefersRetryUntilCanonicalWindow(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos home = villager.blockPosition().east((int)villager.getAttributeValue(Attributes.FOLLOW_RANGE) + 16);
        setHome(villager, home);
        long firstFailure = helper.getLevel().getGameTime() - 19L;
        WalkTargetFailureMemory.record(villager, home, firstFailure);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "destination producer retried before the canonical 20-tick failure window elapsed");
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                        .filter(timestamp -> timestamp == firstFailure)
                        .isPresent(),
                "retry wait rewrote the original failure-since timestamp");

        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void changedDestinationClearsStaleLongDistanceTarget(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        int distance = (int)Math.floor(villager.getAttributeValue(Attributes.FOLLOW_RANGE)) + 24;
        BlockPos oldHome = villager.blockPosition().east(distance);
        BlockPos newHome = villager.blockPosition().south(distance);
        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        long gameTime = helper.getLevel().getGameTime();

        setHome(villager, oldHome);
        task.tryStart(helper.getLevel(), villager, gameTime);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        .filter(target -> target.getTarget() instanceof PersistentPathTarget)
                        .isPresent(),
                "old HOME did not publish a producer-owned long-distance target");
        WalkTargetFailureMemory.record(villager, oldHome, gameTime - 10L);

        villager.getBrain().setMemory(MemoryModuleType.HOME,
                GlobalPos.of(helper.getLevel().dimension(), newHome));
        task.tryStart(helper.getLevel(), villager, gameTime + 1L);

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "changed destination left the stale long-distance walk target active");
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                "changed destination retained failure state from the stale long-distance route");

        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void persistentTransitHandsOffToSemanticFinalTargetInsideOrdinaryRange(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos start = villager.blockPosition();
        BlockPos home = start.east(80);
        BlockPos finalApproach = home.west(2);
        BlockPosTracker semanticFinalTarget = new BlockPosTracker(finalApproach);
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                MemoryModuleType.HOME,
                0.5F,
                1,
                TEST_TIMEOUT,
                ignored -> false,
                ignored -> { },
                (world, entity, destination) -> Optional.of(semanticFinalTarget)
        );
        long gameTime = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, gameTime);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        .filter(target -> target.getTarget() instanceof PersistentPathTarget)
                        .isPresent(),
                "far persistent destination did not start with the transit target");

        villager.setPos(Vec3.atBottomCenterOf(home.west(10)));
        task.tryStart(helper.getLevel(), villager, gameTime + 1L);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "persistent transit target was retained after entering final-target range");

        task.tryStart(helper.getLevel(), villager, gameTime + 2L);
        WalkTarget finalTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("semantic final target was not published after transit handoff"));
        helper.assertTrue(!(finalTarget.getTarget() instanceof PersistentPathTarget),
                "semantic final target was replaced by persistent transit state");
        helper.assertTrue(finalTarget.getTarget() == semanticFinalTarget,
                "destination ownership replaced the resolver's semantic PositionTracker object");
        helper.assertTrue(finalTarget.getTarget().currentBlockPosition().equals(finalApproach),
                "semantic final target did not retain its resolved approach position");

        WalkTargetFailureMemory.record(villager, home, gameTime);
        villager.setPos(Vec3.atBottomCenterOf(finalApproach));
        task.tryStart(helper.getLevel(), villager, gameTime + 3L);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                "reaching the owned semantic final target did not complete the journey and clear failure state");

        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void ownedSemanticFinalTargetProgressClearsStaleFailureAge(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos start = villager.blockPosition();
        BlockPos home = start.east(10);
        BlockPos finalApproach = home.west();
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                MemoryModuleType.HOME,
                0.5F,
                1,
                TEST_TIMEOUT,
                ignored -> false,
                ignored -> { },
                (world, entity, destination) -> Optional.of(new BlockPosTracker(finalApproach))
        );
        long gameTime = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, gameTime);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isPresent(),
                "semantic final target was not published");

        villager.getBrain().setMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, gameTime - 200L);
        WalkTargetFailureMemory.syncAfterVanillaPathAttempt(villager, finalApproach);
        task.tryStart(helper.getLevel(), villager, gameTime + 1L);

        helper.assertTrue(WalkTargetFailureMemory.hasFailureFor(villager, home),
                "owned semantic final-target failure was not attributed to its logical destination");

        villager.setPos(Vec3.atBottomCenterOf(start.east(5)));
        task.tryStart(helper.getLevel(), villager, gameTime + 2L);

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                "real progress under the owned semantic final target retained stale failure age");
        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void entityTrackedFinalArrivalClearsFailureWithoutFourBlocksOfMovement(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos start = villager.blockPosition();
        VillagerEntityMCA anchor = VillagerFactory.newVillager(helper.getLevel()).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start.east(2))).spawn(EntitySpawnReason.STRUCTURE);
        anchor.setNoAi(true);
        try {
            BlockPos home = start.east(6);
            setHome(villager, home);
            OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                    MemoryModuleType.HOME, 0.5F, 0, TEST_TIMEOUT, ignored -> false, ignored -> { },
                    (world, entity, destination) -> Optional.of(new EntityTracker(anchor, false)));
            long time = helper.getLevel().getGameTime();
            task.tryStart(helper.getLevel(), villager, time);
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                            .map(target -> target.getTarget() instanceof EntityTracker).orElse(false),
                    "fixture did not publish its ordinary entity-tracked final target");
            WalkTargetFailureMemory.record(villager, home, time - 100L);

            // This short arrival cannot pass the producer's separate four-block progress threshold.
            villager.setPos(anchor.position());
            task.tryStart(helper.getLevel(), villager, time + 1L);
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                    "producer rejected an ordinary entity-tracked arrival that the movement sink accepts");
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.HOME).isPresent(),
                    "successful final arrival must retain HOME");
            helper.succeed();
        } finally {
            anchor.discard();
            villager.discard();
        }
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void entityTrackedFinalArrivalDoesNotRepublishMovement(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos home = villager.blockPosition().east(6);
        VillagerEntityMCA anchor = VillagerFactory.newVillager(helper.getLevel()).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(villager.blockPosition().east(2))).spawn(EntitySpawnReason.STRUCTURE);
        anchor.setNoAi(true);
        try {
            setHome(villager, home);
            OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                    MemoryModuleType.HOME, 0.5F, 0, TEST_TIMEOUT, ignored -> false, ignored -> { },
                    (world, entity, destination) -> Optional.of(new EntityTracker(anchor, false)));
            long time = helper.getLevel().getGameTime();
            WalkTargetFailureMemory.record(villager, home, time - 100L);
            villager.setPos(anchor.position());
            task.tryStart(helper.getLevel(), villager, time);

            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                    "producer republished movement after the resolved final target had already been reached");
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                    "arrival before target publication retained stale failure age");
            helper.succeed();
        } finally {
            anchor.discard();
            villager.discard();
        }
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void erasedDestinationRetractsProducerOwnedLongDistanceTarget(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        int distance = (int)Math.floor(villager.getAttributeValue(Attributes.FOLLOW_RANGE)) + 24;
        BlockPos home = villager.blockPosition().east(distance);
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        long gameTime = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, gameTime);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        .filter(target -> target.getTarget() instanceof PersistentPathTarget)
                        .isPresent(),
                "far HOME did not publish a persistent transit target");

        villager.getBrain().eraseMemory(MemoryModuleType.HOME);
        task.tryStart(helper.getLevel(), villager, gameTime + 1L);

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "erasing HOME left its producer-owned long-distance movement active");
        villager.discard();
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void missingDestinationDoesNotRetractForeignWalkTarget(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
        WalkTarget unrelatedTarget = new WalkTarget(villager.blockPosition().north(5), 0.5F, 1);
        villager.getBrain().eraseMemory(MemoryModuleType.HOME);
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, unrelatedTarget);

        helper.assertTrue(task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime()),
                "registered but missing HOME prevented the producer's cleanup check");
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                        .filter(target -> target == unrelatedTarget).isPresent(),
                "missing HOME erased a walk target belonging to another behavior");
        helper.assertTrue(task.debugString().startsWith("OneShot["),
                "walk producer lost its declarative brain-memory diagnostics");

        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void erasedDestinationClearsOwnedSemanticFinalTargetFailure(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos home = villager.blockPosition().east(6);
        BlockPos finalApproach = home.west();
        setHome(villager, home);

        OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                MemoryModuleType.HOME,
                0.5F,
                1,
                TEST_TIMEOUT,
                ignored -> false,
                ignored -> { },
                (world, entity, destination) -> Optional.of(new BlockPosTracker(finalApproach))
        );
        long gameTime = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, gameTime);
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isPresent(),
                "semantic final target was not published");

        villager.getBrain().setMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, gameTime);
        WalkTargetFailureMemory.syncAfterVanillaPathAttempt(villager, finalApproach);
        villager.getBrain().eraseMemory(MemoryModuleType.HOME);
        task.tryStart(helper.getLevel(), villager, gameTime + 1L);

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "erasing HOME left its producer-owned semantic final target active");
        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isEmpty(),
                "erasing HOME retained failure state owned by its semantic final target");
        villager.discard();
        helper.succeed();
    }

    @GameTest(batch = "mca_persistent_final_handoff", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void changedDestinationClearsOwnedSemanticFinalTargetButPreservesForeignWalkTarget(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos oldHome = villager.blockPosition().east(6);
        BlockPos newHome = villager.blockPosition().south(6);
        setHome(villager, oldHome);

        OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithFinalTarget(
                MemoryModuleType.HOME,
                0.5F,
                1,
                TEST_TIMEOUT,
                ignored -> false,
                ignored -> { },
                (world, entity, destination) -> Optional.of(new BlockPosTracker(destination.pos().west()))
        );
        long gameTime = helper.getLevel().getGameTime();
        task.tryStart(helper.getLevel(), villager, gameTime);

        WalkTarget oldFinalTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("initial HOME did not publish its semantic final target"));
        helper.assertTrue(oldFinalTarget.getTarget().currentBlockPosition().equals(oldHome.west()),
                "initial semantic final target did not belong to the old HOME");

        villager.getBrain().setMemory(MemoryModuleType.HOME,
                GlobalPos.of(helper.getLevel().dimension(), newHome));
        task.tryStart(helper.getLevel(), villager, gameTime + 1L);

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                "changed HOME retained the stale semantic final target owned by the destination producer");

        WalkTarget foreignTarget = new WalkTarget(new BlockPosTracker(villager.blockPosition().north(4)), 0.5F, 1);
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, foreignTarget);
        task.tryStart(helper.getLevel(), villager, gameTime + 2L);

        WalkTarget retainedForeignTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError("destination producer erased an unrelated foreign walk target"));
        helper.assertTrue(retainedForeignTarget == foreignTarget,
                "destination producer replaced unrelated foreign WALK_TARGET ownership");

        villager.discard();
        helper.succeed();
    }

    private static OneShot<VillagerEntityMCA> createTask(Predicate<VillagerEntityMCA> canGiveUp) {
        return ExtendedWalkTowardsTask.create(
                MemoryModuleType.HOME,
                0.5F,
                1,
                TEST_TIMEOUT,
                canGiveUp,
                ignored -> { }
        );
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void samePositionReassignmentStartsFreshEpisode(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            BlockPos home = villager.blockPosition().east(6);
            GlobalPos destination = GlobalPos.of(helper.getLevel().dimension(), home);
            long time = helper.getLevel().getGameTime();
            OneShot<VillagerEntityMCA> task = createTask(ignored -> false);
            setHome(villager, home);
            task.tryStart(helper.getLevel(), villager, time);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "fixture never published HOME");
            WalkTargetFailureMemory.record(villager, home, time);
            villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            villager.getBrain().eraseMemory(MemoryModuleType.HOME);
            task.tryStart(helper.getLevel(), villager, time + 1);
            villager.getBrain().setMemory(MemoryModuleType.HOME, destination);
            task.tryStart(helper.getLevel(), villager, time + 2);
            helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "new HOME assignment inherited the removed journey's retry delay");
            helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE),
                    "new HOME assignment inherited the removed journey's failure age");
            helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.HOME).filter(destination::equals).isPresent(),
                    "new HOME assignment was removed");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void expiredOwnedMovementIsRetractedBeforeGiveUpCallback(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            brain.setMemory(MemoryModuleTypeMCA.MOURNING_POSITION,
                    GlobalPos.of(helper.getLevel().dimension(), target));
            int[] callbacks = {0};
            OneShot<VillagerEntityMCA> task = ExtendedWalkTowardsTask.createWithoutPoiRelease(
                    MemoryModuleTypeMCA.MOURNING_POSITION, 0.5F, 0, 20, ignored -> true, entity -> {
                        callbacks[0]++;
                        helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.WALK_TARGET), "expired WALK_TARGET survived");
                        helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.PATH), "expired owned PATH survived");
                        helper.assertTrue(entity.getNavigation().getPath() == null, "expired owned navigation survived");
                        helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE),
                                "expired failure survived into callback");
                        helper.assertTrue(!brain.hasMemoryValue(MemoryModuleTypeMCA.MOURNING_POSITION),
                                "expired assignment survived into callback");
                    });
            task.tryStart(helper.getLevel(), villager, time);
            WanderOrTeleportToTargetTask sink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(sink.tryStart(helper.getLevel(), villager, time), "fixture failed to admit owned movement");
            helper.assertTrue(brain.hasMemoryValue(MemoryModuleType.PATH) && villager.getNavigation().getPath() != null,
                    "fixture has no admitted path");
            WalkTargetFailureMemory.record(villager, target, time);
            task.tryStart(helper.getLevel(), villager, time + 21);
            task.tryStart(helper.getLevel(), villager, time + 22);
            helper.assertTrue(callbacks[0] == 1, "expired assignment did not invoke callback exactly once");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void foreignSamePositionMovementSurvivesProducerRetraction(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            GlobalPos destination = GlobalPos.of(helper.getLevel().dimension(), target);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            brain.setMemory(MemoryModuleTypeMCA.MOURNING_POSITION, destination);
            int[] callbacks = {0};
            var mourning = ExtendedWalkTowardsTask.createWithoutPoiRelease(
                    MemoryModuleTypeMCA.MOURNING_POSITION, 0.5F, 0, 20, ignored -> true, ignored -> callbacks[0]++);
            mourning.trigger(helper.getLevel(), villager, time);
            WalkTargetFailureMemory.record(villager, target, time);

            WalkTarget foreign = new WalkTarget(target, 0.5F, 0);
            brain.setMemory(MemoryModuleType.WALK_TARGET, foreign);
            var sink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(sink.tryStart(helper.getLevel(), villager, time + 1), "fixture did not admit foreign movement");
            var foreignPath = villager.getNavigation().getPath();
            helper.assertTrue(foreignPath != null && brain.getMemory(MemoryModuleType.PATH)
                    .filter(path -> path == foreignPath).isPresent(), "fixture has no foreign PATH");
            WalkTargetFailureMemory.record(villager, target, time + 1);
            mourning.trigger(helper.getLevel(), villager, time + 30);
            helper.assertTrue(brain.getMemory(MemoryModuleType.WALK_TARGET).filter(walk -> walk == foreign).isPresent(),
                    "mourning replaced same-position foreign movement");
            helper.assertTrue(villager.getNavigation().getPath() == foreignPath
                            && brain.getMemory(MemoryModuleType.PATH).filter(path -> path == foreignPath).isPresent(),
                    "mourning retracted foreign path");
            helper.assertTrue(brain.getMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                    .filter(since -> since == time + 1).isPresent(), "mourning changed foreign failure age");
            helper.assertTrue(callbacks[0] == 0, "mourning expired during foreign movement");

            // A newly published command can precede the stop of the previous physical route.
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            brain.eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
            brain.eraseMemory(MemoryModuleTypeMCA.CANT_REACH_WALK_TARGET);
            brain.setMemory(MemoryModuleType.HOME, destination);
            var home = ExtendedWalkTowardsTask.createWithoutPoiRelease(
                    MemoryModuleType.HOME, 0.5F, 0, 20, ignored -> true, ignored -> callbacks[0]++);
            home.trigger(helper.getLevel(), villager, time + 31);
            helper.assertTrue(ExtendedWalkTowardsTask.ownsWalkTarget(villager, MemoryModuleType.HOME),
                    "fixture failed to publish HOME while the foreign path remained admitted");
            WalkTargetFailureMemory.record(villager, target, time + 31);
            home.trigger(helper.getLevel(), villager, time + 52);
            helper.assertTrue(callbacks[0] == 1 && !brain.hasMemoryValue(MemoryModuleType.HOME),
                    "new HOME did not expire independently");
            helper.assertTrue(villager.getNavigation().getPath() == foreignPath
                            && brain.getMemory(MemoryModuleType.PATH).filter(path -> path == foreignPath).isPresent(),
                    "unadmitted HOME command stopped the prior foreign path");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void foreignSamePositionSinkDoesNotAdoptSuspendedHomeFailure(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx != 0 || dz != 0) {
                        for (int dy = 0; dy < 3; dy++) {
                            helper.getLevel().setBlockAndUpdate(target.offset(dx, dy, dz), Blocks.STONE.defaultBlockState());
                        }
                    }
                }
            }
            var brain = villager.getBrain();
            long time = helper.getLevel().getGameTime();
            setHome(villager, target);
            var home = createTask(ignored -> false);
            home.trigger(helper.getLevel(), villager, time - 30);
            WalkTargetFailureMemory.record(villager, target, time - 30);
            brain.setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.5F, 0));
            home.trigger(helper.getLevel(), villager, time - 20);

            var sink = new MoveToTargetSink();
            if (sink.tryStart(helper.getLevel(), villager, time)) {
                sink.doStop(helper.getLevel(), villager, time + 1);
            }
            helper.assertTrue(brain.getMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                            .filter(since -> since == time).isPresent(),
                    "untyped same-position sink inherited the suspended HOME failure");
            home.trigger(helper.getLevel(), villager, time + 5);
            helper.assertTrue(brain.getMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                            .filter(since -> since == time - 5).isPresent(),
                    "HOME adopted foreign failure instead of resuming its paused age");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void retiredOwnedSinkDoesNotEraseReplacementCommand(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            setHome(villager, target);
            var home = createTask(ignored -> false);
            home.trigger(helper.getLevel(), villager, time);
            var sink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(sink.tryStart(helper.getLevel(), villager, time), "fixture did not admit HOME route");
            brain.eraseMemory(MemoryModuleType.HOME);
            home.trigger(helper.getLevel(), villager, time + 1);
            WalkTarget replacement = new WalkTarget(target, 0.5F, 0);
            brain.setMemory(MemoryModuleType.WALK_TARGET, replacement);
            sink.doStop(helper.getLevel(), villager, time + 2);
            helper.assertTrue(brain.getMemory(MemoryModuleType.WALK_TARGET).filter(walk -> walk == replacement).isPresent(),
                    "retired HOME sink erased the replacement command");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void completedRetiredSinkDoesNotRecordReplacementFailure(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            setHome(villager, target);
            createTask(ignored -> false).trigger(helper.getLevel(), villager, time);
            var sink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(sink.tryStart(helper.getLevel(), villager, time), "fixture did not admit HOME route");
            var path = villager.getNavigation().getPath();
            helper.assertTrue(path != null && path.canReach(), "fixture did not admit a reachable HOME path");
            helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE),
                    "fixture already had failure evidence");
            while (!path.isDone()) path.advance();
            WalkTarget replacement = new WalkTarget(target, 0.5F, 0);
            brain.setMemory(MemoryModuleType.WALK_TARGET, replacement);
            sink.tickOrStop(helper.getLevel(), villager, time + 1);
            helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE),
                    "retired sink recorded terminal failure for a command it never admitted");
            helper.assertTrue(brain.getMemory(MemoryModuleType.WALK_TARGET).filter(walk -> walk == replacement).isPresent(),
                    "retired sink erased the replacement command");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void physicalStopDoesNotReleaseSinkOccupancyBeforeCleanup(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            setHome(villager, target);
            createTask(ignored -> false).trigger(helper.getLevel(), villager, time);
            var playSink = new MoveToTargetSink(80, 120);
            var coreSink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(playSink.tryStart(helper.getLevel(), villager, time),
                    "fixture did not admit PLAY route");
            WalkTarget command = brain.getMemory(MemoryModuleType.WALK_TARGET).orElseThrow();
            villager.getNavigation().stop();
            // Brain starts stopped behaviors before ticking/stopping the running sink.
            helper.assertTrue(!coreSink.tryStart(helper.getLevel(), villager, time + 1),
                    "CORE admitted the same command before PLAY finished its stopped route");
            playSink.tickOrStop(helper.getLevel(), villager, time + 1);
            helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.PATH)
                            && !brain.hasMemoryValue(MemoryModuleType.WALK_TARGET),
                    "PLAY cleanup did not release its route and command");
            brain.setMemory(MemoryModuleType.WALK_TARGET, command);
            helper.assertTrue(coreSink.tryStart(helper.getLevel(), villager, time + 2),
                    "CORE could not admit the command after PLAY cleanup");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void expiredOwnedMovementClearsPathAfterNavigationStops(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            brain.setMemory(MemoryModuleTypeMCA.MOURNING_POSITION,
                    GlobalPos.of(helper.getLevel().dimension(), target));
            int[] callbacks = {0};
            var task = ExtendedWalkTowardsTask.createWithoutPoiRelease(
                    MemoryModuleTypeMCA.MOURNING_POSITION, 0.5F, 0, 20, ignored -> true, entity -> {
                        callbacks[0]++;
                        helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.PATH),
                                "stopped route's owned PATH survived expiry callback");
                        helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.WALK_TARGET)
                                        && !brain.hasMemoryValue(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE)
                                        && !brain.hasMemoryValue(MemoryModuleTypeMCA.MOURNING_POSITION),
                                "expired journey state survived callback");
                    });
            task.trigger(helper.getLevel(), villager, time);
            var sink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(sink.tryStart(helper.getLevel(), villager, time), "fixture did not admit owned movement");
            var path = villager.getNavigation().getPath();
            helper.assertTrue(path != null && brain.getMemory(MemoryModuleType.PATH).filter(value -> value == path).isPresent(),
                    "fixture has no admitted PATH");
            WalkTargetFailureMemory.record(villager, target, time);
            villager.getNavigation().stop();
            helper.assertTrue(villager.getNavigation().getPath() == null, "fixture failed to stop navigation");
            task.trigger(helper.getLevel(), villager, time + 21);
            helper.assertTrue(callbacks[0] == 1, "expired journey did not invoke callback");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void homeInvalidationPreservesPreviouslyAdmittedForeignRoute(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        try {
            villager.setOnGround(true);
            BlockPos target = villager.blockPosition().east(6);
            long time = helper.getLevel().getGameTime();
            var brain = villager.getBrain();
            WalkTarget foreign = new WalkTarget(target, 0.5F, 0);
            brain.setMemory(MemoryModuleType.WALK_TARGET, foreign);
            var sink = new WanderOrTeleportToTargetTask();
            helper.assertTrue(sink.tryStart(helper.getLevel(), villager, time), "fixture did not admit foreign route");
            var path = villager.getNavigation().getPath();
            helper.assertTrue(path != null && brain.getMemory(MemoryModuleType.PATH).filter(value -> value == path).isPresent(),
                    "fixture has no admitted foreign PATH");
            setHome(villager, target);
            var home = createTask(ignored -> false);
            home.trigger(helper.getLevel(), villager, time + 1);
            helper.assertTrue(ExtendedWalkTowardsTask.ownsWalkTarget(villager, MemoryModuleType.HOME),
                    "fixture did not publish HOME before foreign route stopped");
            villager.getResidency().invalidateHome(GlobalPos.of(helper.getLevel().dimension(), target));
            helper.assertTrue(!brain.hasMemoryValue(MemoryModuleType.HOME)
                            && !brain.hasMemoryValue(MemoryModuleType.WALK_TARGET), "HOME invalidation did not remove its assignment and command");
            helper.assertTrue(villager.getNavigation().getPath() == path
                            && brain.getMemory(MemoryModuleType.PATH).filter(value -> value == path).isPresent(),
                    "HOME invalidation stopped a previously admitted foreign route");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 80)
    public static void repeatedShortHomeTripsDoNotInheritFailureAge(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillagerOnFlatArea(helper);
        BlockPos start = villager.blockPosition();
        BlockPos home = start.east(2);
        setHome(villager, home);
        OneShot<VillagerEntityMCA> task = createTask(ignored -> true);
        long started = helper.getLevel().getGameTime();
        try {
            for (int trip = 0; trip < 4; trip++) {
                long time = started + trip * 4L;
                villager.setPos(Vec3.atBottomCenterOf(start));
                villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                task.tryStart(helper.getLevel(), villager, time);
                helper.assertTrue(villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET),
                        "completed short trip delayed the next departure to the same HOME");
                helper.assertTrue(!villager.getBrain().hasMemoryValue(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE),
                        "successful short trip inherited a stale failure episode");
                // Report arrival while WALK_TARGET still exists, as during a Brain tick.
                villager.setPos(Vec3.atBottomCenterOf(home));
                task.tryStart(helper.getLevel(), villager, time + 1L);
                villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                // Also exercise arrival after the sink has erased WALK_TARGET.
                task.tryStart(helper.getLevel(), villager, time + 2L);
                helper.assertTrue(villager.getBrain().getMemory(MemoryModuleType.HOME).isPresent(),
                        "successful short trip released HOME");
            }
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    private static void assertFactoryKeepsRealDestination(
            GameTestHelper helper,
            VillagerEntityMCA villager,
            MemoryModuleType<GlobalPos> memoryType,
            BlockPos target,
            int closeEnoughDistance,
            int tooFarDistance,
            String label
    ) {
        villager.getBrain().setMemory(memoryType, GlobalPos.of(helper.getLevel().dimension(), target));
        villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        villager.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);

        OneShot<Villager> task = SetWalkTargetFromBlockMemory.create(
                memoryType, 0.5F, closeEnoughDistance, tooFarDistance, TEST_TIMEOUT);
        task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime());

        WalkTarget walkTarget = villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElseThrow(() -> new AssertionError(label + " did not publish a walk target"));
        helper.assertTrue(walkTarget.getTarget() instanceof PersistentPathTarget,
                label + " did not use MCA's persistent long-distance target policy");
        helper.assertTrue(walkTarget.getTarget().currentBlockPosition().equals(target),
                label + " replaced the real POI with an intermediate destination");

        villager.getBrain().eraseMemory(memoryType);
    }

    private static VillagerEntityMCA spawnVillagerOnFlatArea(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(2, 1, 2));
        prepareFlatArea(helper, feet, TEST_AREA_RADIUS, 2);
        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(feet))
                .withName("Long Walk Range Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.setNoAi(true);
        return villager;
    }

    private static void setHome(VillagerEntityMCA villager, BlockPos home) {
        villager.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(villager.level().dimension(), home));
        villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        villager.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
    }
}
