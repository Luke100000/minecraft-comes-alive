package net.conczin.mca.entity.ai.navigation;

import com.google.common.collect.ImmutableList;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.brain.tasks.WanderOrTeleportToTargetTask;
import net.conczin.mca.gametest.GameTestTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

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
        FORCED_CHUNKS.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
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

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void turningJumpAvoidsLandingBlockedDuringRecomputeCooldown(GameTestHelper helper) {
        crossChangingCorner(helper, true, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void turningJumpWithFreeLandingSurvivesNearbyUpdate(GameTestHelper helper) {
        crossChangingCorner(helper, false, false);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 180)
    public static void turningJumpAllowsTheBrainToRecoverFromABlockedLanding(GameTestHelper helper) {
        crossChangingCorner(helper, true, true);
    }

    private static void crossChangingCorner(GameTestHelper helper, boolean blockLanding, boolean brain) {
        var level = helper.getLevel();
        var tread = helper.absolutePos(new BlockPos(10, 5, 10));
        var start = tread.north().above();
        var landing = tread.west().south().above();
        var goal = tread.west().south(6);
        for (BlockPos pos : BlockPos.betweenClosed(tread.offset(-4, -4, -2), tread.offset(3, 4, 8))) {
            level.setBlockAndUpdate(pos, (pos.getY() == tread.getY() - 4 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
        for (BlockPos pos : List.of(start.below(), tread.below(), tread.west().below(), goal.below())) {
            level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
        }
        for (int i = 0; i < 5; i++) level.setBlockAndUpdate(landing.below().south(i), Blocks.STONE_BRICKS.defaultBlockState());
        var villager = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start).add(-0.3D, 0, 0.2D)).spawn(MobSpawnType.STRUCTURE);
        ACTORS.add(villager);
        villager.getTraits().removeTrait(Traits.DWARFISM);
        villager.getGenetics().setGene(Genetics.SIZE, 0.5F);
        villager.getGenetics().setGene(Genetics.WIDTH, 0.5F);
        villager.refreshDimensions();
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.setOnGround(true);
        var nav = (MCAGroundPathNavigation) villager.getNavigation();
        if (brain) {
            villager.getBrain().addActivity(Activity.CORE, 1, ImmutableList.of(new WanderOrTeleportToTargetTask()));
        } else {
            var path = nav.createPath(goal, 0);
            helper.assertTrue(path != null && path.canReach() && nav.moveTo(path, 0.55D), "Must reach the far end");
        }
        boolean[] primed = {false};
        int[] requests = {0};
        var lastPosition = new Vec3[]{villager.position()};
        float health = villager.getHealth();
        boolean[] crossed = {false};
        boolean[] changed = {false};
        helper.onEachTick(() -> {
            var feet = villager.blockPosition();
            helper.assertTrue(lastPosition[0].distanceToSqr(villager.position()) < 4, "Expected physical movement");
            lastPosition[0] = villager.position();
            if (brain && !feet.equals(goal) && !villager.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
                villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new PersistentPathTarget(goal), 0.55F, 0));
                requests[0]++;
            }
            if (!primed[0] && !nav.isDone()) {
                helper.assertTrue(!brain || nav.hasAdmittedWalkTarget(
                        villager.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).orElseThrow()), "No admitted walk");
                nav.recomputePath();
                primed[0] = true;
            }
            if (!crossed[0] && villager.onGround() && feet.equals(tread)) {
                crossed[0] = true;
                var searches = PathRequestDiagnostics.snapshot(villager);
                level.setBlockAndUpdate(tread.west(), Blocks.STONE_BRICKS.defaultBlockState());
                helper.runAfterDelay(3, () -> {
                    helper.assertTrue(!nav.isDone() && nav.getPath().getNextNodePos().equals(landing) && villager.onGround(),
                            "Expected the diagonal takeoff before the update at " + villager.position()
                                    + " next=" + (nav.isDone() ? null : nav.getPath().getNextNodePos()));
                    if (blockLanding) {
                        level.setBlockAndUpdate(landing, Blocks.STONE_BRICKS.defaultBlockState());
                    } else {
                        helper.runAfterDelay(2, () -> {
                            var current = PathRequestDiagnostics.snapshot(villager);
                            helper.assertTrue(current.ordinarySearches() == searches.ordinarySearches()
                                            && current.extendedSearches() == searches.extendedSearches(),
                                    "A nearby change should not force an early search on an open landing");
                        });
                    }
                    changed[0] = true;
                });
            }
            helper.assertTrue(villager.getY() >= tread.getY() && villager.getHealth() == health && villager.hurtTime == 0,
                    "Fell from the corner at " + villager.position() + ", tick " + helper.getTick());
            if (changed[0] && feet.equals(goal) && villager.onGround()) {
                helper.assertTrue(!brain || requests[0] <= 2, "Unnecessary reissues " + requests[0]);
                helper.succeed();
            }
        });
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void blockedRiseOnFirstWaypointDoesNotLaunchTheVillager(GameTestHelper helper) {
        var level = helper.getLevel();
        var start = helper.absolutePos(new BlockPos(10, 4, 10));
        var goal = start.east(4).above();
        var landing = start.east().above();
        for (BlockPos pos : BlockPos.betweenClosed(start.offset(-2, -1, -3), start.offset(6, 4, 3))) {
            int floor = pos.getX() > start.getX() ? start.getY() : start.getY() - 1;
            level.setBlockAndUpdate(pos, (pos.getY() <= floor ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
        var walker = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(MobSpawnType.STRUCTURE);
        ACTORS.add(walker);
        walker.refreshBrain(level);
        walker.getBrain().removeAllBehaviors();
        walker.setOnGround(true);
        var nav = (MCAGroundPathNavigation) walker.getNavigation();
        helper.assertTrue(nav.moveTo(nav.createPath(goal, 0), 0.55D), "Must reach the upper floor");
        nav.recomputePath();
        var route = nav.getPath();
        helper.assertTrue(route != null && route.canReach() && route.getNextNodePos().equals(start)
                        && route.getNodePos(1).equals(landing), "Expected a first step straight up");
        level.setBlockAndUpdate(landing, Blocks.STONE.defaultBlockState());
        helper.onEachTick(() -> {
            boolean towardWall = Math.abs(walker.getZ() - start.getZ() - 0.5D) < 0.1D;
            if (towardWall && walker.getX() < landing.getX()) {
                helper.assertTrue(walker.getY() <= start.getY(), "Walked into the blocked rise before the next navigation tick");
            }
            if (walker.onGround() && walker.blockPosition().equals(goal)) helper.succeed();
        });
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void shortRouteReplansWhenTheTakeoffCeilingCloses(GameTestHelper helper) {
        approachShortRise(helper, RiseUpdate.AT_TAKEOFF);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void shortRouteReplansWhenTheCeilingClosesDuringCooldown(GameTestHelper helper) {
        approachShortRise(helper, RiseUpdate.DURING_COOLDOWN);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void shortRouteKeepsItsJumpWhenTheNextLaneIsCovered(GameTestHelper helper) {
        approachShortRise(helper, RiseUpdate.NEXT_LANE);
    }

    @GameTest(batch = BATCH, templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 100)
    public static void shortRouteReplansWhenTheCeilingClosesBeforeTheFirstStep(GameTestHelper helper) {
        approachShortRise(helper, RiseUpdate.BEFORE_FIRST_STEP);
    }

    private enum RiseUpdate { AT_TAKEOFF, DURING_COOLDOWN, NEXT_LANE, BEFORE_FIRST_STEP }

    private static void approachShortRise(GameTestHelper helper, RiseUpdate update) {
        var level = helper.getLevel();
        var tread = helper.absolutePos(new BlockPos(10, 4, 10));
        boolean firstStep = update == RiseUpdate.BEFORE_FIRST_STEP;
        var start = firstStep ? tread : tread.south(2);
        var landing = tread.north().above();
        var goal = firstStep ? landing : landing.north();
        for (BlockPos pos : BlockPos.betweenClosed(tread.offset(-3, -1, -4), tread.offset(3, 4, 4))) {
            int floor = pos.getZ() < tread.getZ() ? tread.getY() : tread.getY() - 1;
            level.setBlockAndUpdate(pos, (pos.getY() <= floor ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
        var walker = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(MobSpawnType.STRUCTURE);
        ACTORS.add(walker);
        walker.getTraits().removeTrait(Traits.DWARFISM);
        walker.getGenetics().setGene(Genetics.SIZE, 0.5F);
        walker.refreshDimensions();
        walker.refreshBrain(level);
        walker.getBrain().removeAllBehaviors();
        walker.setOnGround(true);
        var nav = (MCAGroundPathNavigation) walker.getNavigation();
        var route = nav.createPath(goal, 0);
        helper.assertTrue(route != null && route.canReach() && nav.moveTo(route, 0.55D), "Must reach the upper floor");
        if (update == RiseUpdate.DURING_COOLDOWN) nav.recomputePath();
        var admitted = nav.getPath();
        boolean[] changed = {false};
        float health = walker.getHealth();
        if (firstStep) {
            helper.assertTrue(admitted.getNodeCount() == 2 && admitted.getNextNodeIndex() == 0
                    && admitted.getNodePos(1).equals(landing), "Expected an immediate jump");
            level.setBlockAndUpdate(tread.above(2), Blocks.STONE_BRICKS.defaultBlockState());
            changed[0] = true;
        }
        helper.onEachTick(() -> {
            if (!changed[0] && walker.onGround() && walker.blockPosition().equals(tread)
                    && !nav.isDone() && nav.getPath().getNextNodePos().equals(landing)) {
                helper.assertTrue(nav.getPath().getNodeCount() - nav.getPath().getNextNodeIndex() == 2,
                        "Expected the last rise and the goal");
                var edit = update == RiseUpdate.NEXT_LANE ? tread.east() : tread;
                level.setBlockAndUpdate(edit.above(2), Blocks.STONE_BRICKS.defaultBlockState());
                changed[0] = true;
            }
            if (update == RiseUpdate.NEXT_LANE) {
                helper.assertTrue(nav.getPath() == admitted, "An unrelated edit restarted the short route");
            }
            helper.assertTrue(walker.getHealth() == health && walker.hurtTime == 0, "Injured beside the new ceiling");
            if (walker.onGround() && walker.blockPosition().equals(goal)) {
                helper.assertTrue(changed[0], "Did not exercise the takeoff");
                helper.succeed();
            }
        });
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
        ChunkPos min = new ChunkPos(start.offset(-1, 0, -1));
        ChunkPos max = new ChunkPos(target.offset(1, 0, 1));
        for (int x = min.x; x <= max.x; x++) for (int z = min.z; z <= max.z; z++) {
            ChunkPos chunk = new ChunkPos(x, z);
            if (!helper.getLevel().getForcedChunks().contains(chunk.toLong())) FORCED_CHUNKS.add(chunk);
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
                .withPosition(Vec3.atBottomCenterOf(start)).spawn(MobSpawnType.STRUCTURE);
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
