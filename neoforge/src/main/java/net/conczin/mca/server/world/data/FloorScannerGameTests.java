package net.conczin.mca.server.world.data;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedFindPointOfInterestTask;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class FloorScannerGameTests {
    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final Map<BlockPos, BlockState> FRAMED_CACHE_ORIGINAL = new java.util.LinkedHashMap<>();

    @GameTest(batch = "mca_origin_geometry_refresh", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void originApproximationRefreshesFromWorldAndClearsMarker(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 3, 2);
        BlockPos seed = roomMin.offset(1, 0, 1);
        long loadedAt = helper.getLevel().getGameTime();
        ListTag villages = new ListTag();
        villages.add(originVillageTag(1, 7, roomMin, seed));
        VillageManager manager = originMigratedManager(helper, villages);
        Village village = manager.getOrEmpty(1).orElseThrow();
        Structure before = village.getStructure(7).orElseThrow();
        Set<BlockPos> staleCells = before.getFloor(0).orElseThrow().geometry().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        helper.assertTrue(before.hasOriginGeometryApproximation(),
                "origin migration did not retain its approximation marker");
        helper.assertTrue(staleCells.size() == 16,
                "origin fixture did not start with the expected rectangular approximation");

        manager.tickOriginGeometryRefresh(
                loadedAt + VillageManager.ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY - 1L);
        helper.assertTrue(village.getStructure(7).orElseThrow().hasOriginGeometryApproximation(),
                "origin geometry refreshed before the deferred deadline");

        manager.tickOriginGeometryRefresh(
                loadedAt + VillageManager.ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY);

        Structure after = village.getStructure(7).orElseThrow();
        Set<BlockPos> actual = after.getFloor(0).orElseThrow().geometry().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        Set<BlockPos> expected = SelectedFloorScanner.scan(helper.getLevel(), seed, 128, 16)
                .floor().cells().stream().map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        helper.assertTrue(actual.equals(expected),
                "origin approximation was not replaced by observed world geometry");
        helper.assertTrue(!after.hasOriginGeometryApproximation(),
                "successful origin refresh did not clear the approximation marker");
        helper.assertTrue(!after.save().contains("originGeometryApproximate"),
                "cleared approximation marker was still persisted");
        helper.succeed();
    }

    @GameTest(batch = "mca_origin_geometry_refresh_fairness", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void originRefreshPrefersEarlierDueWorkOverUnloadedRetries(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 3, 2);
        BlockPos remote = helper.absolutePos(new BlockPos(1_000_000, 2, 1_000_000));
        int retryDelay = Math.toIntExact(VillageManager.ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY);
        int loadedRoomId = retryDelay + 1;
        ListTag villages = new ListTag();
        for (int villageId = 1; villageId <= retryDelay; villageId++) {
            BlockPos remoteMin = remote.east(16 * villageId);
            BlockPos remoteSeed = remoteMin.offset(1, 0, 1);
            ChunkPos remoteChunk = ChunkPos.containing(remoteSeed);
            helper.assertTrue(!helper.getLevel().hasChunk(remoteChunk.x(), remoteChunk.z()),
                    "remote room fixture is already loaded");
            villages.add(originVillageTag(villageId, villageId, remoteMin, remoteSeed));
        }
        villages.add(originVillageTag(loadedRoomId, loadedRoomId, roomMin, roomMin.offset(1, 0, 1)));

        long firstDueAt = helper.getLevel().getGameTime() + retryDelay;
        VillageManager manager = originMigratedManager(helper, villages);
        Village loadedVillage = manager.getOrEmpty(loadedRoomId).orElseThrow();
        for (long time = firstDueAt; time < firstDueAt + retryDelay; time++) {
            manager.tickOriginGeometryRefresh(time);
        }
        helper.assertTrue(loadedVillage.getStructure(loadedRoomId).orElseThrow().hasOriginGeometryApproximation(),
                "loaded room refreshed before the earlier villages with the same deadline had their turn");

        // The first unloaded room is due again just as the loaded room reaches the front of the queue.
        manager.tickOriginGeometryRefresh(firstDueAt + retryDelay);
        helper.assertTrue(!loadedVillage.getStructure(loadedRoomId).orElseThrow().hasOriginGeometryApproximation(),
                "an unloaded retry took the turn of a loaded room that had been due longer");
        helper.succeed();
    }

    private static VillageManager originMigratedManager(GameTestHelper helper, ListTag villages) {
        CompoundTag manager = new CompoundTag();
        manager.put("villages", villages);
        return new VillageManager(helper.getLevel(), manager);
    }

    private static CompoundTag originVillageTag(
            int villageId, int roomId, BlockPos legacyMin, BlockPos seed) {
        CompoundTag oldRoom = new CompoundTag();
        oldRoom.putInt("id", roomId);
        oldRoom.putInt("size", 16);
        oldRoom.putInt("pos0X", legacyMin.getX());
        oldRoom.putInt("pos0Y", legacyMin.getY() - 1);
        oldRoom.putInt("pos0Z", legacyMin.getZ());
        oldRoom.putInt("pos1X", legacyMin.getX() + 3);
        oldRoom.putInt("pos1Y", legacyMin.getY() + 2);
        oldRoom.putInt("pos1Z", legacyMin.getZ() + 3);
        oldRoom.putInt("posX", seed.getX());
        oldRoom.putInt("posY", seed.getY());
        oldRoom.putInt("posZ", seed.getZ());
        oldRoom.putBoolean("isTypeForced", false);
        oldRoom.putString("type", "house");
        oldRoom.put("blocks2", new CompoundTag());

        ListTag buildings = new ListTag();
        buildings.add(oldRoom);
        CompoundTag village = new CompoundTag();
        village.putInt("id", villageId);
        village.put("buildings", buildings);
        return village;
    }

    @GameTest(batch = "mca_floor_small_shell_holes", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void smallWallAndRoofHolesPreserveTheSameIndoorFloor(GameTestHelper helper) {
        // Keep the arena's barrier ceiling below the fixture, out of its roof evidence.
        BlockPos min = helper.absolutePos(new BlockPos(5, 8, 5));
        buildClosedRoom(helper, min, 5, 5);
        raiseClosedRoomRoof(helper, min, 5, 5, 3);
        var level = helper.getLevel();
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(6, -1, -2), min.offset(14, -1, 7))) {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }
        BlockState pane = Blocks.GLASS_PANE.defaultBlockState()
                .setValue(BlockStateProperties.NORTH, true).setValue(BlockStateProperties.SOUTH, true);
        BlockPos opening = min.offset(5, 0, 2), skylight = min.offset(2, 3, 2);
        for (int dy = 0; dy < 3; dy++) {
            level.setBlock(opening.above(dy), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(opening.north().above(dy), pane, 2);
        }
        level.setBlock(skylight, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(skylight.east(), Blocks.AIR.defaultBlockState(), 2);
        BlockPos source = skylight.below(3);
        var selected = SelectedFloorScanner.scan(level, source, 512, 24);
        helper.assertTrue(selected.result() == Building.validationResult.SUCCESS,
                "small shell holes rejected a supported indoor selection: " + selected.result());
        helper.assertTrue(selected.floor().cells().size() == 26
                        && selected.floor().cellAt(opening).isPresent()
                        && selected.floor().cellAt(opening.east()).isEmpty(),
                "hole tolerance lost indoor columns or admitted exterior terrain: area=" + selected.floor().cells().size()
                        + " opening=" + selected.floor().cellAt(opening) + " exterior=" + selected.floor().cellAt(opening.east()));
        var covered = SelectedFloorScanner.scan(level, min.offset(1, 0, 1), 512, 24);
        helper.assertTrue(covered.result() == Building.validationResult.SUCCESS
                        && covered.floor().sameExactGeometry(selected.floor()),
                "selection beneath a roof gap changed the floor geometry");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_overhead_furniture", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void selectingBelowWallMountedFurnitureRegistersTheOwnedRoom(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, min, 5, 5);
        BlockPos source = min.offset(0, 0, 2);
        var level = helper.getLevel();
        level.setBlock(source.above(), Blocks.LADDER.defaultBlockState()
                .setValue(LadderBlock.FACING, Direction.EAST), 3);
        helper.assertTrue(level.getBlockState(source.above()).is(Blocks.LADDER),
                "wall-mounted obstruction did not survive fixture placement");
        var adjacent = SelectedFloorScanner.scan(level, source.east(), 256, 24);
        helper.assertTrue(adjacent.result() == Building.validationResult.SUCCESS
                        && adjacent.floor().cellAt(source).isPresent(),
                "adjacent scan did not own the obstructed floor column");

        VillageManager manager = new VillageManager(level);
        RoomWorkflow workflow = new RoomWorkflow(manager, level);
        RoomWorkflow.Addition analysis = workflow.analyzeBuildingAddition(source);
        helper.assertTrue(analysis.result() == Building.validationResult.SUCCESS,
                "selecting below wall-mounted furniture rejected the room: " + analysis.result());
        helper.assertTrue(workflow.commitAddition(analysis,
                        analysis.isAmbiguous() ? analysis.matchingTypes().getFirst() : null).status()
                        == RoomWorkflow.Status.COMMITTED,
                "room selected below wall-mounted furniture did not register");
        Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
        Building room = village.findInteractionRoomAt(source).orElseThrow();
        RoomWorkflow.Plan plan = RoomWorkflow.analyze(village, level, source).plan();
        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM
                        && plan.currentRoom().map(Building::getId).orElse(-1) == room.getId(),
                "registered-room selection below furniture changed its owner");
        Village snapshot = new Village(village.save(), null);
        for (BlockPos candidate : List.of(source, source.east(), min.offset(2, 0, 2))) {
            var selected = SelectedFloorScanner.scan(level, candidate, 256, 24);
            helper.assertTrue(selected.result() == Building.validationResult.SUCCESS
                            && adjacent.floor().sameExactGeometry(selected.floor()),
                    "equivalent room positions changed floor geometry at " + candidate);
            for (Village view : List.of(village, snapshot)) {
                var selectedPlan = RoomWorkflow.analyze(view, level, candidate).plan();
                helper.assertTrue(selectedPlan.mode() == Village.RoomScanMode.UPDATE_ROOM
                                && selectedPlan.currentRoom().orElseThrow().getId() == room.getId()
                                && selectedPlan.targetStructureId() == room.getStructureId()
                                && selectedPlan.targetFloorId() == room.getFloorId(),
                        "registered/snapshot selection changed target at " + candidate);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_physical_room_failure", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void physicalRoomScanFailurePreservesRegisteredRoom(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        Map<BlockPos, BlockState> original = new java.util.LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, 2, 23))) {
            original.put(pos.immutable(), level.getBlockState(pos));
        }
        try {
            for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, -1, 23))) {
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            buildClosedRoom(helper, min, 4, 4);
            BlockPos source = min.offset(1, 0, 1);
            VillageManager manager = new VillageManager(level);
            RoomWorkflow workflow = new RoomWorkflow(manager, level);
            RoomWorkflow.Addition initial = workflow.analyzeBuildingAddition(source);
            helper.assertTrue(workflow.commitAddition(initial,
                            initial.isAmbiguous() ? initial.matchingTypes().getFirst() : null).status()
                            == RoomWorkflow.Status.COMMITTED, "physical-failure fixture did not register");
            Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
            Building room = village.findInteractionRoomAt(source).orElseThrow();
            Structure structure = village.getStructureFor(room).orElseThrow();
            CompoundTag savedRoom = room.save(), savedStructure = structure.save();
            for (int z = 0; z < 3; z++) {
                level.setBlock(min.offset(4, 0, z), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(min.offset(4, 1, z), Blocks.AIR.defaultBlockState(), 2);
            }
            var update = workflow.scanRoom(source, room.getId(), null);
            helper.assertTrue(update.status() == RoomWorkflow.Status.FAILED
                            && update.result() == Building.validationResult.NOT_IN_BUILDING,
                    "physical rejection was misreported as a target change: " + update.result());
            helper.assertTrue(village.findInteractionRoomAt(source).orElseThrow().getId() == room.getId()
                            && village.getBuilding(room.getId()).orElseThrow().save().equals(savedRoom)
                            && village.getStructure(structure.getId()).orElseThrow().save().equals(savedStructure),
                    "failed physical scan mutated registered Room/Structure/Floor identity or geometry");
        } finally {
            original.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_stale_type_confirmation", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void typeConfirmationRejectsRoomRemovedAfterPrompt(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        Map<BlockPos, BlockState> original = new java.util.LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-1, -1, -1), min.offset(6, 2, 6))) {
            original.put(pos.immutable(), level.getBlockState(pos));
        }
        try {
            buildClosedRoom(helper, min, 6, 6);
            BlockPos source = min.offset(2, 0, 2);
            VillageManager manager = new VillageManager(level);
            RoomWorkflow workflow = new RoomWorkflow(manager, level);
            var initial = workflow.analyzeBuildingAddition(source);
            helper.assertTrue(workflow.commitAddition(initial, null).status() == RoomWorkflow.Status.COMMITTED,
                    "empty unforced room did not register");
            Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
            Building room = village.findInteractionRoomAt(source).orElseThrow();
            helper.assertTrue(!room.isTypeForced(), "fixture unexpectedly forced its initial type");
            installAmbiguousRoomPois(level, min);
            var prompt = workflow.scanRoom(source, room.getId(), null);
            helper.assertTrue(prompt.status() == RoomWorkflow.Status.REQUIRES_TYPE_SELECTION,
                    "fixture did not request a real type choice: " + prompt.status() + "/" + prompt.matchingTypes());
            CompoundTag beforeMismatch = room.save();
            helper.assertTrue(workflow.updateInheritance(source, room.getId() + 1000, true, null).result()
                            == Building.validationResult.TARGET_CHANGED && room.save().equals(beforeMismatch),
                    "inheritance target mismatch was misreported or mutated the live room");
            manager.removeStructure(village, room.getStructureId());
            var confirmation = workflow.scanRoom(source, prompt.expectedTargetId(), prompt.matchingTypes().getFirst());
            helper.assertTrue(confirmation.status() == RoomWorkflow.Status.FAILED
                            && confirmation.result() == Building.validationResult.TARGET_CHANGED,
                    "removed target after a real type prompt was misreported: " + confirmation.result());
            helper.assertTrue(village.getStructures().isEmpty() && village.getRooms().findAny().isEmpty(),
                    "stale confirmation recreated or mutated a removed room");
        } finally {
            original.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_stale_type_confirmation", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void inheritanceConfirmationRechecksRoomAndChoices(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        Map<BlockPos, BlockState> original = new java.util.LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-1, -1, -1), min.offset(6, 2, 6))) {
            original.put(pos.immutable(), level.getBlockState(pos));
        }
        try {
            buildClosedRoom(helper, min, 6, 6);
            BlockPos source = min.offset(2, 0, 2);
            var snapshot = new CompoundTag();
            snapshot.put("villages", new net.minecraft.nbt.ListTag());
            VillageIndexGameTestFixture.withIndex(level, snapshot, manager -> {
                RoomWorkflow workflow = new RoomWorkflow(manager, level);
                helper.assertTrue(workflow.addBuilding(source, null).status() == RoomWorkflow.Status.COMMITTED,
                        "fixture: could not register an empty room");
                Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
                int roomId = village.findInteractionRoomAt(source).orElseThrow().getId();
                installAmbiguousRoomPois(level, min);
                helper.assertTrue(manager.fullScan(village) == Building.validationResult.SUCCESS,
                        "fixture: registering the room's first POI evidence failed");
                var beforePrompt = village.getBuilding(roomId).orElseThrow();
                var beforePromptSave = beforePrompt.save();
                manager.setDirty(false);
                var prompt = workflow.updateInheritance(source, roomId, false, null);
                helper.assertTrue(prompt.status() == RoomWorkflow.Status.REQUIRES_TYPE_SELECTION
                                && prompt.matchingTypes().equals(List.of("music_store", "library"))
                                && beforePrompt.save().equals(beforePromptSave) && !manager.isDirty(),
                        "inheritance should offer the ordered direct matches without publishing: " + prompt);

                level.setBlock(min.offset(-1, 0, 1), Blocks.STONE.defaultBlockState(), 2);
                helper.assertTrue(manager.fullScan(village) == Building.validationResult.SUCCESS,
                        "fixture: could not refresh registered room after removing the jukebox");
                var currentRoom = village.getBuilding(roomId).orElseThrow();
                var beforeReject = currentRoom.save();
                manager.setDirty(false);
                var rejected = workflow.updateInheritance(source, prompt.expectedTargetId(), false, "music_store");
                helper.assertTrue(rejected.result() == Building.validationResult.INVALID_TYPE
                                && village.isBuildingInheritanceEnabled(currentRoom)
                                && currentRoom.save().equals(beforeReject) && !manager.isDirty(),
                        "stale type choice mutated the room after POI evidence changed");

                var accepted = workflow.updateInheritance(source, roomId, false, "library");
                helper.assertTrue(accepted.status() == RoomWorkflow.Status.COMMITTED && manager.isDirty()
                                && !village.isBuildingInheritanceEnabled(currentRoom)
                                && currentRoom.isTypeForced() && "library".equals(currentRoom.getType()),
                        "the remaining valid type and inheritance were not committed together");
            });
        } finally {
            original.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        helper.succeed();
    }

    private static void installAmbiguousRoomPois(ServerLevel level, BlockPos min) {
        for (int x = -1; x <= 6; x++) {
            for (int z = -1; z <= 6; z++) {
                if (x != -1 && x != 6 && z != -1 && z != 6) continue;
                level.setBlock(min.offset(x, 0, z), Blocks.BOOKSHELF.defaultBlockState(), 2);
                level.setBlock(min.offset(x, 1, z), Blocks.BOOKSHELF.defaultBlockState(), 2);
            }
        }
        level.setBlock(min.offset(-1, 0, 0), Blocks.LECTERN.defaultBlockState(), 2);
        level.setBlock(min.offset(-1, 0, 1), Blocks.JUKEBOX.defaultBlockState(), 2);
        level.setBlock(min.offset(-1, 0, 2), Blocks.NOTE_BLOCK.defaultBlockState(), 2);
        level.setBlock(min.offset(-1, 0, 3), Blocks.NOTE_BLOCK.defaultBlockState(), 2);
        level.setBlock(min.offset(-1, 0, 4), Blocks.CHEST.defaultBlockState(), 2);
    }

    @GameTest(batch = "mca_framed_npc", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 240)
    public static void framedDoorwayPreservesRoofedPassageAndNpcDiscovery(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, 3, 23))) {
            FRAMED_CACHE_ORIGINAL.putIfAbsent(pos.immutable(), level.getBlockState(pos));
        }
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, -1, 23))) {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }
        buildClosedRoom(helper, min, 4, 4);
        buildClosedRoom(helper, min.east(5), 4, 4);
        BlockPos doorway = min.offset(4, 0, 1), source = min.offset(1, 0, 1), other = min.offset(6, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        VillageManager manager = new VillageManager(level);
        RoomWorkflow workflow = new RoomWorkflow(manager, level);
        RoomWorkflow.Addition initial = workflow.analyzeBuildingAddition(source);
        helper.assertTrue(workflow.commitAddition(initial,
                        initial.isAmbiguous() ? initial.matchingTypes().getFirst() : null).status()
                        == RoomWorkflow.Status.COMMITTED, "first roofed side did not register");
        helper.assertTrue(workflow.scanRoom(other, -1, null).status() == RoomWorkflow.Status.COMMITTED,
                "second roofed side did not register separately");
        Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
        Building first = village.findInteractionRoomAt(source).orElseThrow();
        Building second = village.findInteractionRoomAt(other).orElseThrow();
        Set<BlockPos> firstCells = Set.copyOf(first.getFloorCells()), secondCells = Set.copyOf(second.getFloorCells());
        level.setBlock(doorway, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(doorway.above(), Blocks.AIR.defaultBlockState(), 2);
        var passage = SelectedFloorScanner.scan(level, source, 512, 16);
        var fromOther = SelectedFloorScanner.scan(level, other, 512, 16);
        helper.assertTrue(passage.result() == Building.validationResult.SUCCESS
                        && fromOther.result() == Building.validationResult.SUCCESS
                        && passage.floor().sameExactGeometry(fromOther.floor())
                        && StructureScanner.components(level, passage).size() == 1,
                "empty arch partitioned two accepted roofed sides");
        helper.assertTrue(workflow.scanRoom(source, first.getId(), null).status() == RoomWorkflow.Status.FAILED,
                "removing a partition silently merged registered Rooms");
        helper.assertTrue(village.findInteractionRoomAt(source).orElseThrow().getId() == first.getId()
                        && village.findInteractionRoomAt(other).orElseThrow().getId() == second.getId()
                        && first.getFloorCells().equals(firstCells) && second.getFloorCells().equals(secondCells),
                "rejected merge mutated saved Room geometry/identity");

        // Reuse only this test's arena for the exterior-doorway cache lifecycle.
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(5, 0, -1), min.offset(9, 2, 4))) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
        buildClosedRoom(helper, min, 4, 4);
        for (int z = 1; z <= 2; z++) {
            level.setBlock(min.offset(4, 0, z), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(min.offset(4, 1, z), Blocks.AIR.defaultBlockState(), 2);
        }
        placeBed(helper, min.offset(1, 0, 2), Direction.EAST);
        BlockPos bed = min.offset(2, 0, 2);
        IndoorRoomCache cache = new IndoorRoomCache(level);
        helper.assertTrue(cache.resolve(bed).isPresent(), "NPC rejected the framed doorless house");
        level.setBlock(min.offset(4, 0, 0), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(min.offset(4, 1, 0), Blocks.AIR.defaultBlockState(), 2);
        helper.assertTrue(new IndoorRoomCache(level).resolve(bed).isEmpty(), "three-wide breach remained a fresh shelter");
        helper.startSequence().thenIdle(101).thenExecute(() -> helper.assertTrue(cache.resolve(bed).isEmpty(),
                "changed frame evidence survived the cache TTL boundary")).thenSucceed();
    }

    @AfterBatch(batch = "mca_framed_npc")
    public static void restoreFramedNpcFixture(net.minecraft.server.level.ServerLevel level) {
        FRAMED_CACHE_ORIGINAL.forEach((pos, state) -> level.setBlock(pos, state, 2));
        FRAMED_CACHE_ORIGINAL.clear();
    }

    @GameTest(batch = "mca_framed_doorways", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 160)
    public static void framedDoorwaysRegisterAndRefreshBesideGround(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        Map<BlockPos, BlockState> original = new java.util.LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, 3, 23))) {
            original.put(pos.immutable(), level.getBlockState(pos));
        }
        try {
            for (int width : new int[]{1, 2}) {
                for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, -1, 23))) {
                    level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
                }
                buildClosedRoom(helper, min, 4, 4);
                for (int leaf = 0; leaf < width; leaf++) placeDoor(helper, min.offset(4, 0, 1 + leaf), Direction.WEST);
                BlockPos source = min.offset(1, 0, 1);
                VillageManager manager = new VillageManager(level);
                RoomWorkflow workflow = new RoomWorkflow(manager, level);
                RoomWorkflow.Addition initial = workflow.analyzeBuildingAddition(source);
                helper.assertTrue(initial.result() == Building.validationResult.SUCCESS,
                        "door fixture failed initial scan: " + initial.result());
                helper.assertTrue(workflow.commitAddition(initial,
                                initial.isAmbiguous() ? initial.matchingTypes().getFirst() : null).status()
                                == RoomWorkflow.Status.COMMITTED, "door fixture failed registration");
                Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
                Building room = village.findInteractionRoomAt(source).orElseThrow();
                int roomId = room.getId(), structureId = room.getStructureId(), floorId = room.getFloorId();
                for (int leaf = 0; leaf < width; leaf++) {
                    BlockPos threshold = min.offset(4, 0, 1 + leaf);
                    level.setBlock(threshold, Blocks.AIR.defaultBlockState(), 2);
                    level.setBlock(threshold.above(), Blocks.AIR.defaultBlockState(), 2);
                }
                RoomWorkflow.Outcome update = workflow.scanRoom(source, roomId, null);
                helper.assertTrue(update.status() == RoomWorkflow.Status.COMMITTED
                                && update.result() == Building.validationResult.SUCCESS,
                        "doorless framed room rejected: " + update.result() + " width=" + width);
                Building refreshed = village.findInteractionRoomAt(source).orElseThrow();
                helper.assertTrue(refreshed.getId() == roomId && refreshed.getStructureId() == structureId
                                && refreshed.getFloorId() == floorId, "door removal changed Room/Structure/Floor identity");
                var floor = village.getStructureFor(refreshed).orElseThrow().getFloor(floorId).orElseThrow().geometry();
                helper.assertTrue(floor.cellAt(min.offset(5, 0, 1)).isEmpty(), "outdoor terrain became Floor geometry");
                var scan = SelectedFloorScanner.scan(level, source, 512, 16);
                var components = StructureScanner.components(level, scan);
                for (int leaf = 0; leaf < width; leaf++) {
                    BlockPos threshold = min.offset(4, 0, 1 + leaf);
                    helper.assertTrue(floor.cellAt(threshold).isPresent()
                                    && components.stream().filter(component -> component.contains(threshold)).count() == 1,
                            "threshold does not have exactly one owner");
                }
                RoomWorkflow fresh = new RoomWorkflow(new VillageManager(level), level);
                helper.assertTrue(fresh.analyzeBuildingAddition(source).result() == Building.validationResult.SUCCESS,
                        "initial registration without doors was rejected");
            }
        } finally {
            original.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_framed_double_door_matrix", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 200)
    public static void doubleDoorOccupancyKeepsExactFloorAndOwner(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        Map<BlockPos, BlockState> original = new java.util.LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, 2, 23))) {
            original.put(pos.immutable(), level.getBlockState(pos));
        }
        try {
            for (BlockPos pos : BlockPos.betweenClosed(min.offset(-18, -1, -18), min.offset(23, -1, 23))) {
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            for (boolean rotated : new boolean[]{false, true}) {
                buildClosedRoom(helper, min, 4, 4);
                BlockPos source = min.offset(1, 0, 1);
                List<BlockPos> threshold = List.of(rotated ? min.offset(1, 0, 4) : min.offset(4, 0, 1),
                        rotated ? min.offset(2, 0, 4) : min.offset(4, 0, 2));
                Set<BlockPos> expected = new HashSet<>();
                for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) expected.add(min.offset(x, 0, z));
                expected.addAll(threshold);
                for (boolean reverse : new boolean[]{false, true}) {
                    Direction facing = rotated ? Direction.NORTH : Direction.WEST;
                    if (reverse) facing = facing.getOpposite();
                    for (boolean mirror : new boolean[]{false, true}) {
                        for (boolean open : new boolean[]{false, true}) {
                            for (int removed = 0; removed < 4; removed++) {
                                for (int leaf = 0; leaf < 2; leaf++) {
                                    BlockPos pos = threshold.get(leaf);
                                    var state = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                                            .setValue(DoorBlock.OPEN, open).setValue(DoorBlock.HINGE,
                                                    (leaf == 0) != mirror ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT);
                                    boolean absent = (removed & (1 << leaf)) != 0;
                                    level.setBlock(pos, absent ? Blocks.AIR.defaultBlockState() : state, 2);
                                    level.setBlock(pos.above(), absent ? Blocks.AIR.defaultBlockState()
                                            : state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
                                }
                                var scan = SelectedFloorScanner.scan(level, source, 512, 16);
                                helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                                        "double-door occupancy rejected: " + rotated + "/" + facing + "/" + mirror + "/" + open + "/" + removed);
                                helper.assertTrue(scan.floor().cells().stream().map(FloorGeometry.Cell::feet)
                                                .collect(Collectors.toSet()).equals(expected),
                                        "door removal/open state changed exact Floor cells");
                                var components = StructureScanner.components(level, scan);
                                for (BlockPos cell : expected) {
                                    helper.assertTrue(components.stream().filter(component -> component.contains(cell)).count() == 1,
                                            "double-door cell does not have exactly one Room owner: " + cell);
                                }
                                var ownerSides = StructureConnector.doorOwnerSides(level, scan.floor());
                                for (int leaf = 0; leaf < 2; leaf++) {
                                    if ((removed & (1 << leaf)) == 0) {
                                        helper.assertTrue(ownerSides.get(threshold.get(leaf)) == facing,
                                                "remaining real door lost its facing ownership");
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            original.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stacked_chest_eaves", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void stackedChestsUnderLowEavesDoNotOpenAnEnclosedRoom(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, min, 5, 5);
        raiseClosedRoomRoof(helper, min, 5, 5, 3);
        var level = helper.getLevel();
        BlockPos eave = min.offset(-1, 2, 2);
        level.setBlock(eave, Blocks.HONEY_BLOCK.defaultBlockState(), 2);
        level.setBlock(eave.above(), Blocks.AIR.defaultBlockState(), 2);
        BlockPos seed = min.offset(2, 0, 2);
        helper.assertTrue(SelectedFloorScanner.scan(level, seed, 256, 24).result()
                        == Building.validationResult.SUCCESS,
                "enclosed room without furniture did not scan");

        // Taken from (5068,82..83,-1041) beside the first house's honey-block eaves.
        // A player cannot stand on the upper chest under the low ceiling, but a probe
        // using only the lower chest's height can invent an exit through the roof edge.
        BlockPos chest = min.offset(0, 0, 2);
        var state = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.EAST);
        level.setBlock(chest, state, 2);
        level.setBlock(chest.above(), state, 2);
        var furnished = SelectedFloorScanner.scan(level, seed, 256, 24);
        helper.assertTrue(furnished.result() == Building.validationResult.SUCCESS,
                "stacked chests invented an exterior route: " + furnished.result());
        helper.succeed();
    }

    private FloorScannerGameTests() {
    }

    @GameTest(batch = "mca_floor_airborne_selection", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 160)
    public static void airborneSelectionResolvesTheFloorInItsOwnColumn(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, min, 3, 3);
        raiseClosedRoomRoof(helper, min, 3, 3, 8);
        BlockPos standing = min.offset(1, 0, 1);
        SelectedFloorScanner.Result grounded = SelectedFloorScanner.scan(helper.getLevel(), standing, 256, 24);
        helper.assertTrue(grounded.result() == Building.validationResult.SUCCESS,
                "grounded fixture failed to scan: " + grounded.result());
        helper.assertTrue(grounded.seed().equals(standing) && grounded.floor().cells().size() == 9,
                "grounded fixture did not select the expected 3-by-3 floor");
        Village village = new Village(1, helper.getLevel());
        Structure structure = new Structure(51, standing, List.of(new StructureFloor(0, 0, grounded.floor())));
        Building room = materializedRoom(52, 51, 0,
                componentAt(StructureScanner.components(helper.getLevel(), grounded), standing));
        village.registerStructure(structure, room);

        for (int height : List.of(1, 2, 6)) {
            BlockPos airborne = standing.above(height);
            SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), airborne, 256, 24);
            helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                    "airborne floor scan failed at height " + height + ": " + scan.result());
            helper.assertTrue(scan.seed().equals(standing) && scan.supportedSource().equals(airborne)
                            && scan.floor().sameExactGeometry(grounded.floor()),
                    "airborne scan changed the selected floor or lost the interaction source");
            StructureScanner.Result addition = StructureScanner.scanNewStructure(helper.getLevel(), airborne, List.of());
            helper.assertTrue(addition.result() == Building.validationResult.SUCCESS
                            && addition.source().equals(standing)
                            && addition.scannedFloor().sameExactGeometry(grounded.floor()),
                    "building addition disagrees with airborne floor selection");
            StructureScanner.FloorObservation observation = StructureScanner.observeFloor(
                    helper.getLevel(), airborne, village.getStructures().values()).orElseThrow();
            RoomWorkflow.Plan plan = RoomWorkflow.analyzeFresh(village, helper.getLevel(), airborne, observation).plan();
            helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM
                            && plan.currentRoom().orElseThrow().getId() == room.getId()
                            && plan.interactionSource().equals(airborne) && plan.scanSeed().equals(standing),
                    "airborne fresh room selection changed its owner: " + plan.mode());
        }
        BlockPos rooftop = standing.above(9);
        helper.assertTrue(SelectedFloorScanner.scan(helper.getLevel(), rooftop, 256, 24).result()
                        == Building.validationResult.NOT_IN_BUILDING,
                "rooftop air selected a floor through its solid roof");

        BlockPos upperMin = min.above(9);
        buildClosedRoom(helper, upperMin, 3, 3);
        raiseClosedRoomRoof(helper, upperMin, 3, 3, 8);
        BlockPos upperStanding = standing.above(9);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(helper.getLevel(), upperStanding, 256, 24);
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS && upper.floor().cells().size() == 9,
                "upper-storey fixture failed to scan its 3-by-3 floor");
        SelectedFloorScanner.Result upperAirborne = SelectedFloorScanner.scan(
                helper.getLevel(), upperStanding.above(6), 256, 24);
        helper.assertTrue(upperAirborne.result() == Building.validationResult.SUCCESS
                        && upperAirborne.seed().equals(upperStanding)
                        && upperAirborne.floor().sameExactGeometry(upper.floor()),
                "airborne selection crossed the upper storey's floor");

        BlockPos blockedColumn = standing.above(3);
        for (BlockState barrier : List.of(Blocks.WATER.defaultBlockState(), Blocks.OAK_FENCE.defaultBlockState())) {
            helper.getLevel().setBlock(standing.above(2), barrier, 3);
            helper.assertTrue(SelectedFloorScanner.scan(helper.getLevel(), blockedColumn, 256, 24).result()
                            == Building.validationResult.NOT_IN_BUILDING,
                    "airborne selection crossed a fluid or non-walkable collision barrier");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stale_ceiling_attachment", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void addedUpperDeckAttachesDespiteStaleGroundFloorCeiling(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, min, 3, 3);
        raiseClosedRoomRoof(helper, min, 3, 3, 10);
        var level = helper.getLevel();
        BlockPos groundSeed = min.offset(1, 0, 1);
        BlockPos upstairsSeed = min.offset(2, 6, 1);
        // The old upper landing was already supported in this column, while the
        // rest of the registered ground Floor still used the much higher roof.
        level.setBlock(upstairsSeed.below(), Blocks.STONE.defaultBlockState(), 3);
        SelectedFloorScanner.Result ground = SelectedFloorScanner.scan(level, groundSeed, 256, 24);
        helper.assertTrue(ground.result() == Building.validationResult.SUCCESS,
                "initial lower floor scan failed");
        helper.assertTrue(ground.floor().cellAt(min.offset(2, 0, 1)).orElseThrow().ceilingY()
                        == upstairsSeed.getY() - 1,
                "registered landing must end at the support of the new upper Floor");
        Structure structure = new Structure(51, groundSeed,
                List.of(new StructureFloor(0, 0, ground.anchorY(), ground.floor())));
        Building room = materializedRoom(52, 51, 0,
                componentAt(StructureScanner.components(level, ground), groundSeed));
        Village village = new Village(1, level);
        village.registerStructure(structure, room);

        // The player extends the upper deck after registering the downstairs Room.
        // Other saved lower cells still point at the old roof, masking the new Floor.
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                level.setBlock(min.offset(x, 5, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        SelectedFloorScanner.Result upstairs = SelectedFloorScanner.scan(level, upstairsSeed, 256, 24);
        helper.assertTrue(upstairs.result() == Building.validationResult.SUCCESS,
                "new upper floor scan failed");
        helper.assertTrue(ground.floor().cells().stream().anyMatch(cell ->
                        cell.ceilingY() > upstairsSeed.getY()),
                "fixture must preserve the old high ceiling");
        helper.assertTrue(village.resolveInteractionPosition(upstairsSeed).isEmpty(),
                "upstairs source incorrectly borrowed lower Room ownership past its ceiling");
        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, level, upstairsSeed);
        helper.assertTrue(plan.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                        && plan.targetBuildingId() == structure.getLogicalBuildingId(),
                "new upstairs deck selected " + plan.mode() + " instead of Add Floor");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_captured_contact", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void attachmentPlanningUsesCapturedContactAndNextOperationRefreshesIt(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, min, 3, 3);
        raiseClosedRoomRoof(helper, min, 3, 3, 10);
        var level = helper.getLevel();
        BlockPos groundSeed = min.offset(1, 0, 1);
        BlockPos upperSeed = min.offset(1, 6, 1);
        var lower = SelectedFloorScanner.scan(level, groundSeed, 256, 24);
        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS, "lower room did not scan");
        Structure structure = new Structure(51, groundSeed,
                List.of(new StructureFloor(0, 0, lower.anchorY(), lower.floor())));
        Building room = materializedRoom(52, 51, 0,
                componentAt(StructureScanner.components(level, lower), groundSeed));
        Village village = new Village(1, level);
        village.registerStructure(structure, room);
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                level.setBlock(min.offset(x, 5, z), Blocks.STONE.defaultBlockState(), 2);
            }
        }
        var observation = StructureScanner.observeFloor(level, upperSeed, village.getStructures().values())
                .orElseThrow();
        var initial = RoomWorkflow.analyzeFresh(village, level, upperSeed, observation).plan();
        helper.assertTrue(initial.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                        && initial.targetBuildingId() == 51, "fixture did not need live lower-ceiling contact");
        // Simulate a world change after capture: the old lower surfaces are no longer usable.
        for (FloorGeometry.Cell cell : lower.floor().cells()) {
            level.setBlock(cell.feet(), Blocks.STONE.defaultBlockState(), 2);
        }
        var captured = RoomWorkflow.analyzeFresh(village, level, upperSeed, observation).plan();
        helper.assertTrue(captured.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                        && captured.targetBuildingId() == 51,
                "attachment planning re-read physical contact instead of using its captured observation");
        var refreshed = StructureScanner.observeFloor(level, upperSeed, village.getStructures().values()).orElseThrow();
        var fresh = RoomWorkflow.analyzeFresh(village, level, upperSeed, refreshed).plan();
        helper.assertTrue(fresh.mode() != Village.RoomScanMode.ADD_ATTACHMENT,
                "a later operation reused stale contact after the lower surfaces changed");
        helper.assertTrue(village.getBuilding(52).orElseThrow() == room,
                "planning changed the registered lower Room identity");
        helper.succeed();
    }

    /** The reported staircase's irregular platform support must not change its Add Floor target. */
    @GameTest(batch = "mca_floor_second_house_attachment", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void narrowPlatformBesideUpstairsLandingKeepsAttachment(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, min, 5, 5);
        raiseClosedRoomRoof(helper, min, 5, 5, 8);
        var level = helper.getLevel();
        // The landing columns were already covered when downstairs was registered;
        // otherwise the old high ceiling incorrectly owns their upstairs air.
        level.setBlock(min.offset(2, 3, 2), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(min.offset(3, 3, 2), Blocks.STONE.defaultBlockState(), 3);
        BlockPos lowerSeed = min.offset(1, 0, 1);
        SelectedFloorScanner.Result downstairs = SelectedFloorScanner.scan(level, lowerSeed, 256, 24);
        helper.assertTrue(downstairs.result() == Building.validationResult.SUCCESS,
                "second-house downstairs floor scan failed");
        Structure structure = new Structure(51, lowerSeed,
                List.of(new StructureFloor(0, 0, downstairs.anchorY(), downstairs.floor())));
        Building room = materializedRoom(52, 51, 0,
                componentAt(StructureScanner.components(level, downstairs), lowerSeed));
        Village village = new Village(1, level);
        village.registerStructure(structure, room);

        // Add the upper storey after downstairs was registered, as in the saved house.
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                level.setBlock(min.offset(x, 3, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        // A narrow, mod-like platform is locally solid but too thin for the floor scanner's
        // structural support threshold; the next column is an ordinary walkable landing.
        BlockPos oddSupport = min.offset(2, 3, 2);
        level.setBlock(oddSupport, Blocks.IRON_BARS.defaultBlockState(), 3);
        BlockPos landing = oddSupport.east().above();
        BlockPos unsupportedSelection = oddSupport.above();
        helper.assertTrue(SelectedFloorScanner.scan(level, landing, 256, 24).result()
                        == Building.validationResult.SUCCESS,
                "neighboring upper landing did not scan");
        helper.assertTrue(SelectedFloorScanner.scan(level, unsupportedSelection, 256, 24).result()
                        == Building.validationResult.NOT_IN_BUILDING,
                "platform selection must reproduce the missing direct scan");
        RoomWorkflow.Plan good = RoomWorkflow.plan(village, level, landing);
        helper.assertTrue(good.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                        && good.targetBuildingId() == structure.getLogicalBuildingId(),
                "upper landing did not attach to the registered house: " + good.mode());
        RoomWorkflow.Plan adjacent = RoomWorkflow.plan(village, level, unsupportedSelection);
        helper.assertTrue(adjacent.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                        && adjacent.targetBuildingId() == structure.getLogicalBuildingId(),
                "adjacent narrow platform offered " + adjacent.mode() + " instead of Add Floor");

        // Trace 9 also has a ladder one block above the irregular support; ladder collision
        // defeats ordinary two-block headroom even though the next landing remains accessible.
        BlockPos overheadLadder = unsupportedSelection.above();
        level.setBlock(overheadLadder.south(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(overheadLadder,
                Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.NORTH), 3);
        helper.assertTrue(SelectedFloorScanner.scan(level, unsupportedSelection, 256, 24).result()
                        == Building.validationResult.NOT_IN_BUILDING,
                "ladder overhead should reproduce the missing direct scan");
        RoomWorkflow.Plan belowLadder = RoomWorkflow.plan(village, level, unsupportedSelection);
        helper.assertTrue(belowLadder.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                        && belowLadder.targetBuildingId() == structure.getLogicalBuildingId(),
                "stairwell with overhead ladder offered " + belowLadder.mode() + " instead of Add Floor");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_outside_registered_door", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 160)
    public static void outsideRegisteredDoorDoesNotSuggestAddRoom(GameTestHelper helper) {
        BlockPos min = helper.absolutePos(new BlockPos(40, 8, 40));
        buildClosedRoom(helper, min, 3, 3);
        BlockPos door = min.offset(1, 0, -1);
        BlockPos outside = door.north();
        helper.getLevel().setBlock(outside.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.assertTrue(new FloorCeilingResolver(helper.getLevel()).ceilingY(outside).isEmpty(),
                "outside-door fixture accidentally has a roof");
        placeDoor(helper, door, Direction.SOUTH);
        BlockPos inside = min.offset(1, 0, 1);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), inside, 256, 24);
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "registered house fixture failed to scan: " + scan.result());
        Structure structure = new Structure(51, inside, List.of(new StructureFloor(0, 0, scan.floor())));
        Building room = materializedRoom(52, 51, 0,
                componentAt(StructureScanner.components(helper.getLevel(), scan), inside));
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);

        for (boolean open : List.of(false, true)) {
            setDoorOpen(helper, door, open);
            helper.assertTrue(village.resolveInteractionPosition(helper.getLevel(), outside).isEmpty(),
                    "outside position unexpectedly belongs to the registered house");
            RoomWorkflow.Plan outsidePlan = RoomWorkflow.plan(village, helper.getLevel(), outside);
            helper.assertTrue(outsidePlan.mode() == Village.RoomScanMode.ADD_BUILDING,
                    "outside registered door suggested " + outsidePlan.mode() + " with open=" + open
                            + " roof=" + new FloorCeilingResolver(helper.getLevel()).ceilingY(outside)
                            + " cell=" + scan.floor().cellAt(outside));
            for (BlockPos source : List.of(door, inside)) {
                RoomWorkflow.Plan registeredPlan = RoomWorkflow.plan(village, helper.getLevel(), source);
                helper.assertTrue(registeredPlan.mode() == Village.RoomScanMode.UPDATE_ROOM
                                && registeredPlan.currentRoom().orElseThrow().getId() == 52,
                        "door/interior lost its registered Room with open=" + open);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_turning_landing", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void turningLandingSharesUpperStoreyRegardlessOfSeed(GameTestHelper helper) {
        assertTurningLanding(helper, false);
    }

    @GameTest(batch = "mca_floor_turning_landing_rotated", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void rotatedTurningLandingKeepsOwnership(GameTestHelper helper) {
        assertTurningLanding(helper, true);
    }

    private static void assertTurningLanding(GameTestHelper helper, boolean rotated) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        java.util.function.Function<BlockPos, BlockPos> position = pos -> origin.offset(rotated
                ? new BlockPos(14 - pos.getZ(), pos.getY(), pos.getX()) : pos);
        buildStaircaseShell(helper, origin, 14, 14, 11);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.getLevel().setBlock(position.apply(new BlockPos(x, -1, z)), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int step = 0; step < 5; step++) {
            for (int z = 1; z <= 2; z++) {
                helper.getLevel().setBlock(position.apply(new BlockPos(4 + step, step, z)),
                        Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, rotated ? Direction.SOUTH : Direction.EAST), 3);
            }
        }
        for (int x = 9; x <= 10; x++) {
            for (int z = 1; z <= 2; z++) {
                helper.getLevel().setBlock(position.apply(new BlockPos(x, 4, z)), Blocks.STONE.defaultBlockState(), 3);
            }
            for (int step = 0; step < 2; step++) {
                helper.getLevel().setBlock(position.apply(new BlockPos(x, 5 + step, 3 + step)),
                        Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, rotated ? Direction.WEST : Direction.SOUTH), 3);
            }
        }
        for (int x = 9; x < 14; x++) {
            for (int z = 5; z < 9; z++) {
                helper.getLevel().setBlock(position.apply(new BlockPos(x, 6, z)), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        BlockPos landingSeed = position.apply(new BlockPos(9, 5, 1));
        BlockPos upperSeed = position.apply(new BlockPos(12, 7, 7));
        var landing = SelectedFloorScanner.scan(helper.getLevel(), landingSeed, 512, 32);
        var upper = SelectedFloorScanner.scan(helper.getLevel(), upperSeed, 512, 32);
        helper.assertTrue(landing.result() == Building.validationResult.SUCCESS
                        && upper.result() == Building.validationResult.SUCCESS,
                "turning landing or upper room failed to scan");
        for (BlockPos source : List.of(position.apply(new BlockPos(10, 5, 2)),
                position.apply(new BlockPos(9, 6, 3)), position.apply(new BlockPos(9, 5, 3)),
                position.apply(new BlockPos(7, 4, 1)), position.apply(new BlockPos(7, 3, 1)), position.apply(new BlockPos(8, 5, 2)))) {
            var scan = StructureScanner.observeFloor(helper.getLevel(), source, List.of()).orElseThrow().scan();
            helper.assertTrue(scan.floor().sameExactGeometry(landing.floor()),
                    "landing changed ownership at " + source.subtract(origin));
        }
        var upperStep = StructureScanner.observeFloor(helper.getLevel(), position.apply(new BlockPos(9, 7, 4)),
                List.of()).orElseThrow().scan();
        helper.assertTrue(upperStep.floor().sameExactGeometry(upper.floor()), "upper stair changed ownership");
        helper.assertTrue(landing.anchorY() == origin.getY() + 5
                        && upper.anchorY() == origin.getY() + 7,
                "owned stair cells distorted the room anchors: landing=" + landing.anchorY()
                        + " upper=" + upper.anchorY() + " origin=" + origin.getY());
        StructureFloor landingFloor = new StructureFloor(0, 2, landing.anchorY(), landing.floor());
        StructureFloor upperFloor = new StructureFloor(0, 0, upper.anchorY(), upper.floor());
        var lower = SelectedFloorScanner.scan(helper.getLevel(), position.apply(new BlockPos(1, 0, 1)), 512, 32);
        StructureFloor ground = new StructureFloor(0, 0, lower.anchorY(), lower.floor());
        var number = RoomWorkflow.prospectiveFloorNumber(List.of(ground, landingFloor), ground, upperFloor);
        helper.assertTrue(number.result() == Building.validationResult.SUCCESS && number.number().orElseThrow() == 2,
                "nearby upper room did not reuse the landing's storey number");
        helper.assertTrue(!landingFloor.overlapsFootprint(upperFloor), "shared number merged physical footprints");
        helper.assertTrue(upper.floor().cellAt(position.apply(new BlockPos(1, 0, 1))).isEmpty(),
                "upper storey absorbed the lower room");
        for (BlockPos selectedSeed : List.of(landingSeed, upperSeed)) {
            var expected = selectedSeed.equals(landingSeed) ? landing : upper;
            int limit = expected.floor().cells().size() + expected.floor().connectorMarkers().size();
            var atLimit = SelectedFloorScanner.scan(helper.getLevel(), selectedSeed, limit, 32);
            helper.assertTrue(atLimit.result() == Building.validationResult.SUCCESS
                            && atLimit.floor().sameExactGeometry(expected.floor()),
                    "neighboring region consumed the selected Floor budget: " + atLimit.result());
            var belowLimit = SelectedFloorScanner.scan(helper.getLevel(), selectedSeed, limit - 1, 32);
            helper.assertTrue(belowLimit.result() == Building.validationResult.BLOCK_LIMIT,
                    "selected Floor exceeded its own block budget: limit=" + (limit - 1)
                            + " result=" + belowLimit.result() + " area="
                            + (belowLimit.floor() == null ? 0 : belowLimit.floor().cells().size()));
        }
        assertTurningRegistration(helper, lower, landing, upper, landingSeed, upperSeed);
        helper.succeed();
    }

    private static void assertTurningRegistration(GameTestHelper helper, SelectedFloorScanner.Result lower,
                                                   SelectedFloorScanner.Result landing, SelectedFloorScanner.Result upper,
                                                   BlockPos landingSeed, BlockPos upperSeed) {
        for (boolean upperFirst : List.of(false, true)) {
            Village village = new Village(1, helper.getLevel());
            registerTurningRegion(village, lower, 20, 100, 0);
            registerTurningRegion(village, upperFirst ? upper : landing, 21, 101, 2);
            BlockPos candidateSeed = upperFirst ? landingSeed : upperSeed;
            RoomWorkflow.Analysis captured = RoomWorkflow.analyze(village, helper.getLevel(), candidateSeed);
            RoomWorkflow.Plan preview = captured.plan();
            helper.assertTrue(preview.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                            && preview.targetBuildingId() == 20 && preview.prospectiveFloorNumber() == 2,
                    "room order changed shared storey numbering: " + preview.mode());
            RoomWorkflow workflow = new RoomWorkflow(new VillageManager(helper.getLevel()), helper.getLevel());
            RoomWorkflow.Addition addition = workflow.analyzeAttachedRoom(village, captured, 20);
            helper.assertTrue(addition.result() == Building.validationResult.SUCCESS
                            && addition.pendingStructure().getFloor(0).orElseThrow().floorNumber() == 2,
                    "shared-number attachment failed: " + addition.result());
            // A captured preview must be rejected when its saved number has changed.
            village.getStructure(21).orElseThrow().setFloorNumber(0, 3);
            helper.assertTrue(workflow.analyzeAttachedRoom(village, captured, 20).result()
                            == Building.validationResult.NOT_IN_BUILDING,
                    "stale floor-number preview was accepted");
            village.getStructure(21).orElseThrow().setFloorNumber(0, 2);
            registerTurningRegion(village, upperFirst ? landing : upper, 22, 102, 2);
            helper.assertTrue(village.removeRoom(102), "could not remove the secondary room");
            Village reloaded = new Village(village.save(), helper.getLevel());
            RoomWorkflow.Plan readd = RoomWorkflow.plan(reloaded, helper.getLevel(), candidateSeed);
            helper.assertTrue(readd.mode() == Village.RoomScanMode.ADD_ROOM,
                    "removed room did not retain its physical floor after reload: " + readd.mode());
            Structure consolidated = reloaded.getStructure(20).orElseThrow();
            helper.assertTrue(consolidated.getFloor(1).orElseThrow().floorNumber() == 2
                            && consolidated.getFloor(2).orElseThrow().floorNumber() == 2,
                    "save/reload changed shared storey labels");
            ListTag villages = new ListTag();
            villages.add(reloaded.save());
            CompoundTag managerTag = new CompoundTag();
            managerTag.put("villages", villages);
            managerTag.putInt("lastBuildingId", 200);
            VillageManager reloadedManager = new VillageManager(helper.getLevel(), managerTag);
            RoomWorkflow reloadedWorkflow = new RoomWorkflow(reloadedManager, helper.getLevel());
            RoomWorkflow.Addition replacement = reloadedWorkflow.analyzeRoom(candidateSeed);
            helper.assertTrue(replacement.result() == Building.validationResult.SUCCESS,
                    "removed room could not be re-added: " + replacement.result());
            helper.assertTrue(reloadedWorkflow.commitAddition(replacement,
                            replacement.isAmbiguous() ? replacement.matchingTypes().getFirst() : null).status()
                            == RoomWorkflow.Status.COMMITTED,
                    "room re-addition failed to commit");
        }
    }

    private static void registerTurningRegion(Village village, SelectedFloorScanner.Result scan,
                                               int structureId, int roomId, int number) {
        Structure structure = new Structure(structureId, scan.seed(),
                List.of(new StructureFloor(0, number, scan.anchorY(), scan.floor())));
        structure.setLogicalBuildingId(20);
        Building room = new Building(scan.seed());
        room.setId(roomId);
        room.setStructureId(structureId);
        room.setFloorId(0);
        room.setGeometry(scan.min(), scan.max(), scan.floor().cells().stream().map(FloorGeometry.Cell::feet).toList());
        village.registerStructure(structure, room);
    }

    @GameTest(batch = "mca_floor_tiny_region", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void tinyLandingDoesNotBorrowAnotherRoom(GameTestHelper helper) {
        assertTinyRoomOwnership(helper, Blocks.STONE.defaultBlockState());
    }

    @GameTest(batch = "mca_floor_tiny_slab_room", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void tinySlabRoomRetainsItsOwnFloor(GameTestHelper helper) {
        assertTinyRoomOwnership(helper, Blocks.COBBLESTONE_SLAB.defaultBlockState()
                .setValue(SlabBlock.TYPE, SlabType.TOP));
    }

    private static void assertTinyRoomOwnership(GameTestHelper helper, BlockState support) {
        BlockPos seed = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, seed, 1, 1);
        helper.getLevel().setBlock(seed.below(), support, 2);
        BlockPos nearby = seed.east(6);
        buildClosedRoom(helper, nearby, 4, 4);
        var scan = SelectedFloorScanner.scan(helper.getLevel(), seed, 32, 16);
        var neighbor = SelectedFloorScanner.scan(helper.getLevel(), nearby, 64, 16);
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS
                        && scan.floor().cells().size() == 1 && scan.floor().cellAt(seed).isPresent(),
                "tiny supported region lost its physical ownership");
        Village village = new Village(1, helper.getLevel());
        registerTurningRegion(village, neighbor, 20, 100, 0);
        var observed = StructureScanner.observeFloor(helper.getLevel(), seed, village.getStructures().values()).orElseThrow();
        var plan = RoomWorkflow.analyzeFresh(village, helper.getLevel(), seed, observed).plan();
        helper.assertTrue(plan.currentRoom().isEmpty() && plan.mode() == Village.RoomScanMode.ADD_BUILDING,
                "tiny isolated region borrowed a neighboring Room identity");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_wall_air_pocket", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void singleAirPocketInDividingWallDoesNotCreateFloorOverlap(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos secondMin = firstMin.east(5);
        buildClosedRoom(helper, firstMin, 4, 4);
        buildClosedRoom(helper, secondMin, 4, 4);
        raiseClosedRoomRoof(helper, firstMin, 4, 4, 7);
        raiseClosedRoomRoof(helper, secondMin, 4, 4, 7);
        BlockPos wallColumn = firstMin.offset(4, 0, 2);
        for (int height : List.of(2, 0, 1)) {
            BlockPos pocket = wallColumn.above(height);
            helper.getLevel().setBlock(pocket, Blocks.AIR.defaultBlockState(), 3);
            var first = SelectedFloorScanner.scan(helper.getLevel(), firstMin.offset(1, 0, 1), 256, 24);
            var second = SelectedFloorScanner.scan(helper.getLevel(), secondMin.offset(1, 0, 1), 256, 24);
            helper.assertTrue(first.result() == Building.validationResult.SUCCESS
                            && second.result() == Building.validationResult.SUCCESS,
                    "one-block wall pocket invalidated an enclosed room at height " + height);
            helper.assertTrue(first.floor().cellsAtColumn(wallColumn.getX(), wallColumn.getZ()).isEmpty()
                            && second.floor().cellsAtColumn(wallColumn.getX(), wallColumn.getZ()).isEmpty(),
                    "one air block became shared Floor ownership at height " + height);
            Structure firstStructure = new Structure(1, first.seed(), List.of(new StructureFloor(0, 0, first.floor())));
            Structure secondStructure = new Structure(2, second.seed(), List.of(new StructureFloor(0, 0, second.floor())));
            helper.assertTrue(!firstStructure.intersects(secondStructure),
                    "separate rooms overlapped through an isolated wall pocket");
            helper.getLevel().setBlock(pocket, Blocks.STONE.defaultBlockState(), 3);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_room_wall_poi", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void wallPoiCountsWithoutBecomingFloorGeometry(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos seed = roomMin.offset(2, 0, 2);
        BlockPos wallPoi = roomMin.offset(-1, 1, 2);
        var level = helper.getLevel();
        level.setBlock(wallPoi, Blocks.BOOKSHELF.defaultBlockState(), 3);

        SelectedFloorScanner.Result floorScan = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(floorScan.result() == Building.validationResult.SUCCESS,
                "wall-POI room scan failed: " + floorScan.result());
        helper.assertTrue(floorScan.floor().cellsAtColumn(wallPoi.getX(), wallPoi.getZ()).isEmpty(),
                "wall POI column was manufactured into canonical FloorGeometry");

        List<RoomPartitioner.Component> components = StructureScanner.components(level, floorScan);
        RoomPartitioner.Component selected = componentAt(components, seed);
        Building room = new Building(seed);
        helper.assertTrue(room.applyRoomComponent(level, seed, 128, RoomPoiEvidence.index(components), selected)
                        == Building.validationResult.SUCCESS,
                "Room materialization failed");

        var bookshelf = BuiltInRegistries.BLOCK.getKey(Blocks.BOOKSHELF);
        helper.assertTrue(room.getBlocks().getOrDefault(bookshelf, List.of()).contains(wallPoi),
                "configured bookshelf in Room wall was not recorded as POI evidence");
        helper.assertTrue(room.getFloorCells().stream().noneMatch(cell ->
                        cell.getX() == wallPoi.getX() && cell.getZ() == wallPoi.getZ()),
                "Room persisted wall POI column as owned Floor geometry");
        helper.succeed();
    }

    @GameTest(batch = "mca_auto_scan_retry", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void failedAutoScanDoesNotPermanentlySuppressPoi(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(40, 8, 40));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos seed = roomMin.offset(1, 0, 1);
        helper.getLevel().setBlock(seed, Blocks.LECTERN.defaultBlockState(), 3);
        for (int z = 0; z < 3; z++) {
            helper.getLevel().setBlock(roomMin.offset(-1, 0, z), Blocks.AIR.defaultBlockState(), 3);
            helper.getLevel().setBlock(roomMin.offset(-1, 1, z), Blocks.AIR.defaultBlockState(), 3);
        }
        // A bare opening into unsupported air is now a finite surface edge. Use real
        // supported exterior terrain to exercise failed auto-scan retry semantics.
        for (BlockPos pos : BlockPos.betweenClosed(roomMin.offset(-18, -1, -18), roomMin.offset(-2, -1, 18))) {
            helper.getLevel().setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }

        VillageManager manager = new VillageManager(helper.getLevel());
        manager.setBuildingCooldown(1);
        manager.reportBuilding(seed);
        helper.assertTrue(manager.cache.contains(seed),
                "reported POI was not suppressed while its auto-scan was pending");

        manager.tick();
        helper.assertTrue(manager.findNearestVillage(seed, Village.MERGE_MARGIN).isEmpty(),
                "open room unexpectedly passed auto-scan");
        helper.assertTrue(!manager.cache.contains(seed),
                "failed auto-scan permanently suppressed the POI instead of allowing a later retry");

        for (int z = 0; z < 3; z++) {
            helper.getLevel().setBlock(roomMin.offset(-1, 0, z), Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(roomMin.offset(-1, 1, z), Blocks.STONE.defaultBlockState(), 3);
        }
        manager.reportBuilding(seed);
        manager.tick();
        helper.assertTrue(manager.findNearestVillage(seed, Village.MERGE_MARGIN)
                        .stream().flatMap(Village::getRooms)
                        .anyMatch(room -> room.getBlockPosStream().anyMatch(seed::equals)),
                "the first report after repair did not discover the room's POI");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_remove_logical", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void removeLogicalFloorInvalidatesAllStructureCells(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(26, 4, 30));
        Village village = new Village(1, helper.getLevel());
        Set<BlockPos> removedCells = new HashSet<>();
        Set<BlockPos> retainedCells = new HashSet<>();
        List<BlockPos> seeds = List.of(firstMin.offset(1, 7, 1), firstMin.offset(11, 7, 1));
        for (int index = 0; index < seeds.size(); index++) {
            BlockPos lowerMin = firstMin.east(index * 10);
            buildClosedRoom(helper, lowerMin, 4, 4);
            buildClosedRoom(helper, lowerMin.above(7), 4, 4);
            BlockPos lowerSeed = lowerMin.offset(1, 0, 1);
            BlockPos upperSeed = seeds.get(index);
            var lowerScan = SelectedFloorScanner.scan(helper.getLevel(), lowerSeed, 256, 24);
            var upperScan = SelectedFloorScanner.scan(helper.getLevel(), upperSeed, 256, 24);
            helper.assertTrue(lowerScan.result() == Building.validationResult.SUCCESS
                            && upperScan.result() == Building.validationResult.SUCCESS,
                    "two-storey fixture did not scan at " + lowerSeed);
            StructureFloor lower = new StructureFloor(0, 0, lowerScan.floor());
            StructureFloor upper = new StructureFloor(1, 1, upperScan.floor());
            int structureId = 10 + index;
            Structure structure = new Structure(structureId, lowerSeed, List.of(lower, upper));
            structure.setLogicalBuildingId(10);
            Building room = materializedRoom(100 + index, structureId, lower.id(),
                    componentAt(StructureScanner.components(helper.getLevel(), lowerScan), lowerSeed));
            village.registerStructure(structure, room);
            lower.geometry().cells().forEach(cell -> retainedCells.add(cell.feet()));
            upper.geometry().cells().forEach(cell -> removedCells.add(cell.feet()));
        }
        village.refreshLogicalBuildings();
        CompoundTag managerTag = new CompoundTag();
        ListTag villages = new ListTag();
        villages.add(village.save());
        managerTag.put("villages", villages);
        managerTag.putInt("lastBuildingId", 200);
        managerTag.putInt("lastVillageId", 2);
        VillageManager manager = new VillageManager(helper.getLevel(), managerTag);
        manager.cache.addAll(removedCells);
        manager.cache.addAll(retainedCells);
        BlockPos upperPoi = seeds.getLast().north(2).above();
        BlockPos retainedPoi = upperPoi.below(7);
        manager.setBuildingCooldown(1);
        for (BlockPos poi : List.of(upperPoi, retainedPoi)) {
            helper.getLevel().setBlock(poi, Blocks.BLAST_FURNACE.defaultBlockState(), 3);
            manager.reportBuilding(poi);
            manager.tick();
            helper.assertTrue(manager.cache.contains(poi), "wall POI was not cached at " + poi);
        }

        helper.assertTrue(manager.removeFloor(seeds.getFirst(), 1, 10, 10, 1)
                        == VillageManager.BuildingEditResult.SUCCESS,
                "logical storey removal did not publish");
        helper.assertTrue(!manager.getOrEmpty(1).orElseThrow().canRemoveFloor(10, 1),
                "logical storey was still present after removal");
        helper.assertTrue(removedCells.stream().noneMatch(manager.cache::contains),
                "removed storey retained cached cells from another physical Structure");
        helper.assertTrue(!manager.cache.contains(upperPoi),
                "removed storey retained a cached wall POI above the floor cells");
        helper.assertTrue(manager.cache.containsAll(retainedCells) && manager.cache.contains(retainedPoi),
                "removing the upper storey evicted cells from the retained ground storey");
        List<BlockPos> reports = List.of(seeds.getFirst(), upperPoi);
        for (int index = 0; index < reports.size(); index++) {
            manager.reportBuilding(reports.get(index));
            manager.tick();
            BlockPos seed = seeds.get(index);
            helper.assertTrue(manager.getOrEmpty(1).orElseThrow().getExactStructureAt(seed).isPresent(),
                    "the removed storey could not be scanned again at " + seed);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_meeting_point_discovery", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 260)
    public static void pendingBellClaimWaitsForQueuedScan(GameTestHelper helper) {
        checkMeetingPointDiscovery(helper, false);
    }

    @GameTest(batch = "mca_floor_meeting_point_discovery", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 260)
    public static void protectedMeetingPointDoesNotAdmitReport(GameTestHelper helper) {
        checkMeetingPointDiscovery(helper, true);
    }

    private static void checkMeetingPointDiscovery(GameTestHelper helper, boolean protectedData) {
        BlockPos bell = helper.absolutePos(new BlockPos(40, 8, 40));
        var level = helper.getLevel();
        for (BlockPos pos : BlockPos.betweenClosed(bell.offset(-4, -1, -4), bell.offset(4, -1, 4))) {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
        }
        level.setBlock(bell, Blocks.BELL.defaultBlockState(), 3);
        var villager = VillagerFactory.newVillager(level)
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(bell.south(2)))
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(level);
        var task = VillagerTasksMCA.getCorePackage(0.5F).stream()
                .map(pair -> pair.getSecond())
                .filter(ExtendedFindPointOfInterestTask.class::isInstance)
                .findFirst().orElseThrow();
        var snapshot = new CompoundTag();
        if (!protectedData) snapshot.put("villages", new net.minecraft.nbt.ListTag());

        helper.assertTrue(!task.tryStart(level, villager, level.getGameTime()), "fixture: POI scan did not enter initial cooldown");
        helper.runAtTickTime(210L, () -> {
            VillageIndexGameTestFixture.withIndex(level, snapshot, manager -> {
                if (!protectedData) {
                    manager.reportBuilding(bell);
                    manager.reportBuilding(bell);
                }
                try {
                    helper.assertTrue(task.tryStart(level, villager, level.getGameTime()), "fixture: meeting POI scan did not start after cooldown");
                    helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.MEETING_POINT)
                            .filter(point -> point.pos().equals(bell)).isPresent(), "fixture: bell was not acquired");
                    helper.assertTrue(!manager.iterator().hasNext(), "meeting claim published before queued or protected admission allowed it");
                    if (protectedData) {
                        helper.assertTrue(!manager.cache.contains(bell), "protected index admitted a bell that could not be saved");
                    } else {
                        manager.setBuildingCooldown(1);
                        manager.tick();
                        var village = manager.findNearestVillage(bell, Village.MERGE_MARGIN).orElseThrow();
                        helper.assertTrue(village.getExternalBuildings()
                                .filter(building -> building.getBlockPosStream().anyMatch(bell::equals)).count() == 1,
                                "queuing the bell did not publish one site on the next due scan");
                    }
                } finally {
                    villager.discard();
                }
            });
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_floor_meeting_point_discovery", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 260)
    public static void meetingPointClaimImmediatelyDiscoversBellAfterFailedReport(GameTestHelper helper) {
        BlockPos bell = helper.absolutePos(new BlockPos(40, 8, 40));
        var level = helper.getLevel();
        VillageManager manager = VillageManager.get(level);
        for (BlockPos pos : BlockPos.betweenClosed(bell.offset(-4, -1, -4), bell.offset(4, -1, 4))) {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
        }
        helper.assertTrue(manager.processBuilding(bell) != Building.validationResult.SUCCESS,
                "exposed site unexpectedly registered before the bell was placed");
        level.setBlock(bell, Blocks.BELL.defaultBlockState(), 3);
        BlockPos feet = bell.south(2);
        VillagerEntityMCA villager = VillagerFactory.newVillager(level)
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(feet))
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.setOnGround(true);
        villager.setNoAi(true);
        villager.refreshBrain(level);
        var meetingTask = VillagerTasksMCA.getCorePackage(0.5F).stream()
                .map(pair -> pair.getSecond())
                .filter(ExtendedFindPointOfInterestTask.class::isInstance)
                .findFirst().orElseThrow();

        helper.succeedWhen(() -> {
            long now = level.getGameTime();
            helper.assertTrue(meetingTask.tryStart(level, villager, now), "waiting for meeting POI scan");
            helper.assertTrue(villager.getBrain().getMemoryInternal(MemoryModuleType.MEETING_POINT)
                            .filter(point -> point.pos().equals(bell)).isPresent(),
                    "villager did not claim the newly placed bell");
            Village village = manager.findNearestVillage(bell, Village.MERGE_MARGIN).orElseThrow();
            helper.assertTrue(village.getExternalBuildings()
                            .anyMatch(building -> building.getBlockPosStream().anyMatch(bell::equals)),
                    "meeting POI claim did not immediately register the grouped bell");
            helper.assertTrue(!meetingTask.tryStart(level, villager, now),
                    "meeting POI scan restarted with the claim still in memory");
            villager.discard();
            manager.removeVillage(village.getId());
        });
    }

    @GameTest(batch = "mca_floor_bed_footprint", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void bedsDoNotChangeRoomFootprint(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos seed = roomMin.offset(2, 0, 2);

        SelectedFloorScanner.Result before = SelectedFloorScanner.scan(helper.getLevel(), seed, 128, 16);
        helper.assertTrue(before.result() == Building.validationResult.SUCCESS,
                "baseline room scan failed: " + before.result());
        Set<BlockPos> expected = projectedCells(before.floor());

        BlockPos bedFoot = roomMin.offset(1, 0, 1);
        placeBed(helper, bedFoot, Direction.EAST);

        SelectedFloorScanner.Result after = SelectedFloorScanner.scan(helper.getLevel(), seed, 128, 16);
        helper.assertTrue(after.result() == Building.validationResult.SUCCESS,
                "room scan with bed failed: " + after.result());
        Set<BlockPos> actual = projectedCells(after.floor());
        helper.assertTrue(expected.equals(actual),
                "bed changed room footprint: before=" + expected.size() + " after=" + actual.size());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_bed_seed", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void scanFromBedTopUsesUnderlyingRoomFloor(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos normalSeed = roomMin.offset(2, 0, 2);

        SelectedFloorScanner.Result before = SelectedFloorScanner.scan(helper.getLevel(), normalSeed, 128, 16);
        helper.assertTrue(before.result() == Building.validationResult.SUCCESS,
                "baseline room scan failed: " + before.result());
        Set<BlockPos> expected = projectedCells(before.floor());

        BlockPos bedFoot = roomMin.offset(1, 0, 1);
        placeBed(helper, bedFoot, Direction.EAST);

        SelectedFloorScanner.Result fromBed = SelectedFloorScanner.scan(
                helper.getLevel(), bedFoot.above(), 128, 16);
        helper.assertTrue(fromBed.result() == Building.validationResult.SUCCESS,
                "scan from bed top failed: " + fromBed.result());
        Set<BlockPos> actual = projectedCells(fromBed.floor());
        helper.assertTrue(expected.equals(actual),
                "bed-top seed changed room footprint: before=" + expected.size() + " after=" + actual.size());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_full_block", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void fullBlockKeepsCanonicalFloorCell(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos blocked = roomMin.offset(1, 0, 1);
        helper.getLevel().setBlock(blocked, Blocks.STONE.defaultBlockState(), 3);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                helper.getLevel(), roomMin.offset(3, 0, 2), 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "room scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(blocked).isPresent(),
                "full cube erased its canonical Floor cell");
        helper.assertTrue(SelectedFloorScanner.inspectSurfaceCell(
                        helper.getLevel(), blocked, new FloorCeilingResolver(helper.getLevel())).isEmpty(),
                "full cube unexpectedly became a traversable Floor surface");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_obstacle_stability", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void interiorBlockDoesNotMoveCanonicalFloorCell(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos seed = roomMin.offset(3, 0, 2);
        BlockPos occupied = roomMin.offset(1, 0, 1);
        var level = helper.getLevel();

        SelectedFloorScanner.Result before = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(before.result() == Building.validationResult.SUCCESS,
                "baseline room scan failed: " + before.result());
        Set<BlockPos> expected = projectedCells(before.floor());

        level.setBlock(occupied, Blocks.STONE.defaultBlockState(), 3);
        SelectedFloorScanner.Result after = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(after.result() == Building.validationResult.SUCCESS,
                "room scan with interior block failed: " + after.result());
        Set<BlockPos> actual = projectedCells(after.floor());

        helper.assertTrue(actual.equals(expected),
                "interior block changed canonical Floor geometry: missing="
                        + expected.stream().filter(cell -> !actual.contains(cell)).toList()
                        + " added=" + actual.stream().filter(cell -> !expected.contains(cell)).toList());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_head_obstacle_stability", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void headHeightObstacleDoesNotEraseCanonicalFloorCell(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos seed = roomMin.offset(3, 0, 2);
        BlockPos floorCell = roomMin.offset(1, 0, 1);
        var level = helper.getLevel();

        SelectedFloorScanner.Result before = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(before.result() == Building.validationResult.SUCCESS,
                "baseline room scan failed: " + before.result());
        Set<BlockPos> expected = before.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        helper.assertTrue(expected.contains(floorCell),
                "fixture floor cell is not part of baseline FloorGeometry");

        level.setBlock(floorCell.above(), Blocks.BREWING_STAND.defaultBlockState(), 3);
        SelectedFloorScanner.Result after = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(after.result() == Building.validationResult.SUCCESS,
                "room scan with head-height obstacle failed: " + after.result());
        Set<BlockPos> actual = after.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());

        helper.assertTrue(actual.equals(expected),
                "head-height obstacle changed canonical Floor geometry: missing="
                        + expected.stream().filter(cell -> !actual.contains(cell)).toList()
                        + " added=" + actual.stream().filter(cell -> !expected.contains(cell)).toList());
        helper.assertTrue(SelectedFloorScanner.inspectSurfaceCell(
                        level, floorCell, new FloorCeilingResolver(level)).isEmpty(),
                "head-height obstacle unexpectedly left the Floor cell traversable");

        level.setBlock(floorCell.above(), Blocks.STONE.defaultBlockState(), 3);
        SelectedFloorScanner.Result withFullBlock = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(withFullBlock.result() == Building.validationResult.SUCCESS,
                "room scan with full head-height block failed: " + withFullBlock.result());
        Set<BlockPos> fullBlockGeometry = projectedCells(withFullBlock.floor());
        helper.assertTrue(fullBlockGeometry.equals(expected),
                "full head-height block changed canonical Floor geometry: missing="
                        + expected.stream().filter(cell -> !fullBlockGeometry.contains(cell)).toList()
                        + " added=" + fullBlockGeometry.stream().filter(cell -> !expected.contains(cell)).toList());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_narrow_head_obstacle_stability", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void narrowCorridorHeadObstacleKeepsCanonicalFloorCell(GameTestHelper helper) {
        BlockPos corridorMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, corridorMin, 5, 1);
        BlockPos seed = corridorMin.offset(4, 0, 0);
        BlockPos blocked = corridorMin;
        var level = helper.getLevel();

        SelectedFloorScanner.Result before = SelectedFloorScanner.scan(level, seed, 128, 16);
        helper.assertTrue(before.result() == Building.validationResult.SUCCESS,
                "baseline narrow-corridor scan failed: " + before.result());
        helper.assertTrue(before.floor().cellAt(blocked).isPresent(),
                "narrow-corridor end cell is not part of baseline FloorGeometry");

        level.setBlock(blocked.above(), Blocks.BREWING_STAND.defaultBlockState(), 3);
        SelectedFloorScanner.Result after = SelectedFloorScanner.scan(level, seed, 128, 16);

        helper.assertTrue(after.result() == Building.validationResult.SUCCESS,
                "blocked narrow-corridor scan failed: " + after.result());
        helper.assertTrue(after.floor().cellAt(blocked).isPresent(),
                "partial head-height obstacle erased a structurally enclosed floor cell with one floor neighbour");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_raised_partial_obstacle", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void raisedFullHeightPartialObstacleDoesNotBecomeFloorMembership(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos raised = roomMin.offset(1, 0, 1);
        var level = helper.getLevel();
        level.setBlock(raised, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(raised.above(), Blocks.HOPPER.defaultBlockState(), 3);
        level.setBlock(raised.above(2), Blocks.HOPPER.defaultBlockState(), 3);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                level, roomMin.offset(3, 0, 2), 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "room scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(raised.above()).isEmpty(),
                "raised full-height partial obstacle became lower-Floor membership");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_partial_obstacle", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void fullHeightPartialObstacleKeepsCanonicalFloorCell(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos blocked = roomMin.offset(1, 0, 1);
        helper.getLevel().setBlock(blocked, Blocks.HOPPER.defaultBlockState(), 3);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                helper.getLevel(), roomMin.offset(3, 0, 2), 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "room scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(blocked).isPresent(),
                "full-height partial obstacle erased its canonical Floor cell");
        helper.assertTrue(SelectedFloorScanner.inspectSurfaceCell(
                        helper.getLevel(), blocked, new FloorCeilingResolver(helper.getLevel())).isEmpty(),
                "full-height partial obstacle unexpectedly became a traversable Floor surface");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_high_ceiling", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void highCeilingDoesNotCreateExtraFloorLayers(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        raiseClosedRoomRoof(helper, roomMin, 5, 4, 5);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                helper.getLevel(), roomMin.offset(2, 0, 2), 256, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "high-ceiling room scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cells().stream()
                        .allMatch(cell -> cell.feet().getY() == roomMin.getY()),
                "high ceiling created Floor cells above the supported room layer");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_high_ceiling_limit", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void highCeilingDoesNotConsumeFloorBlockLimit(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        raiseClosedRoomRoof(helper, roomMin, 5, 4, 28);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                helper.getLevel(), roomMin.offset(2, 0, 2), 32, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "legal 20-cell Floor consumed its block limit on enclosed air: " + scan.result());
        helper.assertTrue(scan.floor().cells().size() == 20,
                "high-ceiling Floor changed physical membership: " + scan.floor().cells().size());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_carpet_footprint", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void carpetDoesNotChangeIntegerRoomMembership(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos seed = roomMin.offset(2, 0, 2);
        BlockPos carpetCell = roomMin.offset(1, 0, 1);
        var level = helper.getLevel();

        Set<BlockPos> before = SelectedFloorScanner.scan(level, seed, 128, 16).floor()
                .cells().stream().map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        level.setBlock(carpetCell, Blocks.CARPET.red().defaultBlockState(), 3);
        Set<BlockPos> after = SelectedFloorScanner.scan(level, seed, 128, 16).floor()
                .cells().stream().map(FloorGeometry.Cell::feet).collect(Collectors.toSet());

        helper.assertTrue(before.equals(after), "carpet changed integer Room membership");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_doorway_cell", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void doorwayCellIsCanonicalRoomBoundary(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 3);
        var level = helper.getLevel();

        for (int z = 0; z < 3; z++) {
            BlockPos wall = roomMin.offset(2, 0, z);
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
        }

        BlockPos doorway = roomMin.offset(2, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        setDoorOpen(helper, doorway, true);

        BlockPos left = doorway.west();
        BlockPos right = doorway.east();
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, left, 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "doorway room scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(doorway).isPresent(),
                "scanner did not retain the exact doorway Floor cell");
        helper.assertTrue(scan.floor().connectorTypesByCell().get(doorway) == FloorConnector.Type.DOOR,
                "doorway Floor cell lost its connector marker");
        helper.assertTrue(scan.transitions().stream().anyMatch(edge -> edge.connects(doorway, right)),
                "doorway lost physical connectivity to the non-owner side");
        helper.assertTrue(scan.transitions().stream().anyMatch(edge -> edge.connects(left, doorway)),
                "doorway lost physical connectivity to its FACING owner side");

        List<RoomPartitioner.Component> rooms = StructureScanner.components(level, scan);
        helper.assertTrue(rooms.size() == 2, "doorway merged both Room components");
        RoomPartitioner.Component owner = rooms.stream()
                .filter(room -> room.contains(doorway))
                .findFirst().orElseThrow();
        helper.assertTrue(owner.contains(left),
                "WEST-facing door did not assign its cell to the WEST Room");
        helper.assertTrue(!owner.contains(right),
                "WEST-facing door assigned its cell to the EAST Room");
        helper.assertTrue(rooms.stream().mapToInt(RoomPartitioner.Component::area).sum() == scan.floor().cells().size(),
                "Room partition lost or duplicated Floor cells at the doorway");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_lower_doorway", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void oneBlockLowerDoorwayRemainsInSelectedStorey(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 3, 4));
        buildClosedRoom(helper, roomMin, 5, 3);
        var level = helper.getLevel();

        for (int z = 0; z < 3; z++) {
            BlockPos wall = roomMin.offset(2, 0, z);
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
        }

        BlockPos doorway = roomMin.offset(2, -1, 1);
        level.setBlock(doorway.below(), Blocks.STONE.defaultBlockState(), 3);
        placeDoor(helper, doorway, Direction.WEST);
        setDoorOpen(helper, doorway, true);

        BlockPos left = roomMin.offset(1, 0, 1);
        BlockPos right = roomMin.offset(3, 0, 1);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, left, 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "lower-doorway scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(doorway).isPresent(),
                "reachable one-block-lower doorway was split into another storey");
        helper.assertTrue(scan.floor().cellAt(right).isPresent(),
                "selected storey stopped at the one-block-lower doorway");
        List<RoomPartitioner.Component> rooms = StructureScanner.components(level, scan);
        RoomPartitioner.Component owner = rooms.stream()
                .filter(room -> room.contains(doorway))
                .findFirst().orElseThrow();
        helper.assertTrue(owner.contains(left),
                "one-block-lower WEST-facing door did not belong to its WEST owner side");
        helper.assertTrue(!owner.contains(right),
                "one-block-lower WEST-facing door was assigned to the EAST Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_upper_doorway", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void oneBlockHigherDoorwayKeepsFacingOwner(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 3, 4));
        buildClosedRoom(helper, roomMin, 5, 3);
        var level = helper.getLevel();

        for (int z = 0; z < 3; z++) {
            BlockPos wall = roomMin.offset(2, 0, z);
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
        }

        BlockPos doorway = roomMin.offset(2, 1, 1);
        placeDoor(helper, doorway, Direction.WEST);
        BlockPos left = roomMin.offset(1, 0, 1);
        BlockPos right = roomMin.offset(3, 0, 1);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, left, 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "upper-doorway scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(doorway).isPresent(),
                "reachable one-block-higher doorway was split from the selected storey");
        List<RoomPartitioner.Component> rooms = StructureScanner.components(level, scan);
        RoomPartitioner.Component owner = rooms.stream()
                .filter(room -> room.contains(doorway))
                .findFirst().orElseThrow();
        helper.assertTrue(owner.contains(left),
                "one-block-higher WEST-facing door did not belong to its WEST owner side");
        helper.assertTrue(!owner.contains(right),
                "one-block-higher WEST-facing door was assigned to the EAST Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_doorway_expansion", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void addRoomPersistsNewBoundaryDoorCell(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, firstMin, 4, 4);
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());

        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed: " + initial.result());

        BlockPos secondMin = firstMin.offset(5, 0, 0);
        buildClosedRoom(helper, secondMin, 4, 4);
        BlockPos doorway = firstMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.EAST);

        BlockPos secondSeed = doorway.east();
        RoomWorkflow.Addition additionScan = workflow.analyzeRoom(secondSeed);
        String addedType = additionScan.isAmbiguous() ? additionScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome added = workflow.commitAddition(additionScan, addedType);
        helper.assertTrue(added.status() == RoomWorkflow.Status.COMMITTED,
                "adjacent room was not committed: " + added.result());

        Village village = manager.findNearestVillage(secondSeed, Village.MERGE_MARGIN).orElseThrow();
        Structure structure = village.getStructures().values().stream().findFirst().orElseThrow();
        StructureFloor floor = structure.getFloors().getFirst();
        helper.assertTrue(floor.geometry().cellAt(doorway).isPresent(),
                "expanded Floor lost the newly added doorway cell");
        long doorwayOwners = village.getRooms()
                .filter(room -> room.getStructureId() == structure.getId())
                .filter(room -> room.getFloorId() == floor.id())
                .filter(room -> room.getFloorCells().contains(doorway))
                .count();
        helper.assertTrue(doorwayOwners == 1,
                "new doorway Floor cell belongs to " + doorwayOwners + " persisted Rooms");
        Set<BlockPos> persistedRoomCells = village.getRooms()
                .filter(room -> room.getStructureId() == structure.getId())
                .filter(room -> room.getFloorId() == floor.id())
                .flatMap(room -> room.getFloorCells().stream())
                .collect(Collectors.toSet());
        Set<BlockPos> floorCells = floor.geometry().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        helper.assertTrue(persistedRoomCells.equals(floorCells),
                "expanded Floor contains cells that no persisted Room owns");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_unregistered_door_side", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void unregisteredRoomAcrossDoorCanBeAddedWithoutOverlap(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        BlockPos secondMin = firstMin.offset(3, 0, 0);
        buildClosedRoom(helper, firstMin, 2, 5);
        buildClosedRoom(helper, secondMin, 3, 5);
        BlockPos doorway = firstMin.offset(2, 0, 2);
        // Room A is west of the door, so face west to keep the doorway owned by Room A.
        placeDoor(helper, doorway, Direction.WEST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed: " + initial.result());

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        StructureFloor floor = village.getStructures().values().stream()
                .findFirst().orElseThrow().getFloors().getFirst();
        Building existing = village.getRooms().findFirst().orElseThrow();
        helper.assertTrue(floor.geometry().cells().size() == 26,
                "fixture Floor area was " + floor.geometry().cells().size() + " instead of 26");
        helper.assertTrue(existing.getFloorCells().size() == 11,
                "fixture registered Room area was " + existing.getFloorCells().size() + " instead of 11");
        helper.assertTrue(existing.getFloorCells().contains(doorway),
                "only registered Room did not retain the doorway cell");

        BlockPos secondSeed = secondMin.offset(1, 0, 1);
        RoomWorkflow.Addition additionScan = workflow.analyzeRoom(secondSeed);

        helper.assertTrue(additionScan.result() == Building.validationResult.SUCCESS,
                "unregistered side of doorway was rejected as " + additionScan.result());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_add_room_stale_identity_overlap", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void addRoomRejectsFreshComponentOverlappingRegisteredIdentity(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 5, 5);
        BlockPos seed = roomMin.offset(1, 0, 1);
        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());

        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(seed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(initialScan, initialType).status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed");

        Village village = manager.findNearestVillage(seed, Village.MERGE_MARGIN).orElseThrow();
        Building existing = village.getRooms().findFirst().orElseThrow();
        BlockPos staleGap = roomMin.offset(3, 0, 3);
        Set<BlockPos> staleCells = new HashSet<>(existing.getFloorCells());
        staleCells.remove(staleGap);
        existing.setGeometry(existing.getRawPos0(), existing.getRawPos1(), staleCells);
        helper.assertTrue(RoomWorkflow.plan(village, helper.getLevel(), staleGap).mode()
                        == Village.RoomScanMode.ADD_ROOM,
                "fixture did not expose the stale unowned cell as ADD_ROOM");

        RoomWorkflow.Addition addition = workflow.analyzeRoom(staleGap);

        helper.assertTrue(addition.result() == Building.validationResult.OVERLAP,
                "fresh component overlapping registered identity was accepted as " + addition.result());
        helper.assertTrue(existing.getFloorCells().equals(staleCells),
                "failed Add Room rewrote the existing Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_add_room_invalidates_registered_cell", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void addRoomRejectsFloorRefreshThatDropsRegisteredRoomCell(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        BlockPos secondMin = firstMin.offset(3, 0, 0);
        buildClosedRoom(helper, firstMin, 2, 5);
        buildClosedRoom(helper, secondMin, 3, 5);
        BlockPos doorway = firstMin.offset(2, 0, 2);
        placeDoor(helper, doorway, Direction.WEST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(initialScan, initialType).status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed");

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        Building existing = village.getRooms().findFirst().orElseThrow();
        BlockPos removedCell = firstMin.offset(1, 0, 4);
        helper.assertTrue(existing.getFloorCells().contains(removedCell),
                "fixture cell was not owned by the registered Room");
        helper.getLevel().setBlock(removedCell.below(), Blocks.AIR.defaultBlockState(), 3);

        RoomWorkflow.Addition addition = workflow.analyzeRoom(secondMin.offset(1, 0, 1));

        helper.assertTrue(addition.result() == Building.validationResult.OVERLAP,
                "Floor refresh dropping an existing Room cell was accepted as " + addition.result());
        helper.assertTrue(existing.getFloorCells().contains(removedCell),
                "failed Add Room mutated registered Room ownership");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_initial_door_owner", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void initialBuildingOwnsDoorOnFacingSide(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        BlockPos secondMin = firstMin.offset(3, 0, 0);
        buildClosedRoom(helper, firstMin, 2, 5);
        buildClosedRoom(helper, secondMin, 3, 5);
        BlockPos doorway = firstMin.offset(2, 0, 2);
        placeDoor(helper, doorway, Direction.WEST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed: " + initial.result());

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        Structure structure = village.getStructures().values().stream().findFirst().orElseThrow();
        StructureFloor floor = structure.getFloors().getFirst();
        Building existing = village.getRooms().findFirst().orElseThrow();

        helper.assertTrue(floor.geometry().cellAt(doorway).isPresent(),
                "doorway was not retained as an exact Floor cell");
        helper.assertTrue(floor.geometry().connectorTypesByCell().get(doorway) == FloorConnector.Type.DOOR,
                "doorway Floor cell lost its DOOR connector metadata");
        helper.assertTrue(existing.getFloorCells().contains(doorway),
                "initial Room on the door-facing side did not own the doorway cell");

        RoomWorkflow.Plan doorPlan = RoomWorkflow.plan(village, helper.getLevel(), doorway);
        helper.assertTrue(doorPlan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "interacting with the owned doorway produced " + doorPlan.mode());
        helper.assertTrue(doorPlan.currentRoom().orElse(null) == existing,
                "doorway interaction did not resolve to the initially registered Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stale_door_owner", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void stalePersistedDoorOwnershipDoesNotInventRegisteredRoomIdentity(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        BlockPos secondMin = firstMin.offset(3, 0, 0);
        buildClosedRoom(helper, firstMin, 2, 5);
        buildClosedRoom(helper, secondMin, 3, 5);
        BlockPos doorway = firstMin.offset(2, 0, 2);
        placeDoor(helper, doorway, Direction.WEST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed: " + initial.result());

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        Building existing = village.getRooms().findFirst().orElseThrow();
        helper.assertTrue(existing.getFloorCells().contains(doorway),
                "fixture did not initially assign the doorway to the registered Room");

        Set<BlockPos> staleCells = new HashSet<>(existing.getFloorCells());
        staleCells.remove(doorway);
        existing.setGeometry(existing.getRawPos0(), existing.getRawPos1(), staleCells);
        helper.assertTrue(village.resolveInteractionPosition(doorway).orElseThrow().position().room() == null,
                "fixture did not reproduce an unowned persisted doorway cell");

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), doorway);

        helper.assertTrue(plan.mode() == Village.RoomScanMode.ADD_ROOM,
                "unowned persisted doorway should remain ADD_ROOM but produced " + plan.mode());
        helper.assertTrue(plan.currentRoom().isEmpty(),
                "fresh doorway overlap invented a registered Room identity");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_unowned_stair_identity", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void unownedStairCellDoesNotBorrowRegisteredRoomIdentity(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos roomSeed = roomMin.offset(1, 0, 1);
        BlockPos stairCell = roomMin.offset(2, 0, 1);

        SelectedFloorScanner.Result baseline = SelectedFloorScanner.scan(
                helper.getLevel(), roomSeed, 128, 16);
        helper.assertTrue(baseline.result() == Building.validationResult.SUCCESS,
                "baseline room scan failed: " + baseline.result());

        Set<FloorGeometry.Cell> persistedCells = baseline.floor().cells().stream()
                .filter(cell -> !cell.feet().equals(stairCell))
                .collect(Collectors.toSet());
        FloorGeometry persistedGeometry = new FloorGeometry(persistedCells, Map.of());
        StructureFloor floor = new StructureFloor(0, 0, persistedGeometry);
        Structure structure = new Structure(20, roomSeed, List.of(floor));
        structure.setLogicalBuildingId(20);
        Set<BlockPos> roomCells = persistedCells.stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        Building room = new Building(roomSeed);
        room.setId(100);
        room.setStructureId(20);
        room.setFloorId(0);
        room.setGeometry(baseline.min(), baseline.max(), roomCells);
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);

        helper.getLevel().setBlock(stairCell, Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.EAST), 3);
        helper.assertTrue(village.resolveInteractionPosition(stairCell).isEmpty(),
                "fixture stair unexpectedly had persisted Floor ownership");

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), stairCell);

        helper.assertTrue(plan.mode() == Village.RoomScanMode.ADD_ROOM,
                "unowned stair cell borrowed registered Room identity: " + plan.mode());
        helper.assertTrue(plan.currentRoom().isEmpty(),
                "unowned stair cell resolved a registered Room");
        helper.assertTrue(plan.targetStructureId() == structure.getId() && plan.targetFloorId() == floor.id(),
                "unowned stair cell did not retain the existing Floor as its Add Room target");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stale_stair_identity", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void staleStairFloorCellRecoversRegisteredRoomIdentity(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos roomSeed = roomMin.offset(1, 0, 1);
        BlockPos stairCell = roomMin.offset(2, 0, 1);

        SelectedFloorScanner.Result baseline = SelectedFloorScanner.scan(
                helper.getLevel(), roomSeed, 128, 16);
        helper.assertTrue(baseline.result() == Building.validationResult.SUCCESS,
                "baseline room scan failed: " + baseline.result());
        helper.assertTrue(baseline.floor().cellAt(stairCell).isPresent(),
                "fixture stair column was not part of the original Room");

        StructureFloor floor = new StructureFloor(0, 0, baseline.floor());
        Structure structure = new Structure(20, roomSeed, List.of(floor));
        structure.setLogicalBuildingId(20);
        Set<BlockPos> roomCells = baseline.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        Building room = new Building(roomSeed);
        room.setId(100);
        room.setStructureId(20);
        room.setFloorId(0);
        room.setGeometry(baseline.min(), baseline.max(), roomCells);
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);

        Set<FloorGeometry.Cell> persistedCells = baseline.floor().cells().stream()
                .filter(cell -> !cell.feet().equals(stairCell))
                .collect(Collectors.toSet());
        FloorGeometry persistedGeometry = new FloorGeometry(persistedCells, Map.of());
        helper.assertTrue(structure.replaceFloorGeometry(floor.id(), persistedGeometry),
                "fixture could not stale the persisted Floor geometry");

        helper.getLevel().setBlock(stairCell, Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.EAST), 3);
        helper.assertTrue(village.resolveInteractionPosition(stairCell).isEmpty(),
                "fixture stair unexpectedly retained persisted Floor ownership");
        helper.assertTrue(room.containsFloorColumn(stairCell.getX(), stairCell.getZ()),
                "fixture Room must retain the stale stair column ownership");

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), stairCell);

        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "stale registered stair column selected " + plan.mode() + " instead of UPDATE_ROOM");
        helper.assertTrue(plan.currentRoom().orElse(null) == room,
                "stale registered stair column lost its Room identity");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_lower_doorway_expansion", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void addRoomThroughOneBlockLowerDoorwaySucceeds(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 3, 5));
        buildClosedRoom(helper, firstMin, 4, 4);
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());

        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial upper room was not committed: " + initial.result());

        BlockPos secondMin = firstMin.offset(5, -1, 0);
        buildClosedRoom(helper, secondMin, 4, 4);
        BlockPos doorway = firstMin.offset(4, -1, 1);
        helper.getLevel().setBlock(doorway.below(), Blocks.STONE.defaultBlockState(), 3);
        placeDoor(helper, doorway, Direction.EAST);

        BlockPos secondSeed = secondMin.offset(1, 0, 1);
        RoomWorkflow.Addition additionScan = workflow.analyzeRoom(secondSeed);
        helper.assertTrue(additionScan.result() == Building.validationResult.SUCCESS,
                "one-block-lower adjacent Room analysis failed: " + additionScan.result());
        String addedType = additionScan.isAmbiguous() ? additionScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome added = workflow.commitAddition(additionScan, addedType);
        helper.assertTrue(added.status() == RoomWorkflow.Status.COMMITTED,
                "one-block-lower adjacent room was not committed: " + added.result());

        Village village = manager.findNearestVillage(secondSeed, Village.MERGE_MARGIN).orElseThrow();
        helper.assertTrue(village.getRooms().count() == 2,
                "lower doorway expansion did not persist exactly two Rooms");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_doorway_owner_stable", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void doorOwnershipIgnoresAdjacentRoomSizeAndOpenState(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        BlockPos secondMin = firstMin.offset(5, 0, 0);
        buildClosedRoom(helper, firstMin, 4, 4);
        buildClosedRoom(helper, secondMin, 2, 2);
        BlockPos doorway = firstMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial doorway room was not committed: " + initial.result());

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        Building existingRoom = village.getRooms().findFirst().orElseThrow();
        int existingRoomId = existingRoom.getId();
        helper.assertTrue(existingRoom.getFloorCells().contains(doorway),
                "initial smaller-side partition did not assign the doorway to the existing Room");

        buildClosedRoom(helper, secondMin, 6, 4);
        placeDoor(helper, doorway, Direction.WEST);
        setDoorOpen(helper, doorway, true);
        BlockPos secondSeed = secondMin.offset(3, 0, 2);
        RoomWorkflow.Addition additionScan = workflow.analyzeRoom(secondSeed);
        String addedType = additionScan.isAmbiguous() ? additionScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome added = workflow.commitAddition(additionScan, addedType);
        helper.assertTrue(added.status() == RoomWorkflow.Status.COMMITTED,
                "larger adjacent Room failed after doorway refresh: " + added.result());

        Building refreshedExisting = village.getBuilding(existingRoomId).orElseThrow();
        helper.assertTrue(refreshedExisting.getFloorCells().contains(doorway),
                "doorway moved away from the FACING owner side");
        long doorwayOwners = village.getRooms()
                .filter(room -> room.getFloorCells().contains(doorway))
                .count();
        helper.assertTrue(doorwayOwners == 1,
                "doorway belongs to " + doorwayOwners + " persisted Rooms");
        helper.assertTrue(village.getRooms()
                .filter(room -> room.getId() != existingRoomId)
                .noneMatch(room -> room.getFloorCells().contains(doorway)),
                "larger Room stole the doorway from its FACING owner side");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stale_stair_rescan", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void existingFloorRescanDoesNotFollowAReassignedStairUpstairs(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildTwoStoreyStaircase(helper, origin);
        BlockPos lowerSeed = origin.offset(1, 0, 1);
        BlockPos reassignedStep = origin.offset(6, 2, 1);
        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(helper.getLevel(), lowerSeed, 256, 24);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), origin.offset(9, 3, 1), 256, 24);
        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS
                        && upper.result() == Building.validationResult.SUCCESS,
                "stale stair rescan fixture did not discover both floors");
        Set<FloorGeometry.Cell> legacyCells = new HashSet<>(lower.floor().cells());
        legacyCells.add(upper.floor().cellAt(reassignedStep).orElseThrow());
        StructureFloor legacyFloor = new StructureFloor(0, 0, new FloorGeometry(legacyCells, java.util.Map.of()));
        Structure structure = new Structure(20, lowerSeed, List.of(legacyFloor));

        StructureScanner.Result rescan = StructureScanner.scanExistingFloor(
                helper.getLevel(), structure, legacyFloor, reassignedStep, List.of(structure));

        helper.assertTrue(rescan.result() == Building.validationResult.SUCCESS,
                "legacy floor rescan failed: " + rescan.result());
        helper.assertTrue(rescan.scannedFloor().sameCellPositions(lower.floor()),
                "rescanning a downstairs floor from its old stair cell selected upstairs geometry");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_even_stair_split", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void evenStairFlightHasExclusiveHalves(GameTestHelper helper) {
        assertStairFlightSplit(helper, 6, List.of(0, 1, 2), List.of(3, 4, 5), true);
    }

    @GameTest(batch = "mca_floor_odd_stair_split", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void oddStairFlightGivesExtraStepToUpperFloor(GameTestHelper helper) {
        assertStairFlightSplit(helper, 5, List.of(0, 1), List.of(2, 3, 4), true);
    }

    @GameTest(batch = "mca_floor_stair_uneven_landing", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void unevenUpperLandingKeepsItsStairHalfAndRoomIdentity(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildStaircaseShell(helper, origin, 14, 6, 9);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                helper.getLevel().setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
            for (int z = 0; z < 6; z++) {
                helper.getLevel().setBlock(origin.offset(10 + x, 4, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int z = 0; z <= 2; z++) {
            helper.getLevel().setBlock(origin.offset(9, 3, z), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int step = 0; step < 5; step++) {
            helper.getLevel().setBlock(origin.offset(4 + step, step - 1, 1),
                    Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST), 3);
        }
        for (int x = 7; x <= 9; x++) {
            for (int z = 2; z < 6; z++) {
                helper.getLevel().setBlock(origin.offset(x, 4, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        helper.getLevel().setBlock(origin.offset(8, 4, 2),
                Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH), 3);
        BlockPos upperSeed = origin.offset(12, 5, 1);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(helper.getLevel(), upperSeed, 256, 24);
        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), origin.offset(1, 0, 1), 256, 24);
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS
                        && lower.result() == Building.validationResult.SUCCESS,
                "uneven landing did not discover both floors");
        helper.assertTrue(upper.floor().anchorY() == origin.getY() + 5,
                "upper room did not retain its dominant floor height");
        for (int step = 0; step < 5; step++) {
            BlockPos feet = origin.offset(4 + step, step, 1);
            helper.assertTrue(upper.floor().cellAt(feet).isPresent() == (step >= 2),
                    "uneven upper landing lost its exclusive stair half at step " + step);
            helper.assertTrue(lower.floor().cellAt(feet).isPresent() == (step < 2),
                    "lower landing claimed the wrong stair half at step " + step);
            if (step >= 2) {
                for (BlockPos source : List.of(feet, feet.below())) {
                    var observed = StructureScanner.observeFloor(helper.getLevel(), source, List.of()).orElseThrow();
                    helper.assertTrue(observed.scan().floor().sameCellPositions(upper.floor()),
                            "stair half selected a different floor at " + source.subtract(origin));
                }
            }
        }

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        RoomWorkflow.Addition initial = workflow.analyzeBuildingAddition(upperSeed);
        helper.assertTrue(workflow.commitAddition(initial,
                        initial.isAmbiguous() ? initial.matchingTypes().getFirst() : null).status()
                        == RoomWorkflow.Status.COMMITTED,
                "uneven upper room did not register");
        Village village = manager.findNearestVillage(upperSeed, Village.MERGE_MARGIN).orElseThrow();
        Building room = village.findInteractionRoomAt(upperSeed).orElseThrow();
        Structure structure = village.getStructure(room.getStructureId()).orElseThrow();
        Set<FloorGeometry.Cell> legacyCells = upper.floor().cells().stream()
                .filter(cell -> cell.feet().getY() >= origin.getY() + 4)
                .collect(Collectors.toSet());
        helper.assertTrue(structure.replaceFloorGeometry(room.getFloorId(), new FloorGeometry(legacyCells, Map.of())),
                "could not reproduce the saved footprint missing its middle stairs");
        room.setGeometry(upper.min(), upper.max(), legacyCells.stream().map(FloorGeometry.Cell::feet).toList());
        helper.assertTrue(workflow.scanRoom(upperSeed, room.getId(), null).status() == RoomWorkflow.Status.COMMITTED,
                "updating the existing room did not repair its missing stairs");
        Village reloaded = new Village(village.save(), helper.getLevel());
        for (int step = 2; step < 5; step++) {
            BlockPos feet = origin.offset(4 + step, step, 1);
            for (BlockPos source : List.of(feet, feet.below())) {
                RoomWorkflow.Plan plan = RoomWorkflow.plan(reloaded, helper.getLevel(), source);
                helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM
                                && plan.currentRoom().orElseThrow().getId() == room.getId(),
                        "registered stair half selected " + plan.mode() + " at " + source.subtract(origin));
                helper.assertTrue(workflow.scanRoom(source, room.getId(), null).status()
                                == RoomWorkflow.Status.COMMITTED,
                        "registered stair half could not update its room");
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_block_stair_split", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void fullBlockStairFlightHasExclusiveHalves(GameTestHelper helper) {
        assertStairFlightSplit(helper, 4, List.of(0, 1), List.of(2, 3), false);
    }

    @GameTest(batch = "mca_floor_long_wide_stair_split", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void longWideStairFlightSplitsBeyondTheOldHeightBand(GameTestHelper helper) {
        assertStairFlightSplit(helper, 8, List.of(0, 1, 2, 3), List.of(4, 5, 6, 7), true, 1, 2);
    }

    @GameTest(batch = "mca_floor_long_wide_full_block_stair_split", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void longWideFullBlockStairFlightKeepsExclusiveHalves(GameTestHelper helper) {
        assertStairFlightSplit(helper, 8, List.of(0, 1, 2, 3), List.of(4, 5, 6, 7), false, 0, 2);
    }

    @GameTest(batch = "mca_floor_half_slab_flight", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void halfSlabFlightUsesSurfaceHeightsForExclusiveOwnership(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        var level = helper.getLevel();
        int count = 14;
        int upperY = 7;
        buildStaircaseShell(helper, origin, count + 8, upperY + 4);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(origin.offset(count + 4 + x, upperY - 1, z),
                        Blocks.STONE.defaultBlockState(), 2);
            }
        }
        for (int row = 0; row < count; row++) {
            SlabType type = row % 2 == 0 ? SlabType.BOTTOM : SlabType.TOP;
            for (int z = 1; z <= 2; z++) {
                level.setBlock(origin.offset(4 + row, row / 2, z),
                        Blocks.COBBLESTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, type), 2);
            }
        }
        var lower = SelectedFloorScanner.scan(level, origin.offset(1, 0, 1), 512, 32);
        var upper = SelectedFloorScanner.scan(level, origin.offset(count + 6, upperY, 1), 512, 32);
        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS
                        && upper.result() == Building.validationResult.SUCCESS,
                "half-slab endpoint scans failed: " + lower.result() + "/" + upper.result());
        helper.assertTrue(lower.anchorY() == origin.getY() && upper.anchorY() == origin.getY() + upperY
                        && !lower.floor().sameCellPositions(upper.floor()),
                "half-slab flight merged its two storeys");
        for (int row = 0; row < count; row++) {
            BlockPos support = origin.offset(4 + row, row / 2, 1);
            // Minecraft reports the player inside a bottom slab's block, and above a top slab.
            BlockPos source = row % 2 == 0 ? support : support.above();
            // The lower landing at height 0 also votes: the middle height is 3.5.
            // As with full-block flights, the middle row belongs upstairs.
            var owner = row < 6 ? lower : upper;
            var other = row < 6 ? upper : lower;
            for (int z = 1; z <= 2; z++) {
                BlockPos cell = origin.offset(4 + row, row / 2 + 1, z);
                helper.assertTrue(owner.floor().cellAt(cell).isPresent()
                                && other.floor().cellAt(cell).isEmpty(),
                        "half-slab row " + row + " is missing or shared between Floors at " + cell);
            }
            for (BlockPos position : List.of(source, source.above())) {
                var scan = SelectedFloorScanner.scan(level, position, 512, 32);
                helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                        "half-slab row " + row + " failed: " + scan.result());
                helper.assertTrue(scan.anchorY() == owner.anchorY()
                                && scan.floor().sameCellPositions(owner.floor()),
                        "half-slab row " + row + " selected another Floor; anchor="
                                + (scan.anchorY() - origin.getY()) + " expected="
                                + (owner.anchorY() - origin.getY()));
            }
        }
        helper.succeed();
    }

    private static void assertStairFlightSplit(GameTestHelper helper, int count,
                                              List<Integer> lowerSteps, List<Integer> upperSteps,
                                              boolean stairBlocks) {
        assertStairFlightSplit(helper, count, lowerSteps, upperSteps, stairBlocks, 0, 1);
    }

    private static void assertStairFlightSplit(GameTestHelper helper, int count,
                                              List<Integer> lowerSteps, List<Integer> upperSteps,
                                              boolean stairBlocks, int firstStepY, int width) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        int upperY = firstStepY + count - 1;
        buildStaircaseShell(helper, origin, count + 8, upperY + 4);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                helper.getLevel().setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(origin.offset(count + 4 + x, upperY - 1, z),
                        Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int step = 0; step < count; step++) {
            for (int z = 1; z <= width; z++) {
                BlockPos feet = origin.offset(4 + step, firstStepY + step, z);
                helper.getLevel().setBlock(feet.below(), stairBlocks
                        ? Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST)
                        : Blocks.STONE.defaultBlockState(), 3);
            }
        }
        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), origin.offset(1, 0, 1), 256, 24);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), origin.offset(count + 6, upperY, 1), 256, 24);
        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS
                        && upper.result() == Building.validationResult.SUCCESS,
                "stair split scans failed: " + lower.result() + "/" + upper.result());
        for (int step = 0; step < count; step++) {
            for (int z = 1; z <= width; z++) {
                BlockPos feet = origin.offset(4 + step, firstStepY + step, z);
                boolean lowerOwned = lowerSteps.contains(step);
                boolean upperOwned = upperSteps.contains(step);
                helper.assertTrue(lower.floor().cellAt(feet).isPresent() == lowerOwned,
                        "lower ownership incorrect for step " + step + " of " + count);
                helper.assertTrue(upper.floor().cellAt(feet).isPresent() == upperOwned,
                        "upper ownership incorrect for step " + step + " of " + count);
                SelectedFloorScanner.Result selected = SelectedFloorScanner.scan(helper.getLevel(), feet, 256, 24);
                helper.assertTrue(selected.result() == Building.validationResult.SUCCESS,
                        "selection failed on step " + step + ": " + selected.result());
                helper.assertTrue(selected.floor().sameCellPositions(lowerOwned ? lower.floor() : upper.floor()),
                        "standing on step " + step + " selected a different floor from its owner");
                helper.assertTrue(selected.seed().equals(feet), "owned step was not preserved as the canonical seed");
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_staircase_storey", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void staircaseKeepsUpperRoomOutOfLowerStorey(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        int floorY = origin.getY();
        buildTwoStoreyStaircase(helper, origin);

        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), origin.offset(1, 0, 1), 256, 24);
        BlockPos topStair = origin.offset(7, 3, 1);
        BlockPos upperRoom = origin.offset(9, 3, 1);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), upperRoom, 256, 24);

        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "lower staircase scan failed: " + lower.result());
        helper.assertTrue(lower.floor().anchorY() == floorY,
                "lower staircase changed storey anchor to " + lower.floor().anchorY());
        helper.assertTrue(lower.floor().cellAt(topStair).isEmpty(),
                "lower storey claimed the upper-owned top stair");
        helper.assertTrue(lower.floor().cellAt(upperRoom).isEmpty(),
                "lower storey absorbed the upper room");
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "upper staircase scan failed: " + upper.result());
        helper.assertTrue(upper.floor().anchorY() == floorY + 3,
                "upper staircase changed storey anchor to " + upper.floor().anchorY());
        helper.assertTrue(upper.floor().cellAt(topStair).isPresent(),
                "upper storey omitted its supported top stair");
        helper.assertTrue(lower.adjacentFloorSeeds().contains(origin.offset(6, 2, 1)),
                "lower storey lost the first upper-owned stair transition evidence");
        helper.assertTrue(StructureScanner.components(helper.getLevel(), lower).size() == 1,
                "stair transition split the legitimate lower Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_flat_landing_descent", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void flatUpperLandingBesideDescentRemainsFloorCell(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildFlatUpperLandingStaircase(helper, origin);

        BlockPos upperSeed = origin.offset(9, 3, 1);
        BlockPos landing = origin.offset(7, 3, 1);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), upperSeed, 256, 24);

        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "flat upper landing scan failed: " + upper.result());
        helper.assertTrue(helper.getLevel().getBlockState(landing.below()).is(Blocks.STONE),
                "fixture landing is not supported by ordinary stone");
        helper.assertTrue(upper.floor().cellAt(landing).isPresent(),
                "ordinary flat landing beside a descending stair was dropped from Floor geometry");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_two_block_stair_storey", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void twoBlockStaircaseSeparatesBroadStoreys(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildTwoBlockStairStoreys(helper, origin);

        BlockPos lowerSeed = origin.offset(1, 0, 1);
        BlockPos upperSeed = origin.offset(9, 2, 1);
        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), lowerSeed, 256, 24);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), upperSeed, 256, 24);

        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "two-block lower storey scan failed: " + lower.result());
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "two-block upper storey scan failed: " + upper.result());
        helper.assertTrue(lower.floor().anchorY() == lowerSeed.getY(),
                "two-block lower storey anchored at " + lower.floor().anchorY());
        helper.assertTrue(upper.floor().anchorY() == upperSeed.getY(),
                "two-block upper storey anchored at " + upper.floor().anchorY()
                        + " expected=" + upperSeed.getY() + " cells=" + upper.floor().cells().stream()
                        .map(cell -> cell.feet().subtract(origin)).sorted(java.util.Comparator.comparing(BlockPos::toShortString)).toList());
        BlockPos topStair = origin.offset(6, 2, 1);
        helper.assertTrue(lower.floor().cellAt(topStair).isEmpty(),
                "two-block lower storey claimed the upper-owned top stair");
        helper.assertTrue(upper.floor().cellAt(topStair).isPresent(),
                "two-block upper storey omitted its supported top stair");
        helper.assertTrue(lower.floor().cellAt(upperSeed).isEmpty(),
                "lower storey absorbed the upper plateau through its staircase");
        helper.assertTrue(upper.floor().cellAt(lowerSeed).isEmpty(),
                "upper storey absorbed the lower plateau through its staircase");
        helper.assertTrue(!lower.adjacentFloorSeeds().isEmpty(),
                "two-block staircase lost its local transition evidence");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stair_top_exit_geometry", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void stairTopExitUsesUpperRegisteredGeometry(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildTwoBlockStairStoreys(helper, origin);

        for (int step = 0; step < 3; step++) {
            BlockPos feet = origin.offset(4 + step, step, 2);
            helper.getLevel().setBlock(feet.below(), Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, Direction.EAST), 3);
            helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
            helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
        }

        BlockPos upperSeed = origin.offset(9, 2, 1);
        BlockPos topStairFeet = origin.offset(6, 2, 1);
        BlockPos topStairBlock = topStairFeet.below();
        var level = helper.getLevel();
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(level, upperSeed, 256, 24);
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "upper stair Floor scan failed: " + upper.result());
        helper.assertTrue(upper.floor().cellAt(topStairFeet).isPresent(),
                "upper Floor omitted the supported top stair");

        StructureFloor upperFloor = new StructureFloor(0, 1, upper.floor());
        Structure structure = new Structure(10, upperSeed, List.of(upperFloor));
        structure.setLogicalBuildingId(10);
        Set<BlockPos> roomCells = upper.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        Building room = new Building(upperSeed);
        room.setId(100);
        room.setStructureId(10);
        room.setFloorId(upperFloor.id());
        room.setGeometry(upper.min(), upper.max(), roomCells);
        Village village = new Village(1, level);
        village.registerStructure(structure, room);

        helper.assertTrue(village.findInteractionRoomAt(topStairBlock).orElse(null) == room,
                "persisted upper Floor geometry did not resolve the stair interaction");

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, level, topStairBlock);
        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "top stair selected " + plan.mode() + " instead of the upper registered Room");
        helper.assertTrue(plan.currentRoom().orElse(null) == room,
                "top stair lost the upper registered Room identity");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_canonical_storey_chain", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void selectedFloorScanDoesNotRecursivelyDiscoverDeepStairChain(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        int lowerY = origin.getY();
        buildFourStoreyStaircase(helper, origin);

        List<BlockPos> seeds = List.of(
                origin.offset(1, 0, 1),
                origin.offset(9, 3, 1),
                origin.offset(17, 6, 1),
                origin.offset(25, 9, 1));
        List<SelectedFloorScanner.Result> direct = seeds.stream()
                .map(seed -> SelectedFloorScanner.scan(helper.getLevel(), seed, 512, 40))
                .toList();
        direct.forEach(scan -> helper.assertTrue(
                scan.result() == Building.validationResult.SUCCESS,
                "deep-chain direct storey scan failed: " + scan.result()));
        for (int i = 0; i < direct.size(); i++) {
            int expectedAnchor = lowerY + i * 3;
            helper.assertTrue(direct.get(i).floor().anchorY() == expectedAnchor,
                    "deep-chain storey " + i + " anchor was " + direct.get(i).floor().anchorY()
                            + " instead of " + expectedAnchor);
        }

        SelectedFloorScanner.Result fromTop = direct.getLast();
        for (int i = 0; i < seeds.size() - 1; i++) {
            helper.assertTrue(fromTop.floor().cellAt(seeds.get(i)).isEmpty(),
                    "selected top-floor scan absorbed lower storey seed " + i);
        }

        List<BlockPos> descendingTransitions = List.of(
                origin.offset(7, 3, 1),
                origin.offset(15, 6, 1),
                origin.offset(23, 9, 1));
        for (int i = 0; i < descendingTransitions.size(); i++) {
            SelectedFloorScanner.Result fromTransition = SelectedFloorScanner.scan(
                    helper.getLevel(), descendingTransitions.get(i), 512, 40);
            helper.assertTrue(fromTransition.result() == Building.validationResult.SUCCESS,
                    "deep-chain transition scan failed at " + descendingTransitions.get(i));
            helper.assertTrue(fromTransition.floor().sameCellPositions(direct.get(i + 1).floor()),
                    "deep-chain top transition did not resolve its upper-owned storey at index " + i);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_block_stair_multi_room", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void fullBlockStaircaseDoesNotMergeLowerRooms(GameTestHelper helper) {
        BlockPos lowerLeft = helper.absolutePos(new BlockPos(3, 2, 4));
        BlockPos lowerRight = lowerLeft.offset(9, 0, 0);
        BlockPos upperLeft = lowerLeft.above(3);
        buildClosedRoom(helper, lowerLeft, 8, 4);
        buildClosedRoom(helper, lowerRight, 8, 4);
        buildClosedRoom(helper, upperLeft, 8, 4);

        BlockPos lowerDoor = lowerLeft.offset(8, 0, 1);
        placeDoor(helper, lowerDoor, Direction.EAST);
        BlockPos stairStart = lowerLeft.offset(1, 0, 2);
        BlockPos topTransition = buildFullBlockSteps(helper, stairStart, 4);

        BlockPos leftSeed = lowerLeft.offset(6, 0, 2);
        BlockPos rightSeed = lowerRight.offset(2, 0, 2);
        BlockPos upperSeed = upperLeft.offset(6, 0, 2);
        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), leftSeed, 256, 24);

        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "full-block lower staircase scan failed: " + lower.result());
        helper.assertTrue(lower.floor().cellAt(topTransition).isEmpty(),
                "full-block lower Floor claimed the upper-owned top transition");
        helper.assertTrue(lower.adjacentFloorSeeds().contains(stairStart.offset(2, 2, 0)),
                "full-block descent lost its first upper-owned transition evidence");
        helper.assertTrue(lower.floor().cellAt(upperSeed).isEmpty(),
                "lower Floor absorbed the upper room through the full-block staircase");

        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), upperSeed, 256, 24);
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "full-block upper staircase scan failed: " + upper.result());
        helper.assertTrue(upper.floor().cellAt(topTransition).isPresent(),
                "full-block upper Floor omitted its supported top transition");

        List<RoomPartitioner.Component> rooms = StructureScanner.components(helper.getLevel(), lower);
        helper.assertTrue(rooms.size() == 2,
                "full-block staircase merged the two lower Rooms into " + rooms.size() + " component(s)");
        helper.assertTrue(RoomPartitioner.select(leftSeed, lower.floor(), rooms)
                        != RoomPartitioner.select(rightSeed, lower.floor(), rooms),
                "full-block staircase made both lower Room seeds resolve to one Room");
        helper.assertTrue(rooms.stream().filter(room -> room.contains(lowerDoor)).count() == 1,
                "lower doorway was not owned exactly once with the full-block staircase present");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_narrow_upper_storey", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void narrowUpperCorridorDoesNotCollapseIntoLowerStorey(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildTwoStoreyStaircase(helper, origin);
        narrowUpperStoreyToCorridor(helper, origin);

        BlockPos lowerRoom = origin.offset(1, 0, 1);
        BlockPos upperRoom = origin.offset(9, 3, 1);
        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), lowerRoom, 256, 24);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                helper.getLevel(), upperRoom, 256, 24);

        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "narrow lower-storey scan failed: " + lower.result());
        helper.assertTrue(lower.floor().cellAt(upperRoom).isEmpty(),
                "lower storey absorbed the narrow upper corridor");
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "narrow upper-storey scan failed: " + upper.result());
        helper.assertTrue(upper.floor().anchorY() == upperRoom.getY(),
                "narrow upper corridor collapsed to anchor " + upper.floor().anchorY());
        helper.assertTrue(upper.floor().cellAt(lowerRoom).isEmpty(),
                "narrow upper corridor absorbed the lower Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_persisted_interaction_truth", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void exactPersistedInteractionIsNotOverriddenByFreshAnchor(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildTwoStoreyStaircase(helper, origin);
        BlockPos low = origin.offset(1, 0, 1);
        BlockPos source = origin.offset(9, 3, 1);
        Set<BlockPos> ownedCells = Set.of(low, source);
        FloorGeometry persistedGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(low, low.getY() + 3),
                new FloorGeometry.Cell(source, source.getY() + 3)), Map.of());
        StructureFloor floor = new StructureFloor(0, 0, persistedGeometry);
        Structure structure = new Structure(20, low, List.of(floor));
        structure.setLogicalBuildingId(20);
        Building room = new Building(low);
        room.setId(100);
        room.setStructureId(20);
        room.setFloorId(0);
        room.setGeometry(low, new BlockPos(source.getX(), source.getY() + 2, source.getZ()), ownedCells);
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), source);

        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "exact persisted Room was overridden by fresh scan action " + plan.mode());
        helper.assertTrue(plan.currentRoom().orElse(null) == room,
                "exact persisted Room identity was not preserved");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_unpersisted_vertical_connector", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void unpersistedVerticalConnectorDoesNotClaimExistingRoom(GameTestHelper helper) {
        BlockPos lowerMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos upperMin = lowerMin.above(4);
        buildClosedRoom(helper, lowerMin, 4, 4);
        buildClosedRoom(helper, upperMin, 4, 4);

        var level = helper.getLevel();
        BlockPos connector = lowerMin.offset(-1, 0, 1);
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.EAST);
        level.setBlock(connector, ladder, 3);
        level.setBlock(connector.above(), ladder, 3);
        level.setBlock(connector.above(2), ladder, 3);
        BlockPos trapdoor = connector.above(3);
        level.setBlock(trapdoor, Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);
        level.setBlock(trapdoor.above(), Blocks.AIR.defaultBlockState(), 3);

        BlockPos upperSeed = upperMin.offset(2, 0, 2);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(level, upperSeed, 256, 24);
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "upper Room scan failed: " + upper.result());

        FloorGeometry persistedGeometry = new FloorGeometry(upper.floor().cells(), List.of());
        StructureFloor floor = new StructureFloor(0, 0, persistedGeometry);
        Structure structure = new Structure(20, upperSeed, List.of(floor));
        structure.setLogicalBuildingId(20);
        Set<BlockPos> ownedCells = persistedGeometry.cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        Building room = new Building(upperSeed);
        room.setId(100);
        room.setStructureId(20);
        room.setFloorId(0);
        room.setGeometry(structure.getRawPos0(), structure.getRawPos1(), ownedCells);
        Village village = new Village(1, level);
        village.registerStructure(structure, room);

        helper.assertTrue(floor.connectors().isEmpty(),
                "fixture unexpectedly persisted connector metadata");
        helper.assertTrue(floor.geometry().interactionCellAt(
                trapdoor.getX(), trapdoor.getY(), trapdoor.getZ()).isEmpty(),
                "trapdoor unexpectedly resolved through direct Floor geometry");

        for (boolean open : List.of(false, true)) {
            level.setBlock(trapdoor, Blocks.OAK_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN, open), 3);
            for (BlockPos interaction : List.of(trapdoor, trapdoor.above())) {
                RoomWorkflow.Plan trapdoorPlan = RoomWorkflow.plan(village, level, interaction);
                helper.assertTrue(trapdoorPlan.mode() != Village.RoomScanMode.UPDATE_ROOM,
                        (open ? "open" : "closed") + " trapdoor interaction at " + interaction
                                + " impersonated the existing Room");
                helper.assertTrue(trapdoorPlan.currentRoom().orElse(null) != room,
                        (open ? "open" : "closed") + " trapdoor interaction at " + interaction
                                + " recovered Room identity without persisted ownership");
            }
        }

        level.setBlock(trapdoor, ladder, 3);
        helper.assertTrue(StructureConnector.isVertical(level, trapdoor),
                "top ladder was not recognized as part of the vertical connector column");
        RoomWorkflow.Plan ladderPlan = RoomWorkflow.plan(village, level, trapdoor);
        helper.assertTrue(ladderPlan.mode() != Village.RoomScanMode.UPDATE_ROOM,
                "unpersisted ladder impersonated the existing Room");
        helper.assertTrue(ladderPlan.currentRoom().orElse(null) != room,
                "unpersisted ladder recovered Room identity without persisted ownership");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_slab_stair_transition", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 80)
    public static void slabAndStairUseTransientSurfaceEvidence(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);
        BlockPos slabCell = roomMin.offset(1, 0, 1);
        BlockPos stairCell = slabCell.east();
        var level = helper.getLevel();
        level.setBlock(slabCell.below(), Blocks.STONE_SLAB.defaultBlockState(), 3);
        level.setBlock(stairCell.below(), Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.EAST), 3);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, roomMin.offset(3, 0, 2), 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "slab/stair room scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(slabCell).isPresent(), "slab-supported integer cell was lost");
        helper.assertTrue(scan.floor().cellAt(stairCell).isPresent(), "stair-supported integer cell was lost");
        helper.assertTrue(scan.transitions().stream().anyMatch(edge -> edge.connects(slabCell, stairCell)),
                "slab/stair physical transition was not retained");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_lower_exterior_storey", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void lowerExteriorCheckDoesNotClimbOpenUpperStorey(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(3, 2, 3));
        buildTwoStoreyStaircase(helper, origin);
        openUpperStorey(helper, origin);

        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                helper.getLevel(), origin.offset(1, 0, 1), 256, 24);

        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "open upper storey leaked into lower exterior validation: " + lower.result());
        helper.assertTrue(lower.floor().anchorY() == origin.getY(),
                "open upper storey changed the lower anchor");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_vertical_connector", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void ladderTrapdoorAttachesFloorsWithoutMergingRooms(GameTestHelper helper) {
        BlockPos lowerMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos upperMin = lowerMin.above(4);
        buildClosedRoom(helper, lowerMin, 4, 4);
        buildClosedRoom(helper, upperMin, 4, 4);

        BlockPos connector = lowerMin.offset(0, 0, 1);
        var level = helper.getLevel();
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.WEST);
        level.setBlock(connector, ladder, 3);
        level.setBlock(connector.above(), ladder, 3);
        level.setBlock(connector.above(2), ladder, 3);
        level.setBlock(connector.above(3), Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);

        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(level, lowerMin.offset(2, 0, 2), 256, 16);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(level, upperMin.offset(2, 0, 2), 256, 16);

        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "lower ladder floor scan failed: " + lower.result());
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "upper ladder floor scan failed: " + upper.result());
        helper.assertTrue(lower.floor().connectorTypesByCell().containsValue(FloorConnector.Type.LADDER),
                "lower floor lost ladder connector metadata");
        long lowerLadderMarkers = lower.floor().connectorTypesByCell().values().stream()
                .filter(type -> type == FloorConnector.Type.LADDER)
                .count();
        helper.assertTrue(lowerLadderMarkers == 1,
                "one physical ladder column produced " + lowerLadderMarkers + " lower-floor connector markers");
        BlockPos lowerLadderMarker = lower.floor().connectorMarkers().stream()
                .filter(marker -> marker.type() == FloorConnector.Type.LADDER)
                .findFirst().orElseThrow().pos();
        helper.assertTrue(lowerLadderMarker.equals(connector),
                "ladder marker was offset from physical ladder: marker=" + lowerLadderMarker
                        + " ladder=" + connector);
        helper.assertTrue(upper.floor().connectorTypesByCell().values().stream()
                        .anyMatch(type -> type == FloorConnector.Type.LADDER || type == FloorConnector.Type.TRAPDOOR),
                "upper floor lost vertical connector metadata");

        StructureFloor lowerFloor = new StructureFloor(0, 0, lower.floor());
        StructureFloor upperFloor = new StructureFloor(1, 1, upper.floor());
        Structure registeredUpper = new Structure(10, upperMin.offset(2, 0, 2), List.of(upperFloor));
        BlockPos contactCeiling = lowerMin.offset(3, 2, 3);
        BlockState savedCeiling = level.getBlockState(contactCeiling);
        level.setBlock(contactCeiling, Blocks.AIR.defaultBlockState(), 2);
        for (int y = 0; y < 3; y++) {
            level.setBlock(connector.east().above(y), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(connector.above(y), ladder, 2);
        }
        var explicitObservation = StructureScanner.observeFloor(level, lowerMin.offset(2, 0, 2),
                List.of(registeredUpper)).orElseThrow();
        level.setBlock(contactCeiling, savedCeiling, 2);
        helper.assertTrue(!explicitObservation.explicitConnections().isEmpty(),
                "ladder did not supply explicit attachment evidence: anchor=" + explicitObservation.scan().anchorY()
                        + " markers=" + explicitObservation.scan().floor().connectorMarkers()
                        + " column=" + StructureConnector.verticalColumn(level, connector));
        helper.assertTrue(explicitObservation.liveContacts().isEmpty(),
                "explicit ladder attachment unnecessarily captured live lower-ceiling contact");
        helper.assertTrue(StructureConnector.connectsFloors(
                        java.util.List.of(connector, connector.above(), connector.above(2), connector.above(3)),
                        lowerFloor, upperFloor),
                "ladder/trapdoor column did not attach the two floors");

        Structure structure = new Structure(10, lowerMin, List.of(lowerFloor, upperFloor));
        Building lowerRoom = new Building(lowerMin);
        lowerRoom.setId(100);
        lowerRoom.setStructureId(structure.getId());
        lowerRoom.setFloorId(lowerFloor.id());
        lowerRoom.setGeometry(lower.min(), lower.max(), lower.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
        Building upperRoom = new Building(upperMin);
        upperRoom.setId(101);
        upperRoom.setStructureId(structure.getId());
        upperRoom.setFloorId(upperFloor.id());
        upperRoom.setGeometry(upper.min(), upper.max(), upper.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
        Village village = new Village(1, level);
        village.registerStructure(structure, lowerRoom);
        village.registerRoom(upperRoom);

        RoomWorkflow.Plan stackedLadderPlan = RoomWorkflow.plan(village, level, connector.above());
        helper.assertTrue(stackedLadderPlan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "stacked ladder interaction selected " + stackedLadderPlan.mode());
        helper.assertTrue(stackedLadderPlan.currentRoom().orElse(null) == lowerRoom,
                "stacked ladder interaction did not resolve through the lower persisted ladder marker");

        Set<FloorGeometry.Cell> combinedCells = new HashSet<>(lower.floor().cells());
        combinedCells.addAll(upper.floor().cells());
        Set<SelectedFloorScanner.Transition> combinedTransitions = new HashSet<>(lower.transitions());
        combinedTransitions.addAll(upper.transitions());
        helper.assertTrue(RoomPartitioner.partition(new FloorGeometry(combinedCells, java.util.Map.of()),
                        combinedTransitions).size() == 2,
                "vertical connector merged lower and upper Room components");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_ladder_top_exit", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void enclosedLadderTopExitBelongsToRegisteredRoom(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 4);

        BlockPos interaction = roomMin.offset(2, 0, 2);
        BlockPos ladder = interaction.below();
        helper.getLevel().setBlock(ladder, Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.WEST), 3);

        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                helper.getLevel(), interaction, 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "air above ladder did not resolve to its room Floor: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(interaction).isPresent(),
                "enclosed ladder top exit was omitted from canonical Floor ownership");
        helper.assertTrue(SelectedFloorScanner.inspectSurfaceCell(
                        helper.getLevel(), interaction, new FloorCeilingResolver(helper.getLevel())).isEmpty(),
                "ladder top exit was mistaken for a walkable support surface");
        helper.assertTrue(scan.floor().cellAt(roomMin.offset(1, 0, 2)).isPresent(),
                "ladder exit did not resolve to the supported room Floor");

        StructureFloor floor = new StructureFloor(0, 0, scan.floor());
        BlockPos seed = roomMin.offset(1, 0, 2);
        Structure structure = new Structure(10, seed, List.of(floor));
        Building room = new Building(seed);
        room.setId(100);
        room.setStructureId(10);
        room.setFloorId(0);
        room.setGeometry(scan.min(), scan.max(), scan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);
        Village reloaded = new Village(village.save(), helper.getLevel());

        RoomWorkflow.Plan plan = RoomWorkflow.plan(reloaded, helper.getLevel(), interaction);
        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "ladder top exit offered " + plan.mode() + " instead of updating its registered Room");
        helper.assertTrue(plan.currentRoom().orElseThrow().getId() == 100,
                "ladder top exit lost Room identity after save/load");
        RoomWorkflow.RoomUpdate update = new RoomWorkflow(new VillageManager(helper.getLevel()), helper.getLevel())
                .analyzeRegisteredRoomUpdate(reloaded, 100, interaction);
        helper.assertTrue(update.result() == Building.validationResult.SUCCESS,
                "ladder top exit update failed: " + update.result());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_ladder_top_exit_ownership", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void ladderTopExitRepairsMissingPersistedOwnership(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 3, 4);
        BlockPos exit = roomMin.offset(0, 0, 1);
        helper.getLevel().setBlock(exit.below(), Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.EAST), 3);
        BlockPos seed = exit.south();
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), seed, 128, 16);
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "ladder opening fixture scan failed: " + scan.result());
        Set<FloorGeometry.Cell> oldCells = scan.floor().cells().stream()
                .filter(cell -> !cell.feet().equals(exit)).collect(Collectors.toSet());
        StructureFloor oldFloor = new StructureFloor(0, 0, new FloorGeometry(oldCells, Map.of()));
        Structure structure = new Structure(10, seed, List.of(oldFloor));
        Building room = new Building(seed);
        room.setId(100);
        room.setStructureId(10);
        room.setFloorId(0);
        room.setGeometry(scan.min(), scan.max(), oldCells.stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), exit);
        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "missing persisted ladder-exit cell offered " + plan.mode() + " instead of updating its Room");
        helper.assertTrue(plan.currentRoom().orElseThrow() == room,
                "ladder exit did not preserve the existing Room identity");
        RoomWorkflow.RoomUpdate update = new RoomWorkflow(new VillageManager(helper.getLevel()), helper.getLevel())
                .analyzeRegisteredRoomUpdate(village, 100, exit);
        helper.assertTrue(update.result() == Building.validationResult.SUCCESS,
                "repair from ladder exit failed: " + update.result());
        helper.assertTrue(update.refreshedStructure().getFloor(0).orElseThrow().geometry().cellAt(exit).isPresent(),
                "Room update did not restore canonical ladder-exit ownership");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_short_ladder_exit", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void shortLadderExitBelongsToTheAdjoiningFloor(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 6, 4));
        buildClosedRoom(helper, roomMin, 3, 4);
        BlockPos opening = roomMin.south();
        prepareShortLadderOpening(helper, opening);

        for (BlockPos source : List.of(roomMin.east(), opening, opening.below())) {
            SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), source, 128, 16);
            helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                    "short ladder exit scan failed from " + source + ": " + scan.result());
            helper.assertTrue(scan.floor().anchorY() == roomMin.getY() && scan.floor().cells().size() == 12,
                    "short ladder exit changed its adjoining Floor");
            helper.assertTrue(scan.floor().cellAt(opening).isPresent(),
                    "ladder ending below the support-height air gap lost the Floor opening");
            helper.assertTrue(scan.floor().cellAt(opening.below()).isEmpty(),
                    "short ladder exit created a second Floor cell below the opening");
            helper.assertTrue(scan.floor().interactionCellAt(
                            opening.getX(), opening.getY() - 1, opening.getZ()).isPresent(),
                    "air immediately above the short ladder lost interaction ownership");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_short_ladder_repair", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void shortLadderExitRepairsMissingPersistedOwnership(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 6, 4));
        buildClosedRoom(helper, roomMin, 3, 4);
        BlockPos opening = roomMin.south();
        prepareShortLadderOpening(helper, opening);
        Set<FloorGeometry.Cell> oldCells = new HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 4; z++) {
                BlockPos feet = roomMin.offset(x, 0, z);
                if (!feet.equals(opening)) oldCells.add(new FloorGeometry.Cell(feet, roomMin.getY() + 2));
            }
        }
        StructureFloor oldFloor = new StructureFloor(0, 0, new FloorGeometry(oldCells, Map.of()));
        Structure structure = new Structure(10, roomMin, List.of(oldFloor));
        Building room = new Building(roomMin);
        room.setId(100);
        room.setStructureId(10);
        room.setFloorId(0);
        room.setGeometry(roomMin, roomMin.offset(2, 2, 3), oldCells.stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);
        Village reloaded = new Village(village.save(), helper.getLevel());

        for (BlockPos source : List.of(opening.below(), opening)) {
            RoomWorkflow.Plan plan = RoomWorkflow.plan(reloaded, helper.getLevel(), source);
            helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                    "short ladder exit offered " + plan.mode() + " instead of repairing its registered Room");
            helper.assertTrue(plan.currentRoom().orElseThrow().getId() == 100,
                    "short ladder exit selected another Room");
            RoomWorkflow.RoomUpdate update = new RoomWorkflow(new VillageManager(helper.getLevel()), helper.getLevel())
                    .analyzeRegisteredRoomUpdate(reloaded, 100, source);
            helper.assertTrue(update.result() == Building.validationResult.SUCCESS,
                    "short ladder exit update failed: " + update.result());
            helper.assertTrue(update.refreshedStructure().getFloor(0).orElseThrow().geometry()
                            .cellAt(opening).isPresent(),
                    "Room update did not restore the short ladder opening");
            Village repaired = new Village(1, helper.getLevel());
            repaired.registerStructure(update.refreshedStructure(), update.replacementRoom());
            RoomWorkflow.Plan persistedPlan = RoomWorkflow.plan(
                    new Village(repaired.save(), helper.getLevel()), null, source);
            helper.assertTrue(persistedPlan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                    "repaired short ladder opening required a live-world fallback after save/load");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_short_ladder_invalid_gap", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void airHolesRequireAnUnobstructedShortLadderExit(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 6, 4));
        buildClosedRoom(helper, roomMin, 3, 4);
        BlockPos opening = roomMin.south();
        var level = helper.getLevel();
        for (int depth = 1; depth <= 4; depth++) {
            level.setBlock(opening.below(depth), Blocks.AIR.defaultBlockState(), 3);
        }
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.EAST);
        level.setBlock(opening.below(2).west(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(opening.below(3).west(), Blocks.STONE.defaultBlockState(), 3);
        for (BlockState gap : List.of(Blocks.AIR.defaultBlockState(), Blocks.WATER.defaultBlockState())) {
            level.setBlock(opening.below(), gap, 3);
            level.setBlock(opening.below(2), gap.isAir() ? Blocks.AIR.defaultBlockState() : ladder, 3);
            level.setBlock(opening.below(3), gap.isAir() ? ladder : Blocks.AIR.defaultBlockState(), 3);
            SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, roomMin.east(), 128, 16);
            helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                    "invalid ladder-gap fixture lost its remaining Room: " + scan.result());
            helper.assertTrue(scan.floor().cellAt(opening).isEmpty(),
                    "air hole with a distant ladder or fluid gap became a Floor cell");
        }
        helper.succeed();
    }

    private static void prepareShortLadderOpening(GameTestHelper helper, BlockPos opening) {
        var level = helper.getLevel();
        level.setBlock(opening.below(), Blocks.AIR.defaultBlockState(), 3);
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.EAST);
        for (int depth = 2; depth <= 3; depth++) {
            level.setBlock(opening.below(depth).west(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(opening.below(depth), ladder, 3);
        }
    }

    @GameTest(batch = "mca_floor_trapdoor_top_exit_recovery", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void ladderConnectedTrapdoorTopExitRepairsMissingPersistedOwnership(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 3, 4);
        BlockPos exit = roomMin.offset(0, 0, 1);
        BlockPos seed = exit.south();
        var level = helper.getLevel();
        level.setBlock(exit.below(), Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);
        helper.assertTrue(!StructureConnector.isVerticalTopExit(level, exit),
                "standalone trapdoor was treated as a ladder-connected top exit");
        level.setBlock(exit.below(2), Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.EAST), 3);

        for (boolean open : List.of(false, true)) {
            level.setBlock(exit.below(), Blocks.OAK_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN, open), 3);
            helper.assertTrue(StructureConnector.isVertical(level, exit.below()),
                    "ladder-connected " + (open ? "open" : "closed") + " trapdoor was not a vertical connector");
            helper.assertTrue(StructureConnector.isVerticalTopExit(level, exit),
                    "ladder-connected " + (open ? "open" : "closed") + " trapdoor lost its top exit");

            SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, seed, 128, 16);
            helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                    "connected trapdoor fixture scan failed: " + scan.result());
            helper.assertTrue(scan.floor().cellAt(exit).isPresent(),
                    "connected trapdoor opening was not retained on the enclosed Floor");
            Set<FloorGeometry.Cell> oldCells = scan.floor().cells().stream()
                    .filter(cell -> !cell.feet().equals(exit)).collect(Collectors.toSet());
            Structure structure = new Structure(10, seed,
                    List.of(new StructureFloor(0, 0, new FloorGeometry(oldCells, Map.of()))));
            Building room = new Building(seed);
            room.setId(100);
            room.setStructureId(10);
            room.setFloorId(0);
            room.setGeometry(scan.min(), scan.max(), oldCells.stream()
                    .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
            Village village = new Village(1, level);
            village.registerStructure(structure, room);

            RoomWorkflow.Plan plan = RoomWorkflow.plan(village, level, exit);
            helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                    (open ? "open" : "closed") + " trapdoor opening offered " + plan.mode());
            helper.assertTrue(plan.currentRoom().orElseThrow() == room,
                    "connected trapdoor opening selected a different Room");
            RoomWorkflow.RoomUpdate update = new RoomWorkflow(new VillageManager(level), level)
                    .analyzeRegisteredRoomUpdate(village, room.getId(), exit);
            helper.assertTrue(update.result() == Building.validationResult.SUCCESS,
                    "connected trapdoor recovery failed: " + update.result());
            helper.assertTrue(update.refreshedStructure().getFloor(0).orElseThrow()
                            .geometry().cellAt(exit).isPresent(),
                    "connected trapdoor repair did not restore Floor ownership");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_trapdoor_top_exit_boundary", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void connectedTrapdoorExitDoesNotRecoverRoomAcrossDoor(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(4, 2, 4));
        buildClosedRoom(helper, roomMin, 5, 3);
        var level = helper.getLevel();
        for (int z = 0; z < 3; z++) {
            BlockPos wall = roomMin.offset(2, 0, z);
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
        }
        BlockPos doorway = roomMin.offset(2, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        setDoorOpen(helper, doorway, true);

        BlockPos exit = doorway.east();
        level.setBlock(exit.below(), Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);
        level.setBlock(exit.below(2), Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.WEST), 3);
        helper.assertTrue(StructureConnector.isVerticalTopExit(level, exit),
                "boundary fixture did not have a valid trapdoor top exit");
        BlockPos westSeed = doorway.west();
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(level, westSeed, 128, 16);
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS
                        && scan.floor().cellAt(exit).isPresent(),
                "boundary fixture did not discover the connected trapdoor exit");
        List<RoomPartitioner.Component> components = StructureScanner.components(level, scan);
        helper.assertTrue(components.size() == 2,
                "door did not separate trapdoor opening from registered Room");
        RoomPartitioner.Component west = components.stream()
                .filter(component -> component.contains(westSeed)).findFirst().orElseThrow();
        RoomPartitioner.Component east = components.stream()
                .filter(component -> component.contains(exit)).findFirst().orElseThrow();
        helper.assertTrue(west != east, "trapdoor exit joined the wrong Room component");

        Set<FloorGeometry.Cell> oldCells = scan.floor().cells().stream()
                .filter(cell -> !cell.feet().equals(exit)).collect(Collectors.toSet());
        Structure structure = new Structure(10, westSeed,
                List.of(new StructureFloor(0, 0, new FloorGeometry(oldCells, Map.of()))));
        Building westRoom = new Building(westSeed);
        westRoom.setId(100);
        westRoom.setStructureId(10);
        westRoom.setFloorId(0);
        westRoom.setGeometry(scan.min(), scan.max(), west.floorCells());
        Village village = new Village(1, level);
        village.registerStructure(structure, westRoom);

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, level, exit);
        helper.assertTrue(plan.mode() != Village.RoomScanMode.UPDATE_ROOM,
                "connected trapdoor exit claimed the registered Room across a door");
        helper.assertTrue(plan.currentRoom().orElse(null) != westRoom,
                "connected trapdoor exit recovered a Room from the wrong component");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_trapdoor_half_owner", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 180)
    public static void trapdoorMountingHalfOwnsCorrespondingVerticalRoom(GameTestHelper helper) {
        BlockPos lowerMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos upperMin = lowerMin.above(3);
        buildClosedRoom(helper, lowerMin, 5, 4);
        buildClosedRoom(helper, upperMin, 5, 4);
        BlockPos trapdoor = upperMin.offset(2, -1, 2);
        BlockPos lowerSeed = lowerMin.offset(1, 0, 1);
        BlockPos upperSeed = upperMin.offset(1, 0, 1);
        var level = helper.getLevel();
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.WEST);
        level.setBlock(trapdoor.below(), ladder, 3);
        level.setBlock(trapdoor.below(2), ladder, 3);

        for (net.minecraft.world.level.block.state.properties.Half half :
                List.of(net.minecraft.world.level.block.state.properties.Half.TOP,
                        net.minecraft.world.level.block.state.properties.Half.BOTTOM)) {
            for (Direction facing : List.of(Direction.NORTH, Direction.SOUTH)) {
                level.setBlock(trapdoor, Blocks.OAK_TRAPDOOR.defaultBlockState()
                        .setValue(TrapDoorBlock.HALF, half)
                        .setValue(TrapDoorBlock.FACING, facing)
                        .setValue(TrapDoorBlock.OPEN, facing == Direction.SOUTH), 3);
                SelectedFloorScanner.Result lowerScan = SelectedFloorScanner.scan(level, lowerSeed, 256, 16);
                SelectedFloorScanner.Result upperScan = SelectedFloorScanner.scan(level, upperSeed, 256, 16);
                helper.assertTrue(lowerScan.result() == Building.validationResult.SUCCESS
                                && upperScan.result() == Building.validationResult.SUCCESS,
                        "stacked trapdoor fixture scan failed: lower=" + lowerScan.result()
                                + " upper=" + upperScan.result());
                Structure structure = new Structure(10, lowerSeed, List.of(
                        new StructureFloor(0, -1, lowerScan.floor()),
                        new StructureFloor(1, 0, upperScan.floor())));
                Building lower = new Building(lowerSeed);
                lower.setId(100);
                lower.setStructureId(10);
                lower.setFloorId(0);
                lower.setGeometry(lowerScan.min(), lowerScan.max(), lowerScan.floor().cells().stream()
                        .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
                Building upper = new Building(upperSeed);
                upper.setId(101);
                upper.setStructureId(10);
                upper.setFloorId(1);
                upper.setGeometry(upperScan.min(), upperScan.max(), upperScan.floor().cells().stream()
                        .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()));
                Village village = new Village(1, level);
                village.registerStructure(structure, lower);
                village.registerRoom(upper);

                Building expected = half == net.minecraft.world.level.block.state.properties.Half.TOP
                        ? upper : lower;
                RoomWorkflow.Plan plan = RoomWorkflow.plan(village, level, trapdoor);
                helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM
                                && plan.currentRoom().orElse(null) == expected,
                        half + "-mounted " + facing + " trapdoor selected " + plan.mode()
                                + " / room=" + plan.currentRoom().map(Building::getId).orElse(-1)
                                + " instead of room=" + expected.getId());

                Village oppositeOnly = new Village(2, level);
                oppositeOnly.registerStructure(structure,
                        half == net.minecraft.world.level.block.state.properties.Half.TOP ? lower : upper);
                helper.assertTrue(oppositeOnly.resolveInteractionPosition(trapdoor).isEmpty(),
                        half + "-mounted trapdoor claimed the opposite Room when its owner is unregistered");
                helper.assertTrue(oppositeOnly.findInteractionRoomAt(trapdoor).isEmpty(),
                        half + "-mounted trapdoor command lookup claimed the opposite Room");
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_standalone_trapdoor_half_owner", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void standaloneTrapdoorBetweenFloorsUsesItsMountingHalf(GameTestHelper helper) {
        BlockPos lowerMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos upperMin = lowerMin.above(3);
        buildClosedRoom(helper, lowerMin, 4, 4);
        buildClosedRoom(helper, upperMin, 4, 4);
        BlockPos trapdoor = upperMin.offset(2, -1, 2);
        BlockPos lowerSeed = lowerMin.offset(1, 0, 1);
        BlockPos upperSeed = upperMin.offset(1, 0, 1);
        FloorGeometry lowerGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(lowerSeed, lowerMin.getY() + 2),
                new FloorGeometry.Cell(trapdoor.below(2), lowerMin.getY() + 3)), Map.of());
        FloorGeometry upperGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(upperSeed, upperMin.getY() + 2),
                new FloorGeometry.Cell(trapdoor.above(), upperMin.getY() + 2)), Map.of());
        Structure structure = new Structure(10, lowerSeed, List.of(
                new StructureFloor(0, -1, lowerGeometry),
                new StructureFloor(1, 0, upperGeometry)));
        Building lower = new Building(lowerSeed);
        lower.setId(100);
        lower.setStructureId(10);
        lower.setFloorId(0);
        FloorGeometry.Bounds lowerBounds = FloorGeometry.bounds(lowerGeometry.cells(), 0);
        lower.setGeometry(lowerBounds.min(), lowerBounds.max(),
                Set.of(lowerSeed, trapdoor.below(2)));
        Building upper = new Building(upperSeed);
        upper.setId(101);
        upper.setStructureId(10);
        upper.setFloorId(1);
        FloorGeometry.Bounds upperBounds = FloorGeometry.bounds(upperGeometry.cells(), 0);
        upper.setGeometry(upperBounds.min(), upperBounds.max(),
                Set.of(upperSeed, trapdoor.above()));
        var level = helper.getLevel();

        for (net.minecraft.world.level.block.state.properties.Half half :
                List.of(net.minecraft.world.level.block.state.properties.Half.TOP,
                        net.minecraft.world.level.block.state.properties.Half.BOTTOM)) {
            level.setBlock(trapdoor, Blocks.OAK_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.HALF, half), 3);
            Village village = new Village(1, level);
            village.registerStructure(structure, lower);
            village.registerRoom(upper);
            Building expected = half == net.minecraft.world.level.block.state.properties.Half.TOP
                    ? upper : lower;
            RoomWorkflow.Plan plan = RoomWorkflow.plan(village, level, trapdoor);
            helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM
                            && plan.currentRoom().orElse(null) == expected,
                    "standalone " + half + " trapdoor selected " + plan.mode()
                            + " instead of room " + expected.getId());

            Village oppositeOnly = new Village(2, level);
            oppositeOnly.registerStructure(structure, expected == upper ? lower : upper);
            helper.assertTrue(oppositeOnly.resolveInteractionPosition(trapdoor)
                            .map(resolved -> resolved.position().room()).orElse(null) == null,
                    "standalone " + half + " trapdoor claimed an opposite-side Room");
            helper.assertTrue(oppositeOnly.findInteractionRoomAt(trapdoor).isEmpty(),
                    "standalone " + half + " trapdoor command lookup claimed an opposite-side Room");

            if (half == net.minecraft.world.level.block.state.properties.Half.TOP) {
                Structure overlappingStructure = new Structure(11, upperSeed, List.of(
                        new StructureFloor(0, -1, lowerGeometry),
                        new StructureFloor(1, 0, upperGeometry)));
                Building overlappingUpper = new Building(upperSeed);
                overlappingUpper.setId(102);
                overlappingUpper.setStructureId(11);
                overlappingUpper.setFloorId(1);
                overlappingUpper.setGeometry(upperBounds.min(), upperBounds.max(),
                        Set.of(upperSeed, trapdoor.above()));
                Village overlapping = new Village(3, level);
                overlapping.registerStructure(structure, lower);
                overlapping.registerRoom(upper);
                overlapping.registerStructure(overlappingStructure, overlappingUpper);
                helper.assertTrue(overlapping.resolveInteractionPosition(trapdoor).isEmpty(),
                        "overlapping Structures supplied two registered Rooms on the trapdoor's owning side");
                helper.assertTrue(overlapping.findInteractionRoomAt(trapdoor).isEmpty(),
                        "trapdoor command lookup picked one of two overlapping Rooms");
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_trapdoor_half_boundary", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void trapdoorCannotBorrowRegisteredRoomAcrossDoorOnItsOwningSide(GameTestHelper helper) {
        BlockPos lowerMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos upperMin = lowerMin.above(3);
        buildClosedRoom(helper, lowerMin, 5, 3);
        buildClosedRoom(helper, upperMin, 5, 3);
        var level = helper.getLevel();
        for (int z = 0; z < 3; z++) {
            BlockPos wall = lowerMin.offset(2, 0, z);
            level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
        }
        BlockPos door = lowerMin.offset(2, 0, 1);
        placeDoor(helper, door, Direction.WEST);
        setDoorOpen(helper, door, true);

        BlockPos trapdoor = lowerMin.offset(3, 2, 1);
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.WEST);
        level.setBlock(trapdoor.below(), ladder, 3);
        level.setBlock(trapdoor.below(2), ladder, 3);
        level.setBlock(trapdoor, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM), 3);

        BlockPos westSeed = door.west();
        BlockPos eastSeed = door.east().south();
        BlockPos upperSeed = upperMin.offset(1, 0, 1);
        helper.assertTrue(StructureConnector.ownerSide(level.getBlockState(door)) == Direction.WEST,
                "west-facing door did not assign its own side");

        int lowerCeiling = lowerMin.getY() + 2;
        FloorGeometry lowerGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(westSeed, lowerCeiling),
                new FloorGeometry.Cell(door, lowerCeiling),
                new FloorGeometry.Cell(door.east().north(), lowerCeiling),
                new FloorGeometry.Cell(eastSeed, lowerCeiling),
                new FloorGeometry.Cell(door.east().east(), lowerCeiling)), List.of(
                new FloorConnector.Marker(door, FloorConnector.Type.DOOR),
                new FloorConnector.Marker(trapdoor.below(), FloorConnector.Type.LADDER, westSeed),
                new FloorConnector.Marker(trapdoor.below(), FloorConnector.Type.LADDER, eastSeed)));
        int upperCeiling = upperMin.getY() + 2;
        FloorGeometry upperGeometry = new FloorGeometry(Set.of(
                new FloorGeometry.Cell(upperSeed, upperCeiling),
                new FloorGeometry.Cell(trapdoor.above(), upperCeiling)), Map.of());

        Structure structure = new Structure(10, westSeed, List.of(
                new StructureFloor(0, -1, lowerGeometry),
                new StructureFloor(1, 0, upperGeometry)));
        Building westRoom = new Building(westSeed);
        westRoom.setId(100);
        westRoom.setStructureId(10);
        westRoom.setFloorId(0);
        FloorGeometry.Bounds lowerBounds = FloorGeometry.bounds(lowerGeometry.cells(), 0);
        westRoom.setGeometry(lowerBounds.min(), lowerBounds.max(), Set.of(westSeed, door));
        Building upperRoom = new Building(upperSeed);
        upperRoom.setId(101);
        upperRoom.setStructureId(10);
        upperRoom.setFloorId(1);
        FloorGeometry.Bounds upperBounds = FloorGeometry.bounds(upperGeometry.cells(), 0);
        upperRoom.setGeometry(upperBounds.min(), upperBounds.max(), Set.of(upperSeed, trapdoor.above()));
        Village village = new Village(1, level);
        village.registerStructure(structure, westRoom);
        village.registerRoom(upperRoom);

        helper.assertTrue(village.resolveInteractionPosition(trapdoor).isEmpty(),
                "lower-mounted trapdoor borrowed registered west Room across the door");
        helper.assertTrue(village.findInteractionRoomAt(trapdoor).isEmpty(),
                "lower-mounted trapdoor command lookup borrowed registered west Room across the door");

        Building eastRoom = new Building(eastSeed);
        eastRoom.setId(102);
        eastRoom.setStructureId(10);
        eastRoom.setFloorId(0);
        eastRoom.setGeometry(lowerBounds.min(), lowerBounds.max(),
                Set.of(door.east().north(), eastSeed, door.east().east()));
        village.registerRoom(eastRoom);
        helper.assertTrue(village.resolveInteractionPosition(trapdoor).isEmpty(),
                "lower-mounted trapdoor selected one of two registered Rooms on its owning side");
        helper.assertTrue(village.findInteractionRoomAt(trapdoor).isEmpty(),
                "lower-mounted trapdoor command lookup selected an ambiguous Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_ladder_top_exit_ownership", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void ladderTopExitStaysOnUpperStorey(GameTestHelper helper) {
        BlockPos lowerMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos upperMin = lowerMin.above(3);
        buildClosedRoom(helper, lowerMin, 5, 4);
        buildClosedRoom(helper, upperMin, 5, 4);

        BlockPos topExit = upperMin.offset(2, -1, 2);
        BlockPos lowerLadder = topExit.below(2);
        BlockState ladder = Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING, Direction.WEST);
        helper.getLevel().setBlock(lowerLadder, ladder, 3);
        helper.getLevel().setBlock(lowerLadder.above(), ladder, 3);
        helper.getLevel().setBlock(topExit, Blocks.AIR.defaultBlockState(), 3);

        BlockPos upperSeed = upperMin.offset(1, 0, 1);
        SelectedFloorScanner.Result upperScan = SelectedFloorScanner.scan(
                helper.getLevel(), upperSeed, 256, 16);
        helper.assertTrue(upperScan.result() == Building.validationResult.SUCCESS,
                "upper ladder storey scan failed: " + upperScan.result());
        helper.assertTrue(upperScan.floor().cellAt(topExit).isEmpty(),
                "unsupported ladder top exit became ordinary Floor geometry");
        helper.assertTrue(upperScan.floor().cellAt(topExit.above()).isPresent()
                        && upperScan.floor().anchorY() == upperMin.getY(),
                "short ladder opening did not belong to the upper Floor's feet plane");
        helper.assertTrue(SelectedFloorScanner.inspectSurfaceCell(
                        helper.getLevel(), topExit, new FloorCeilingResolver(helper.getLevel())).isEmpty(),
                "ladder top exit was treated as physically supported instead of semantic Floor membership");

        StructureFloor persistedFloor = new StructureFloor(0, 0, upperScan.floor());
        Structure structure = new Structure(10, upperSeed, List.of(persistedFloor));
        structure.setLogicalBuildingId(10);
        Building room = new Building(upperSeed);
        room.setId(100);
        room.setStructureId(10);
        room.setFloorId(0);
        Set<BlockPos> roomCells = upperScan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        room.setGeometry(upperScan.min(), upperScan.max(), roomCells);
        Village village = new Village(1, helper.getLevel());
        village.registerStructure(structure, room);

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), topExit);
        helper.assertTrue(plan.mode() == Village.RoomScanMode.UPDATE_ROOM,
                "upper ladder top exit was redirected to " + plan.mode());
        helper.assertTrue(plan.currentRoom().orElseThrow().getId() == room.getId(),
                "upper ladder top exit did not resolve its existing Room");
        helper.assertTrue(plan.targetStructureId() == structure.getId()
                        && plan.targetFloorId() == persistedFloor.id(),
                "upper ladder top exit did not stay on the registered upper Floor");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_external_basement", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void externalBasementDoorAttachesToOverlappingBuilding(GameTestHelper helper) {
        BlockPos basementMin = helper.absolutePos(new BlockPos(6, 2, 6));
        BlockPos groundMin = basementMin.above(4);
        buildClosedRoom(helper, basementMin, 4, 4);
        buildClosedRoom(helper, groundMin, 4, 4);

        BlockPos door = basementMin.west().offset(0, 0, 1);
        placeDoor(helper, door, Direction.WEST);

        BlockPos source = door.west();
        helper.getLevel().setBlock(source.below(), Blocks.STONE.defaultBlockState(), 3);

        BlockPos groundSeed = groundMin.offset(1, 0, 1);
        SelectedFloorScanner.Result groundScan = SelectedFloorScanner.scan(
                helper.getLevel(), groundSeed, 256, 16);
        helper.assertTrue(groundScan.result() == Building.validationResult.SUCCESS,
                "ground floor scan failed: " + groundScan.result());

        StructureFloor groundFloor = new StructureFloor(0, 0, groundScan.floor());
        Structure groundStructure = new Structure(10, groundSeed, List.of(groundFloor));
        Building groundRoom = new Building(groundSeed);
        groundRoom.setId(100);
        groundRoom.setStructureId(10);
        groundRoom.setFloorId(0);
        groundRoom.setGeometry(groundSeed, groundSeed, Set.of(groundSeed));

        Village village = new Village(1, helper.getLevel());
        village.registerStructure(groundStructure, groundRoom);

        RoomWorkflow.Plan plan = RoomWorkflow.plan(village, helper.getLevel(), source);
        helper.assertTrue(plan.mode() == Village.RoomScanMode.ADD_ATTACHMENT,
                "external basement planned as " + plan.mode());
        helper.assertTrue(plan.targetBuildingId() == 10,
                "external basement targeted building " + plan.targetBuildingId());
        helper.assertTrue(plan.prospectiveFloorNumber() == -1,
                "external basement floor number was " + plan.prospectiveFloorNumber());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_generic_add_attachment", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void genericAddBuildingActionDiscoversBasementAttachment(GameTestHelper helper) {
        BlockPos basementMin = helper.absolutePos(new BlockPos(6, 2, 6));
        BlockPos groundMin = basementMin.above(4);
        buildClosedRoom(helper, basementMin, 4, 4);
        buildClosedRoom(helper, groundMin, 4, 4);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos groundSeed = groundMin.offset(1, 0, 1);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(groundSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(initialScan, initialType).status() == RoomWorkflow.Status.COMMITTED,
                "initial ground room was not committed");

        Village village = manager.findNearestVillage(groundSeed, Village.MERGE_MARGIN).orElseThrow();
        int expectedBuildingId = village.getStructures().values().stream()
                .findFirst().orElseThrow().getLogicalBuildingId();
        BlockPos basementSeed = basementMin.offset(1, 0, 1);

        RoomWorkflow.Outcome outcome = workflow.addBuilding(basementSeed, null);

        helper.assertTrue(outcome.expectedTargetId() == expectedBuildingId,
                "generic add targeted " + outcome.expectedTargetId() + " instead of building " + expectedBuildingId);
        helper.assertTrue(outcome.prospectiveFloorNumber() == -1,
                "generic add did not preserve the basement floor number: " + outcome.prospectiveFloorNumber());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_uneven_cave", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void unevenCaveRemainsOneStoreyAcrossThreeIntegerHeights(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildUnevenRoofedPassage(helper, origin);

        BlockPos low = origin;
        BlockPos middle = origin.offset(2, 1, 0);
        BlockPos high = origin.offset(4, 2, 0);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), low, 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "uneven cave scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(low).isPresent(), "low cave cell was lost");
        helper.assertTrue(scan.floor().cellAt(middle).isPresent(), "middle cave cell was lost");
        helper.assertTrue(scan.floor().cellAt(high).isPresent(), "high cave cell was lost");
        helper.assertTrue(RoomPartitioner.partition(scan.floor(), scan.transitions()).size() == 1,
                "uneven cave split into multiple Room components");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_uneven_source_independent", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void unevenCaveScanDoesNotDependOnSelectedHeight(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildUnevenRoofedPassage(helper, origin);

        BlockPos low = origin;
        BlockPos middle = origin.offset(2, 1, 0);
        BlockPos high = origin.offset(5, 2, 0);
        SelectedFloorScanner.Result lowScan = SelectedFloorScanner.scan(helper.getLevel(), low, 128, 16);
        SelectedFloorScanner.Result middleScan = SelectedFloorScanner.scan(helper.getLevel(), middle, 128, 16);
        SelectedFloorScanner.Result highScan = SelectedFloorScanner.scan(helper.getLevel(), high, 128, 16);

        helper.assertTrue(lowScan.result() == Building.validationResult.SUCCESS,
                "low uneven scan failed: " + lowScan.result());
        helper.assertTrue(middleScan.result() == Building.validationResult.SUCCESS,
                "middle uneven scan failed: " + middleScan.result());
        helper.assertTrue(highScan.result() == Building.validationResult.SUCCESS,
                "high uneven scan failed: " + highScan.result());

        Set<BlockPos> expected = Set.of(
                origin,
                origin.offset(1, 0, 0),
                origin.offset(2, 1, 0),
                origin.offset(3, 1, 0),
                origin.offset(4, 2, 0),
                origin.offset(5, 2, 0));
        Set<BlockPos> lowCells = lowScan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        Set<BlockPos> middleCells = middleScan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        Set<BlockPos> highCells = highScan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        helper.assertTrue(lowCells.equals(expected),
                "low source discovered wrong uneven Floor membership: expected " + expected + " but got " + lowCells);
        helper.assertTrue(middleCells.equals(expected),
                "middle source changed uneven Floor membership: expected " + expected + " but got " + middleCells);
        helper.assertTrue(highCells.equals(expected),
                "high source changed uneven Floor membership: expected " + expected + " but got " + highCells);
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_uneven_plateau_width", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void widerHighPlateauDoesNotBecomeAnotherStorey(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildUnevenRoofedPassage(helper, origin);
        var original = SelectedFloorScanner.scan(helper.getLevel(), origin, 128, 16);
        helper.assertTrue(original.result() == Building.validationResult.SUCCESS,
                "original plateau scan failed: " + original.result());
        Structure structure = new Structure(51, origin,
                List.of(new StructureFloor(0, 2, original.anchorY(), original.floor())));
        buildUnevenRoofedPassage(helper, origin, new int[]{0, 0, 1, 1, 2, 2, 2});

        BlockPos low = origin;
        BlockPos high = origin.offset(6, 2, 0);
        SelectedFloorScanner.Result lowScan = SelectedFloorScanner.scan(helper.getLevel(), low, 128, 16);
        SelectedFloorScanner.Result highScan = SelectedFloorScanner.scan(helper.getLevel(), high, 128, 16);

        helper.assertTrue(lowScan.result() == Building.validationResult.SUCCESS,
                "wide-plateau low scan failed: " + lowScan.result());
        helper.assertTrue(highScan.result() == Building.validationResult.SUCCESS,
                "wide-plateau high scan failed: " + highScan.result());
        Set<BlockPos> expected = Set.of(
                origin,
                origin.offset(1, 0, 0),
                origin.offset(2, 1, 0),
                origin.offset(3, 1, 0),
                origin.offset(4, 2, 0),
                origin.offset(5, 2, 0),
                origin.offset(6, 2, 0));
        Set<BlockPos> lowCells = lowScan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        Set<BlockPos> highCells = highScan.floor().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        helper.assertTrue(lowCells.equals(expected),
                "wide-plateau low source discovered wrong Floor membership");
        helper.assertTrue(highCells.equals(expected),
                "high plateau source discovered wrong Floor membership");
        helper.assertTrue(lowScan.anchorY() == highScan.anchorY(),
                "wide plateau changed semantic anchor by scan source: low=" + lowScan.anchorY()
                        + " high=" + highScan.anchorY());
        helper.assertTrue(structure.replaceFloorGeometry(0, lowScan.floor()),
                "widened plateau could not refresh its existing Floor");
        StructureFloor reloaded = new Structure(structure.save()).getFloor(0).orElseThrow();
        helper.assertTrue(reloaded.anchorY() == origin.getY() && reloaded.floorNumber() == 2
                        && reloaded.geometry().sameExactGeometry(lowScan.floor()),
                "widening and reloading the plateau changed its storey identity or lost new geometry");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_uneven_exterior", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void highSourceStillFindsExteriorThroughUnevenDescent(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(40, 8, 40));
        buildUnevenRoofedPassage(helper, origin);
        // Keep this an unframed exposure guard, beyond the small-opening height bound.
        int[] heights = {0, 0, 1, 1, 2, 2};
        for (int x = 0; x < heights.length; x++) {
            BlockPos feet = origin.offset(x, heights[x], 0);
            for (int dy = 2; dy < 5; dy++) {
                helper.getLevel().setBlock(feet.above(dy), Blocks.AIR.defaultBlockState(), 2);
                helper.getLevel().setBlock(feet.north().above(dy), Blocks.STONE.defaultBlockState(), 2);
                helper.getLevel().setBlock(feet.south().above(dy), Blocks.STONE.defaultBlockState(), 2);
            }
            helper.getLevel().setBlock(feet.above(5), Blocks.STONE.defaultBlockState(), 2);
        }
        BlockPos exterior = origin.west();
        helper.getLevel().setBlock(exterior.below(), Blocks.STONE.defaultBlockState(), 3);
        helper.getLevel().setBlock(exterior, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(exterior.above(), Blocks.AIR.defaultBlockState(), 3);
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-12, -1, -12), origin.offset(-1, -1, 12))) {
            helper.getLevel().setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }

        BlockPos high = origin.offset(5, 2, 0);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), high, 128, 16);

        helper.assertTrue(scan.result() == Building.validationResult.NOT_IN_BUILDING,
                "high source ignored exterior reachable through uneven descent: " + scan.result());
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_single_sided_door", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void singleSidedDoorCellBelongsToItsOnlyRoom(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos doorway = roomMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);

        BlockPos interior = doorway.west();
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), interior, 128, 16);
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "single-sided doorway scan failed: " + scan.result());
        List<RoomPartitioner.Component> rooms = StructureScanner.components(helper.getLevel(), scan);
        helper.assertTrue(rooms.size() == 1,
                "single-sided doorway created a separate Room component");
        helper.assertTrue(rooms.getFirst().contains(doorway),
                "single-sided doorway cell did not join its only adjacent Room");
        helper.succeed();
    }

    /** Stair roofs must not join covered exterior ground to the interior floor. */
    @GameTest(batch = "mca_shelter_floor_probe", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void bedAnchoredStairRoofRoomExcludesCoveredDoorstep(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos doorway = roomMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        BlockPos foot = roomMin.offset(1, 0, 2);
        placeBed(helper, foot, Direction.EAST);
        BlockPos head = foot.east();
        BlockPos outside = doorway.east();
        buildOpenCanopy(helper, outside, 4);
        var roof = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST);
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                helper.getLevel().setBlock(roomMin.offset(x, 2, z), roof, 3);
            }
            helper.getLevel().setBlock(outside.offset(x, 2, 0), roof, 3);
        }
        helper.runAfterDelay(10, () -> {
            for (boolean open : new boolean[]{false, true}) {
                setDoorOpen(helper, doorway, open);
                for (BlockPos source : List.of(head, roomMin, roomMin.offset(3, 0, 3))) {
                    SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), source, 128, 16);
                    List<RoomPartitioner.Component> components = StructureScanner.components(helper.getLevel(), scan);
                    RoomPartitioner.Component room = scan.floor() == null ? null
                            : RoomPartitioner.select(source, scan.floor(), components);
                    helper.assertTrue(scan.result() == Building.validationResult.SUCCESS && room != null,
                            "stair-roof room failed from " + source + " with open=" + open + ": " + scan.result());
                    helper.assertTrue(room.floorCells().contains(roomMin)
                                    && room.floorCells().contains(roomMin.offset(3, 0, 3)),
                            "bed anchor did not resolve the whole interior with open=" + open);
                    helper.assertTrue(!room.floorCells().contains(outside),
                            "stair-roof doorstep was accepted as interior with open=" + open);
                }
            }
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_bounded_exposed_floor", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void boundedExteriorDoesNotBecomeUnboundedGroundOrRooflessRoom(GameTestHelper helper) {
        var level = helper.getLevel();
        // Above the arena's barrier ceiling: it must not supply artificial roof evidence.
        BlockPos roomMin = helper.absolutePos(new BlockPos(40, 8, 40));
        try {
            buildClosedRoom(helper, roomMin, 4, 4);
            BlockPos opening = roomMin.offset(4, 0, 1);
            for (int z = 0; z < 3; z++) {
                level.setBlock(roomMin.offset(4, 0, z), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(roomMin.offset(4, 1, z), Blocks.AIR.defaultBlockState(), 2);
            }
            for (int x = 5; x <= 8; x++) {
                for (int z = 0; z <= 2; z++) {
                    level.setBlock(roomMin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
                }
            }
            BlockPos source = roomMin.offset(1, 0, 1);
            var bounded = SelectedFloorScanner.scan(level, source, 128, 16);
            helper.assertTrue(bounded.result() == Building.validationResult.SUCCESS,
                    "small bounded balcony invalidated the roofed room: " + bounded.result());
            helper.assertTrue(bounded.floor().cellAt(source).isPresent()
                            && bounded.floor().cellAt(opening.east()).isEmpty(),
                    "exterior geometry mismatch: source=" + bounded.floor().cellAt(source)
                            + " balcony=" + bounded.floor().cellAt(opening.east())
                            + " roof=" + new FloorCeilingResolver(level).ceilingY(opening.east()));

            for (BlockPos roof : BlockPos.betweenClosed(roomMin.offset(-1, 2, -1), roomMin.offset(4, 2, 4))) {
                level.setBlock(roof, Blocks.AIR.defaultBlockState(), 2);
            }
            helper.assertTrue(SelectedFloorScanner.scan(level, source, 128, 16).result()
                            == Building.validationResult.NOT_IN_BUILDING,
                    "the small platform qualified without any room roof");
            for (BlockPos roof : BlockPos.betweenClosed(roomMin.offset(-1, 2, -1), roomMin.offset(4, 2, 4))) {
                level.setBlock(roof, Blocks.STONE.defaultBlockState(), 2);
            }

            // The same opening now reaches broad supported terrain, not a finite balcony.
            for (BlockPos pos : BlockPos.betweenClosed(roomMin.offset(-18, -1, -18),
                    roomMin.offset(18, -1, 18))) {
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            helper.assertTrue(SelectedFloorScanner.scan(level, source, 128, 16).result()
                            == Building.validationResult.NOT_IN_BUILDING,
                    "doorless ground-level room swallowed the surrounding terrain");

            for (BlockPos roof : BlockPos.betweenClosed(roomMin.offset(-1, 2, -1), roomMin.offset(4, 2, 4))) {
                level.setBlock(roof, Blocks.AIR.defaultBlockState(), 2);
            }
            helper.assertTrue(SelectedFloorScanner.scan(level, source, 128, 16).result()
                            == Building.validationResult.NOT_IN_BUILDING,
                    "a roofless platform was accepted as a roofed room");
        } finally {
            for (BlockPos pos : BlockPos.betweenClosed(roomMin.offset(-18, -1, -18),
                    roomMin.offset(18, 2, 18))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_bounded_exterior_cap", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void exteriorAllowanceHasAnExactSurfaceBudget(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos roomMin = helper.absolutePos(new BlockPos(40, 8, 40));
        try {
            buildClosedRoom(helper, roomMin, 4, 4);
            BlockPos opening = roomMin.offset(4, 0, 1);
            for (int z = 0; z < 3; z++) {
                level.setBlock(roomMin.offset(4, 0, z), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(roomMin.offset(4, 1, z), Blocks.AIR.defaultBlockState(), 2);
            }
            for (BlockPos pos : BlockPos.betweenClosed(roomMin.offset(5, -1, -3), roomMin.offset(12, -1, 4))) {
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            BlockPos source = roomMin.offset(1, 0, 1);
            var withinBudget = SelectedFloorScanner.scan(level, source, 128, 32);
            helper.assertTrue(withinBudget.result() == Building.validationResult.SUCCESS,
                    "complete 64-cell exterior was rejected: " + withinBudget.result());
            level.setBlock(roomMin.offset(13, -1, 1), Blocks.STONE.defaultBlockState(), 2);
            var overBudget = SelectedFloorScanner.scan(level, source, 128, 32);
            helper.assertTrue(overBudget.result() != Building.validationResult.SUCCESS,
                    "65-cell exterior bypassed the exposed-surface budget");
        } finally {
            for (BlockPos pos : BlockPos.betweenClosed(roomMin.offset(-1, -1, -3), roomMin.offset(13, 2, 4))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_bounded_exterior_shared", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void twoRoomsWithOpenBalconiesKeepSourceIndependentFloorGeometry(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos first = helper.absolutePos(new BlockPos(40, 8, 40));
        BlockPos second = first.east(7);
        try {
            buildClosedRoom(helper, first, 4, 4);
            buildClosedRoom(helper, second, 4, 4);
            buildEnclosedCorridor(helper, first.offset(5, 0, 1), 1);
            BlockPos firstDoor = first.offset(4, 0, 1);
            BlockPos secondDoor = second.offset(-1, 0, 1);
            placeDoor(helper, firstDoor, Direction.WEST);
            placeDoor(helper, secondDoor, Direction.EAST);
            for (BlockPos opening : List.of(first.offset(1, 0, -1), second.offset(1, 0, 4))) {
                level.setBlock(opening, Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(opening.above(), Blocks.AIR.defaultBlockState(), 2);
            }
            for (int x = 0; x <= 2; x++) {
                for (int distance = 2; distance <= 4; distance++) {
                    level.setBlock(first.offset(x, -1, -distance), Blocks.STONE.defaultBlockState(), 2);
                    level.setBlock(second.offset(x, -1, distance + 3), Blocks.STONE.defaultBlockState(), 2);
                }
            }
            BlockPos firstSource = first.offset(1, 0, 1);
            BlockPos secondSource = second.offset(1, 0, 1);
            for (boolean open : List.of(false, true)) {
                setDoorOpen(helper, firstDoor, open);
                setDoorOpen(helper, secondDoor, open);
                var fromFirst = SelectedFloorScanner.scan(level, firstSource, 128, 32);
                var fromSecond = SelectedFloorScanner.scan(level, secondSource, 128, 32);
                helper.assertTrue(fromFirst.result() == Building.validationResult.SUCCESS
                                && fromSecond.result() == Building.validationResult.SUCCESS,
                        "finite balcony invalidated a door-separated room: "
                                + fromFirst.result() + "/" + fromSecond.result());
                helper.assertTrue(fromFirst.anchorY() == fromSecond.anchorY()
                                && fromFirst.floor().sameExactGeometry(fromSecond.floor()),
                        "selected room changed shared Floor geometry with doors open=" + open);
                var components = StructureScanner.components(level, fromFirst);
                var firstRoom = RoomPartitioner.select(firstSource, fromFirst.floor(), components);
                var secondRoom = RoomPartitioner.select(secondSource, fromFirst.floor(), components);
                helper.assertTrue(firstRoom != null && secondRoom != null && firstRoom != secondRoom,
                        "exterior allowance merged Rooms across a door");
                helper.assertTrue(fromFirst.floor().cellAt(first.offset(1, 0, -2)).isEmpty()
                                && fromFirst.floor().cellAt(second.offset(1, 0, 5)).isEmpty(),
                        "uncovered balconies acquired canonical room ceilings");
                // Each Room fits in 24 cells, but their shared Floor does not. Doors
                // must not restart the global canonical-cell budget for another Room.
                for (BlockPos source : List.of(firstSource, secondSource)) {
                    helper.assertTrue(SelectedFloorScanner.scan(level, source, 24, 32).result()
                                    == Building.validationResult.BLOCK_LIMIT,
                            "door-separated Rooms bypassed the shared Floor size limit");
                }
            }
        } finally {
            for (BlockPos pos : BlockPos.betweenClosed(first.offset(-1, -1, -4), first.offset(11, 2, 7))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_bounded_exterior_radius", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void exteriorProofCannotTreatSearchRadiusAsPhysicalEdge(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos roomMin = helper.absolutePos(new BlockPos(40, 8, 40));
        try {
            buildClosedRoom(helper, roomMin, 4, 4);
            BlockPos opening = roomMin.offset(4, 0, 1);
            for (int z = 0; z < 3; z++) {
                level.setBlock(roomMin.offset(4, 0, z), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(roomMin.offset(4, 1, z), Blocks.AIR.defaultBlockState(), 2);
            }
            // Fewer than 64 exposed cells are visible inside radius 12. The narrow strip
            // continues past that radius, so accepting its truncated prefix would be wrong.
            for (int x = 5; x <= 34; x++) {
                level.setBlock(roomMin.offset(x, -1, 1), Blocks.STONE.defaultBlockState(), 2);
            }
            var scan = SelectedFloorScanner.scan(level, roomMin.offset(1, 0, 1), 128, 12);
            helper.assertTrue(scan.result() != Building.validationResult.SUCCESS,
                    "radius-limited exterior prefix was mistaken for a small bounded area: " + scan.result());
        } finally {
            for (BlockPos pos : BlockPos.betweenClosed(roomMin.offset(-1, -1, -1), roomMin.offset(34, 2, 4))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_removed_balcony_door", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void registeredRoomCanRefreshAfterRemovingBalconyDoor(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos roomMin = helper.absolutePos(new BlockPos(40, 8, 40));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos doorway = roomMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        buildOpenCanopy(helper, doorway.east(), 4);
        BlockPos source = roomMin.offset(1, 0, 1);
        VillageManager manager = new VillageManager(level);
        RoomWorkflow workflow = new RoomWorkflow(manager, level);
        RoomWorkflow.Addition initial = workflow.analyzeBuildingAddition(source);
        helper.assertTrue(initial.result() == Building.validationResult.SUCCESS,
                "balcony-door room could not be scanned initially: " + initial.result());
        helper.assertTrue(workflow.commitAddition(initial,
                        initial.isAmbiguous() ? initial.matchingTypes().getFirst() : null).status()
                        == RoomWorkflow.Status.COMMITTED,
                "balcony-door room could not register initially");
        Village village = manager.findNearestVillage(source, Village.MERGE_MARGIN).orElseThrow();
        Building room = village.findInteractionRoomAt(source).orElseThrow();
        helper.assertTrue(workflow.analyzeRegisteredRoomUpdate(village, room.getId(), source).result()
                        == Building.validationResult.SUCCESS,
                "unchanged balcony-door room could not refresh");

        level.setBlock(doorway, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(doorway.above(), Blocks.AIR.defaultBlockState(), 2);
        helper.assertTrue(level.getBlockState(doorway).isAir()
                        && level.getBlockState(doorway.above()).isAir(),
                "fixture did not remove both balcony door halves");
        helper.assertTrue(RoomWorkflow.analyze(village, level, source).plan().mode()
                        == Village.RoomScanMode.UPDATE_ROOM,
                "saved room no longer supplies the Update Room preview");
        RoomWorkflow.Outcome update = workflow.scanRoom(source, room.getId(), null);
        helper.assertTrue(update.status() == RoomWorkflow.Status.COMMITTED
                        && update.result() == Building.validationResult.SUCCESS
                        && update.expectedTargetId() == room.getId(),
                "removing a balcony door prevented the ordinary room refresh: "
                        + update.status() + "/" + update.result());
        helper.assertTrue(village.findInteractionRoomAt(source).orElseThrow().getId() == room.getId(),
                "refresh changed the saved room identity");

        placeDoor(helper, doorway, Direction.WEST);
        helper.assertTrue(workflow.analyzeRegisteredRoomUpdate(village, room.getId(), source).result()
                        == Building.validationResult.SUCCESS,
                "restoring only the door did not restore the existing room update");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_roofed_exterior_door", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void boundedRoofedCanopyAcrossDoorSharesFloorNotRoom(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(40, 8, 40));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos doorway = roomMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        BlockPos bedFoot = roomMin.offset(1, 0, 2);
        placeBed(helper, bedFoot, Direction.EAST);

        BlockPos canopyStart = doorway.east();
        buildOpenCanopy(helper, canopyStart, 4);
        var level = helper.getLevel();
        BlockPos roomSeed = roomMin.offset(1, 0, 1);

        SelectedFloorScanner.Result fromRoom = SelectedFloorScanner.scan(level, roomSeed, 128, 16);
        SelectedFloorScanner.Result fromCanopy = SelectedFloorScanner.scan(level, canopyStart, 128, 16);
        FloorCeilingResolver ceilings = new FloorCeilingResolver(level);

        helper.assertTrue(fromRoom.result() == Building.validationResult.SUCCESS,
                "enclosed room with exterior canopy failed: " + fromRoom.result());
        helper.assertTrue(fromCanopy.result() == Building.validationResult.SUCCESS,
                "bounded roofed canopy was rejected: " + fromCanopy.result());
        helper.assertTrue(fromRoom.floor().sameExactGeometry(fromCanopy.floor())
                        && fromRoom.floor().cellAt(canopyStart).isPresent(),
                "bounded canopy changed shared Floor geometry by selected side of the door");
        helper.assertTrue(ceilings.ceilingY(canopyStart).isPresent(),
                "fixture canopy did not provide roof evidence");
        helper.assertTrue(ceilings.ceilingY(canopyStart.north()).isEmpty(),
                "fixture open side unexpectedly had roof evidence");

        List<RoomPartitioner.Component> components = StructureScanner.components(level, fromRoom);
        RoomPartitioner.Component selected = RoomPartitioner.select(roomSeed, fromRoom.floor(), components);
        helper.assertTrue(selected != null, "bedroom component was not selected after pruning exterior canopy");
        helper.assertTrue(!selected.contains(canopyStart),
                "bounded canopy crossed the door into the bedroom's Room component");
        RoomPoiEvidence.Index evidence = RoomPoiEvidence.index(components);
        boolean[] hasBedPoi = {false};
        evidence.forEachCandidate(selected, pos -> {
            if (pos.equals(bedFoot)) hasBedPoi[0] = true;
        });
        helper.assertTrue(hasBedPoi[0],
                "bed POI was lost after pruning exterior canopy");
        Building building = new Building(roomSeed);
        helper.assertTrue(building.applyRoomComponent(level, roomSeed, 128, evidence, selected)
                        == Building.validationResult.SUCCESS,
                "bedroom scan could not be applied");
        helper.assertTrue(building.getMatchingTypes().stream().anyMatch(type -> type.name().equals("house")),
                "bedroom no longer matched the house building type");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_disconnected_roof", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void disconnectedRoofDoesNotChangeHouseFloor(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos doorway = roomMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.WEST);
        BlockPos roomSeed = roomMin.offset(1, 0, 1);

        SelectedFloorScanner.Result isolated = SelectedFloorScanner.scan(
                helper.getLevel(), roomSeed, 128, 16);
        helper.assertTrue(isolated.result() == Building.validationResult.SUCCESS,
                "isolated house failed: " + isolated.result());
        Set<BlockPos> expected = isolated.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());

        buildOpenCanopy(helper, doorway.east(2), 3);
        SelectedFloorScanner.Result nearbyRoof = SelectedFloorScanner.scan(
                helper.getLevel(), roomSeed, 128, 16);
        helper.assertTrue(nearbyRoof.result() == Building.validationResult.SUCCESS,
                "nearby disconnected roof invalidated house: " + nearbyRoof.result());
        Set<BlockPos> actual = nearbyRoof.floor().cells().stream()
                .map(FloorGeometry.Cell::feet)
                .collect(Collectors.toSet());
        helper.assertTrue(actual.equals(expected),
                "disconnected roof changed Floor geometry: expected=" + expected + " actual=" + actual);
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_open_roof_bridge", templateNamespace = "mca",
            template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void openRoofBridgeDoesNotMergeTwoHouses(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(40, 8, 40));
        buildClosedRoom(helper, firstMin, 4, 4);
        BlockPos firstDoor = firstMin.offset(4, 0, 1);
        placeDoor(helper, firstDoor, Direction.WEST);

        BlockPos canopyStart = firstDoor.east();
        buildOpenCanopy(helper, canopyStart, 4);
        // This is broad exposed ground beneath a narrow roof, not a small balcony.
        for (BlockPos pos : BlockPos.betweenClosed(canopyStart.offset(0, -1, -10), canopyStart.offset(3, -1, 10))) {
            helper.getLevel().setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }

        BlockPos secondMin = canopyStart.offset(5, 0, -1);
        buildClosedRoom(helper, secondMin, 4, 4);
        BlockPos secondDoor = secondMin.offset(-1, 0, 1);
        placeDoor(helper, secondDoor, Direction.EAST);

        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        BlockPos secondSeed = secondMin.offset(1, 0, 1);
        SelectedFloorScanner.Result first = SelectedFloorScanner.scan(
                helper.getLevel(), firstSeed, 256, 24);
        SelectedFloorScanner.Result second = SelectedFloorScanner.scan(
                helper.getLevel(), secondSeed, 256, 24);

        helper.assertTrue(first.result() == Building.validationResult.SUCCESS,
                "first house failed with open roof bridge: " + first.result());
        helper.assertTrue(second.result() == Building.validationResult.SUCCESS,
                "second house failed with open roof bridge: " + second.result());
        helper.assertTrue(first.floor().cellAt(canopyStart).isEmpty(),
                "first house absorbed open roof bridge");
        helper.assertTrue(first.floor().cellAt(secondSeed).isEmpty(),
                "first house crossed open roof bridge into second house");
        helper.assertTrue(second.floor().cellAt(firstSeed).isEmpty(),
                "second house crossed open roof bridge into first house");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_enclosed_corridor", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void enclosedRoofedCorridorRemainsIndoorGeometry(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(4, 2, 5));
        buildClosedRoom(helper, firstMin, 4, 4);
        BlockPos firstDoor = firstMin.offset(4, 0, 1);
        placeDoor(helper, firstDoor, Direction.WEST);

        BlockPos corridorStart = firstDoor.east();
        buildEnclosedCorridor(helper, corridorStart, 4);

        BlockPos secondMin = corridorStart.offset(5, 0, -1);
        buildClosedRoom(helper, secondMin, 4, 4);
        BlockPos secondDoor = secondMin.offset(-1, 0, 1);
        placeDoor(helper, secondDoor, Direction.EAST);

        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        BlockPos secondSeed = secondMin.offset(1, 0, 1);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(
                helper.getLevel(), firstSeed, 256, 24);

        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "enclosed corridor scan failed: " + scan.result());
        helper.assertTrue(scan.floor().cellAt(corridorStart).isPresent(),
                "enclosed roofed corridor was pruned as exterior");
        helper.assertTrue(scan.floor().cellAt(secondSeed).isPresent(),
                "enclosed corridor no longer connects the second house");
        helper.assertTrue(StructureScanner.components(helper.getLevel(), scan).size() == 3,
                "two rooms and enclosed corridor did not remain three Room components");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_three_arm_source_independent", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void threeArmRoomIsSourceIndependent(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(6, 2, 6));
        Set<BlockPos> relative = Set.of(
                new BlockPos(2, 0, 2),
                new BlockPos(1, 0, 2), new BlockPos(0, 0, 2),
                new BlockPos(3, 0, 2), new BlockPos(4, 0, 2),
                new BlockPos(2, 0, 3), new BlockPos(2, 0, 4));
        Set<BlockPos> expected = buildRoofedFootprint(helper, origin, relative);

        assertExactFloorFromSources(helper, expected,
                origin.offset(0, 0, 2),
                origin.offset(4, 0, 2),
                origin.offset(2, 0, 4),
                origin.offset(2, 0, 2));
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_uneven_three_arm_source_independent", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void unevenThreeArmRoomIsSourceIndependent(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(6, 2, 6));
        Set<BlockPos> relative = Set.of(
                new BlockPos(2, 1, 2),
                new BlockPos(1, 0, 2), new BlockPos(0, 0, 2),
                new BlockPos(3, 2, 2), new BlockPos(4, 2, 2),
                new BlockPos(2, 1, 3), new BlockPos(2, 0, 4));
        Set<BlockPos> expected = buildRoofedFootprint(helper, origin, relative);

        assertExactFloorFromSources(helper, expected, expected.toArray(BlockPos[]::new));
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_interior_hole", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 100)
    public static void interiorFloorHoleDoesNotInvalidateRemainingRoom(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 5, 5);
        BlockPos hole = roomMin.offset(2, 0, 2);
        // Leave an unsupported pit, not a walkable depression on terrain from another fixture.
        for (int depth = 1; depth <= 3; depth++) {
            helper.getLevel().setBlock(hole.below(depth), Blocks.AIR.defaultBlockState(), 3);
        }

        Set<BlockPos> expected = new HashSet<>();
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                BlockPos cell = roomMin.offset(x, 0, z);
                if (!cell.equals(hole)) expected.add(cell);
            }
        }

        assertExactFloorFromSources(helper, Set.copyOf(expected),
                roomMin,
                roomMin.offset(4, 0, 0),
                roomMin.offset(0, 0, 4),
                roomMin.offset(4, 0, 4));
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_three_rooms_two_doors", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 120)
    public static void twoDoorsPartitionLShapedFloorIntoThreeRooms(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos secondMin = firstMin.offset(5, 0, 0);
        BlockPos thirdMin = secondMin.offset(0, 0, 5);
        buildClosedRoom(helper, firstMin, 4, 4);
        buildClosedRoom(helper, secondMin, 4, 4);
        buildClosedRoom(helper, thirdMin, 4, 4);

        BlockPos firstDoor = firstMin.offset(4, 0, 1);
        BlockPos secondDoor = secondMin.offset(1, 0, 4);
        placeDoor(helper, firstDoor, Direction.EAST);
        placeDoor(helper, secondDoor, Direction.SOUTH);

        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        BlockPos secondSeed = secondMin.offset(2, 0, 2);
        BlockPos thirdSeed = thirdMin.offset(2, 0, 2);
        SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), firstSeed, 256, 24);
        helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                "three-room floor scan failed: " + scan.result());

        List<RoomPartitioner.Component> rooms = StructureScanner.components(helper.getLevel(), scan);
        helper.assertTrue(rooms.size() == 3, "two doors produced " + rooms.size() + " Rooms instead of 3");
        helper.assertTrue(RoomPartitioner.select(firstSeed, scan.floor(), rooms)
                        != RoomPartitioner.select(secondSeed, scan.floor(), rooms),
                "first and second room seeds resolved to the same component");
        helper.assertTrue(RoomPartitioner.select(secondSeed, scan.floor(), rooms)
                        != RoomPartitioner.select(thirdSeed, scan.floor(), rooms),
                "second and third room seeds resolved to the same component");
        helper.assertTrue(rooms.stream().filter(room -> room.contains(firstDoor)).count() == 1,
                "first door was not owned exactly once");
        helper.assertTrue(rooms.stream().filter(room -> room.contains(secondDoor)).count() == 1,
                "second door was not owned exactly once");
        helper.assertTrue(rooms.stream().mapToInt(RoomPartitioner.Component::area).sum()
                        == scan.floor().cells().size(),
                "three-room partition lost or duplicated Floor cells");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_three_door_add_room", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void threeDoorFloorCanAddOneUnregisteredRoomWithoutOverlap(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(3, 2, 5));
        BlockPos secondMin = firstMin.offset(5, 0, 0);
        BlockPos thirdMin = secondMin.offset(5, 0, 0);
        BlockPos fourthMin = thirdMin.offset(5, 0, 0);
        buildClosedRoom(helper, firstMin, 4, 4);
        buildClosedRoom(helper, secondMin, 4, 4);
        buildClosedRoom(helper, thirdMin, 4, 4);
        buildClosedRoom(helper, fourthMin, 4, 4);

        BlockPos firstDoor = firstMin.offset(4, 0, 1);
        BlockPos secondDoor = secondMin.offset(4, 0, 1);
        BlockPos thirdDoor = thirdMin.offset(4, 0, 1);
        placeDoor(helper, firstDoor, Direction.EAST);
        placeDoor(helper, secondDoor, Direction.EAST);
        placeDoor(helper, thirdDoor, Direction.EAST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(2, 0, 2);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome initial = workflow.commitAddition(initialScan, initialType);
        helper.assertTrue(initial.status() == RoomWorkflow.Status.COMMITTED,
                "initial room in three-door Floor was not committed: " + initial.result());

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        StructureFloor floor = village.getStructures().values().stream()
                .findFirst().orElseThrow().getFloors().getFirst();
        helper.assertTrue(floor.connectors().stream()
                        .filter(marker -> marker.type() == FloorConnector.Type.DOOR).count() == 3,
                "three-door fixture did not retain all three connector cells");
        helper.assertTrue(village.getRooms().count() == 1,
                "initial registration unexpectedly persisted unselected Rooms");
        Building firstRoom = village.findInteractionRoomAt(firstSeed).orElseThrow();
        int firstRoomId = firstRoom.getId();
        String firstRoomType = firstRoom.getType();
        boolean firstRoomForced = firstRoom.isTypeForced();
        Set<BlockPos> firstRoomCells = Set.copyOf(firstRoom.getFloorCells());

        BlockPos secondSeed = secondMin.offset(2, 0, 2);
        RoomWorkflow.Addition additionScan = workflow.analyzeRoom(secondSeed);
        helper.assertTrue(additionScan.result() == Building.validationResult.SUCCESS,
                "three-door Floor rejected the selected unregistered Room as " + additionScan.result());
        String addedType = additionScan.isAmbiguous() ? additionScan.matchingTypes().getFirst() : null;
        RoomWorkflow.Outcome added = workflow.commitAddition(additionScan, addedType);
        helper.assertTrue(added.status() == RoomWorkflow.Status.COMMITTED,
                "three-door Floor failed to commit selected Room: " + added.result());
        helper.assertTrue(village.getRooms().count() == 2,
                "three-door Floor did not persist exactly the selected two Rooms");
        Building unchangedFirst = village.getBuilding(firstRoomId).orElseThrow();
        helper.assertTrue(unchangedFirst.getType().equals(firstRoomType)
                        && unchangedFirst.isTypeForced() == firstRoomForced
                        && unchangedFirst.getFloorCells().equals(firstRoomCells),
                "adding Room B changed registered Room A");
        helper.assertTrue(village.findInteractionRoomAt(secondSeed).isPresent(),
                "selected Room B was not registered");
        helper.assertTrue(village.findInteractionRoomAt(thirdMin.offset(2, 0, 2)).isEmpty(),
                "unselected Room C was registered as a side effect");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_update_room_moved_wall", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 160)
    public static void selectedRoomUpdateKeepsIdWhenWallMoves(GameTestHelper helper) {
        BlockPos roomMin = helper.absolutePos(new BlockPos(5, 2, 5));
        buildClosedRoom(helper, roomMin, 4, 4);
        BlockPos seed = roomMin.offset(1, 0, 1);
        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(seed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(initialScan, initialType).status() == RoomWorkflow.Status.COMMITTED,
                "initial room was not committed");

        Village village = manager.findNearestVillage(seed, Village.MERGE_MARGIN).orElseThrow();
        Building before = village.findInteractionRoomAt(seed).orElseThrow();
        int roomId = before.getId();
        Set<BlockPos> oldCells = Set.copyOf(before.getFloorCells());
        buildClosedRoom(helper, roomMin, 5, 4);

        RoomWorkflow.RoomUpdate update = workflow.analyzeRegisteredRoomUpdate(village, roomId, seed);
        helper.assertTrue(update.result() == Building.validationResult.SUCCESS,
                "moved-wall update analysis failed: " + update.result());
        String type = update.requiresTypeSelection() ? update.matchingTypes().getFirst() : null;
        helper.assertTrue(manager.commitRegisteredRoomUpdate(update, type) == Building.validationResult.SUCCESS,
                "moved-wall update commit failed");

        Building after = village.getBuilding(roomId).orElseThrow();
        helper.assertTrue(after.getId() == roomId, "selected Room ID changed after moving its wall");
        helper.assertTrue(!after.getFloorCells().equals(oldCells),
                "moved wall did not refresh selected Room geometry");
        helper.assertTrue(after.getFloorCells().contains(roomMin.offset(4, 0, 2)),
                "expanded Room did not gain cells behind the moved wall");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_full_scan_rollback", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 220)
    public static void fullScanRestoresEarlierRoomAfterLaterFailure(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(4, 2, 5));
        BlockPos secondMin = firstMin.offset(10, 0, 0);
        buildClosedRoom(helper, firstMin, 4, 4);
        buildClosedRoom(helper, secondMin, 4, 4);

        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        BlockPos secondSeed = secondMin.offset(1, 0, 1);
        SelectedFloorScanner.Result firstScan = SelectedFloorScanner.scan(
                helper.getLevel(), firstSeed, 256, 24);
        SelectedFloorScanner.Result secondScan = SelectedFloorScanner.scan(
                helper.getLevel(), secondSeed, 256, 24);
        helper.assertTrue(firstScan.result() == Building.validationResult.SUCCESS,
                "first rollback fixture Room did not scan successfully");
        helper.assertTrue(secondScan.result() == Building.validationResult.SUCCESS,
                "second rollback fixture Room did not scan successfully");

        StructureFloor firstFloor = new StructureFloor(0, 0, firstScan.floor());
        StructureFloor secondFloor = new StructureFloor(0, 0, secondScan.floor());
        Structure firstStructure = new Structure(10, firstSeed, List.of(firstFloor));
        Structure secondStructure = new Structure(20, secondSeed, List.of(secondFloor));
        firstStructure.setLogicalBuildingId(10);
        secondStructure.setLogicalBuildingId(20);
        Building firstRoom = materializedRoom(100, 10, firstFloor.id(), componentAt(
                StructureScanner.components(helper.getLevel(), firstScan), firstSeed));
        Building secondRoom = materializedRoom(200, 20, secondFloor.id(), componentAt(
                StructureScanner.components(helper.getLevel(), secondScan), secondSeed));
        firstRoom.setType("building");
        firstRoom.addBlock(Blocks.CRAFTING_TABLE, firstSeed);

        Village village = new Village(1, helper.getLevel());
        village.registerStructure(firstStructure, firstRoom);
        village.registerStructure(secondStructure, secondRoom);
        village.refreshLogicalBuildings();
        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());

        int firstRoomId = firstRoom.getId();
        int secondRoomId = secondRoom.getId();
        Set<BlockPos> firstRoomCellsBefore = Set.copyOf(firstRoom.getFloorCells());
        Set<BlockPos> secondRoomCellsBefore = Set.copyOf(secondRoom.getFloorCells());
        var firstPoiBefore = firstRoom.getBlocks();
        var secondPoiBefore = secondRoom.getBlocks();
        String firstTypeBefore = firstRoom.getType();
        String secondTypeBefore = secondRoom.getType();
        boolean firstTypeForcedBefore = firstRoom.isTypeForced();
        boolean secondTypeForcedBefore = secondRoom.isTypeForced();
        boolean firstContributionBefore = firstRoom.contributesToMain();
        boolean secondContributionBefore = secondRoom.contributesToMain();
        Set<BlockPos> firstFloorCellsBefore = firstFloor.geometry().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        Set<BlockPos> secondFloorCellsBefore = secondFloor.geometry().cells().stream()
                .map(FloorGeometry.Cell::feet).collect(Collectors.toSet());
        int firstFloorNumberBefore = firstFloor.floorNumber();
        int secondFloorNumberBefore = secondFloor.floorNumber();
        int firstMainRoomBefore = village.getLogicalBuilding(10).orElseThrow().mainRoomId();
        int secondMainRoomBefore = village.getLogicalBuilding(20).orElseThrow().mainRoomId();
        boolean firstInheritanceBefore = village.getLogicalBuilding(10).orElseThrow().inheritanceEnabled();
        boolean secondInheritanceBefore = village.getLogicalBuilding(20).orElseThrow().inheritanceEnabled();

        buildClosedRoom(helper, firstMin, 5, 4);
        secondRoomCellsBefore.forEach(cell ->
                helper.getLevel().setBlock(cell.below(), Blocks.AIR.defaultBlockState(), 3));

        RoomWorkflow.RoomUpdate firstUpdate = workflow.analyzeRegisteredRoomUpdate(
                village, firstRoomId, firstSeed);
        helper.assertTrue(firstUpdate.result() == Building.validationResult.SUCCESS,
                "first Room was not a valid refresh candidate: " + firstUpdate.result());
        helper.assertTrue(!firstUpdate.replacementRoom().getFloorCells().equals(firstRoomCellsBefore),
                "first Room fixture does not exercise rollback of a real earlier mutation");
        RoomWorkflow.RoomUpdate secondUpdate = workflow.analyzeRegisteredRoomUpdate(
                village, secondRoomId, secondSeed);
        helper.assertTrue(secondUpdate.result() != Building.validationResult.SUCCESS,
                "second Room fixture did not produce the intended late full-scan failure");

        Building.validationResult result = manager.fullScan(village);

        helper.assertTrue(result != Building.validationResult.SUCCESS,
                "full scan unexpectedly succeeded despite the later Room failure");
        Building firstAfter = village.getBuilding(firstRoomId).orElseThrow();
        Building secondAfter = village.getBuilding(secondRoomId).orElseThrow();
        helper.assertTrue(firstAfter.getId() == firstRoomId && secondAfter.getId() == secondRoomId,
                "full-scan rollback changed Room identity");
        helper.assertTrue(firstAfter.getFloorCells().equals(firstRoomCellsBefore),
                "full-scan rollback did not restore the earlier Room");
        helper.assertTrue(secondAfter.getFloorCells().equals(secondRoomCellsBefore),
                "full-scan rollback changed the later failed Room");
        helper.assertTrue(firstAfter.getBlocks().equals(firstPoiBefore)
                        && secondAfter.getBlocks().equals(secondPoiBefore),
                "full-scan rollback changed Room POIs");
        helper.assertTrue(firstAfter.getType().equals(firstTypeBefore)
                        && secondAfter.getType().equals(secondTypeBefore)
                        && firstAfter.isTypeForced() == firstTypeForcedBefore
                        && secondAfter.isTypeForced() == secondTypeForcedBefore
                        && firstAfter.contributesToMain() == firstContributionBefore
                        && secondAfter.contributesToMain() == secondContributionBefore,
                "full-scan rollback changed Room classification metadata");
        helper.assertTrue(village.getStructure(10).orElseThrow().getFloor(0).orElseThrow().geometry().cells().stream()
                        .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()).equals(firstFloorCellsBefore),
                "full-scan rollback did not restore the earlier StructureFloor geometry");
        helper.assertTrue(village.getStructure(20).orElseThrow().getFloor(0).orElseThrow().geometry().cells().stream()
                        .map(FloorGeometry.Cell::feet).collect(Collectors.toSet()).equals(secondFloorCellsBefore),
                "full-scan rollback changed the later StructureFloor geometry");
        helper.assertTrue(village.getStructure(10).orElseThrow().getFloor(0).orElseThrow().floorNumber()
                        == firstFloorNumberBefore
                        && village.getStructure(20).orElseThrow().getFloor(0).orElseThrow().floorNumber()
                        == secondFloorNumberBefore,
                "full-scan rollback changed Floor numbering");
        helper.assertTrue(village.getLogicalBuilding(10).orElseThrow().mainRoomId() == firstMainRoomBefore
                        && village.getLogicalBuilding(20).orElseThrow().mainRoomId() == secondMainRoomBefore,
                "full-scan rollback changed Main Room identity");
        helper.assertTrue(village.getLogicalBuilding(10).orElseThrow().inheritanceEnabled() == firstInheritanceBefore
                        && village.getLogicalBuilding(20).orElseThrow().inheritanceEnabled() == secondInheritanceBefore,
                "full-scan rollback changed inheritance state");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_update_room_selected_split", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 200)
    public static void selectedRoomSplitReplacesOnlySelectedComponentAndLeavesSiblingUntouched(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(4, 2, 5));
        BlockPos secondMin = firstMin.offset(6, 0, 0);
        buildClosedRoom(helper, firstMin, 5, 4);
        buildClosedRoom(helper, secondMin, 4, 4);
        BlockPos outerDoor = firstMin.offset(5, 0, 1);
        placeDoor(helper, outerDoor, Direction.EAST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos leftSeed = firstMin.offset(1, 0, 1);
        BlockPos siblingSeed = secondMin.offset(2, 0, 2);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(leftSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(initialScan, initialType).status() == RoomWorkflow.Status.COMMITTED,
                "initial selected Room was not committed");
        RoomWorkflow.Addition siblingScan = workflow.analyzeRoom(siblingSeed);
        String siblingType = siblingScan.isAmbiguous() ? siblingScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(siblingScan, siblingType).status() == RoomWorkflow.Status.COMMITTED,
                "sibling Room was not committed");

        Village village = manager.findNearestVillage(leftSeed, Village.MERGE_MARGIN).orElseThrow();
        Building selectedBefore = village.findInteractionRoomAt(leftSeed).orElseThrow();
        Building siblingBefore = village.findInteractionRoomAt(siblingSeed).orElseThrow();
        int selectedId = selectedBefore.getId();
        int siblingId = siblingBefore.getId();
        String siblingPersistedType = siblingBefore.getType();
        Set<BlockPos> siblingCells = Set.copyOf(siblingBefore.getFloorCells());

        for (int z = 0; z < 4; z++) {
            BlockPos wall = firstMin.offset(2, 0, z);
            helper.getLevel().setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            helper.getLevel().setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
        }
        BlockPos internalDoor = firstMin.offset(2, 0, 1);
        placeDoor(helper, internalDoor, Direction.WEST);
        BlockPos unselectedSplitSeed = firstMin.offset(4, 0, 2);

        RoomWorkflow.RoomUpdate update = workflow.analyzeRegisteredRoomUpdate(village, selectedId, leftSeed);
        helper.assertTrue(update.result() == Building.validationResult.SUCCESS,
                "selected split update analysis failed: " + update.result());
        String type = update.requiresTypeSelection() ? update.matchingTypes().getFirst() : null;
        helper.assertTrue(manager.commitRegisteredRoomUpdate(update, type) == Building.validationResult.SUCCESS,
                "selected split update commit failed");

        Building selectedAfter = village.getBuilding(selectedId).orElseThrow();
        helper.assertTrue(selectedAfter.getFloorCells().contains(leftSeed),
                "selected split component was not retained");
        helper.assertTrue(!selectedAfter.getFloorCells().contains(unselectedSplitSeed),
                "unselected split component remained part of selected Room");
        helper.assertTrue(village.findInteractionRoomAt(unselectedSplitSeed).isEmpty(),
                "unselected split component was registered as a new Room");
        Building siblingAfter = village.getBuilding(siblingId).orElseThrow();
        helper.assertTrue(siblingAfter.getType().equals(siblingPersistedType)
                        && siblingAfter.getFloorCells().equals(siblingCells),
                "selected update changed the registered sibling Room");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_update_room_rejects_sibling_overlap", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 180)
    public static void selectedRoomUpdateRejectsFreshComponentOverlappingSibling(GameTestHelper helper) {
        BlockPos firstMin = helper.absolutePos(new BlockPos(5, 2, 5));
        BlockPos secondMin = firstMin.offset(5, 0, 0);
        buildClosedRoom(helper, firstMin, 4, 4);
        buildClosedRoom(helper, secondMin, 4, 4);
        BlockPos doorway = firstMin.offset(4, 0, 1);
        placeDoor(helper, doorway, Direction.EAST);

        VillageManager manager = new VillageManager(helper.getLevel());
        RoomWorkflow workflow = new RoomWorkflow(manager, helper.getLevel());
        BlockPos firstSeed = firstMin.offset(1, 0, 1);
        BlockPos secondSeed = secondMin.offset(2, 0, 2);
        RoomWorkflow.Addition initialScan = workflow.analyzeBuildingAddition(firstSeed);
        String initialType = initialScan.isAmbiguous() ? initialScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(initialScan, initialType).status() == RoomWorkflow.Status.COMMITTED,
                "initial Room was not committed");
        RoomWorkflow.Addition secondScan = workflow.analyzeRoom(secondSeed);
        String secondType = secondScan.isAmbiguous() ? secondScan.matchingTypes().getFirst() : null;
        helper.assertTrue(workflow.commitAddition(secondScan, secondType).status() == RoomWorkflow.Status.COMMITTED,
                "sibling Room was not committed");

        Village village = manager.findNearestVillage(firstSeed, Village.MERGE_MARGIN).orElseThrow();
        Building first = village.findInteractionRoomAt(firstSeed).orElseThrow();
        helper.getLevel().setBlock(doorway, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(doorway.above(), Blocks.AIR.defaultBlockState(), 3);

        RoomWorkflow.RoomUpdate update = workflow.analyzeRegisteredRoomUpdate(village, first.getId(), firstSeed);

        helper.assertTrue(update.result() == Building.validationResult.OVERLAP,
                "merged fresh component overlapping sibling was accepted as " + update.result());
        helper.assertTrue(village.getRooms().count() == 2,
                "failed update changed registered Room count");
        helper.succeed();
    }

    @GameTest(batch = "mca_floor_stacked_multi_room", templateNamespace = "minecraft",
            template = "bastion/blocks/air", timeoutTicks = 140)
    public static void stackedFloorsWithMultipleRoomsStayIndependent(GameTestHelper helper) {
        BlockPos lowerLeft = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos lowerRight = lowerLeft.offset(5, 0, 0);
        BlockPos upperLeft = lowerLeft.above(4);
        BlockPos upperRight = lowerRight.above(4);
        buildClosedRoom(helper, lowerLeft, 4, 4);
        buildClosedRoom(helper, lowerRight, 4, 4);
        buildClosedRoom(helper, upperLeft, 4, 4);
        buildClosedRoom(helper, upperRight, 4, 4);

        BlockPos lowerDoor = lowerLeft.offset(4, 0, 1);
        BlockPos upperDoor = upperLeft.offset(4, 0, 2);
        placeDoor(helper, lowerDoor, Direction.EAST);
        placeDoor(helper, upperDoor, Direction.EAST);

        BlockPos verticalConnector = lowerLeft.offset(0, 0, 3);
        var level = helper.getLevel();
        level.setBlock(verticalConnector, Blocks.LADDER.defaultBlockState(), 3);
        level.setBlock(verticalConnector.above(), Blocks.LADDER.defaultBlockState(), 3);
        level.setBlock(verticalConnector.above(2), Blocks.LADDER.defaultBlockState(), 3);
        level.setBlock(verticalConnector.above(3), Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);

        SelectedFloorScanner.Result lower = SelectedFloorScanner.scan(
                level, lowerLeft.offset(2, 0, 2), 256, 24);
        SelectedFloorScanner.Result upper = SelectedFloorScanner.scan(
                level, upperLeft.offset(2, 0, 2), 256, 24);
        helper.assertTrue(lower.result() == Building.validationResult.SUCCESS,
                "lower multi-room floor scan failed: " + lower.result());
        helper.assertTrue(upper.result() == Building.validationResult.SUCCESS,
                "upper multi-room floor scan failed: " + upper.result());
        helper.assertTrue(lower.floor().cellAt(upperLeft.offset(2, 0, 2)).isEmpty(),
                "lower Floor absorbed an upper Room cell");
        helper.assertTrue(upper.floor().cellAt(lowerLeft.offset(2, 0, 2)).isEmpty(),
                "upper Floor absorbed a lower Room cell");
        helper.assertTrue(StructureScanner.components(helper.getLevel(), lower).size() == 2,
                "lower Floor did not retain two Rooms");
        helper.assertTrue(StructureScanner.components(helper.getLevel(), upper).size() == 2,
                "upper Floor did not retain two Rooms");
        helper.assertTrue(lower.floor().connectorTypesByCell().containsValue(FloorConnector.Type.DOOR),
                "lower Floor lost its door connector");
        helper.assertTrue(upper.floor().connectorTypesByCell().containsValue(FloorConnector.Type.DOOR),
                "upper Floor lost its door connector");

        StructureFloor lowerFloor = new StructureFloor(0, 0, lower.floor());
        StructureFloor upperFloor = new StructureFloor(1, 1, upper.floor());
        helper.assertTrue(StructureConnector.connectsFloors(
                        List.of(verticalConnector, verticalConnector.above(),
                                verticalConnector.above(2), verticalConnector.above(3)),
                        lowerFloor, upperFloor),
                "vertical connector did not link the two multi-room Floors");

        BlockPos lowerLeftSeed = lowerLeft.offset(2, 0, 2);
        BlockPos lowerRightSeed = lowerRight.offset(2, 0, 2);
        BlockPos upperLeftSeed = upperLeft.offset(2, 0, 2);
        BlockPos upperRightSeed = upperRight.offset(2, 0, 2);
        List<RoomPartitioner.Component> lowerRooms = StructureScanner.components(level, lower);
        List<RoomPartitioner.Component> upperRooms = StructureScanner.components(level, upper);
        helper.assertTrue(lowerRooms.size() == 2 && upperRooms.size() == 2,
                "multi-floor room materialization did not preserve two Rooms per Floor");

        Building lowerLeftRoom = materializedRoom(100, 10, lowerFloor.id(), componentAt(lowerRooms, lowerLeftSeed));
        Building lowerRightRoom = materializedRoom(101, 10, lowerFloor.id(), componentAt(lowerRooms, lowerRightSeed));
        Building upperLeftRoom = materializedRoom(102, 10, upperFloor.id(), componentAt(upperRooms, upperLeftSeed));
        Building upperRightRoom = materializedRoom(103, 10, upperFloor.id(), componentAt(upperRooms, upperRightSeed));
        Structure structure = new Structure(10, lowerLeftSeed, List.of(lowerFloor, upperFloor));
        Village village = new Village(1, level);
        village.registerStructure(structure, lowerLeftRoom);
        village.registerRoom(lowerRightRoom);
        village.registerRoom(upperLeftRoom);
        village.registerRoom(upperRightRoom);

        assertResolvedRoom(helper, village, lowerLeftSeed, 0, lowerLeftRoom);
        assertResolvedRoom(helper, village, lowerRightSeed, 0, lowerRightRoom);
        assertResolvedRoom(helper, village, upperLeftSeed, 1, upperLeftRoom);
        assertResolvedRoom(helper, village, upperRightSeed, 1, upperRightRoom);
        helper.succeed();
    }

    private static void buildClosedRoom(GameTestHelper helper, BlockPos min, int width, int depth) {
        for (int x = -1; x <= width; x++) {
            for (int z = -1; z <= depth; z++) {
                BlockPos column = min.offset(x, 0, z);
                helper.getLevel().setBlock(column.below(), Blocks.STONE.defaultBlockState(), 3);
                boolean wall = x == -1 || x == width || z == -1 || z == depth;
                if (wall) {
                    helper.getLevel().setBlock(column, Blocks.STONE.defaultBlockState(), 3);
                    helper.getLevel().setBlock(column.above(), Blocks.STONE.defaultBlockState(), 3);
                    helper.getLevel().setBlock(column.above(2), Blocks.STONE.defaultBlockState(), 3);
                } else {
                    helper.getLevel().setBlock(column, Blocks.AIR.defaultBlockState(), 3);
                    helper.getLevel().setBlock(column.above(), Blocks.AIR.defaultBlockState(), 3);
                    helper.getLevel().setBlock(column.above(2), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void raiseClosedRoomRoof(
            GameTestHelper helper, BlockPos min, int width, int depth, int roofOffset) {
        var level = helper.getLevel();
        for (int x = -1; x <= width; x++) {
            for (int z = -1; z <= depth; z++) {
                BlockPos column = min.offset(x, 0, z);
                boolean wall = x == -1 || x == width || z == -1 || z == depth;
                for (int y = 2; y < roofOffset; y++) {
                    level.setBlock(column.above(y),
                            wall ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                }
                level.setBlock(column.above(roofOffset), Blocks.STONE.defaultBlockState(), 3);
            }
        }
    }

    private static void buildOpenCanopy(GameTestHelper helper, BlockPos start, int length) {
        var level = helper.getLevel();
        for (int x = 0; x < length; x++) {
            for (int z = -1; z <= 1; z++) {
                BlockPos ground = start.offset(x, 0, z);
                level.setBlock(ground.below(), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(ground, Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(ground.above(), Blocks.AIR.defaultBlockState(), 3);
            }
            level.setBlock(start.offset(x, 2, 0), Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void buildEnclosedCorridor(GameTestHelper helper, BlockPos start, int length) {
        var level = helper.getLevel();
        for (int x = 0; x < length; x++) {
            BlockPos center = start.offset(x, 0, 0);
            level.setBlock(center.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(center, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(center.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(center.above(2), Blocks.STONE.defaultBlockState(), 3);
            for (int z : new int[]{-1, 1}) {
                BlockPos wall = start.offset(x, 0, z);
                level.setBlock(wall.below(), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(wall.above(2), Blocks.STONE.defaultBlockState(), 3);
            }
        }
    }

    private static Set<BlockPos> buildRoofedFootprint(
            GameTestHelper helper, BlockPos origin, Set<BlockPos> relativeCells) {
        Set<BlockPos> cells = relativeCells.stream()
                .map(relative -> origin.offset(relative.getX(), relative.getY(), relative.getZ()))
                .collect(Collectors.toSet());
        Set<Long> columns = cells.stream()
                .map(cell -> FloorGeometry.columnKey(cell.getX(), cell.getZ()))
                .collect(Collectors.toSet());
        int minY = cells.stream().mapToInt(BlockPos::getY).min().orElse(origin.getY());
        int maxY = cells.stream().mapToInt(BlockPos::getY).max().orElse(origin.getY());
        var level = helper.getLevel();

        for (BlockPos cell : cells) {
            level.setBlock(cell.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(cell, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(cell.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(cell.above(2), Blocks.STONE.defaultBlockState(), 3);
        }
        for (BlockPos cell : cells) {
            for (Direction direction : HORIZONTAL) {
                BlockPos neighbor = cell.relative(direction);
                if (columns.contains(FloorGeometry.columnKey(neighbor.getX(), neighbor.getZ()))) continue;
                for (int y = minY - 1; y <= maxY + 2; y++) {
                    level.setBlock(new BlockPos(neighbor.getX(), y, neighbor.getZ()),
                            Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
        return Set.copyOf(cells);
    }

    private static Set<BlockPos> projectedCells(FloorGeometry floor) {
        int y = floor.anchorY();
        return floor.cells().stream()
                .map(cell -> new BlockPos(cell.feet().getX(), y, cell.feet().getZ()))
                .collect(Collectors.toSet());
    }

    private static void assertExactFloorFromSources(
            GameTestHelper helper, Set<BlockPos> expected, BlockPos... sources) {
        for (BlockPos source : sources) {
            SelectedFloorScanner.Result scan = SelectedFloorScanner.scan(helper.getLevel(), source, 256, 24);
            helper.assertTrue(scan.result() == Building.validationResult.SUCCESS,
                    "scan from " + source + " failed: " + scan.result());
            Set<BlockPos> actual = scan.floor().cells().stream()
                    .map(FloorGeometry.Cell::feet)
                    .collect(Collectors.toSet());
            helper.assertTrue(actual.equals(expected),
                    "source " + source + " changed exact Floor membership: expected=" + expected
                            + " actual=" + actual);
            helper.assertTrue(RoomPartitioner.partition(scan.floor(), scan.transitions()).size() == 1,
                    "source " + source + " split one irregular Room into multiple components");
        }
    }

    private static RoomPartitioner.Component componentAt(
            List<RoomPartitioner.Component> rooms, BlockPos cell) {
        return rooms.stream()
                .filter(room -> room.area() >= RoomPartitioner.MIN_ROOM_AREA)
                .filter(room -> room.floorCells().contains(cell))
                .findFirst()
                .orElseThrow();
    }

    private static Building materializedRoom(
            int id, int structureId, int floorId, RoomPartitioner.Component component) {
        FloorGeometry.Bounds bounds = FloorGeometry.bounds(component.cells(), 0);
        Building room = new Building(component.nearestCell(bounds.min()));
        room.setId(id);
        room.setStructureId(structureId);
        room.setFloorId(floorId);
        room.setGeometry(bounds.min(), bounds.max(), component.floorCells());
        return room;
    }

    private static void assertResolvedRoom(GameTestHelper helper,
                                           Village village,
                                           BlockPos source,
                                           int expectedFloorId,
                                           Building expectedRoom) {
        Village.ResolvedInteraction resolved = village.resolveInteractionPosition(source).orElseThrow();
        helper.assertTrue(resolved.position().floor().id() == expectedFloorId,
                "source " + source + " resolved Floor " + resolved.position().floor().id()
                        + " instead of " + expectedFloorId);
        helper.assertTrue(resolved.position().room() == expectedRoom,
                "source " + source + " resolved the wrong persisted Room");
    }

    private static void placeBed(GameTestHelper helper, BlockPos foot, Direction facing) {
        BlockState footState = Blocks.BED.red().defaultBlockState()
                .setValue(BedBlock.FACING, facing)
                .setValue(BedBlock.PART, BedPart.FOOT);
        BlockState headState = footState.setValue(BedBlock.PART, BedPart.HEAD);
        helper.getLevel().setBlock(foot, footState, 3);
        helper.getLevel().setBlock(foot.relative(facing), headState, 3);
    }

    private static void placeDoor(GameTestHelper helper, BlockPos lower, Direction facing) {
        BlockState lowerDoor = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
        helper.getLevel().setBlock(lower, lowerDoor, 3);
        helper.getLevel().setBlock(lower.above(),
                lowerDoor.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 3);
    }

    private static void setDoorOpen(GameTestHelper helper, BlockPos lower, boolean open) {
        helper.getLevel().setBlock(lower,
                helper.getLevel().getBlockState(lower).setValue(DoorBlock.OPEN, open), 3);
        helper.getLevel().setBlock(lower.above(),
                helper.getLevel().getBlockState(lower.above()).setValue(DoorBlock.OPEN, open), 3);
    }

    private static void buildTwoStoreyStaircase(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        buildStaircaseShell(helper, origin, 12, 6);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 8; x <= 11; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, 2, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        buildFullBlockSteps(helper, origin.offset(4, 0, 1), 4);
    }

    private static void buildFlatUpperLandingStaircase(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        buildStaircaseShell(helper, origin, 11, 6);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 7; x <= 10; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, 2, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        buildFullBlockSteps(helper, origin.offset(4, 0, 1), 3);
    }

    private static void buildTwoBlockStairStoreys(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        buildStaircaseShell(helper, origin, 11, 6);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 7; x <= 10; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, 1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int step = 0; step < 3; step++) {
            BlockPos feet = origin.offset(4 + step, step, 1);
            level.setBlock(feet.below(), Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, Direction.EAST), 3);
            level.setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void buildFourStoreyStaircase(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        buildStaircaseShell(helper, origin, 28, 12);
        for (int x = 0; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 8; x <= 11; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, 2, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 16; x <= 19; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, 5, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 24; x <= 27; x++) {
            for (int z = 0; z <= 2; z++) {
                level.setBlock(origin.offset(x, 8, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        buildFullBlockSteps(helper, origin.offset(4, 0, 1), 4);
        buildFullBlockSteps(helper, origin.offset(12, 3, 1), 4);
        buildFullBlockSteps(helper, origin.offset(20, 6, 1), 4);
    }

    private static void buildStaircaseShell(
            GameTestHelper helper, BlockPos origin, int maxX, int roofOffset) {
        buildStaircaseShell(helper, origin, maxX, 3, roofOffset);
    }

    private static void buildStaircaseShell(
            GameTestHelper helper, BlockPos origin, int maxX, int maxZ, int roofOffset) {
        var level = helper.getLevel();
        for (int x = -1; x <= maxX; x++) {
            for (int z = -1; z <= maxZ; z++) {
                for (int dy = -2; dy <= roofOffset; dy++) {
                    level.setBlock(origin.offset(x, dy, z), Blocks.AIR.defaultBlockState(), 3);
                }
                if (x == -1 || x == maxX || z == -1 || z == maxZ) {
                    for (int dy = 0; dy < roofOffset; dy++) {
                        level.setBlock(origin.offset(x, dy, z), Blocks.STONE.defaultBlockState(), 3);
                    }
                }
                level.setBlock(origin.offset(x, roofOffset, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
    }

    private static BlockPos buildFullBlockSteps(GameTestHelper helper, BlockPos startFeet, int count) {
        var level = helper.getLevel();
        BlockPos top = startFeet;
        for (int step = 0; step < count; step++) {
            BlockPos feet = startFeet.offset(step, step, 0);
            level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
            top = feet;
        }
        return top.immutable();
    }

    private static void openUpperStorey(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        int y = origin.getY();
        for (int x = 8; x <= 12; x++) {
            for (int z = -1; z <= 3; z++) {
                for (int dy = 3; dy <= 6; dy++) {
                    level.setBlock(new BlockPos(origin.getX() + x, y + dy, origin.getZ() + z),
                            Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void narrowUpperStoreyToCorridor(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        for (int x = 8; x <= 11; x++) {
            for (int z : new int[]{0, 2}) {
                for (int dy = 3; dy <= 5; dy++) {
                    level.setBlock(origin.offset(x, dy, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void buildUnevenRoofedPassage(GameTestHelper helper, BlockPos origin) {
        buildUnevenRoofedPassage(helper, origin, new int[]{0, 0, 1, 1, 2, 2});
    }

    private static void buildUnevenRoofedPassage(GameTestHelper helper, BlockPos origin, int[] heights) {
        var level = helper.getLevel();
        for (int x = 0; x < heights.length; x++) {
            int dy = heights[x];
            BlockPos feet = origin.offset(x, dy, 0);
            level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(feet.above(2), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(feet.north(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(feet.north().above(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(feet.south(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(feet.south().above(), Blocks.STONE.defaultBlockState(), 3);
        }
        level.setBlock(origin.west(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(origin.west().above(), Blocks.STONE.defaultBlockState(), 3);
        BlockPos end = origin.offset(heights.length - 1, heights[heights.length - 1], 0);
        level.setBlock(end.east(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(end.east().above(), Blocks.STONE.defaultBlockState(), 3);
    }
}
