package net.conczin.mca.entity.ai.navigation;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.gametest.GameTestTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@PrefixGameTestTemplate(false)
public final class PathUpdateGameTests {
    private static final String BATCH = "mca_toggle_path_updates";
    private static final int OVERHEAD_TRAPDOOR_HEIGHT = 3;
    private static final List<VillagerEntityMCA> ACTORS = new ArrayList<>();
    private static final Set<ChunkPos> FORCED_CHUNKS = new HashSet<>();
    private static final Map<BlockPos, BlockState> ORIGINAL_FLOORS = new HashMap<>();

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        ACTORS.forEach(VillagerEntityMCA::discard);
        ACTORS.clear();
        ORIGINAL_FLOORS.forEach((pos, state) -> level.setBlock(pos, state, 3));
        ORIGINAL_FLOORS.clear();
        FORCED_CHUNKS.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
        FORCED_CHUNKS.clear();
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void operableDoorToggleKeepsReachablePath(GameTestHelper helper) {
        checkUpdate(helper, door(false), door(true), 0, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void rotatingWoodenDoorStillInvalidatesPath(GameTestHelper helper) {
        checkUpdate(helper, door(false), door(false).setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST), 0, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void neighboringDoorDoesNotRestartParallelRoute(GameTestHelper helper) {
        checkUpdate(helper, door(false), door(true), 0, 1, false, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void parallelDoorKeepsPartialRouteUntilIronDoorOpens(GameTestHelper helper) {
        checkUpdate(helper, door(false), door(true), 0, 1, false, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void operableDoorCrossingKeepsPartialRouteUntilIronDoorOpens(GameTestHelper helper) {
        checkUpdate(helper, door(false), door(true), 0, 0, false, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void operableGateToggleKeepsReachablePath(GameTestHelper helper) {
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        checkUpdate(helper, gate, gate.setValue(BlockStateProperties.OPEN, true), 0, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void headHeightGateToggleKeepsReachablePath(GameTestHelper helper) {
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        checkUpdate(helper, gate, gate.setValue(BlockStateProperties.OPEN, true), 1, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void newGatePlacementStillInvalidatesPath(GameTestHelper helper) {
        checkUpdate(helper, Blocks.AIR.defaultBlockState(), Blocks.OAK_FENCE_GATE.defaultBlockState(), 0, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void gateOrientationChangeStillInvalidatesPath(GameTestHelper helper) {
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        checkUpdate(helper, gate, gate.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST), 0, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void clearOverheadTrapdoorToggleKeepsPath(GameTestHelper helper) {
        BlockState trapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState();
        checkUpdate(helper, trapdoor, trapdoor.setValue(BlockStateProperties.OPEN, true), OVERHEAD_TRAPDOOR_HEIGHT, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void supportingTrapdoorToggleStillInvalidatesPath(GameTestHelper helper) {
        BlockState trapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.HALF, Half.TOP);
        checkUpdate(helper, trapdoor, trapdoor.setValue(BlockStateProperties.OPEN, true), -1, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void unopenableDoorClosingStillInvalidatesPath(GameTestHelper helper) {
        BlockState open = Blocks.IRON_DOOR.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                .setValue(BlockStateProperties.OPEN, true);
        checkUpdate(helper, open, open.setValue(BlockStateProperties.OPEN, false), 0, true);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 80)
    public static void gateToggleStillInvalidatesPartialPath(GameTestHelper helper) {
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        checkUpdate(helper, gate, gate.setValue(BlockStateProperties.OPEN, true), 0, 0, true, true);
    }

    private static BlockState door(boolean open) {
        return Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                .setValue(BlockStateProperties.OPEN, open);
    }

    /** Exercise world notifications and the live navigator, with locomotion outside this policy test's scope. */
    private static void checkUpdate(GameTestHelper helper, BlockState before, BlockState after,
                                    int height, boolean invalidates) {
        checkUpdate(helper, before, after, height, 0, invalidates, false);
    }

    private static void checkUpdate(GameTestHelper helper, BlockState before, BlockState after,
                                    int height, int lateralOffset, boolean invalidates, boolean partial) {
        BlockPos start = helper.absolutePos(new BlockPos(4, height < 0 ? 2 : 1, 4));
        BlockPos target = start.east(24);
        BlockPos changed = start.east(12).above(height).south(lateralOffset);
        helper.assertTrue(helper.getBounds().contains(target.getX() + 0.5, changed.getY() + 0.5, target.getZ() + 0.5),
                "path-update terrain must stay inside its allocated arena");
        ChunkPos min = ChunkPos.containing(start.offset(-1, 0, -1));
        ChunkPos max = ChunkPos.containing(target.offset(1, 0, 1));
        for (int x = min.x(); x <= max.x(); x++) for (int z = min.z(); z <= max.z(); z++) {
            ChunkPos chunk = new ChunkPos(x, z);
            if (!helper.getLevel().getForceLoadedChunks().contains(chunk.pack())) FORCED_CHUNKS.add(chunk);
        }
        // The low corridor's supporting floor is one layer below the template;
        // restore that owned footprint as well as releasing our chunk tickets.
        for (BlockPos pos : BlockPos.betweenClosed(start.offset(-1, -1, -1), target.offset(1, -1, 1))) {
            ORIGINAL_FLOORS.putIfAbsent(pos.immutable(), helper.getLevel().getBlockState(pos));
        }
        GameTestTerrain.prepareFlatPath(helper, start, target);
        if (partial) {
            // The only entrance to the target cell is a closed iron door.
            for (BlockPos wall : List.of(target.north(), target.south(), target.east())) {
                for (int y = 0; y < 3; y++) helper.getLevel().setBlock(wall.above(y), Blocks.STONE.defaultBlockState(), 3);
            }
            helper.getLevel().setBlock(target.above(2), Blocks.STONE.defaultBlockState(), 3);
            BlockState iron = Blocks.IRON_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
            helper.getLevel().setBlock(target.west(), iron, 3);
            helper.getLevel().setBlock(target.west().above(), iron.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 3);
        }
        helper.getLevel().setBlock(changed, before, 3);
        if (before.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            helper.getLevel().setBlock(changed.above(),
                    before.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 3);
        }
        VillagerEntityMCA villager = VillagerFactory.newVillager(helper.getLevel()).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(EntitySpawnReason.STRUCTURE);
        ACTORS.add(villager);
        boolean overheadTrapdoor = height == OVERHEAD_TRAPDOOR_HEIGHT && before.is(Blocks.OAK_TRAPDOOR);
        if (overheadTrapdoor || partial) {
            villager.getGenetics().setGene(Genetics.SIZE, 0.0F);
            villager.getTraits().removeTrait(Traits.DWARFISM);
            villager.refreshDimensions();
        }
        villager.setNoAi(true);
        villager.setOnGround(true);
        Path activePath = villager.getNavigation().createPath(target, 0);
        helper.assertTrue(activePath != null && activePath.canReach() != partial && activePath.getNodeCount() > 16
                        && activePath.getTarget().equals(target),
                "expected route to " + target + ", partial=" + partial + ", got " + activePath
                        + (activePath == null ? "" : ", target=" + activePath.getTarget() + ", reachable=" + activePath.canReach()));
        helper.assertTrue(villager.getNavigation().moveTo(activePath, 0), "fixture did not activate its route");
        helper.runAfterDelay(21, () -> {
            // Other fixtures can trigger a real recomputation while this test
            // waits for the navigator cooldown. Clear it before restoring the
            // intended path: vanilla compares node lists, not reachability.
            villager.getNavigation().stop();
            helper.assertTrue(villager.getNavigation().moveTo(activePath, 0)
                            && villager.getNavigation().getPath() == activePath
                            && activePath.canReach() != partial,
                    "fixture lost its intended reachable or partial route");
            List<BlockPos> routeNodes = new ArrayList<>();
            for (int i = 0; i < activePath.getNodeCount(); i++) {
                routeNodes.add(activePath.getNode(i).asBlockPos().subtract(changed));
            }
            if (overheadTrapdoor) {
                float bodyHeight = villager.getBbHeight();
                float stepHeight = villager.maxUpStep();
                helper.assertTrue(routeNodes.contains(new BlockPos(0, -height, 0))
                                && routeNodes.stream().allMatch(node -> node.getY() == -height)
                                && villager.getBoundingBox().maxY + stepHeight + 0.5D < changed.getY()
                                && bodyHeight + stepHeight + 0.5D < height
                                && height <= Mth.ceil(bodyHeight) + 1,
                        "overhead trapdoor must be above the flat route's step clearance but inside its update band"
                                + "; height=" + bodyHeight + ", step=" + stepHeight + ", offset=" + height);
            }
            var initial = PathRequestDiagnostics.recomputeSnapshot(villager);
            var searches = PathRequestDiagnostics.snapshot(villager).ordinarySearches();
            helper.getLevel().setBlock(changed, after, 3);
            var updated = PathRequestDiagnostics.recomputeSnapshot(villager);
            if (!invalidates) {
                int extra = PathRequestDiagnostics.snapshot(villager).ordinarySearches() - searches;
                helper.assertTrue(extra == 0, "toggle caused " + extra + " unnecessary path searches");
            }
            helper.assertTrue((updated.blockUpdates() > initial.blockUpdates()) == invalidates,
                    "unexpected toggle invalidation: " + before + " -> " + after + "; " + updated
                            + ", route relative to changed=" + routeNodes + ", width=" + villager.getBbWidth()
                            + ", height=" + villager.getBbHeight() + ", step=" + villager.maxUpStep());
            if (!invalidates) {
                helper.getLevel().setBlock(changed, before, 3);
                helper.assertTrue(PathRequestDiagnostics.recomputeSnapshot(villager).blockUpdates()
                                == initial.blockUpdates() && villager.getNavigation().getPath() == activePath,
                        "reverse toggle invalidated or replaced the retained route");
                if (partial) {
                    BlockState iron = helper.getLevel().getBlockState(target.west());
                    helper.getLevel().setBlock(target.west(), iron.setValue(BlockStateProperties.OPEN, true), 3);
                    helper.assertTrue(PathRequestDiagnostics.recomputeSnapshot(villager).blockUpdates() > initial.blockUpdates(),
                            "opening the iron door did not invalidate the partial route");
                    // The second half updates after the first notification. NoAI actors
                    // need a navigation tick to service vanilla's delayed recomputation.
                    helper.runAfterDelay(21, () -> {
                        villager.getNavigation().tick();
                        Path refreshed = villager.getNavigation().getPath();
                        helper.assertTrue(refreshed != null && refreshed.canReach() && refreshed.getTarget().equals(target),
                                "opening the iron door must restore access to " + target + ", got " + refreshed
                                        + ", searches=" + PathRequestDiagnostics.snapshot(villager));
                        helper.succeed();
                    });
                    return;
                }
            }
            helper.succeed();
        });
    }
}
