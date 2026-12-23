package net.conczin.mca.entity.ai.brain.tasks;

import com.mojang.datafixers.util.Pair;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.BedPoiCompatibilityGameTests;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.server.world.data.Building;
import net.conczin.mca.server.world.data.FloorGeometry;
import net.conczin.mca.server.world.data.Structure;
import net.conczin.mca.server.world.data.StructureFloor;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillageIndexGameTestFixture;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.core.Direction;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.tags.BlockTags;
import net.conczin.mca.gametest.GameTestPoi;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static net.minecraft.world.entity.ai.behavior.AcquirePoi.findPathToPois;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class ExtendedFindPointOfInterestTaskGameTests {
    private ExtendedFindPointOfInterestTaskGameTests() {
    }

    @GameTest(batch = "mca_lazy_poi_acquisition", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 260)
    public static void lazyPoiAcquisitionRespectsCooldownAndBothMemoryGuards(GameTestHelper helper) {
        BlockPos foot = helper.absolutePos(new BlockPos(3, 1, 3));
        BlockPos head = foot.east();
        BlockPos feet = head.south();
        prepareFloor(helper, feet, head);
        BlockState bed = BuiltInRegistries.BLOCK.getOptional(Identifier.withDefaultNamespace("red_bed"))
                .orElseThrow().defaultBlockState()
                .setValue(BedBlock.FACING, Direction.EAST)
                .setValue(BedBlock.PART, BedPart.FOOT);
        helper.getLevel().setBlock(foot, bed, 3);
        helper.getLevel().setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 3);

        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0).withPosition(Vec3.atBottomCenterOf(feet))
                .withName("Lazy POI Acquisition Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(helper.getLevel());

        BehaviorControl<PathfinderMob> task = LazyFindPointOfInterestTask.create(
                poi -> poi.is(PoiTypes.HOME),
                MemoryModuleType.JOB_SITE,
                MemoryModuleType.POTENTIAL_JOB_SITE,
                false,
                Optional.empty());
        helper.assertTrue(task.debugString().startsWith("OneShot["),
                "lazy POI behavior lost its declarative brain-memory diagnostics");
        GlobalPos fakeJob = GlobalPos.of(helper.getLevel().dimension(), feet);
        villager.getBrain().setMemory(MemoryModuleType.JOB_SITE, fakeJob);
        helper.assertTrue(!task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime()),
                "existing job memory did not prevent acquisition");
        villager.getBrain().eraseMemory(MemoryModuleType.JOB_SITE);
        helper.assertTrue(!task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime()),
                "initial cooldown did not defer acquisition");

        helper.runAfterDelay(210, () -> {
            try {
                villager.getBrain().setMemory(MemoryModuleType.POTENTIAL_JOB_SITE, fakeJob);
                helper.assertTrue(!task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime()),
                        "existing potential job memory did not prevent acquisition");
                villager.getBrain().eraseMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
                helper.assertTrue(task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime()),
                        "ready POI acquisition was not attempted");
                helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.POTENTIAL_JOB_SITE)
                                .map(pos -> pos.pos().equals(head)).orElse(false),
                        "ready acquisition did not claim the reachable POI");
                task.tickOrStop(helper.getLevel(), villager, helper.getLevel().getGameTime());
                villager.getBrain().eraseMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
                helper.assertTrue(!task.tryStart(helper.getLevel(), villager, helper.getLevel().getGameTime()),
                        "acquisition retried without waiting for the next cooldown");
                helper.succeed();
            } finally {
                villager.discard();
            }
        });
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void occupiedHomePoiIsNotAcquired(GameTestHelper helper) {
        BlockPos bedFoot = helper.absolutePos(new BlockPos(3, 1, 3));
        Direction facing = Direction.EAST;
        BlockPos bedHead = bedFoot.relative(facing);
        BlockPos villagerFeet = bedHead.relative(Direction.SOUTH);
        prepareFloor(helper, villagerFeet, bedHead);
        placeOccupiedBed(helper, bedFoot, facing);

        var poiManager = helper.getLevel().getPoiManager();
        BlockState bedHeadState = helper.getLevel().getBlockState(bedHead);
        helper.assertTrue(bedHeadState.is(BlockTags.BEDS),
                "fixture bed head is not in the vanilla beds tag");
        helper.assertTrue(bedHeadState.getValue(BedBlock.OCCUPIED),
                "fixture bed head did not remain physically occupied");
        helper.assertTrue(poiManager.existsAtPosition(PoiTypes.HOME, bedHead),
                "fixture occupied bed head was not registered as a HOME POI");
        helper.assertTrue(poiManager.getCountInRange(
                        poi -> poi.is(PoiTypes.HOME), bedHead, 0, PoiManager.Occupancy.HAS_SPACE) == 1,
                "fixture occupied bed HOME POI must remain unclaimed");

        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(villagerFeet))
                .withName("Occupied Home Acquisition Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(helper.getLevel());

        var homePoiType = poiManager.getType(bedHead)
                .orElseThrow(() -> new AssertionError("fixture HOME POI type disappeared"));
        Path fixturePath = findPathToPois(villager, Set.of(Pair.of(homePoiType, bedHead)));
        helper.assertTrue(fixturePath != null && fixturePath.canReach(),
                "fixture villager could not path to the occupied bed HOME POI");

        ExtendedFindPointOfInterestTask task = new ExtendedFindPointOfInterestTask(
                poi -> poi.is(PoiTypes.HOME),
                MemoryModuleType.HOME,
                false,
                Optional.empty(),
                ignored -> { },
                (ignored, pos) -> pos.equals(bedHead)
        );
        task.start(helper.getLevel(), villager, helper.getLevel().getGameTime());

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.HOME).isEmpty(),
                "automatic HOME acquisition selected a physically occupied bed");
        helper.assertTrue(poiManager.getCountInRange(
                        poi -> poi.is(PoiTypes.HOME), bedHead, 0, PoiManager.Occupancy.HAS_SPACE) == 1,
                "automatic HOME acquisition claimed a physically occupied bed POI ticket");
        helper.succeed();
    }

    @GameTest(batch = "mca_neighboring_inn", templateNamespace = "mca", template = "gametest/isolated_ai_arena")
    public static void automaticHomeChecksTheVillageAtTheBed(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos feet = helper.absolutePos(new BlockPos(2, 1, 5));
        BlockPos head = feet.east(5);
        prepareFloor(helper, feet, head);
        BlockState bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
        level.setBlock(head.west(), bed.setValue(BedBlock.PART, BedPart.FOOT), 3);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 3);
        var villages = new ListTag();
        villages.add(singleRoomVillage(helper, 1, feet, "house"));
        villages.add(singleRoomVillage(helper, 2, head, "inn"));
        BlockPos unloaded = feet.east(4096);
        villages.add(singleRoomVillage(helper, 3, unloaded, "inn"));
        var snapshot = new CompoundTag();
        snapshot.put("villages", villages);
        var villager = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(feet)).spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(level);
        try {
            VillageIndexGameTestFixture.withIndex(level, snapshot, index -> {
                helper.assertTrue(index.findNearestVillage(villager).orElseThrow().getId() == 1
                                && !index.getOrEmpty(2).orElseThrow().isPositionValidBed(head),
                        "the inn must belong to the neighboring village");
                var chunks = level.getChunkSource();
                helper.assertTrue(chunks.getChunkNow(unloaded.getX() >> 4, unloaded.getZ() >> 4) == null,
                        "distant inn must start unloaded");
                helper.assertTrue(!villager.getResidency().canClaimNewHome(index, unloaded)
                                && chunks.getChunkNow(unloaded.getX() >> 4, unloaded.getZ() >> 4) == null,
                        "checking a registered inn should reject the bed without loading its chunk");
                var pois = level.getPoiManager();
                var route = findPathToPois(villager, Set.of(Pair.of(pois.getType(head).orElseThrow(), head)));
                helper.assertTrue(route != null && route.canReach(), "the inn bed must be reachable");
                var task = VillagerTasksMCA.getImportantCorePackage(0.5F).stream().map(Pair::getSecond)
                        .filter(ExtendedFindPointOfInterestTask.class::isInstance)
                        .map(ExtendedFindPointOfInterestTask.class::cast).findFirst().orElseThrow();
                task.start(level, villager, level.getGameTime());
                helper.assertTrue(GameTestPoi.getFreeTickets(pois, head) == 1 && villager.getResidency().getHome().isEmpty(),
                        "a resident claimed the other village's inn bed");
                helper.assertTrue(index.forceRoomType(head, "house", 2) == VillageManager.BuildingEditResult.SUCCESS,
                        "could not convert the inn to a normal house");
                task.start(level, villager, level.getGameTime());
                helper.assertTrue(GameTestPoi.getFreeTickets(pois, head) == 0 && villager.getResidency().getHome()
                        .filter(home -> home.pos().equals(head)).isPresent(), "house bed remained unavailable");
            });
        } finally {
            villager.discard();
            level.getPoiManager().remove(head);
        }
        helper.succeed();
    }

    private static CompoundTag singleRoomVillage(GameTestHelper helper, int id, BlockPos cell, String type) {
        var floor = new StructureFloor(0, 0, cell.getY(),
                new FloorGeometry(List.of(new FloorGeometry.Cell(cell, cell.getY() + 3)), List.of()));
        var room = new Building(cell);
        room.setId(id);
        room.setStructureId(id);
        room.setFloorId(0);
        room.setType(type);
        room.setTypeForced(true);
        room.setGeometry(cell, cell.above(3), Set.of(cell));
        var village = new Village(id, helper.getLevel());
        village.registerStructure(new Structure(id, cell, List.of(floor)), room);
        village.calculateDimensions();
        return village.save();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fiveCloserOccupiedBedsDoNotHideAReachableHome(GameTestHelper helper) {
        BlockPos feet = helper.absolutePos(new BlockPos(2, 1, 6));
        prepareFloor(helper, helper.absolutePos(new BlockPos(1, 1, 2)),
                helper.absolutePos(new BlockPos(11, 1, 8)));
        Set<BlockPos> candidates = new HashSet<>();
        for (int x = 2; x <= 6; x++) {
            BlockPos foot = helper.absolutePos(new BlockPos(x, 1, 4));
            placeOccupiedBed(helper, foot, Direction.NORTH);
            candidates.add(foot.north());
        }
        BlockPos freeFoot = helper.absolutePos(new BlockPos(10, 1, 6));
        BlockPos freeHead = freeFoot.north();
        BlockState freeBed = Blocks.BED.pick(DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        helper.getLevel().setBlock(freeFoot, freeBed.setValue(BedBlock.PART, BedPart.FOOT), 3);
        helper.getLevel().setBlock(freeHead, freeBed.setValue(BedBlock.PART, BedPart.HEAD), 3);
        candidates.add(freeHead);
        var pois = helper.getLevel().getPoiManager();
        var ranked = pois.findAllClosestFirstWithType(poi -> poi.is(PoiTypes.HOME), candidates::contains,
                feet, ExtendedFindPointOfInterestTask.POI_SORTING_RADIUS, PoiManager.Occupancy.HAS_SPACE)
                .map(Pair::getSecond).toList();
        helper.assertTrue(ranked.size() == 6 && ranked.getLast().equals(freeHead),
                "fixture must rank the free bed after five occupied beds with free POI tickets");

        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel()).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(feet)).spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(helper.getLevel());
        try {
            Path path = findPathToPois(villager, Set.of(Pair.of(pois.getType(freeHead).orElseThrow(), freeHead)));
            helper.assertTrue(path != null && path.canReach(), "fixture free bed must be reachable");
            ExtendedFindPointOfInterestTask task = new ExtendedFindPointOfInterestTask(
                    poi -> poi.is(PoiTypes.HOME), MemoryModuleType.HOME, false, Optional.empty(),
                    ignored -> { }, (ignored, pos) -> candidates.contains(pos));
            task.start(helper.getLevel(), villager, helper.getLevel().getGameTime());
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.HOME)
                            .map(home -> home.pos().equals(freeHead)).orElse(false),
                    "five occupied beds hid the reachable free HOME");
            helper.succeed();
        } finally {
            villager.discard();
        }
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void untaggedBedBlockHomePoiIsAcquired(GameTestHelper helper) {
        BlockPos bedFoot = helper.absolutePos(new BlockPos(3, 1, 3));
        Direction facing = Direction.EAST;
        BlockPos bedHead = bedFoot.relative(facing);
        BlockPos villagerFeet = bedHead.relative(Direction.SOUTH);
        prepareFloor(helper, villagerFeet, bedHead);
        BedPoiCompatibilityGameTests.placeUntaggedBedPoi(helper, bedFoot, facing);

        BlockState bedHeadState = helper.getLevel().getBlockState(bedHead);
        helper.assertTrue(!bedHeadState.is(BlockTags.BEDS),
                "fixture bed unexpectedly belongs to #minecraft:beds");

        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(villagerFeet))
                .withName("Untagged Home Acquisition Probe")
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(helper.getLevel());

        ExtendedFindPointOfInterestTask task = new ExtendedFindPointOfInterestTask(
                poi -> poi.is(PoiTypes.HOME),
                MemoryModuleType.HOME,
                false,
                Optional.empty(),
                ignored -> { },
                (ignored, pos) -> pos.equals(bedHead)
        );
        task.start(helper.getLevel(), villager, helper.getLevel().getGameTime());

        helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.HOME)
                        .map(home -> home.pos().equals(bedHead))
                        .orElse(false),
                "automatic HOME acquisition rejected an untagged BedBlock HOME POI");
        helper.succeed();
    }

    private static void prepareFloor(GameTestHelper helper, BlockPos from, BlockPos to) {
        int minX = Math.min(from.getX(), to.getX()) - 1;
        int maxX = Math.max(from.getX(), to.getX()) + 1;
        int minZ = Math.min(from.getZ(), to.getZ()) - 1;
        int maxZ = Math.max(from.getZ(), to.getZ()) + 1;
        int feetY = from.getY();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                BlockPos feet = new BlockPos(x, feetY, z);
                helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
                helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    private static void placeOccupiedBed(GameTestHelper helper, BlockPos foot, Direction facing) {
        BlockState footState = Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState()
                .setValue(BedBlock.FACING, facing)
                .setValue(BedBlock.PART, BedPart.FOOT)
                .setValue(BedBlock.OCCUPIED, true);
        helper.getLevel().setBlock(foot, footState, 3);
        helper.getLevel().setBlock(foot.relative(facing), footState.setValue(BedBlock.PART, BedPart.HEAD), 3);
    }


    @GameTest(batch = "mca_baseline_active_home", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void homeDiscoveryKeepsExistingWalkDestination(GameTestHelper helper) {
        helper.runAfterDelay(23, () -> {
            var level = helper.getLevel();
            BlockPos start = helper.absolutePos(new BlockPos(3, 1, 3));
            BlockPos walkGoal = start.east(6);
            BlockPos foot = start.south(4);
            BlockPos head = foot.south();
            prepareFloor(helper, start, walkGoal.south(6));
            BlockState bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
            level.setBlock(foot, bed.setValue(BedBlock.PART, BedPart.FOOT), 3);
            level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 3);
            var villager = VillagerFactory.newVillager(level).withAge(0)
                    .withPosition(Vec3.atBottomCenterOf(start)).spawn(EntitySpawnReason.STRUCTURE);
            try {
                villager.setNoAi(true);
                villager.setOnGround(true);
                villager.refreshBrain(level);
                var nav = villager.getNavigation();
                var brain = villager.getBrain();
                brain.eraseMemory(MemoryModuleType.HOME);
                var command = new net.minecraft.world.entity.ai.memory.WalkTarget(walkGoal, 0.5F, 0);
                brain.setMemory(MemoryModuleType.WALK_TARGET, command);
                var sink = new net.minecraft.world.entity.ai.behavior.MoveToTargetSink();
                helper.assertTrue(sink.tryStart(level, villager, level.getGameTime()), "fixture: original sink rejected");
                Path active = nav.getPath();
                helper.assertTrue(active != null && active.canReach() && walkGoal.equals(nav.getTargetPos()),
                        "fixture: exact path to original goal required");
                var search = new ExtendedFindPointOfInterestTask(poi -> poi.is(PoiTypes.HOME),
                        MemoryModuleType.HOME, false, Optional.empty(), ignored -> {}, (ignored, pos) -> pos.equals(head));
                search.start(level, villager, level.getGameTime());
                helper.assertTrue(brain.getMemoryInternal(MemoryModuleType.HOME).map(home -> home.pos().equals(head)).orElse(false),
                        "fixture: second target was not acquired");
                helper.assertTrue(nav.getPath() == active && brain.getMemoryInternal(MemoryModuleType.WALK_TARGET).orElse(null) == command,
                        "fixture: a new walk command took over");
                var remembered = nav.getTargetPos();
                nav.recomputePath();
                Path result = nav.getPath();
                helper.assertTrue(result != null && result != active, "fixture: did not trigger a native replan");
                helper.assertTrue(walkGoal.equals(result.getTarget()) && walkGoal.equals(remembered),
                        "A HOME query changed the active walk: original=" + walkGoal + ", HOME=" + head
                                + ", remembered=" + remembered + ", replanned=" + result.getTarget());
                helper.succeed();
            } finally {
                villager.discard();
            }
        });
    }
}
