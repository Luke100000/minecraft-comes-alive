package net.conczin.mca.entity.ai.navigation;

import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.PathingBlockInteraction;
import net.conczin.mca.entity.ai.brain.WalkTargetFailureMemory;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedWalkTowardsTask;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

public class MCAGroundPathNavigation extends GroundPathNavigation {
    private static final class BlockUpdate {
        private final BlockPos pos;
        private final BlockState before;
        private final BlockState after;
        private final long seq;
        private boolean collisionChanged;

        private BlockUpdate(BlockPos pos, BlockState before, BlockState after, long seq) {
            this.pos = pos;
            this.before = before;
            this.after = after;
            this.seq = seq;
        }
    }

    private static final ThreadLocal<BlockUpdate> CURRENT_BLOCK_UPDATE = new ThreadLocal<>();
    private static final AtomicLong BLOCK_UPDATE_SEQ = new AtomicLong();
    private static final Map<ServerLevel, Set<MCAGroundPathNavigation>> WAITING_FAILED_SEARCHES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final float REQUIRED_PATH_LENGTH = 48.0F;
    private static final int VISITED_NODES_PER_BLOCK = 16;
    private static final int MAX_EXTENDED_VISITED_NODES = 1_024;
    private static final int FALL_RESYNC_LOOKAHEAD = 2;
    private static final int FALL_RESYNC_HORIZONTAL_DISTANCE = 2;
    private static final int FALL_RESYNC_MIN_VERTICAL_DROP = 2;
    private static final int VANILLA_STUCK_CHECK_INTERVAL = 100;
    private static final double MIN_SLOW_WAYPOINT_PROGRESS = 0.25D;
    private static final long FAILED_EXTENDED_RETRY_TICKS = 100L;
    private static final long MAX_FAILED_EXTENDED_RETRY_TICKS = 800L;
    private static final double FAILED_EXTENDED_RETRY_MOVE_DISTANCE_SQR = 16.0D;
    private static final double FAILED_TARGET_INVALIDATION_RADIUS_SQR = 9.0D;
    private final ClimbTraversal climbTraversal;
    private FailedExtendedSearch failedExtendedSearch;
    // The Brain producer gets its own one-shot wake-up even when navigation
    // has already consumed the changed terrain by recomputing its path.
    private BlockPos pendingProducerRetryInvalidation;
    private boolean recomputingPath;
    private boolean probingPath;
    private Detour detour;
    @Nullable
    private WalkTarget admittedWalkTarget;
    @Nullable
    private Path admittedBrainPath;

    private enum DetourPhase { FLANKING, CROSSING }

    private static final class Detour {
        private final BlockPos destination;
        private final BlockPos physicalTarget;
        private final BlockPos origin;
        private final BlockPos step;
        private double distance;
        private DetourPhase phase = DetourPhase.FLANKING;

        private Detour(BlockPos destination, BlockPos physicalTarget, BlockPos origin, BlockPos step, double distance) {
            this.destination = destination.immutable();
            this.physicalTarget = physicalTarget.immutable();
            this.origin = origin.immutable();
            this.step = step.immutable();
            this.distance = distance;
        }
    }

    private static final class FailedExtendedSearch {
        private final BlockPos target;
        private final BlockPos origin;
        private final float pathLength;
        private long attemptedAt;
        private long retryTicks = FAILED_EXTENDED_RETRY_TICKS;
        private boolean invalidated;
        private long lastCheckedUpdateSeq;

        private FailedExtendedSearch(BlockPos target, BlockPos origin, float pathLength, long attemptedAt) {
            this.target = target.immutable();
            this.origin = origin.immutable();
            this.pathLength = pathLength;
            this.attemptedAt = attemptedAt;
        }
    }

    public MCAGroundPathNavigation(Mob mob, Level level) {
        super(mob, level);
        this.climbTraversal = new ClimbTraversal(mob, level);
    }

    /** Carries the change through vanilla and Lithium's separate navigation callbacks. */
    public static void duringBlockUpdate(BlockPos pos, BlockState before, BlockState after, Runnable update) {
        duringBlockUpdate(null, pos, before, after, update);
    }

    public static void duringBlockUpdate(@Nullable ServerLevel level, BlockPos pos,
                                         BlockState before, BlockState after, Runnable update) {
        BlockUpdate previous = CURRENT_BLOCK_UPDATE.get();
        BlockUpdate current = new BlockUpdate(pos, before, after, BLOCK_UPDATE_SEQ.incrementAndGet());
        CURRENT_BLOCK_UPDATE.set(current);
        try {
            update.run();
            if (level != null && current.collisionChanged) {
                notifySkippedStoppedNavigations(level, pos, current.seq);
            }
        } finally {
            if (previous == null) {
                CURRENT_BLOCK_UPDATE.remove();
            } else {
                CURRENT_BLOCK_UPDATE.set(previous);
            }
        }
    }

    public static void markCurrentBlockUpdateChangedCollision() {
        BlockUpdate current = CURRENT_BLOCK_UPDATE.get();
        if (current != null) {
            current.collisionChanged = true;
        }
    }

    private static void notifySkippedStoppedNavigations(ServerLevel level, BlockPos changed, long updateSeq) {
        MCAGroundPathNavigation[] waiting;
        synchronized (WAITING_FAILED_SEARCHES) {
            Set<MCAGroundPathNavigation> registered = WAITING_FAILED_SEARCHES.get(level);
            if (registered == null || registered.isEmpty()) {
                return;
            }
            waiting = registered.toArray(MCAGroundPathNavigation[]::new);
        }
        for (MCAGroundPathNavigation navigation : waiting) {
            if (navigation == null) {
                continue;
            }
            FailedExtendedSearch failure = navigation.failedExtendedSearch;
            if (failure == null || failure.invalidated
                    || navigation.mob.isRemoved() || !navigation.mob.isAlive()
                    || navigation.mob.level() != level) {
                navigation.unregisterWaitingFailedSearch();
                continue;
            }
            // Vanilla already checked stopped navigators during update.run(); only
            // environments that skip inactive navigators (such as Lithium) reach here.
            if (failure.lastCheckedUpdateSeq != updateSeq) {
                navigation.recordRetryInvalidation(changed);
            }
        }
    }

    public boolean hasClimbablePathContext() {
        return this.climbTraversal.hasPathContext(this.path, this.tick);
    }

    public boolean isTakingDetourTo(BlockPos destination) {
        return this.detour != null && this.detour.destination.equals(destination);
    }

    public boolean isControllingClimbableMovement() {
        return this.climbTraversal.ownsMovement(this.path, this.tick);
    }

    public boolean isDescendingThroughScaffolding() {
        return this.climbTraversal.isDescendingScaffolding(this.path, this.tick);
    }

    /** Keeps a reached, suspended follow pose stable for this tick after its walk path ends. */
    public void holdClimbablePosition() {
        this.climbTraversal.holdPosition(this.tick);
    }

    /**
     * Vanilla owns friction and horizontal travel. When climb traversal moved this tick,
     * preserve only its chosen vertical velocity for the next travel step.
     */
    public Vec3 adjustClimbableTravelMovement(Vec3 movement) {
        return this.climbTraversal.adjustTravelMovement(movement, this.tick);
    }

    @Override
    public Path createPath(BlockPos target, int reachRange) {
        PathRequestDiagnostics.recordNavigationRequest(this.mob);
        WalkTarget walkTarget = this.mob.getBrain()
                .getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElse(null);
        if (this.recomputingPath && this.detour != null
                && ExtendedWalkTowardsTask.isPersistentJourney(walkTarget)
                && this.detour.destination.equals(walkTarget.getTarget().currentBlockPosition())) {
            // Vanilla remembers the physical flank target. Recompute the Brain's
            // logical destination before discarding the invalidated detour.
            clearDetour();
            if (!(walkTarget.getTarget() instanceof MultiTargetPositionTracker)) {
                return super.createPath(walkTarget.getTarget().currentBlockPosition(), reachRange);
            }
        }
        if (this.recomputingPath && walkTarget != null
                && walkTarget.getTarget() instanceof MultiTargetPositionTracker multiTarget) {
            // Brain retains the logical target and can refresh endpoints after a
            // block change; vanilla navigation remembers only its last chosen one.
            return multiTarget.createPath(this, this.mob, reachRange);
        }
        if (isExactStaticWalkTarget(target, walkTarget)) {
            return this.createPath(Set.of(target), 8, false, reachRange);
        }
        return super.createPath(target, reachRange);
    }

    /** Probe with the persistent movement budget without changing the active journey. */
    @Nullable
    public Path createPathForPersistentIntent(Set<BlockPos> targets, int reachRange) {
        return probePersistentIntent(targets, reachRange, Map.of());
    }

    /** Tests persistent-intent destinations with proposed block states, without changing the world or active path. */
    @Nullable
    public Path probePathWithBlockStates(Set<BlockPos> targets, Map<BlockPos, BlockState> proposedStates) {
        return probePersistentIntent(targets, 0, proposedStates);
    }

    @Nullable
    private Path probePersistentIntent(Set<BlockPos> targets, int reachRange, Map<BlockPos, BlockState> proposedStates) {
        float pathLength = Math.max(
                (float)Config.getInstance().getVillagerPathfindingDistance(),
                getOrdinaryPathLength(this.mob)
        );
        return probe(targets, 8, false, reachRange, pathLength, proposedStates);
    }

    /** Reachability query for MCA navigation, with the navigator's normal search as the fallback. */
    @Nullable
    public static Path probePath(PathNavigation navigation, Set<BlockPos> targets, int reachRange) {
        return navigation instanceof MCAGroundPathNavigation mcaNavigation
                ? mcaNavigation.probePath(targets, reachRange) : navigation.createPath(targets, reachRange);
    }

    @Nullable
    public static Path probePath(PathNavigation navigation, BlockPos target, int reachRange) {
        return navigation instanceof MCAGroundPathNavigation mcaNavigation
                ? mcaNavigation.probePath(target, reachRange) : navigation.createPath(target, reachRange);
    }

    /** Addon navigators override this operation with their own verified reachability query. */
    @Nullable
    public Path probePath(Set<BlockPos> targets, int reachRange) {
        return probe(targets, 8, false, reachRange, getOrdinaryPathLength(this.mob));
    }

    @Nullable
    public Path probePath(BlockPos target, int reachRange) {
        // Reuse vanilla's normalization, then dispatch the normalized goals to the virtual probe.
        boolean previous = this.probingPath;
        this.probingPath = true;
        try {
            return super.createPath(target, reachRange);
        } finally {
            this.probingPath = previous;
        }
    }

    @Nullable
    private Path probe(Set<BlockPos> targets, int radiusOffset, boolean above, int reachRange, float pathLength) {
        return probe(targets, radiusOffset, above, reachRange, pathLength, Map.of());
    }

    @Nullable
    private Path probe(Set<BlockPos> targets, int radiusOffset, boolean above, int reachRange, float pathLength,
                       Map<BlockPos, BlockState> proposedStates) {
        PathRequestDiagnostics.recordNavigationRequest(this.mob);
        if (targets.isEmpty() || this.mob.getY() < this.level.getMinY() || !canUpdatePath()) {
            return null;
        }
        BlockPos origin = above ? this.mob.blockPosition().above() : this.mob.blockPosition();
        int radius = (int)(pathLength + radiusOffset);
        var profiler = Profiler.get();
        profiler.push("pathfind");
        try {
            BlockPos min = origin.offset(-radius, -radius, -radius);
            BlockPos max = origin.offset(radius, radius, radius);
            // Use the same native search budget as the live probe so both queries have the same bounds.
            PathNavigationRegion region = proposedStates.isEmpty() ? new PathNavigationRegion(this.level, min, max)
                    : new ProjectedPathNavigationRegion(this.level, min, max, proposedStates);
            Path result = this.pathFinder.findPath(region, this.mob, targets, pathLength, reachRange,
                    this.maxVisitedNodesMultiplier);
            return result == null || result instanceof ProbePath ? result : new ProbePath(result, reachRange);
        } finally {
            profiler.pop();
        }
    }

    @Override
    protected PathFinder createPathFinder(int maxVisitedNodes) {
        MCAWalkNodeEvaluator evaluator = new MCAWalkNodeEvaluator();
        this.nodeEvaluator = evaluator;
        evaluator.setCanPassDoors(true);
        evaluator.setCanOpenDoors(true);
        return new PathFinder(evaluator, Math.max(maxVisitedNodes, Mth.floor(REQUIRED_PATH_LENGTH * VISITED_NODES_PER_BLOCK))) {
            @Override
            public Path findPath(PathNavigationRegion region, Mob mob, Set<BlockPos> targets,
                                 float maxPathLength, int reachRange, float visitedNodesMultiplier) {
                // Attribute refresh can lag a path request, so derive the intended
                // allowance from the requested range and scale against the actual
                // current PathFinder budget, rather than multiplying it twice.
                float ordinaryPathLength = getOrdinaryPathLength(mob);
                int ordinaryBudget = Math.max(1, Mth.floor(ordinaryPathLength * VISITED_NODES_PER_BLOCK));
                int requestedBudget = Math.max(ordinaryBudget, Mth.floor(maxPathLength * VISITED_NODES_PER_BLOCK));
                float effectiveBudget = visitedNodesMultiplier * requestedBudget;
                if (maxPathLength > ordinaryPathLength) {
                    boolean projected = region instanceof ProjectedPathNavigationRegion;
                    PathfindingContext projectedContext = projected
                            ? MCAWalkNodeEvaluator.createProjectedContext(region, mob) : null;
                    Function<BlockPos, PathType> pathType = projectedContext != null
                            ? pos -> evaluator.getPathType(mob, pos, projectedContext)
                            : pos -> getLivePathType(mob, evaluator, pos);
                    CollisionGetter collisions = projected ? region : level;
                    boolean nearbyApproach = false;
                    for (BlockPos target : targets) {
                        if (!requiresExtendedPath(mob, target) && hasWalkableApproach(target, collisions, pathType)) {
                            nearbyApproach = true;
                            break;
                        }
                    }
                    // Nearby walkable destinations can require a route that first
                    // moves away from them. Preserve their configured detour search;
                    // distant or sealed goals retain the smaller progressive budget.
                    if (!nearbyApproach) {
                        // Cap the combined budget without shrinking ordinary searches.
                        effectiveBudget = Math.min(effectiveBudget,
                                Math.max(visitedNodesMultiplier * ordinaryBudget,
                                        MAX_EXTENDED_VISITED_NODES));
                    }
                }
                int intendedAllowance = (int) effectiveBudget;
                int finderBudget = Math.max(1, this.maxVisitedNodes);
                float effectiveMultiplier = (float) intendedAllowance / finderBudget;
                // Vanilla truncates the product. Correct a float round-trip undershoot
                // so a stale follow-range budget cannot remove an ordinary search node.
                if ((int) (finderBudget * effectiveMultiplier) < intendedAllowance) {
                    effectiveMultiplier = Math.nextUp(effectiveMultiplier);
                }
                boolean diagnosticsEnabled = PathRequestDiagnostics.enabled();
                long startedNanos = diagnosticsEnabled ? System.nanoTime() : 0L;
                Path result = super.findPath(region, mob, targets, maxPathLength, reachRange,
                        effectiveMultiplier);
                if (diagnosticsEnabled) {
                    PathRequestDiagnostics.recordSearch(mob, System.nanoTime() - startedNanos,
                            maxPathLength > getOrdinaryPathLength(mob), evaluator.expandedNodes());
                }
                result = trimUnsupportedPartialClimb(result, region, mob, evaluator);
                // A normal search result can also be queued while the caller searches for another destination.
                return result == null ? null : new ProbePath(result, reachRange);
            }
        };
    }

    @Nullable
    private static Path trimUnsupportedPartialClimb(@Nullable Path path, PathNavigationRegion region,
                                                     Mob mob, MCAWalkNodeEvaluator evaluator) {
        boolean terminal = evaluator.consumeTerminalClimb(path == null ? null : path.getEndNode());
        if (!terminal || path == null || path.canReach() || path.getNodeCount() < 2) return path;
        int end = path.getNodeCount() - 1;
        BlockPos endpoint = path.getNodePos(end);
        if (PathNodeGeometry.hasStandingSupport(region, mob,
                PathNodeGeometry.bodyAt(mob, PathNodeGeometry.climbingPosition(endpoint)))) {
            return path;
        }

        // A partial route may favor height gained on a vine or ladder even when
        // there is no reachable exit. Keep its walking or descending prefix.
        int lowest = end;
        for (int i = end; i > 0 && region.getBlockState(path.getNodePos(i)).is(BlockTags.CLIMBABLE); i--) {
            if (path.getNode(i - 1).y < path.getNode(lowest).y) {
                lowest = i - 1;
            }
        }
        if (lowest == end) return path;

        // Path caches distance to its endpoint at construction, so rebuild the
        // prefix rather than truncating its nodes in place.
        List<Node> nodes = new ArrayList<>(lowest + 1);
        for (int i = 0; i <= lowest; i++) nodes.add(path.getNode(i));
        return new Path(nodes, path.getTarget(), false);
    }

    @Override
    protected Path createPath(Set<BlockPos> targets, int radiusOffset, boolean above, int reachRange) {
        float ordinaryPathLength = getOrdinaryPathLength(this.mob);
        if (this.probingPath) {
            return probePath(targets, reachRange);
        }
        WalkTarget walkTarget = this.mob.getBrain()
                .getMemoryInternal(MemoryModuleType.WALK_TARGET)
                .orElse(null);
        if (targetsCurrentPersistentWalkTarget(targets, walkTarget)) {
            BlockPos target = walkTarget.getTarget().currentBlockPosition();
            // Invalidate even when the next ordinary path is useful and returns early.
            // Otherwise a villager can move away, make progress, and come back to a
            // stale failed-search backoff at its original position.
            boolean suppressExtended = skipRepeatedFailedExtendedSearch(target);
            float extendedPathLength = Math.max(
                    (float)Config.getInstance().getVillagerPathfindingDistance(),
                    ordinaryPathLength
            );
            if (!suppressExtended && this.failedExtendedSearch != null
                    && extendedPathLength > ordinaryPathLength) {
                // A previous full search already exhausted the ordinary frontier.
                // Retry that search directly instead of expanding it twice.
                return runExtendedSearch(target, targets, radiusOffset, above, reachRange,
                        extendedPathLength, null);
            }
            if (requiresExtendedPath(this.mob, target)) {
                if (!suppressExtended && hasFailureEvidenceFor(target)
                        && extendedPathLength > ordinaryPathLength) {
                    return runExtendedSearch(target, targets, radiusOffset, above, reachRange,
                            extendedPathLength, null);
                }
                Path path = super.createPath(
                        targets, radiusOffset, above, reachRange, ordinaryPathLength
                );
                if (suppressExtended) {
                    PathRequestDiagnostics.recordSuppressedExtendedSearch(this.mob);
                }
                if (path != null && path.canReach()) {
                    clearFailedExtendedSearch();
                }
                return path;
            }

            Path ordinaryPath = super.createPath(targets, radiusOffset, above, reachRange, ordinaryPathLength);
            if (ordinaryPath != null && ordinaryPath.canReach()) {
                clearFailedExtendedSearch();
            }
            if (ordinaryPath == null
                    || ordinaryPath.canReach()
                    || isUsefulPartialPath(ordinaryPath, targets)
                    || extendedPathLength <= ordinaryPathLength) {
                return ordinaryPath;
            }

            if (suppressExtended) {
                PathRequestDiagnostics.recordSuppressedExtendedSearch(this.mob);
                return ordinaryPath;
            }

            Path extendedPath = runExtendedSearch(target, targets, radiusOffset, above, reachRange,
                    extendedPathLength, ordinaryPath);
            return preferEscalatedPath(ordinaryPath, extendedPath);
        }
        return super.createPath(targets, radiusOffset, above, reachRange, ordinaryPathLength);
    }

    @Override
    public int getSurfaceY() {
        if (this.mob.isInWater() && this.canFloat()) {
            int surfaceY = this.mob.getBlockY();
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(this.mob.getX(), surfaceY, this.mob.getZ());
            int steps = 0;

            while (this.level.getFluidState(pos).is(FluidTags.WATER)) {
                pos.setY(++surfaceY);
                if (++steps > 16) {
                    return this.mob.getBlockY();
                }
            }

            return surfaceY;
        }

        return Mth.floor(this.mob.getY() + 0.5D);
    }

    private Path runExtendedSearch(BlockPos target, Set<BlockPos> targets, int radiusOffset, boolean above,
                                   int reachRange, float extendedPathLength, @Nullable Path ordinaryPath) {
        Path extendedPath = super.createPath(targets, radiusOffset, above, reachRange, extendedPathLength);
        updateFailedExtendedSearch(target, targets, extendedPath, ordinaryPath, extendedPathLength);
        return extendedPath;
    }

    private void updateFailedExtendedSearch(BlockPos target, Set<BlockPos> requestedTargets,
                                            Path extendedPath, Path ordinaryPath, float pathLength) {
        if (extendedPath == null || (!extendedPath.canReach()
                && !isUsefulPartialPath(extendedPath, requestedTargets)
                && (ordinaryPath == null
                || extendedPath.getDistToTarget() >= ordinaryPath.getDistToTarget()))) {
            if (this.failedExtendedSearch == null || !this.failedExtendedSearch.target.equals(target)) {
                this.failedExtendedSearch = new FailedExtendedSearch(target, this.mob.blockPosition(),
                        pathLength, this.level.getGameTime());
            } else {
                this.failedExtendedSearch.attemptedAt = this.level.getGameTime();
                this.failedExtendedSearch.retryTicks = Math.min(MAX_FAILED_EXTENDED_RETRY_TICKS,
                        this.failedExtendedSearch.retryTicks * 2L);
                this.failedExtendedSearch.invalidated = false;
            }
            registerWaitingFailedSearch();
        } else {
            clearFailedExtendedSearch();
        }
    }

    private boolean skipRepeatedFailedExtendedSearch(BlockPos target) {
        FailedExtendedSearch failure = this.failedExtendedSearch;
        if (failure == null) {
            return false;
        }
        float extendedPathLength = Math.max((float)Config.getInstance().getVillagerPathfindingDistance(),
                getOrdinaryPathLength(this.mob));
        if (!failure.target.equals(target) || !hasFailureEvidenceFor(target)
                || failure.pathLength != extendedPathLength
                || this.mob.blockPosition().distSqr(failure.origin) >= FAILED_EXTENDED_RETRY_MOVE_DISTANCE_SQR) {
            clearFailedExtendedSearch();
            return false;
        }
        if (failure.invalidated && this.recomputingPath) {
            // Native recomputation must not reuse terrain evidence invalidated
            // by a block update. Ordinary requests still honor the backoff
            // until the producer consumes its separate one-shot notification.
            clearFailedExtendedSearch();
            return false;
        }
        long elapsed = this.level.getGameTime() - failure.attemptedAt;
        if (elapsed < 0L) {
            clearFailedExtendedSearch();
            return false;
        }
        return elapsed < failure.retryTicks;
    }

    private void clearFailedExtendedSearch() {
        this.failedExtendedSearch = null;
        unregisterWaitingFailedSearch();
    }

    private void registerWaitingFailedSearch() {
        if (!(this.level instanceof ServerLevel serverLevel)) {
            return;
        }
        synchronized (WAITING_FAILED_SEARCHES) {
            WAITING_FAILED_SEARCHES.computeIfAbsent(
                    serverLevel,
                    ignored -> Collections.newSetFromMap(new WeakHashMap<>())
            ).add(this);
        }
    }

    private void unregisterWaitingFailedSearch() {
        if (!(this.level instanceof ServerLevel serverLevel)) {
            return;
        }
        synchronized (WAITING_FAILED_SEARCHES) {
            Set<MCAGroundPathNavigation> registered = WAITING_FAILED_SEARCHES.get(serverLevel);
            if (registered != null) {
                registered.remove(this);
                if (registered.isEmpty()) {
                    WAITING_FAILED_SEARCHES.remove(serverLevel);
                }
            }
        }
    }

    private boolean isExactStaticWalkTarget(BlockPos target, WalkTarget walkTarget) {
        if (walkTarget == null
                || walkTarget.getCloseEnoughDist() != 0
                || !(walkTarget.getTarget() instanceof BlockPosTracker)
                || !walkTarget.getTarget().currentBlockPosition().equals(target)
                || !this.level.isLoaded(target)) {
            return false;
        }

        BlockState state = this.level.getBlockState(target);
        // GroundPathNavigation raises solid destinations above the block. An open
        // panel can be solid while still admitting the requested standing pose.
        return state.isAir() || state.isPathfindable(PathComputationType.LAND)
                && this.level.noBlockCollision(this.mob,
                        PathNodeGeometry.bodyAt(this.mob, Vec3.atBottomCenterOf(target)));
    }

    private boolean hasFailureEvidenceFor(BlockPos target) {
        return this.mob instanceof VillagerEntityMCA villager
                && WalkTargetFailureMemory.hasFailureFor(villager, target);
    }

    private static Path preferEscalatedPath(Path boundedPath, Path escalatedPath) {
        if (escalatedPath != null
                && (escalatedPath.canReach() || isBetterPartialPath(escalatedPath, boundedPath))) {
            return escalatedPath;
        }
        return boundedPath;
    }

    static boolean isBetterPartialPath(Path candidate, Path current) {
        int distanceComparison = Float.compare(candidate.getDistToTarget(), current.getDistToTarget());
        return distanceComparison < 0
                || (distanceComparison == 0 && candidate.getNodeCount() < current.getNodeCount());
    }

    private boolean targetsCurrentPersistentWalkTarget(Set<BlockPos> targets, WalkTarget walkTarget) {
        if (!ExtendedWalkTowardsTask.isPersistentJourney(walkTarget)) {
            return false;
        }
        if (walkTarget.getTarget() instanceof MultiTargetPositionTracker multiTarget) {
            // Only an owned, durable POI journey may use the expensive search.
            // The logical POI stays the failure identity, but the pathfinder must
            // search the actual physical endpoints (e.g. positions beside a bed).
            return !targets.isEmpty() && targets.equals(multiTarget.getPathTargets(this.mob));
        }
        if (targets.size() != 1) {
            return false;
        }
        BlockPos pathTarget = targets.iterator().next();
        BlockPos logicalTarget = walkTarget.getTarget().currentBlockPosition();
        return pathTarget.getX() == logicalTarget.getX() && pathTarget.getZ() == logicalTarget.getZ();
    }

    public static boolean requiresExtendedPath(Mob mob, BlockPos target) {
        float ordinaryPathLength = getOrdinaryPathLength(mob);
        return mob.blockPosition().distSqr(target) > ordinaryPathLength * ordinaryPathLength;
    }

    public static float getOrdinaryPathLength(Mob mob) {
        return mob.getNavigation().getMaxPathLength();
    }

    public static boolean isUsefulPartialPath(Path path, BlockPos destination) {
        if (path == null
                || path.canReach()
                || path.getNodeCount() < 2
                || path.getTarget().getX() != destination.getX()
                || path.getTarget().getZ() != destination.getZ()
                || path.getEndNode() == null) {
            return false;
        }
        // GroundPathNavigation can move the requested Y to the surface or above
        // a solid destination, including a bed. Measure against the pathfinder's
        // actual target, while keeping a flank waypoint distinct by its column.
        return path.getDistToTarget() < path.getNodePos(0).distManhattan(path.getTarget());
    }

    private static boolean isUsefulPartialPath(Path path, Set<BlockPos> requestedTargets) {
        if (path == null) {
            return false;
        }
        BlockPos pathTarget = path.getTarget();
        for (BlockPos target : requestedTargets) {
            if (target.getX() == pathTarget.getX() && target.getZ() == pathTarget.getZ()) {
                return isUsefulPartialPath(path, pathTarget);
            }
        }
        return false;
    }

    /** Checks useful progress against a journey's physical endpoints, not only its logical POI. */
    public static boolean isUsefulPartialPath(@Nullable Path path, Mob mob, WalkTarget walkTarget) {
        if (walkTarget.getTarget() instanceof MultiTargetPositionTracker multiTarget) {
            return isUsefulPartialPath(path, multiTarget.getPathTargets(mob));
        }
        return isUsefulPartialPath(path, walkTarget.getTarget().currentBlockPosition());
    }

    @Override
    public boolean canCutCorner(PathType type) {
        if (type == PathType.DOOR_OPEN || !super.canCutCorner(type)) {
            return false;
        }
        if (this.path == null || this.path.isDone()
                || this.path.getNextNodeIndex() + 1 >= this.path.getNodeCount()) {
            return true;
        }

        int index = this.path.getNextNodeIndex();
        int currentY = this.path.getNode(index).y;
        int followingY = this.path.getNode(index + 1).y;
        if (followingY <= currentY) {
            return true;
        }

        AABB body = this.mob.getBoundingBox();
        double rise = followingY - body.minY;
        return rise <= 1.0E-4D
                || this.level.noBlockCollision(this.mob, body.expandTowards(0.0D, rise, 0.0D));
    }

    @Override
    public boolean canUpdatePath() {
        if (super.canUpdatePath() || this.mob.onClimbable()) {
            return true;
        }
        return this.climbTraversal.ownsMovement(this.path, this.tick);
    }

    @Override
    public boolean moveTo(@Nullable Path path, double speed) {
        admittedWalkTarget = null;
        admittedBrainPath = null;
        return moveToPath(path, speed);
    }

    private boolean moveToPath(@Nullable Path path, double speed) {
        Path previous = this.path;
        if (!super.moveTo(path, speed)) {
            return false;
        }
        if (path instanceof ProbePath probe) {
            if (previous != this.path || !probe.getTarget().equals(this.targetPos) || this.reachRange != probe.reachRange()) {
                this.resetStuckTimeout();
            }
            this.targetPos = probe.getTarget();
            this.reachRange = probe.reachRange();
        }
        continueSharedPathStep(previous);
        return true;
    }

    /** Called by MoveToTargetSink only after navigation accepts its command. */
    public void rememberAdmittedWalkTarget(WalkTarget command, Path brainPath) {
        admittedWalkTarget = command;
        admittedBrainPath = brainPath;
    }

    public void syncAdmittedPathMemory(WalkTarget command) {
        if (admittedWalkTarget == command) {
            admittedBrainPath = this.mob.getBrain().getMemoryInternal(MemoryModuleType.PATH).orElse(null);
        }
    }

    private boolean ownsPath(@Nullable Path candidate) {
        return candidate != null && (candidate == admittedBrainPath || candidate == this.path);
    }

    /** A rejected sink can clear its attempted PATH, unless another command now owns that same path. */
    public void retireSupersededSink(WalkTarget command, @Nullable Path sinkPath) {
        if (retractWalkTarget(command) || sinkPath == null) return;
        if (admittedWalkTarget != null && ownsPath(sinkPath)) return;
        var brain = this.mob.getBrain();
        if (brain.getMemoryInternal(MemoryModuleType.PATH).orElse(null) == sinkPath) {
            brain.eraseMemory(MemoryModuleType.PATH);
        }
    }

    public boolean retractWalkTarget(WalkTarget command) {
        if (admittedWalkTarget != command) {
            return false;
        }
        Path rememberedPath = this.mob.getBrain().getMemoryInternal(MemoryModuleType.PATH).orElse(null);
        if (ownsPath(rememberedPath)) {
            this.mob.getBrain().eraseMemory(MemoryModuleType.PATH);
        }
        forgetAdmittedWalkTarget(command);
        this.stop();
        return true;
    }

    public void forgetAdmittedWalkTarget(WalkTarget command) {
        if (admittedWalkTarget == command) {
            admittedWalkTarget = null;
            admittedBrainPath = null;
        }
    }

    public boolean hasAdmittedWalkTarget(WalkTarget command) {
        return admittedWalkTarget == command;
    }

    @Override
    public void recomputePath() {
        recomputePath(false);
    }

    private void recomputePath(boolean immediately) {
        if (!canUpdatePath()) {
            this.hasDelayedRecomputation = true;
            return;
        }
        Path previous = this.path;
        this.recomputingPath = true;
        try {
            if (immediately && this.targetPos != null) {
                // An invalidated route with no Brain producer cannot wait for a retry.
                this.path = null;
                this.path = this.createPath(this.targetPos, this.reachRange);
                this.timeLastRecompute = this.level.getGameTime();
                this.hasDelayedRecomputation = false;
            } else {
                super.recomputePath();
            }
        } finally {
            this.recomputingPath = false;
        }
        continueSharedPathStep(previous);
    }

    private void continueSharedPathStep(@Nullable Path previous) {
        Path replacement = this.path;
        if (replacement == null || replacement == previous || replacement.getNextNodeIndex() != 0
                || replacement.getNodeCount() < 2 || previous == null || previous.isDone()
                || previous.getNextNodeIndex() == 0 || !this.mob.onGround()
                || this.mob.isInWater() || this.mob.onClimbable()) {
            return;
        }

        BlockPos passed = previous.getNodePos(previous.getNextNodeIndex() - 1);
        BlockPos next = previous.getNextNodePos();
        if (!passed.equals(replacement.getNodePos(0)) || !next.equals(replacement.getNodePos(1))
                || this.climbTraversal.isClimbable(passed) || this.climbTraversal.isClimbable(next)) {
            return;
        }

        Vec3 position = this.mob.position();
        Vec3 start = replacement.getEntityPosAtNode(this.mob, 0);
        Vec3 forward = getStandingPosition(next, replacement.getEntityPosAtNode(this.mob, 1));
        double dx = forward.x - position.x;
        double dz = forward.z - position.z;
        // Replaying the first node would turn the mob back across the same step.
        if (dx * (start.x - position.x) + dz * (start.z - position.z) < 0.0D && hasClearLevelOrDownwardStep(forward)) {
            replacement.advance();
        }
    }

    private boolean hasClearLevelOrDownwardStep(Vec3 forward) {
        double drop = this.mob.getY() - forward.y;
        if (drop > this.mob.getMaxFallDistance()
                || drop < -PathNodeGeometry.FLOOR_EPSILON
                || !this.level.noBlockCollision(this.mob, this.mob.getBoundingBox().expandTowards(
                        forward.x - this.mob.getX(), 0.0D, forward.z - this.mob.getZ()))) {
            return false;
        }
        return drop <= PathNodeGeometry.FLOOR_EPSILON || this.level.noBlockCollision(this.mob,
                PathNodeGeometry.bodyAt(this.mob, forward).expandTowards(0.0D, drop, 0.0D));
    }

    @Override
    public boolean shouldRecomputePath(BlockPos changed) {
        BlockUpdate update = CURRENT_BLOCK_UPDATE.get();
        return update != null && update.pos.equals(changed)
                ? shouldRecomputePath(changed, update.before, update.after)
                : shouldRecomputePath(changed, null, null);
    }

    public boolean shouldRecomputePath(BlockPos changed, @Nullable BlockState before, @Nullable BlockState after) {
        recordRetryInvalidation(changed);
        if (this.detour != null && (changed.distSqr(this.detour.origin) <= FAILED_TARGET_INVALIDATION_RADIUS_SQR
                || changed.distSqr(this.detour.destination) <= 100.0D)) {
            // A repaired approach near HOME can be far from both the active
            // flank path and its starting point. Keep its logical destination
            // until the native recomputation actually runs.
            PathRequestDiagnostics.recordBlockRecompute(this.mob, changed, this.path);
            return true;
        }
        if (!super.shouldRecomputePath(changed)) {
            return false;
        }

        Path activePath = this.path;
        boolean shouldRecompute;
        if (activePath == null || !activePath.canReach()) {
            // A change outside a partial path can make its destination reachable.
            shouldRecompute = true;
        } else if (before != null && after != null && isOnlyOpenToggle(before, after)
                && togglePreservesRoute(changed, before, after, activePath)) {
            shouldRecompute = false;
        } else {
            // Vanilla's remaining-node-count radius can include blocks many blocks
            // away from an otherwise reachable route. Only invalidate such routes
            // for changes near their remaining nodes, including adjacent obstacles,
            // head clearance and supporting blocks below the villager's feet.
            int horizontalClearance = Mth.ceil(this.mob.getBbWidth() * 0.5F) + 1;
            int aboveClearance = Mth.ceil(this.mob.getBbHeight()) + 1;
            int belowClearance = 2;
            shouldRecompute = false;
            for (int i = activePath.getNextNodeIndex(); i < activePath.getNodeCount(); i++) {
                Node node = activePath.getNode(i);
                if (Math.abs(changed.getX() - node.x) <= horizontalClearance
                        && Math.abs(changed.getZ() - node.z) <= horizontalClearance
                        && changed.getY() >= node.y - belowClearance
                        && changed.getY() <= node.y + aboveClearance) {
                    shouldRecompute = true;
                    break;
                }
            }
            if (!shouldRecompute) {
                shouldRecompute = changed.closerToCenterThan(this.mob.position(), horizontalClearance + 1.0D);
            }
        }

        if (shouldRecompute) {
            PathRequestDiagnostics.recordBlockRecompute(this.mob, changed, activePath);
        }
        return shouldRecompute;
    }

    private static boolean isOnlyOpenToggle(BlockState before, BlockState after) {
        return before.is(after.getBlock()) && before.hasProperty(BlockStateProperties.OPEN)
                && after.hasProperty(BlockStateProperties.OPEN)
                && before.getValue(BlockStateProperties.OPEN) != after.getValue(BlockStateProperties.OPEN)
                && before.setValue(BlockStateProperties.OPEN, after.getValue(BlockStateProperties.OPEN)).equals(after);
    }

    private boolean togglePreservesRoute(BlockPos changed, BlockState before, BlockState after, Path route) {
        if (PathingBlockInteraction.isHandOpenableTrapDoor(after)) {
            return trapdoorIsClearOfRoute(changed, before, after, route);
        }
        boolean door = after.getBlock().getClass() == DoorBlock.class
                && PathingBlockInteraction.canInteractWithDoor(after);
        boolean gate = after.getBlock().getClass() == FenceGateBlock.class
                && PathingBlockInteraction.canInteractWithFenceGate(after);
        if ((!door && !gate) || this.mob.getBbWidth() >= 1.0F) return false;
        if (door && clearedDoorToggleCannotAffectRoute(changed, before, after, route)) return true;

        BlockPos base = door && after.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER
                ? changed.below() : changed;
        boolean crosses = false;
        for (int i = Math.max(0, route.getNextNodeIndex() - 1); i < route.getNodeCount(); i++) {
            Node node = route.getNode(i);
            if (node.x != base.getX() || node.z != base.getZ()) continue;
            // A block underneath a node may be supporting it. Turns and vertical
            // transitions also need the ordinary geometry invalidation.
            if ((door && node.y != base.getY())
                    || (gate && (base.getY() < node.y || base.getY() - node.y >= Mth.ceil(this.mob.getBbHeight())))
                    || i == 0 || i == route.getNodeCount() - 1) return false;
            Node previous = route.getNode(i - 1);
            Node next = route.getNode(i + 1);
            if (previous.y != node.y || next.y != node.y
                    || previous.x + next.x != 2 * node.x || previous.z + next.z != 2 * node.z) return false;
            if (!(Math.abs(next.x - previous.x) == 2 && next.z == previous.z)
                    && !(Math.abs(next.z - previous.z) == 2 && next.x == previous.x)) return false;
            if (door && !PathingBlockInteraction.shouldBeOpenForMovement(after,
                    previous.x == next.x ? Direction.Axis.Z : Direction.Axis.X)) return false;
            crosses = true;
        }
        return crosses;
    }

    private boolean clearedDoorToggleCannotAffectRoute(BlockPos changed, BlockState before,
                                                        BlockState after, Path route) {
        if (!route.canReach() || route.isDone() || route.getNextNodeIndex() < 2
                || !isOnlyOpenToggle(before, after)
                || after.getBlock().getClass() != DoorBlock.class
                || !PathingBlockInteraction.canInteractWithDoor(after)) return false;

        BlockPos base = after.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                ? changed.below() : changed;
        BlockPos otherHalf = changed.equals(base) ? base.above() : base;
        if (!this.level.isLoaded(base) || !this.level.isLoaded(base.above())) return false;
        BlockState otherState = this.level.getBlockState(otherHalf);
        if (!otherState.is(after.getBlock())
                || otherState.getValue(DoorBlock.HALF) == after.getValue(DoorBlock.HALF)
                || otherState.getValue(DoorBlock.FACING) != after.getValue(DoorBlock.FACING)
                || otherState.getValue(DoorBlock.HINGE) != after.getValue(DoorBlock.HINGE)) return false;

        boolean passedDoorWaypoint = false;
        for (int i = 0; i < route.getNodeCount(); i++) {
            Node node = route.getNode(i);
            if (node.x != base.getX() || node.z != base.getZ()) continue;
            if (node.y != base.getY() || i >= route.getNextNodeIndex() - 1) return false;
            passedDoorWaypoint = true;
        }
        if (!passedDoorWaypoint) return false;

        CollisionContext context = CollisionContext.of(this.mob);
        VoxelShape panels = Shapes.empty();
        for (DoubleBlockHalf half : DoubleBlockHalf.values()) {
            BlockPos position = half == DoubleBlockHalf.UPPER ? base.above() : base;
            panels = Shapes.or(panels,
                    before.setValue(DoorBlock.HALF, half).getCollisionShape(this.level, position, context)
                            .move(position.getX(), position.getY(), position.getZ()),
                    after.setValue(DoorBlock.HALF, half).getCollisionShape(this.level, position, context)
                            .move(position.getX(), position.getY(), position.getZ()));
        }

        double verticalClearance = this.mob.maxUpStep() + 0.5D;
        AABB previous = this.mob.getBoundingBox().inflate(0.0D, verticalClearance, 0.0D);
        if (Shapes.joinIsNotEmpty(Shapes.create(previous), panels, BooleanOp.AND)) return false;
        for (int i = route.getNextNodeIndex(); i < route.getNodeCount(); i++) {
            BlockPos node = route.getNode(i).asBlockPos();
            if (!this.level.isLoaded(node)) return false;
            Vec3 walkingFeet = PathNodeGeometry.walkingPosition(this.level, node, this.mob);
            if (!Double.isFinite(walkingFeet.y)) return false;
            AABB next = PathNodeGeometry.bodyAt(this.mob, Vec3.atBottomCenterOf(node))
                    .minmax(PathNodeGeometry.bodyAt(this.mob, walkingFeet))
                    .inflate(0.0D, verticalClearance, 0.0D);
            if (Shapes.joinIsNotEmpty(Shapes.create(previous.minmax(next)), panels, BooleanOp.AND)) return false;
            previous = next;
        }
        return true;
    }

    private boolean trapdoorIsClearOfRoute(BlockPos changed, BlockState before, BlockState after, Path route) {
        CollisionContext context = CollisionContext.of(this.mob);
        VoxelShape changedShape = Shapes.or(before.getCollisionShape(this.level, changed, context),
                after.getCollisionShape(this.level, changed, context)).move(changed.getX(), changed.getY(), changed.getZ());
        // Include step clearance and raised standing poses; uncertain hatches retain
        // replanning. In particular, never exempt support blocks or ladder exits.
        double clearance = this.mob.maxUpStep() + 0.5D;
        AABB previous = this.mob.getBoundingBox().expandTowards(0, clearance, 0);
        for (int i = Math.max(0, route.getNextNodeIndex() - 1); i < route.getNodeCount(); i++) {
            AABB next = PathNodeGeometry.bodyAt(this.mob, Vec3.atBottomCenterOf(route.getNode(i).asBlockPos()))
                    .expandTowards(0, clearance, 0);
            AABB sweep = previous.minmax(next);
            if (sweep.maxX > changed.getX() && sweep.minX < changed.getX() + 1
                    && sweep.maxZ > changed.getZ() && sweep.minZ < changed.getZ() + 1
                    && changed.getY() <= Math.max(previous.minY, next.minY)) return false;
            if (Shapes.joinIsNotEmpty(Shapes.create(sweep), changedShape, BooleanOp.AND)) return false;
            previous = next;
        }
        return true;
    }

    private void recordRetryInvalidation(BlockPos changed) {
        FailedExtendedSearch failure = this.failedExtendedSearch;
        if (failure == null) {
            return;
        }
        BlockUpdate update = CURRENT_BLOCK_UPDATE.get();
        if (update != null) {
            failure.lastCheckedUpdateSeq = update.seq;
        }
        if (failure.invalidated || !hasFailureEvidenceFor(failure.target)) {
            return;
        }
        float ordinaryPathLength = getOrdinaryPathLength(this.mob);
        double originDistanceSqr = changed.distSqr(failure.origin);
        double targetDistanceSqr = changed.distSqr(failure.target);
        // A remote change can open a detour, but only paths inside the failed
        // extended search's travel budget can reach the destination through it.
        if (targetDistanceSqr <= FAILED_TARGET_INVALIDATION_RADIUS_SQR
                || originDistanceSqr <= ordinaryPathLength * ordinaryPathLength
                || (originDistanceSqr <= failure.pathLength * failure.pathLength
                && Math.sqrt(originDistanceSqr) + Math.sqrt(targetDistanceSqr) <= failure.pathLength)) {
            failure.invalidated = true;
            pendingProducerRetryInvalidation = failure.target;
            unregisterWaitingFailedSearch();
        }
    }

    public boolean consumeRetryInvalidation(BlockPos target) {
        if (!target.equals(pendingProducerRetryInvalidation)) {
            return false;
        }
        pendingProducerRetryInvalidation = null;
        FailedExtendedSearch failure = this.failedExtendedSearch;
        if (failure != null && failure.invalidated && failure.target.equals(target)) {
            clearFailedExtendedSearch();
        }
        return true;
    }

    private boolean hasNavigationRetryInvalidation(BlockPos target) {
        FailedExtendedSearch failure = this.failedExtendedSearch;
        return failure != null && failure.invalidated && failure.target.equals(target);
    }

    @Override
    public void tick() {
        Path landingPath = this.path;
        boolean awaitingLanding = isAwaitingOrdinaryFinalDescent(landingPath);
        super.tick();
        if (this.path != null && this.path.isDone() && hasUnreachedFinalTarget()) {
            // Vanilla's airborne branch can advance the final node without followThePath.
            // Keep that same admitted node until native movement satisfies its semantic target.
            this.path.setNextNodeIndex(this.path.getNodeCount() - 1);
        } else if (awaitingLanding && this.path == landingPath
                && landingPath.getNextNodeIndex() == landingPath.getNodeCount()) {
            // Matching the final node's X/Z while falling does not establish arrival.
            // Keep the admitted landing and its normal steering until physical descent.
            landingPath.setNextNodeIndex(landingPath.getNodeCount() - 1);
            Vec3 waypoint = landingPath.getNextEntityPos(this.mob);
            this.mob.getMoveControl().setWantedPosition(waypoint.x, getGroundY(waypoint), waypoint.z, this.speedModifier);
        }
        continuePersistentWalkTarget();
        this.climbTraversal.tick(this.path, this.speedModifier, this.tick);
    }

    private boolean isAwaitingOrdinaryFinalDescent(@Nullable Path path) {
        if (path == null || !path.canReach() || path.isDone() || path.getNodeCount() < 2
                || path.getNextNodeIndex() != path.getNodeCount() - 1 || canUpdatePath()) {
            return false;
        }
        WalkTarget target = this.mob.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).orElse(null);
        if (target == null || target.getTarget() instanceof MultiTargetPositionTracker) return false;
        BlockPos landing = path.getNextNodePos();
        return path.getNodePos(path.getNextNodeIndex() - 1).getY() > landing.getY()
                && this.mob.getY() > getStandingPosition(landing, path.getNextEntityPos(this.mob)).y
                + PathNodeGeometry.FLOOR_EPSILON;
    }

    @Override
    public void stop() {
        if (admittedWalkTarget != null) {
            Path rememberedPath = this.mob.getBrain().getMemoryInternal(MemoryModuleType.PATH).orElse(null);
            // PATH also locks out other MoveToTargetSink behaviors until the
            // running sink stops. Retain exact retired ownership for retraction.
            if (ownsPath(rememberedPath)) {
                admittedBrainPath = rememberedPath;
            } else {
                forgetAdmittedWalkTarget(admittedWalkTarget);
            }
        }
        clearDetour();
        super.stop();
    }

    private void continuePersistentWalkTarget() {
        if (this.path == null) {
            clearDetour();
            return;
        }
        if (!this.path.isDone() && this.detour == null) {
            return;
        }
        WalkTarget walkTarget = this.mob.getBrain()
                .getMemoryInternal(MemoryModuleType.WALK_TARGET).orElse(null);
        if (admittedWalkTarget != null && admittedWalkTarget != walkTarget) {
            // A replacement command has not yet been admitted to this physical route.
            clearDetour();
            return;
        }
        if (!ExtendedWalkTowardsTask.isPersistentJourney(walkTarget)) {
            clearDetour();
            return;
        }
        BlockPos destination = walkTarget.getTarget().currentBlockPosition();
        if (this.detour != null && !this.detour.destination.equals(destination)) {
            clearDetour();
        }
        if (!this.path.isDone() || this.isStuck()) {
            return;
        }
        if (MultiTargetPositionTracker.isReached(this.mob, walkTarget.getTarget(),
                walkTarget.getCloseEnoughDist())) {
            clearDetour();
            return;
        }
        if (this.detour != null || (!this.path.canReach()
                && !isUsefulPartialForWalkTarget(this.path, walkTarget))) {
            if (!continueDetour(walkTarget)) {
                failPersistentJourney(destination);
            }
            return;
        }
        if (this.path.canReach()) {
            return;
        }

        // A closer endpoint is not physical progress. Let Brain own the retry if
        // this completed useful partial never left its starting block.
        if (this.mob.blockPosition().equals(this.path.getNodePos(0))) {
            failPersistentJourney(destination);
            return;
        }
        Path nextPath = createPathForWalkTarget(walkTarget);
        if (nextPath == null
                || (!nextPath.canReach() && !isUsefulPartialForWalkTarget(nextPath, walkTarget))) {
            // A useful short segment may end at an obstacle. Try its flank before
            // handing terminal failure back to the producer's retry clock.
            if (!beginDetour(walkTarget, destination)) {
                failPersistentJourney(destination);
            }
            return;
        }
        if (nextPath.canReach()) {
            WalkTargetFailureMemory.clear(this.mob);
        }
        this.moveToPath(nextPath, walkTarget.getSpeedModifier());
    }

    private boolean continueDetour(WalkTarget walkTarget) {
        BlockPos destination = walkTarget.getTarget().currentBlockPosition();
        if (this.detour == null) {
            // A failed extended search already exhausted the ordinary frontier.
            // Re-probe only when its backoff expires or its evidence changes.
            if (!hasNavigationRetryInvalidation(destination) && skipRepeatedFailedExtendedSearch(destination)) {
                return beginDetour(walkTarget, destination);
            }
            Path destinationPath = createPathForWalkTarget(walkTarget);
            if (destinationPath != null
                    && (destinationPath.canReach() || isUsefulPartialForWalkTarget(destinationPath, walkTarget))) {
                if (destinationPath.canReach()) {
                    WalkTargetFailureMemory.clear(this.mob);
                }
                this.moveToPath(destinationPath, walkTarget.getSpeedModifier());
                return true;
            }
            return beginDetour(walkTarget, destination);
        }

        if (walkTarget.getTarget() instanceof MultiTargetPositionTracker multiTarget
                && !multiTarget.getPathTargets(this.mob).contains(this.detour.physicalTarget)) {
            clearDetour();
            return false;
        }
        boolean routeChanged = hasNavigationRetryInvalidation(destination);
        // Short flank legs deliberately move sideways, so immediately searching
        // HOME again often just returns the route back to the obstacle's start.
        // At completed flank legs, a partial path may already cross the old
        // blocked frontier. Otherwise keep flanking or use the bounded crossing.
        Path destinationPath = this.detour.phase == DetourPhase.CROSSING || routeChanged
                || this.detour.distance >= getOrdinaryPathLength(this.mob) * 0.25D
                ? createPathForWalkTarget(walkTarget)
                : null;
        if (destinationPath != null && destinationPath.canReach()) {
            clearDetour();
            WalkTargetFailureMemory.clear(this.mob);
            this.moveToPath(destinationPath, walkTarget.getSpeedModifier());
            return true;
        }

        if (this.detour.phase == DetourPhase.FLANKING
                && destinationPath != null
                && isUsefulPartialForWalkTarget(destinationPath, walkTarget)
                && isUsefulPartialBeyondDetourOrigin(destinationPath, this.detour.origin,
                        destinationPath.getTarget())) {
            this.detour.phase = DetourPhase.CROSSING;
            this.moveToPath(destinationPath, walkTarget.getSpeedModifier());
            return true;
        }

        if (this.detour.phase == DetourPhase.CROSSING) {
            if (isUsefulPartialForWalkTarget(destinationPath, walkTarget)) {
                this.moveToPath(destinationPath, walkTarget.getSpeedModifier());
                return true;
            }
            clearDetour();
            return false;
        }

        if (this.detour.distance >= getOrdinaryPathLength(this.mob)) {
            Path crossing = tryCrossObstacle(this.detour.physicalTarget);
            if (crossing != null) {
                this.detour.phase = DetourPhase.CROSSING;
                this.moveToPath(crossing, walkTarget.getSpeedModifier());
                return true;
            }
        }

        Path continuation = continueFlank();
        if (continuation == null) {
            clearDetour();
            return false;
        }

        this.moveToPath(continuation, walkTarget.getSpeedModifier());
        return true;
    }

    static boolean isUsefulPartialBeyondDetourOrigin(@Nullable Path path, BlockPos origin, BlockPos destination) {
        if (!isUsefulPartialPath(path, destination)) return false;
        BlockPos end = path.getEndNode().asBlockPos();
        double goalX = (double) destination.getX() - origin.getX();
        double goalZ = (double) destination.getZ() - origin.getZ();
        double goalDistanceSqr = goalX * goalX + goalZ * goalZ;
        double forward = ((double) end.getX() - origin.getX()) * goalX
                + ((double) end.getZ() - origin.getZ()) * goalZ;
        // A single block across the origin is not meaningful progress on a long
        // journey; keep flanking until the partial route advances toward the goal.
        double remainingX = (double) destination.getX() - end.getX();
        double remainingZ = (double) destination.getZ() - end.getZ();
        return forward > 0.0D && forward >= goalDistanceSqr * 0.1D
                && remainingX * remainingX + remainingZ * remainingZ < goalDistanceSqr;
    }

    private boolean beginDetour(WalkTarget walkTarget, BlockPos destination) {
        BlockPos physicalTarget = physicalTargetForDetour(walkTarget);
        if (physicalTarget == null || !hasWalkableApproach(physicalTarget)) {
            return false;
        }

        BlockPos origin = this.mob.blockPosition();
        double dx = physicalTarget.getX() + 0.5D - this.mob.getX();
        double dz = physicalTarget.getZ() + 0.5D - this.mob.getZ();
        double horizontalDistance = Math.sqrt(dx * dx + dz * dz);
        if (horizontalDistance < 1.0D) {
            return false;
        }

        double probeDistance = getOrdinaryPathLength(this.mob) * 0.5D;
        double flankX = -dz / horizontalDistance * probeDistance;
        double flankZ = dx / horizontalDistance * probeDistance;
        int preferredSide = ((physicalTarget.getX() ^ physicalTarget.getZ() ^ this.mob.getId()) & 1) == 0 ? 1 : -1;
        Path partialPath = null;
        BlockPos partialCandidate = null;
        for (int side : new int[]{preferredSide, -preferredSide}) {
            BlockPos candidate = BlockPos.containing(
                    this.mob.getX() + flankX * side,
                    this.mob.getY(),
                    this.mob.getZ() + flankZ * side
            );
            Path path = this.probePath(candidate, 0);
            if (path != null && path.getNodeCount() > 1 && path.getEndNode() != null
                    && (path.canReach() || isUsefulPartialPath(path, candidate))
                    && avoidsUnrecoverableDetourDrop(path)) {
                double progress = horizontalDistance(origin, path.getEndNode().asBlockPos());
                if (progress < 1.0D) {
                    continue;
                }
                if (path.canReach()) {
                    this.detour = new Detour(destination, physicalTarget, origin, candidate.subtract(origin), progress);
                    this.moveToPath(path, walkTarget.getSpeedModifier());
                    return true;
                }
                if (partialPath == null) {
                    partialPath = path;
                    partialCandidate = candidate;
                }
            }
        }
        // Keep the opposite side's complete route preferable to a bounded
        // partial search, but retain useful progress when neither side finishes.
        if (partialPath != null) {
            this.detour = new Detour(destination, physicalTarget, origin, partialCandidate.subtract(origin),
                    horizontalDistance(origin, partialPath.getEndNode().asBlockPos()));
            this.moveToPath(partialPath, walkTarget.getSpeedModifier());
            return true;
        }
        return false;
    }

    static PathType getLivePathType(Mob mob, BlockPos pos) {
        return getLivePathType(mob, mob.getNavigation().getNodeEvaluator(), pos);
    }

    static PathType getLivePathType(Mob mob, @Nullable NodeEvaluator evaluator, BlockPos pos) {
        return evaluator != null
                ? evaluator.getPathType(mob, pos)
                : WalkNodeEvaluator.getPathTypeStatic(mob, pos);
    }

    private boolean hasWalkableApproach(BlockPos destination) {
        return hasWalkableApproach(destination, this.level, pos -> getLivePathType(this.mob, this.nodeEvaluator, pos));
    }

    private boolean hasWalkableApproach(BlockPos destination, CollisionGetter collisions,
                                        Function<BlockPos, PathType> pathType) {
        // Recovery eligibility must agree with the evaluator used for real paths:
        // MCA can traverse operable closed gates/doors, open doors, water-bordered
        // landings, and single-block vertical steps into or onto the destination.
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos approach = destination.relative(direction);
            PathType type = pathType.apply(approach);
            if (isPassableApproachType(type)) {
                return true;
            }
            if (type == PathType.OPEN
                    && isPassableApproachType(pathType.apply(approach.below()))
                    && collisions.noBlockCollision(this.mob,
                            PathNodeGeometry.bodyAt(this.mob, Vec3.atBottomCenterOf(approach)))) {
                return true;
            }
            if (type == PathType.BLOCKED
                    && isPassableApproachType(pathType.apply(approach.above()))
                    && collisions.noBlockCollision(this.mob,
                            PathNodeGeometry.bodyAt(this.mob, Vec3.atBottomCenterOf(destination.above())))) {
                return true;
            }
        }
        return false;
    }

    private boolean isPassableApproachType(PathType type) {
        return type != PathType.OPEN
                && type != PathType.WATER
                && type != PathType.FIRE
                && this.mob.getPathfindingMalus(type) >= 0.0F;
    }

    private Path continueFlank() {
        double flankX = this.detour.step.getX() * 0.5D;
        double flankZ = this.detour.step.getZ() * 0.5D;
        double stepDistance = Math.sqrt(flankX * flankX + flankZ * flankZ);
        double maxDetourDistance = Math.max(
                Config.getInstance().getVillagerPathfindingDistance(),
                getOrdinaryPathLength(this.mob)
        );
        if (stepDistance < 1.0D || this.detour.distance + stepDistance > maxDetourDistance) {
            return null;
        }

        BlockPos origin = this.mob.blockPosition();
        BlockPos candidate = BlockPos.containing(
                this.mob.getX() + flankX,
                this.mob.getY(),
                this.mob.getZ() + flankZ
        );
        Path path = this.probePath(candidate, 0);
        if (path == null
                || path.getNodeCount() < 2
                || (!path.canReach() && !isUsefulPartialPath(path, candidate))
                || path.getEndNode() == null
                || !avoidsUnrecoverableDetourDrop(path)) {
            return null;
        }

        double progress = horizontalDistance(origin, path.getEndNode().asBlockPos());
        if (progress < 1.0D) {
            return null;
        }
        this.detour.distance += progress;
        return path;
    }

    static boolean avoidsUnrecoverableDetourDrop(Path path) {
        // A gradual valley can be climbed out of; an abrupt drop may strand a
        // flanking mob even when the pathfinder allows the descent.
        for (int i = 1; i < path.getNodeCount(); i++) {
            if (path.getNode(i - 1).y - path.getNode(i).y > 1) {
                return false;
            }
        }
        return true;
    }

    private Path tryCrossObstacle(BlockPos destination) {
        double flankLength = horizontalDistance(BlockPos.ZERO, this.detour.step);
        if (flankLength < 1.0D) {
            return null;
        }

        double forwardX = this.detour.step.getZ() / flankLength;
        double forwardZ = -this.detour.step.getX() / flankLength;
        double destinationX = destination.getX() + 0.5D - this.mob.getX();
        double destinationZ = destination.getZ() + 0.5D - this.mob.getZ();
        if (forwardX * destinationX + forwardZ * destinationZ < 0.0D) {
            forwardX = -forwardX;
            forwardZ = -forwardZ;
        }

        double probeDistance = getOrdinaryPathLength(this.mob) * 0.25D;
        BlockPos candidate = BlockPos.containing(
                this.mob.getX() + forwardX * probeDistance,
                this.mob.getY(),
                this.mob.getZ() + forwardZ * probeDistance
        );
        Path path = this.probePath(candidate, 0);
        return path != null && path.canReach() && path.getNodeCount() > 1 ? path : null;
    }

    private static double horizontalDistance(BlockPos first, BlockPos second) {
        double dx = first.getX() - second.getX();
        double dz = first.getZ() - second.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private void clearDetour() {
        this.detour = null;
    }

    private Path createPathForWalkTarget(WalkTarget walkTarget) {
        if (walkTarget.getTarget() instanceof MultiTargetPositionTracker multiTarget) {
            return multiTarget.createPath(this, this.mob, 0);
        }
        return this.createPath(walkTarget.getTarget().currentBlockPosition(), 0);
    }

    private boolean isUsefulPartialForWalkTarget(@Nullable Path path, WalkTarget walkTarget) {
        return isUsefulPartialPath(path, this.mob, walkTarget);
    }

    @Nullable
    private BlockPos physicalTargetForDetour(WalkTarget walkTarget) {
        if (!(walkTarget.getTarget() instanceof MultiTargetPositionTracker multiTarget)) {
            return walkTarget.getTarget().currentBlockPosition();
        }
        Set<BlockPos> endpoints = multiTarget.getPathTargets(this.mob);
        if (this.path != null && endpoints.contains(this.path.getTarget())) {
            return this.path.getTarget();
        }
        BlockPos mobPos = this.mob.blockPosition();
        BlockPos nearest = null;
        double bestDistSqr = Double.POSITIVE_INFINITY;
        for (BlockPos endpoint : endpoints) {
            double distSqr = mobPos.distSqr(endpoint);
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr;
                nearest = endpoint;
            }
        }
        return nearest;
    }

    private void failPersistentJourney(BlockPos destination) {
        if (this.mob instanceof VillagerEntityMCA villager
                && !WalkTargetFailureMemory.hasFailureFor(villager, destination)) {
            WalkTargetFailureMemory.record(villager, destination, this.level.getGameTime());
        }
        PathRequestDiagnostics.recordDeferredProducerRetry(this.mob);
        // Release the physical route so the producer controls the next retry.
        this.stop();
    }

    @Override
    protected void followThePath() {
        if (this.path == null || this.path.isDone()) {
            return;
        }

        resynchronizePathAfterFall();
        if (this.path == null || this.path.isDone()) {
            return;
        }

        Vec3 position = this.getTempMobPos();
        if (!this.climbTraversal.followPath(this.path)) {
            int nextIndex = this.path.getNextNodeIndex();
            if (this.mob.onGround() && nextIndex + 1 < this.path.getNodeCount()) {
                double nextFloor = getStandingPosition(this.path.getNextNodePos(),
                        this.path.getNextEntityPos(this.mob)).y;
                if (this.mob.getY() > nextFloor + 1.0E-3D) {
                    Vec3 following = this.path.getEntityPosAtNode(this.mob, nextIndex + 1);
                    if (getGroundY(following) <= this.mob.getY() + 1.0E-3D
                            && !this.level.noBlockCollision(this.mob, this.mob.getBoundingBox().move(
                            following.x - this.mob.getX(), 0.0D, following.z - this.mob.getZ()))) {
                        // Width tolerance can reach a lower waypoint while the body still overlaps
                        // its previous support. Finish that descent before turning under a low ceiling.
                        this.doStuckDetection(position);
                        return;
                    }
                }
            }
            if (this.path.getNextNodeIndex() == this.path.getNodeCount() - 1 && hasUnreachedFinalTarget()) {
                // Logical arrival can precede the producer's interaction pose. Partial and
                // intermediate spans keep the ordinary physical waypoint rules.
                this.doStuckDetection(position);
                return;
            }
            BlockPos next = this.path.getNextNodePos();
            Vec3 standing = getStandingPosition(next, this.path.getNextEntityPos(this.mob));
            if (needsSupportedDiagonalTakeoff(nextIndex, next, standing)) {
                this.doStuckDetection(position);
                return;
            }
            if (standing.y > next.getY() + PathNodeGeometry.FLOOR_EPSILON) {
                // Raw node Y is not the feet height on a passable partial surface.
                // Use the same physical pose as movement instead of first accepting
                // vanilla's raw-node tolerance and then correcting only missed arrivals.
                this.maxDistanceToWaypoint = this.mob.getBbWidth() > 0.75F ? this.mob.getBbWidth() / 2.0F
                        : 0.75F - this.mob.getBbWidth() / 2.0F;
                if (this.mob.onGround() && Math.abs(this.mob.getY() - standing.y) < 0.125D
                        && Math.abs(this.mob.getX() - standing.x) < this.maxDistanceToWaypoint
                        && Math.abs(this.mob.getZ() - standing.z) < this.maxDistanceToWaypoint) {
                    this.path.advance();
                }
                this.doStuckDetection(position);
            } else {
                super.followThePath();
            }
            return;
        }
        this.doStuckDetection(position);
    }

    private boolean needsSupportedDiagonalTakeoff(int index, BlockPos next, Vec3 standing) {
        if (index + 1 >= this.path.getNodeCount() || this.mob.isInLiquid()) return false;
        BlockPos following = this.path.getNodePos(index + 1);
        if (following.getY() <= next.getY() || following.getX() == next.getX()
                || following.getZ() == next.getZ()) return false;

        BlockPos support = next.below();
        if (this.level.isEmptyBlock(next)
                && this.level.getBlockState(support).isCollisionShapeFullBlock(this.level, support)) return false;
        Vec3 landing = getStandingPosition(following, this.path.getEntityPosAtNode(this.mob, index + 1));
        if (landing.y - standing.y <= this.mob.maxUpStep()) return false;

        // A partial tread can tolerate the body at an edge from which it will fall before jumping.
        // Keep walking towards this waypoint until the body can approach the jump on its footing.
        AABB body = this.mob.getBoundingBox();
        if (body.minY < standing.y - PathNodeGeometry.FLOOR_EPSILON) return true;
        double dx = landing.x - this.mob.getX();
        double dz = landing.z - this.mob.getZ();
        double rangeSqr = Math.max(1.0F, this.mob.getBbWidth());
        double distanceSqr = dx * dx + dz * dz;
        if (distanceSqr <= rangeSqr) return false;
        double approach = 1.0D - Math.sqrt(rangeSqr / distanceSqr);
        return !PathNodeGeometry.hasStandingSupport(this.level, this.mob, body.move(dx * approach, 0.0D, dz * approach));
    }

    private boolean hasUnreachedFinalTarget() {
        if (this.path == null || !this.path.canReach() || this.path.getNodeCount() == 0) return false;
        WalkTarget walkTarget = this.mob.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).orElse(null);
        return walkTarget != null && walkTarget.getTarget() instanceof MultiTargetPositionTracker target
                && target.getPathTargets(this.mob).contains(this.path.getTarget())
                && !target.isReached(this.mob, 0);
    }

    @Override
    protected void doStuckDetection(Vec3 position) {
        if (this.path != null && !this.path.isDone()) {
            Node next = this.path.getNextNode();
            if (next.x != this.timeoutCachedNode.getX() || next.y != this.timeoutCachedNode.getY()
                    || next.z != this.timeoutCachedNode.getZ()) {
                // Vanilla accumulates this timer across waypoints. Long MCA routes
                // then time out despite steady progress; time only the current node.
                // Keep vanilla's separate physical-progress check and stalled-node limit.
                this.timeoutTimer = 0L;
            }
            if (hasMadeSlowWaypointProgress(this.path, position)) {
                // Cobwebs and other terrain can reduce actual movement below vanilla's
                // speed-based threshold. Count real approach on this sample and keep the node timeout.
                this.lastStuckCheck = this.tick;
                this.lastStuckCheckPos = position;
            }
        }
        super.doStuckDetection(position);
    }

    private boolean hasMadeSlowWaypointProgress(Path path, Vec3 position) {
        if (this.tick - this.lastStuckCheck <= VANILLA_STUCK_CHECK_INTERVAL
                || this.isStuck() || !this.mob.onGround()) {
            return false;
        }
        Vec3 waypoint = getStandingPosition(path.getNextNodePos(), path.getNextEntityPos(this.mob));
        return this.lastStuckCheckPos.distanceTo(waypoint) - position.distanceTo(waypoint)
                >= MIN_SLOW_WAYPOINT_PROGRESS;
    }

    private void resynchronizePathAfterFall() {
        Path path = this.path;
        if (path == null
                || path.isDone()
                || this.mob.onClimbable()
                || this.climbTraversal.ownsMovement(path, this.tick)) {
            return;
        }

        BlockPos feet = this.mob.blockPosition();
        BlockPos next = path.getNextNodePos();
        if (!this.mob.onGround()) {
            // Once support disappears, a walking waypoint above this water column cannot be reached vertically.
            if (this.mob.isInWater() && this.canFloat()
                    && next.getX() == feet.getX() && next.getZ() == feet.getZ()
                    && this.level.getFluidState(feet).is(FluidTags.WATER)) {
                int surfaceY = getSurfaceY();
                // In deep water the bounded scan returns feet Y, not a proven surface.
                if (surfaceY > feet.getY() && next.getY() > surfaceY) replanAfterFall(path);
            }
            return;
        }

        int currentIndex = path.getNextNodeIndex();
        int verticalGap = next.getY() - feet.getY();
        if (currentIndex == 0 && next.equals(feet.above())
                && next.getY() - this.mob.getY() >= 1.0D && !this.mob.isInLiquid()) {
            // Arrival checks the node height; passable plants can put the movement floor lower.
            Vec3 waypoint = path.getNextEntityPos(this.mob);
            if (this.level.noBlockCollision(this.mob, PathNodeGeometry.bodyAt(this.mob, waypoint)
                    .move(0.0D, -PathNodeGeometry.FLOOR_EPSILON, 0.0D))) {
                // The first waypoint is suspended directly above the landing.
                // Replan from the ground before movement aims at it again.
                replanAfterFall(path);
                return;
            }
        }
        if (verticalGap < FALL_RESYNC_MIN_VERTICAL_DROP) {
            return;
        }

        // Partial-height floors quantize blockPosition downward although the physical body
        // has not fallen two blocks. Preserve the unreached raised waypoint in that case.
        if (next.getY() - this.mob.getBoundingBox().minY < FALL_RESYNC_MIN_VERTICAL_DROP) {
            return;
        }

        int maxIndex = Math.min(path.getNodeCount() - 1, currentIndex + FALL_RESYNC_LOOKAHEAD);
        for (int index = currentIndex + 1; index <= maxIndex; index++) {
            BlockPos candidate = path.getNodePos(index);
            if (candidate.getY() <= feet.getY() + 1 && isHorizontallyNear(feet, candidate)
                    && hasClearLevelOrDownwardStep(getStandingPosition(candidate, path.getEntityPosAtNode(this.mob, index)))) {
                path.setNextNodeIndex(index);
                return;
            }
        }

        replanAfterFall(path);
    }

    private void replanAfterFall(Path path) {
        if (path.getTarget().equals(this.getTargetPos())) {
            this.recomputePath(admittedWalkTarget == null);
        }
        if (this.path != path) {
            return;
        }
        // A delayed recomputation would still belong to the discarded route.
        this.hasDelayedRecomputation = false;
        this.stop();
    }

    private static boolean isHorizontallyNear(BlockPos first, BlockPos second) {
        int dx = first.getX() - second.getX();
        int dz = first.getZ() - second.getZ();
        return dx * dx + dz * dz <= FALL_RESYNC_HORIZONTAL_DISTANCE * FALL_RESYNC_HORIZONTAL_DISTANCE;
    }

    @Override
    protected double getGroundY(Vec3 position) {
        BlockPos targetPos = BlockPos.containing(position);
        return getStandingPosition(targetPos, position).y;
    }

    private Vec3 getStandingPosition(BlockPos node, Vec3 pathPosition) {
        if (this.climbTraversal.isClimbable(node) && this.mob.onClimbable()) {
            return new Vec3(node.getX() + 0.5D, this.mob.getY(), node.getZ() + 0.5D);
        }
        return PathNodeGeometry.walkingPosition(
                this.level, node, this.mob, super.getGroundY(pathPosition));
    }
}
