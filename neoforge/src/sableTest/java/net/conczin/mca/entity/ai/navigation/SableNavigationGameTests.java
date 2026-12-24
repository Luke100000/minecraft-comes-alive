package net.conczin.mca.entity.ai.navigation;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.gametest.GameTestTerrain;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Run explicitly with -PmcaGameTest=SableNavigationGameTests in the disposable GameTest world. */
@PrefixGameTestTemplate(false)
public final class SableNavigationGameTests {
    private static final String BATCH = "mca_sable_navigation";
    private static final String DETOUR = "mca_sable_detour";
    private static final String UPDATES = "mca_sable_updates";
    private static final List<ChunkPos> chunks = new ArrayList<>();
    private static ServerSubLevel ship;
    private static VillagerEntityMCA mob;
    private static VillagerEntityMCA control;
    private static int previousDistance;

    @AfterBatch(batch = UPDATES)
    public static void cleanupUpdates(ServerLevel level) {
        cleanupDetour(level);
    }

    @AfterBatch(batch = DETOUR)
    public static void cleanupDetour(ServerLevel level) {
        Config.getInstance().villagerPathfindingDistance = previousDistance;
        if (control != null) control.discard();
        control = null;
        cleanup(level);
    }

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        if (mob != null) mob.discard();
        if (ship != null && !ship.isRemoved()) {
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        }
        mob = null;
        ship = null;
        chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
        chunks.clear();
    }

    @GameTest(batch = BATCH, templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 100)
    public static void movingScaffoldKeepsProbesCopiesAndPartialPathsConsistent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Keep the physics body near the origin, independent of the runner's random world coordinates.
        BlockPos base = new BlockPos(128, 100, 128);
        GameTestTerrain.prepareFlatArea(helper, base, 4, 7, chunks);
        List<BlockPos> blocks = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(base.offset(-1, 0, -1), base.offset(1, 0, 1))) {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
            blocks.add(pos.immutable());
        }
        for (int i = 1; i <= 3; i++) {
            level.setBlock(base.above(i), Blocks.SCAFFOLDING.defaultBlockState()
                    .setValue(ScaffoldingBlock.DISTANCE, 0).setValue(ScaffoldingBlock.BOTTOM, false), 3);
            blocks.add(base.above(i));
        }
        ship = SubLevelAssemblyHelper.assembleBlocks(level, base, blocks,
                new BoundingBox3i(base.offset(-1, 0, -1), base.offset(1, 3, 1)));
        BlockPos local = ship.getPlot().getCenterBlock().above();
        helper.runAfterDelay(12, () -> {
            Vec3 spawn = ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(local));
            mob = VillagerFactory.newVillager(level).withAge(0).withPosition(spawn.add(0, 0.02, 0))
                    .spawn(MobSpawnType.STRUCTURE);
            mob.refreshBrain(level);
            mob.getBrain().removeAllBehaviors();
            helper.runAfterDelay(3, () -> checkNavigation(helper, local));
        });
    }

    private static void checkNavigation(GameTestHelper helper, BlockPos local) {
        helper.assertTrue(Sable.HELPER.getTrackingSubLevel(mob) == ship && mob.onClimbable(),
                "expected contact with the assembled scaffold");
        MCAGroundPathNavigation navigation = (MCAGroundPathNavigation) mob.getNavigation();
        BlockPos goal = local.above(2);
        BlockPos worldGoal = BlockPos.containing(ship.logicalPose().transformPosition(goal.getCenter()));
        Path route = navigation.createPath(Set.of(worldGoal), 0);
        helper.assertTrue(route != null && route.canReach() && route.getNodeCount() == 3
                && route.getNode(0).asBlockPos().equals(local),
                "expected a real Sable route with three projected rungs");
        Vec3 firstWorld = ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(local));
        BlockPos firstBlock = BlockPos.containing(ship.logicalPose().transformPosition(local.getCenter()));
        helper.assertTrue(!firstBlock.equals(local) && route.getNodePos(0).equals(firstBlock)
                        && route.getNextNodePos().equals(firstBlock)
                        && route.getNextEntityPos(mob).distanceTo(firstWorld) < 0.01,
                "active Sable route must project each getter exactly once");
        Path copy = route.copy();
        BlockPos beyond = BlockPos.containing(ship.logicalPose().transformPosition(local.above(6).getCenter()));
        Path partial = navigation.createPath(Set.of(beyond), 0);
        helper.assertTrue(partial != null && !partial.canReach() && partial.getNodeCount() > 1,
                "expected a partial ascent toward the point above the scaffold");
        List<String> errors = new ArrayList<>();
        if (!MCAGroundPathNavigation.isUsefulPartialPath(partial, beyond)) errors.add("world target rejected");
        if (MCAGroundPathNavigation.isUsefulPartialPath(partial, beyond.east())) errors.add("wrong column accepted");
        BlockPos start = route.getNodePos(0);
        BlockPos across = start.east(8);
        // Sable can recycle a plot without invalidating every position in the world cache.
        // Emulate a previous deck at this currently empty support coordinate, not a live block edit.
        var level = helper.getLevel();
        BlockPos staleSupport = local.east(2).below();
        helper.assertTrue(level.getBlockState(staleSupport).isAir(), "fixture must have no support outside the deck");
        var cache = level.getPathTypeCache();
        cache.invalidate(staleSupport);
        var oldPlot = new ProjectedPathNavigationRegion(level, staleSupport, staleSupport,
                Map.of(staleSupport, Blocks.STONE.defaultBlockState()));
        Path towardEdge;
        try {
            helper.assertTrue(cache.getOrCompute(oldPlot, staleSupport) == net.minecraft.world.level.pathfinder.PathType.BLOCKED,
                    "fixture must prime the stale support classification");
            towardEdge = navigation.probePath(Set.of(across), 0);
        } finally {
            cache.invalidate(staleSupport);
        }
        if (towardEdge == null || towardEdge.canReach() || towardEdge.getNodeCount() <= 1
                || !towardEdge.getNodePos(towardEdge.getNodeCount() - 1).equals(start.east())) {
            var pose = ship.logicalPose();
            var space = SablePathSpace.tracking(mob);
            var plot = ship.getPlot();
            var nodes = towardEdge == null ? List.of() : java.util.stream.IntStream.range(0, towardEdge.getNodeCount())
                    .mapToObj(i -> {
                        var node = towardEdge.getNode(i);
                        var pos = node.asBlockPos();
                        var chunk = plot.getChunk(plot.toLocal(new ChunkPos(pos)));
                        return pos + " -> " + towardEdge.getNodePos(i) + " type=" + node.type
                                + " feet=" + helper.getLevel().getBlockState(pos)
                                + " support=" + helper.getLevel().getBlockState(pos.below())
                                + " plotSupport=" + (chunk == null ? null : chunk.getBlockState(pos.below()));
                    }).toList();
            net.conczin.mca.MCA.LOGGER.error("[Sable regression] localStart=" + local + ", mobWorld=" + mob.position()
                    + ", mobLocal=" + pose.transformPositionInverse(mob.position())
                    + ", worldStart=" + start + ", worldEdge=" + start.east()
                    + ", projectedLocalEdge=" + pose.transformPosition(local.east().getCenter())
                    + ", worldAcross=" + across + ", rawAcross=" + (space == null ? null : space.local(across))
                    + ", plot=" + plot.plotPos + ", bounds=" + plot.getBoundingBox()
                    + ", pose=" + pose.position() + ", orientation=" + pose.orientation()
                    + ", target=" + (towardEdge == null ? null : towardEdge.getTarget())
                    + ", canReach=" + (towardEdge != null && towardEdge.canReach()) + ", nodes=" + nodes);
            helper.fail("expected one reachable step toward the edge; see Sable regression diagnostic in server log");
        }
        if (!MCAGroundPathNavigation.isUsefulPartialBeyondDetourOrigin(towardEdge, start, across))
            errors.add("one real step did not count toward the eight-block destination");
        if (MCAGroundPathNavigation.isUsefulPartialBeyondDetourOrigin(towardEdge, start.east(), towardEdge.getTarget()))
            errors.add("return to the detour origin counted as forward progress");
        if (!copy.getNextNodePos().equals(route.getNextNodePos())
                || copy.getNextEntityPos(mob).distanceTo(mob.position()) > 0.25) errors.add("copy lost projection");
        Vec3 top = ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(goal));
        if (route.getEntityPosAtNode(mob, 2).distanceTo(top) > 0.01) errors.add("lookahead in storage coordinates");
        if (!reaches(navigation.createPath(worldGoal, 0), top)) errors.add("world block target normalized off the scaffold");
        if (!reaches(navigation.probePath(worldGoal, 0), top)) errors.add("single block probe failed");
        Path blocked = navigation.probePathWithBlockStates(Set.of(worldGoal),
                Map.of(worldGoal, Blocks.STONE.defaultBlockState()));
        if (blocked != null && blocked.canReach()) errors.add("ignored a proposed obstruction on the scaffold");
        if (!helper.getLevel().getBlockState(goal).is(Blocks.SCAFFOLDING)) errors.add("probe changed live blocks");
        for (BlockPos target : List.of(goal, worldGoal)) {
            Path probe = navigation.probePath(Set.of(target), 0);
            Path persistent = navigation.createPathForPersistentIntent(Set.of(target), 0);
            if (!reaches(probe, top)) errors.add("unreachable probe " + target);
            if (!reaches(persistent, top)) errors.add("unreachable persistent probe " + target);
        }
        helper.assertTrue(errors.isEmpty(), String.join(", ", errors));
        helper.assertTrue(navigation.moveTo(copy, 0.5D), "could not install the copied route");
        Vector3d initialPose = new Vector3d(ship.logicalPose().position());
        helper.runAfterDelay(5, () -> RigidBodyHandle.of(ship).teleport(
                new Vector3d(initialPose).add(0.5, 0, 0), ship.logicalPose().orientation()));
        helper.succeedWhen(() -> {
            Vec3 moved = ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(goal));
            helper.assertTrue(moved.distanceTo(top) > 0.25 && copy.isDone() && mob.position().distanceTo(moved) < 0.25,
                    "villager failed to follow the moving scaffold to its top");
        });
    }

    private static boolean reaches(Path path, Vec3 top) {
        return path != null && path.canReach() && path.getNodeCount() > 0
                && path.getEntityPosAtNode(mob, path.getNodeCount() - 1).distanceTo(top) < 0.01;
    }

    @GameTest(batch = DETOUR, templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 1200)
    public static void platformDetourWalksAroundTheSameWallAsSolidGround(GameTestHelper helper) {
        previousDistance = Config.getInstance().villagerPathfindingDistance;
        Config.getInstance().villagerPathfindingDistance = 48;
        BlockPos base = new BlockPos(256, 100, 256);
        BlockPos ground = base.east(16);
        ServerLevel level = helper.getLevel();
        GameTestTerrain.ensureEntityTickingChunks(helper, new ChunkPos(base.offset(-6, 0, -44)),
                new ChunkPos(ground.offset(6, 0, 44)), chunks);
        buildWall(level, ground);
        ship = SubLevelAssemblyHelper.assembleBlocks(level, base, buildWall(level, base),
                new BoundingBox3i(base.offset(-3, 0, -41), base.offset(3, 3, 41)));
        helper.runAfterDelay(12, () -> {
            control = walker(level, Vec3.atBottomCenterOf(ground.west().above()));
            BlockPos local = ship.getPlot().getCenterBlock().west().above();
            mob = walker(level, ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(local)));
            helper.runAfterDelay(5, () -> {
                helper.assertTrue(Sable.HELPER.getTrackingSubLevel(mob) == ship && mob.onGround()
                        && Sable.HELPER.getTrackingSubLevel(control) == null && control.onGround(),
                        "walkers must start on their respective floors");
                BlockPos goal = BlockPos.containing(ship.logicalPose().transformPosition(local.east(2).getCenter()));
                BlockPos controlGoal = ground.east().above();
                startDetour(helper, control, controlGoal);
                startDetour(helper, mob, goal);
                boolean[] crossed = new boolean[2];
                helper.succeedWhen(() -> {
                    crossed[0] |= Math.abs(control.getZ() - controlGoal.getZ() - 0.5D) > 37;
                    crossed[1] |= Math.abs(mob.getZ() - goal.getZ() - 0.5D) > 37;
                    helper.assertTrue(crossed[0] && control.getNavigation().isDone() && control.onGround()
                                    && control.position().distanceTo(Vec3.atBottomCenterOf(controlGoal)) < 0.5,
                            "solid ground control failed to round the wall: " + control.position());
                    // The rigid body settles slightly below integer Y. Measure from its actual surface.
                    Vec3 landing = ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(local.east(2)));
                    helper.assertTrue(crossed[1] && mob.getNavigation().isDone() && mob.onGround()
                                    && Sable.HELPER.getTrackingSubLevel(mob) == ship && mob.position().distanceTo(landing) < 0.5,
                            "platform detour stopped at " + mob.position() + " searches=" + PathRequestDiagnostics.snapshot(mob));
                    helper.assertTrue(PathRequestDiagnostics.snapshot(mob).ordinarySearches()
                                    <= PathRequestDiagnostics.snapshot(control).ordinarySearches() + 2,
                            "platform detour kept retrying the same obstruction");
                });
            });
        });
    }

    @GameTest(batch = UPDATES, templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 360)
    public static void platformHandlesNearbySearchArrivalAndBlockChanges(GameTestHelper helper) {
        previousDistance = Config.getInstance().villagerPathfindingDistance;
        Config.getInstance().villagerPathfindingDistance = 160;
        ServerLevel level = helper.getLevel();
        BlockPos base = new BlockPos(384, 100, 384);
        BlockPos ground = base.east(48);
        GameTestTerrain.ensureEntityTickingChunks(helper, new ChunkPos(base.offset(-34, 0, -44)),
                new ChunkPos(ground.offset(6, 0, 44)), chunks);
        buildWall(level, ground, 31);
        ship = SubLevelAssemblyHelper.assembleBlocks(level, base, buildWall(level, base, 31),
                new BoundingBox3i(base.offset(-31, 0, -41), base.offset(3, 3, 41)));
        helper.runAfterDelay(12, () -> {
            BlockPos local = ship.getPlot().getCenterBlock().west().above();
            mob = walker(level, ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(local)));
            control = walker(level, Vec3.atBottomCenterOf(ground.west().above()));
            helper.runAfterDelay(5, () -> checkPlatformUpdates(helper, local, ground));
        });
    }

    private static void checkPlatformUpdates(GameTestHelper helper, BlockPos local, BlockPos ground) {
        helper.assertTrue(Sable.HELPER.getTrackingSubLevel(mob) == ship && mob.onGround(), "not on the platform");
        var navigation = (MCAGroundPathNavigation) mob.getNavigation();
        BlockPos start = BlockPos.containing(ship.logicalPose().transformPosition(local.getCenter()));
        var errors = new ArrayList<String>();
        var normal = (MCAGroundPathNavigation) control.getNavigation();
        Path reference = normal.createPathForPersistentIntent(Set.of(ground.east().above()), 0);
        Path extended = navigation.createPathForPersistentIntent(Set.of(start.east(2)), 0);
        helper.assertTrue(reference != null && reference.canReach()
                        && PathRequestDiagnostics.snapshot(control).maxExpandedNodes() > 1024,
                "control must need the nearby extended budget: " + PathRequestDiagnostics.snapshot(control));
        if (extended == null || !extended.canReach())
            errors.add("platform lost the nearby search budget: " + PathRequestDiagnostics.snapshot(mob));

        // Being within vanilla waypoint tolerance must not end an interaction that still needs alignment.
        var target = new AlignmentTarget(start);
        mob.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.5F, 0));
        Path align = navigation.probePath(target.getPathTargets(mob), 0);
        helper.assertTrue(align != null && align.canReach() && align.getNodeCount() == 1
                && navigation.moveTo(align, 0.5D), "expected one final alignment waypoint");
        navigation.tick();
        if (navigation.isDone()) errors.add("completed the world target before alignment");
        mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        navigation.stop();

        BlockPos goal = start.south(12);
        Path route = navigation.probePath(Set.of(goal), 0);
        helper.assertTrue(route != null && route.canReach() && navigation.moveTo(route, 0.8D),
                "expected a straight platform route");
        BlockPos obstacle = local.south(6);
        helper.assertTrue(!navigation.shouldRecomputePath(local.north(30)), "distant edit invalidated the route");
        if (!navigation.shouldRecomputePath(obstacle)) errors.add("missed a block in the middle of the path");
        helper.assertTrue(errors.isEmpty(), String.join(", ", errors));
        helper.getLevel().setBlockAndUpdate(obstacle.above(), Blocks.STONE.defaultBlockState());
        helper.succeedWhen(() -> {
            helper.assertTrue(navigation.getPath() != route, "the real block change never replaced the path");
            Vec3 landing = ship.logicalPose().transformPosition(Vec3.atBottomCenterOf(local.south(12)));
            helper.assertTrue(navigation.isDone() && mob.onGround() && mob.position().distanceTo(landing) < 0.5,
                    "villager did not reach the end of the updated route: " + mob.position());
        });
    }

    private static final class AlignmentTarget extends BlockPosTracker implements MultiTargetPositionTracker {
        AlignmentTarget(BlockPos start) {
            super(start);
        }

        @Override
        public Set<BlockPos> getPathTargets(Mob mob) {
            return Set.of(currentBlockPosition(), currentBlockPosition().south());
        }

        @Override
        public boolean isReached(Mob mob, int distance) {
            return mob.getZ() > currentBlockPosition().getZ() + 0.75D;
        }
    }

    private static List<BlockPos> buildWall(ServerLevel level, BlockPos base) {
        return buildWall(level, base, 3);
    }

    private static List<BlockPos> buildWall(ServerLevel level, BlockPos base, int west) {
        List<BlockPos> blocks = new ArrayList<>();
        // A 48-block search cannot round this wall from the start or from the first 24-block flank.
        for (int z = -41; z <= 41; z++) {
            for (int x = -west; x <= 3; x++) {
                level.setBlock(base.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
                blocks.add(base.offset(x, 0, z));
            }
            if (Math.abs(z) <= 37) {
                for (int y = 1; y <= 3; y++) blocks.add(base.offset(0, y, z));
            }
        }
        for (BlockPos pos : blocks) level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
        return blocks;
    }

    private static VillagerEntityMCA walker(ServerLevel level, Vec3 feet) {
        VillagerEntityMCA villager = VillagerFactory.newVillager(level).withAge(0)
                .withPosition(feet.add(0, 0.02, 0)).spawn(MobSpawnType.STRUCTURE);
        villager.refreshBrain(level);
        villager.getBrain().removeAllBehaviors();
        villager.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(8.0D);
        villager.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.5D);
        return villager;
    }

    private static void startDetour(GameTestHelper helper, VillagerEntityMCA walker, BlockPos goal) {
        walker.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new PersistentPathTarget(goal), 0.8F, 0));
        Path path = walker.getNavigation().createPath(goal, 0);
        helper.assertTrue(path != null && !path.canReach() && walker.getNavigation().moveTo(path, 0.8D),
                "wall should require recovery from a partial route");
    }
}
