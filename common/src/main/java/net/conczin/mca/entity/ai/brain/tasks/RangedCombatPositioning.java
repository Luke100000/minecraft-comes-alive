package net.conczin.mca.entity.ai.brain.tasks;

import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.RangedWeaponHelper;
import net.conczin.mca.entity.ai.StrafeTerrain;
import net.conczin.mca.entity.ai.navigation.CombatEscapePositionTracker;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.conczin.mca.entity.ai.navigation.MultiTargetPositionTracker;
import net.conczin.mca.entity.ai.navigation.PathNodeGeometry;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.*;

final class RangedCombatPositioning {
    private static final int FIRING_HORIZONTAL_RANGE = 8;
    private static final int FIRING_VERTICAL_RANGE = 4;
    private static final double FIRING_LATERAL_STEP = 2.0D;
    private static final int ESCAPE_SEARCH_RADIUS = 8;
    private static final int ESCAPE_ONWARD_LOOKAHEAD = 4;
    private static final int ESCAPE_GRAPH_RADIUS = ESCAPE_SEARCH_RADIUS + ESCAPE_ONWARD_LOOKAHEAD;
    private static final int ESCAPE_VERTICAL_RANGE = 5;
    private static final int ESCAPE_TARGETS_PER_SECTOR = 2;
    private static final int ESCAPE_TARGET_LIMIT = 12;
    private static final List<Direction> HORIZONTAL_DIRECTIONS = List.of(
            Direction.NORTH,
            Direction.SOUTH,
            Direction.WEST,
            Direction.EAST
    );
    private static final double NEARBY_THREAT_RANGE_SQUARED = 256.0D;
    private static final double MIN_USEFUL_DISTANCE_GAIN = 0.5D;
    private static final double MAX_APPROACH_BACKTRACK = 0.5D;
    private static final int[] APPROACH_FORWARD_OFFSETS = {0, 2, 4};
    private static final int[] APPROACH_LATERAL_OFFSETS = {-4, 4, -6, 6};
    private static final int[] CANDIDATE_VERTICAL_OFFSETS = {0, 1, -1, 2, -2};
    private static final double STRAFE_PROBE_STEP = 0.5D;
    private static final double MAX_STRAFE_CLEARANCE = 2.5D;

    private RangedCombatPositioning() {
    }

    static ThreatContext collectThreatContext(Mob entity, LivingEntity attackTarget) {
        List<LivingEntity> hazards = new ArrayList<>();
        List<LivingEntity> escapeThreats = new ArrayList<>();
        entity.getBrain().getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).ifPresent(nearby -> {
            for (LivingEntity candidate : nearby) {
                if (!isNearbyMovementThreat(entity, candidate)
                        || !isEscapeDriver(entity, candidate, attackTarget)) {
                    continue;
                }
                if (entity.getSensing().hasLineOfSight(candidate)) {
                    addEscapeThreat(hazards, candidate);
                }
                addEscapeThreat(escapeThreats, candidate);
            }
        });

        if (attackTarget != null
                && entity.distanceToSqr(attackTarget) <= NEARBY_THREAT_RANGE_SQUARED
                && isNearbyMovementThreat(entity, attackTarget)) {
            addEscapeThreat(hazards, attackTarget);
            addEscapeThreat(escapeThreats, attackTarget);
        }
        LivingEntity lastAttacker = entity.getLastHurtByMob();
        addEscapeThreatIfNearby(entity, escapeThreats, lastAttacker, attackTarget);
        if (lastAttacker != null && entity.distanceToSqr(lastAttacker) <= NEARBY_THREAT_RANGE_SQUARED
                && isNearbyMovementThreat(entity, lastAttacker)) {
            addEscapeThreat(hazards, lastAttacker);
        }

        LivingEntity nearestEscapeThreat = null;
        double nearestDistanceSquared = Double.POSITIVE_INFINITY;
        for (LivingEntity threat : escapeThreats) {
            double distanceSquared = entity.distanceToSqr(threat);
            if (distanceSquared < nearestDistanceSquared) {
                nearestEscapeThreat = threat;
                nearestDistanceSquared = distanceSquared;
            }
        }
        return new ThreatContext(List.copyOf(hazards), List.copyOf(escapeThreats), nearestEscapeThreat);
    }

    private static void addEscapeThreatIfNearby(
            Mob entity,
            List<LivingEntity> escapeThreats,
            LivingEntity candidate,
            LivingEntity attackTarget
    ) {
        if (candidate != null
                && entity.distanceToSqr(candidate) <= NEARBY_THREAT_RANGE_SQUARED
                && isNearbyMovementThreat(entity, candidate)
                && isEscapeDriver(entity, candidate, attackTarget)) {
            addEscapeThreat(escapeThreats, candidate);
        }
    }

    private static void addEscapeThreat(List<LivingEntity> escapeThreats, LivingEntity candidate) {
        if (!escapeThreats.contains(candidate)) {
            escapeThreats.add(candidate);
        }
    }

    static Optional<MultiTargetPositionTracker> findGroupEscapeTarget(
            PathfinderMob entity,
            List<? extends LivingEntity> escapeThreats,
            List<? extends LivingEntity> hazards,
            double desiredDistance
    ) {
        return findEscapeTarget(entity, escapeThreats, hazards, desiredDistance, false);
    }

    static Optional<MultiTargetPositionTracker> findEmergencyEscapeTarget(
            PathfinderMob entity,
            List<? extends LivingEntity> escapeThreats,
            List<? extends LivingEntity> hazards,
            double desiredDistance
    ) {
        return findEscapeTarget(entity, escapeThreats, hazards, desiredDistance, true);
    }

    static Optional<MultiTargetPositionTracker> findRangedEvasionTarget(
            PathfinderMob entity,
            LivingEntity target,
            ThreatContext threats,
            double desiredDistance,
            double attackRangeSquared
    ) {
        return findEscapeTarget(entity, threats.escapeThreats(), threats.hazards(), desiredDistance,
                false, target, attackRangeSquared);
    }

    private static Optional<MultiTargetPositionTracker> findEscapeTarget(
            PathfinderMob entity,
            List<? extends LivingEntity> escapeThreats,
            List<? extends LivingEntity> hazards,
            double desiredDistance,
            boolean emergency
    ) {
        return findEscapeTarget(entity, escapeThreats, hazards, desiredDistance, emergency, null, Double.POSITIVE_INFINITY);
    }

    private static Optional<MultiTargetPositionTracker> findEscapeTarget(
            PathfinderMob entity,
            List<? extends LivingEntity> escapeThreats,
            List<? extends LivingEntity> hazards,
            double desiredDistance,
            boolean emergency,
            LivingEntity firingTarget,
            double attackRangeSquared
    ) {
        if (escapeThreats.isEmpty()) {
            return Optional.empty();
        }

        Vec3 origin = entity.position();
        BlockPos originBlock = entity.blockPosition();
        double currentMinimumDistanceSquared = minimumDistanceSquared(origin, escapeThreats);
        double desiredDistanceSquared = desiredDistance * desiredDistance;
        // Navigation can still carry the mob forward after the last reachable
        // waypoint. Scale the margin with movement speed so faster archers
        // have enough room to coast before crossing the weapon's range.
        double firingWaypointRange = firingTarget == null ? Double.POSITIVE_INFINITY
                : Math.max(0.0D, Math.sqrt(attackRangeSquared)
                        - Math.max(1.0D, entity.getAttributeValue(Attributes.MOVEMENT_SPEED) * 2.0D));
        double firingWaypointRangeSquared = firingWaypointRange * firingWaypointRange;
        List<EscapeCandidate> safeCandidates = new ArrayList<>();
        List<EscapeCandidate> nonClosingCandidates = new ArrayList<>();
        List<EscapeCandidate> emergencyFallbackCandidates = new ArrayList<>();
        EscapeGraph graph = collectReachableEscapePositions(entity, originBlock, true);
        Map<BlockPos, ExitEvidence> exitEvidence = graph.outwardExitEvidence(originBlock);
        Map<BlockPos, Integer> reachablePositions = graph.travelSteps();

        for (Map.Entry<BlockPos, Integer> entry : reachablePositions.entrySet()) {
            BlockPos position = entry.getKey();
            if (position.equals(originBlock)
                    || horizontalDistanceSquared(originBlock, position) > ESCAPE_SEARCH_RADIUS * ESCAPE_SEARCH_RADIUS) {
                continue;
            }

            // WALKABLE_DOOR nodes belong in the reachability graph so escape routing can pass
            // through a closed hand-operable door/gate, but a collision-blocked transit node
            // must never become the final escape target.
            if (!graph.standingPositions().contains(position)) {
                continue;
            }
            Vec3 candidatePosition = graph.walkingPosition(entity, position);
            double candidateMinimumDistanceSquared = minimumDistanceSquared(candidatePosition, escapeThreats);
            if (candidateMinimumDistanceSquared <= currentMinimumDistanceSquared + MIN_USEFUL_DISTANCE_GAIN) {
                continue;
            }
            boolean opensEveryThreat = opensDistanceFromEveryThreat(origin, candidatePosition, escapeThreats);
            boolean preservesHazards = preservesHazardClearance(origin, candidatePosition, hazards)
                    && preservesHazardClearanceAlongSegment(origin, candidatePosition, hazards);
            if (!emergency && (!preservesHazards || !opensEveryThreat)) {
                continue;
            }
            // Ranged evasion must preserve a usable shot rather than buy melee
            // spacing by leaving range and immediately having to approach again.
            // Filter by cheap range/threat geometry first; defer ballistic raycasts until ranked.
            if (firingTarget != null && candidatePosition.distanceToSqr(firingTarget.position()) > firingWaypointRangeSquared) {
                continue;
            }
            OnwardReachability onward = measureOnwardReachability(originBlock, position, graph.edges());
            EscapeCandidate candidate = new EscapeCandidate(
                    position,
                    candidatePosition,
                    candidateMinimumDistanceSquared,
                    minimumDistanceSquared(candidatePosition, hazards),
                    entry.getValue(),
                    exitEvidence.getOrDefault(position, ExitEvidence.NONE),
                    onward.progress(),
                    onward.space(),
                    onward.demonstratedContinuation(),
                    position.getY() - originBlock.getY()
            );
            if (preservesHazards && opensEveryThreat && candidateMinimumDistanceSquared >= desiredDistanceSquared) {
                safeCandidates.add(candidate);
            } else if (preservesHazards && opensEveryThreat) {
                nonClosingCandidates.add(candidate);
            } else if (emergency) {
                emergencyFallbackCandidates.add(candidate);
            }
        }

        Comparator<EscapeCandidate> emergencyComparator = Comparator
                .comparing(EscapeCandidate::exitEvidence)
                .thenComparing(Comparator.comparing(EscapeCandidate::demonstratedContinuation).reversed())
                .thenComparing(Comparator.comparingInt(EscapeCandidate::onwardProgress).reversed())
                .thenComparing(Comparator.comparingInt(EscapeCandidate::elevationGain).reversed())
                .thenComparing(Comparator.comparingInt(EscapeCandidate::onwardSpace).reversed())
                .thenComparing(Comparator.comparingDouble(EscapeCandidate::minimumDistanceSquared).reversed())
                .thenComparing(Comparator.comparingDouble(EscapeCandidate::minimumHazardDistanceSquared).reversed())
                .thenComparingInt(EscapeCandidate::travelSteps);
        Comparator<EscapeCandidate> safeComparator = emergencyComparator
                .thenComparingInt(candidate -> candidate.position().getX())
                .thenComparingInt(candidate -> candidate.position().getY())
                .thenComparingInt(candidate -> candidate.position().getZ());
        safeCandidates.sort(safeComparator);
        nonClosingCandidates.sort(safeComparator);
        emergencyFallbackCandidates.sort(emergencyComparator);
        Optional<MultiTargetPositionTracker> safeTarget = createEscapeTarget(
                entity, origin, safeCandidates, false, emergency, escapeThreats, hazards, firingTarget);
        if (safeTarget.isPresent()) {
            return safeTarget;
        }
        Optional<MultiTargetPositionTracker> nonClosingTarget = createEscapeTarget(
                entity, origin, nonClosingCandidates, false, emergency, escapeThreats, hazards, firingTarget);
        if (nonClosingTarget.isPresent()) {
            return nonClosingTarget;
        }
        return createEscapeTarget(
                entity, origin, emergencyFallbackCandidates, emergency, emergency, escapeThreats, hazards, firingTarget);
    }

    private static EscapeGraph collectReachableEscapePositions(PathfinderMob entity, BlockPos origin) {
        return collectReachableEscapePositions(entity, origin, false);
    }

    private static EscapeGraph collectReachableEscapePositions(
            PathfinderMob entity, BlockPos origin, boolean inspectEscapeBoundary
    ) {
        int horizontalMargin = ESCAPE_GRAPH_RADIUS + 2;
        int verticalMargin = ESCAPE_VERTICAL_RANGE + 4;
        PathNavigationRegion region = new PathNavigationRegion(
                entity.level(),
                origin.offset(-horizontalMargin, -verticalMargin, -horizontalMargin),
                origin.offset(horizontalMargin, verticalMargin, horizontalMargin)
        );
        NodeEvaluator evaluator = entity.getNavigation().getNodeEvaluator();
        PathfindingContext context = new PathfindingContext(region, entity);
        Map<BlockPos, Integer> travelSteps = new LinkedHashMap<>();
        Map<BlockPos, List<BlockPos>> edges = new LinkedHashMap<>();
        Map<BlockPos, ExitEvidence> boundary = inspectEscapeBoundary ? new HashMap<>() : Map.of();
        // Each node is inspected from several adjacent graph cells. Terrain and
        // entity collision cannot change during this synchronous planning call.
        Map<BlockPos, Boolean> safePositions = new HashMap<>();
        Map<BlockPos, Vec3> walkingPositions = new HashMap<>();
        Set<BlockPos> standingPositions = new HashSet<>();
        ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
        travelSteps.put(origin, 0);
        frontier.add(origin);

        boolean originSafe;
        if (evaluator != null) {
            evaluator.prepare(region, entity);
        }
        try {
            originSafe = isSafeEscapePosition(
                    entity, region, evaluator, context, origin, safePositions, walkingPositions, standingPositions);
            while (!frontier.isEmpty()) {
                BlockPos current = frontier.removeFirst();
                int nextTravelSteps = travelSteps.get(current) + 1;
                List<BlockPos> neighbors = new ArrayList<>(4);
                for (Direction direction : HORIZONTAL_DIRECTIONS) {
                    // Each possible landing shares these X/Z coordinates, including a rise or drop.
                    int x = current.getX() + direction.getStepX();
                    int z = current.getZ() + direction.getStepZ();
                    int dx = x - origin.getX();
                    int dz = z - origin.getZ();
                    boolean beyondRadius = dx * dx + dz * dz > ESCAPE_GRAPH_RADIUS * ESCAPE_GRAPH_RADIUS;
                    if (beyondRadius && !inspectEscapeBoundary) {
                        continue;
                    }
                    if (inspectEscapeBoundary && (x >> 4 != current.getX() >> 4 || z >> 4 != current.getZ() >> 4)
                            && !WorldUtils.isBlockLoaded(entity.level(), current.relative(direction))) {
                        boundary.putIfAbsent(current, ExitEvidence.UNKNOWN);
                        continue;
                    }
                    BlockPos next = resolveAdjacentEscapePosition(
                            entity, region, evaluator, context, current, direction,
                            safePositions, walkingPositions, standingPositions);
                    if (next == null) {
                        continue;
                    }
                    if (beyondRadius || Math.abs(next.getY() - origin.getY()) > ESCAPE_VERTICAL_RANGE) {
                        if (inspectEscapeBoundary) {
                            // Inspect one neighboring landing, but never expand the graph past its bounds.
                            boundary.put(current, ExitEvidence.CONTINUES);
                        }
                        continue;
                    }
                    neighbors.add(next);
                    if (travelSteps.containsKey(next)) {
                        continue;
                    }
                    travelSteps.put(next, nextTravelSteps);
                    frontier.addLast(next);
                }
                edges.put(current, List.copyOf(neighbors));
            }
        } finally {
            if (evaluator != null) {
                evaluator.done();
            }
        }
        return new EscapeGraph(travelSteps, edges, walkingPositions, standingPositions, boundary, originSafe);
    }

    private static BlockPos resolveAdjacentEscapePosition(
            PathfinderMob entity,
            PathNavigationRegion region,
            @Nullable NodeEvaluator evaluator,
            PathfindingContext context,
            BlockPos current,
            Direction direction,
            Map<BlockPos, Boolean> safePositions,
            Map<BlockPos, Vec3> walkingPositions,
            Set<BlockPos> standingPositions
    ) {
        BlockPos adjacent = current.relative(direction);
        if (isSafeEscapePosition(entity, region, evaluator, context, adjacent, safePositions, walkingPositions, standingPositions)) {
            return adjacent;
        }
        BlockPos above = adjacent.above();
        if (isSafeEscapePosition(entity, region, evaluator, context, above, safePositions, walkingPositions, standingPositions)) {
            return above;
        }
        BlockPos below = adjacent.below();
        return isSafeEscapePosition(entity, region, evaluator, context, below, safePositions, walkingPositions, standingPositions)
                ? below : null;
    }

    private static boolean isSafeEscapePosition(
            PathfinderMob entity,
            PathNavigationRegion region,
            @Nullable NodeEvaluator evaluator,
            PathfindingContext context,
            BlockPos position,
            Map<BlockPos, Boolean> safePositions,
            Map<BlockPos, Vec3> walkingPositions,
            Set<BlockPos> standingPositions
    ) {
        Boolean cached = safePositions.get(position);
        if (cached != null) {
            return cached;
        }
        Vec3 candidate = walkingPositions.computeIfAbsent(
                position, pos -> PathNodeGeometry.walkingPosition(region, pos, entity));
        PathType pathType = pathTypeAt(evaluator, context, position);
        boolean safe = false;
        if (isTraversablePathType(pathType)) {
            if (hasStandingSpace(entity, region, candidate)) {
                standingPositions.add(position);
                safe = true;
            } else if (pathType == PathType.WALKABLE_DOOR) {
                safe = true;
            }
        }
        safePositions.put(position, safe);
        return safe;
    }

    private static OnwardReachability measureOnwardReachability(
            BlockPos origin,
            BlockPos start,
            Map<BlockPos, List<BlockPos>> edges
    ) {
        int minimumHorizontalDistanceSquared = horizontalDistanceSquared(origin, start);
        int maximumHorizontalDistanceSquared = minimumHorizontalDistanceSquared;
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<OnwardSearchNode> frontier = new ArrayDeque<>();
        boolean demonstratedContinuation = false;
        visited.add(start);
        frontier.add(new OnwardSearchNode(start, 0));

        while (!frontier.isEmpty()) {
            OnwardSearchNode node = frontier.removeFirst();
            if (node.steps() >= ESCAPE_ONWARD_LOOKAHEAD) {
                demonstratedContinuation |= horizontalDistanceSquared(origin, node.position()) > minimumHorizontalDistanceSquared;
                continue;
            }

            for (BlockPos neighbor : edges.getOrDefault(node.position(), List.of())) {
                if (horizontalDistanceSquared(origin, neighbor) >= minimumHorizontalDistanceSquared
                        && visited.add(neighbor)) {
                    maximumHorizontalDistanceSquared = Math.max(
                            maximumHorizontalDistanceSquared,
                            horizontalDistanceSquared(origin, neighbor));
                    frontier.addLast(new OnwardSearchNode(neighbor, node.steps() + 1));
                }
            }
        }
        return new OnwardReachability(
                maximumHorizontalDistanceSquared - minimumHorizontalDistanceSquared,
                visited.size() - 1, demonstratedContinuation);
    }

    private static int horizontalDistanceSquared(BlockPos first, BlockPos second) {
        int x = second.getX() - first.getX();
        int z = second.getZ() - first.getZ();
        return x * x + z * z;
    }

    private static Optional<MultiTargetPositionTracker> createEscapeTarget(
            PathfinderMob entity,
            Vec3 origin,
            List<EscapeCandidate> candidates,
            boolean degraded,
            boolean emergency,
            List<? extends LivingEntity> escapeThreats,
            List<? extends LivingEntity> hazards,
            @Nullable LivingEntity firingTarget
    ) {
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        List<EscapeCandidate> selected = new ArrayList<>();
        int[] perSector = new int[8];
        for (EscapeCandidate candidate : candidates) {
            int sector = escapeSector(origin, candidate.position());
            if (perSector[sector] >= ESCAPE_TARGETS_PER_SECTOR) {
                continue;
            }
            if (firingTarget != null && (!hasLineOfSight(entity, candidate.feet(), firingTarget)
                    || !RangedWeaponHelper.canShootFrom(entity, candidate.feet(), firingTarget))) {
                continue;
            }
            selected.add(candidate);
            perSector[sector]++;
            if (selected.size() >= ESCAPE_TARGET_LIMIT) {
                break;
            }
        }
        if (selected.isEmpty()) {
            return Optional.empty();
        }

        LinkedHashSet<BlockPos> targets = new LinkedHashSet<>();
        List<Set<BlockPos>> ranked = new ArrayList<>(selected.size());
        for (EscapeCandidate candidate : selected) {
            BlockPos block = candidate.position();
            targets.add(block);
            ranked.add(Set.of(block));
        }
        BlockPos preferred = selected.getFirst().position();
        return Optional.of(new EscapePositionTarget(preferred, Set.copyOf(targets), List.copyOf(ranked),
                degraded, emergency, List.copyOf(escapeThreats), List.copyOf(hazards)));
    }

    private static int escapeSector(Vec3 origin, BlockPos candidate) {
        double angle = Math.atan2(candidate.getZ() + 0.5 - origin.z, candidate.getX() + 0.5 - origin.x);
        int sector = (int)Math.floor((angle + Math.PI) / (Math.PI / 4.0D));
        return Math.floorMod(sector, 8);
    }

    private static class CandidatePositionTarget implements MultiTargetPositionTracker {
        private final BlockPos preferred;
        private final Set<BlockPos> targets;

        private CandidatePositionTarget(BlockPos preferred, Set<BlockPos> targets) {
            this.preferred = preferred.immutable();
            this.targets = targets;
        }

        @Override
        public Vec3 currentPosition() {
            return Vec3.atBottomCenterOf(preferred);
        }

        @Override
        public BlockPos currentBlockPosition() {
            return preferred;
        }

        @Override
        public boolean isVisibleBy(LivingEntity livingEntity) {
            return true;
        }

        @Override
        public Set<BlockPos> getPathTargets(Mob mob) {
            return targets;
        }

        @Override
        public boolean isReached(Mob mob, int closeEnoughDistance) {
            for (BlockPos target : targets) {
                int horizontalDistance = Math.abs(target.getX() - mob.getBlockX())
                        + Math.abs(target.getZ() - mob.getBlockZ());
                if (horizontalDistance > closeEnoughDistance) {
                    continue;
                }
                // Native node Y can sit above a slab's physical floor. Match
                // navigation's floor tolerance instead of comparing feet block IDs.
                double floorY = PathNodeGeometry.walkingPosition(mob.level(), target, mob).y;
                if (horizontalDistance + Math.abs(mob.getY() - floorY) <= closeEnoughDistance + 0.125D) {
                    return true;
                }
            }
            return false;
        }
    }

    private static class EscapePositionTarget extends CandidatePositionTarget implements CombatEscapePositionTracker {
        private final List<Set<BlockPos>> ranked;
        private final boolean degraded;
        private final boolean emergency;
        private final List<LivingEntity> originalDrivers;
        private final List<LivingEntity> originalHazards;

        private EscapePositionTarget(BlockPos preferred, Set<BlockPos> targets,
                                     List<Set<BlockPos>> ranked, boolean degraded, boolean emergency,
                                     List<? extends LivingEntity> drivers,
                                     List<? extends LivingEntity> hazards) {
            super(preferred, targets);
            this.ranked = ranked;
            this.degraded = degraded;
            this.emergency = emergency;
            this.originalDrivers = List.copyOf(drivers);
            this.originalHazards = List.copyOf(hazards);
        }

        @Override
        public List<Set<BlockPos>> getRankedPathTargets(Mob mob) {
            return ranked;
        }

        @Override
        public boolean isPathSafe(Mob mob, Path path) {
            return evaluatePathSafety(mob, path, degraded);
        }

        @Override
        public boolean isDegradedEmergencyPathSafe(Mob mob, Path path) {
            return emergency && evaluatePathSafety(mob, path, true);
        }

        private boolean evaluatePathSafety(Mob mob, Path path, boolean degradedSafety) {
            LivingEntity currentTarget = mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            ThreatContext current = collectThreatContext(mob, currentTarget);
            // Direct tactical callers without brain target memory still supply their
            // own living, moving threat references; don't lose those in validation.
            if (current.escapeThreats().isEmpty()) {
                current = new ThreatContext(originalHazards, originalDrivers, null);
            }
            // Clearance may relax for the admitted pursuers, never for a newly
            // active attacker. This policy belongs to the route, including its
            // first validation and native path admission.
            return (!degradedSafety || originalDrivers.containsAll(current.escapeThreats()))
                    && isEscapePathSafe(mob, path, current, degradedSafety);
        }
    }

    private static final class FiringPositionTarget extends EscapePositionTarget {
        private final LivingEntity target;
        private final double attackRangeSquared;

        private FiringPositionTarget(BlockPos preferred, Set<BlockPos> positions, List<Set<BlockPos>> ranked,
                                    LivingEntity target, double attackRangeSquared, ThreatContext threats) {
            super(preferred, positions, ranked, false, false, threats.escapeThreats(), threats.hazards());
            this.target = target;
            this.attackRangeSquared = attackRangeSquared;
        }

        @Override
        public boolean isReached(Mob mob, int closeEnoughDistance) {
            return super.isReached(mob, closeEnoughDistance)
                    && hasUsableShot(mob, target, attackRangeSquared);
        }
    }

    private static boolean hasUsableShot(Mob mob, LivingEntity target, double attackRangeSquared) {
        return mob instanceof PathfinderMob archer
                && RangedWeaponHelper.isValidAttackTarget(mob, target)
                && mob.distanceToSqr(target) <= attackRangeSquared
                && mob.hasLineOfSight(target)
                && RangedWeaponHelper.canShootFrom(archer, mob.position(), target);
    }

    static boolean isEscapePathSafe(Mob mob, Path path, ThreatContext threats, boolean degraded) {
        return isEscapePathSafe(mob, path, threats, degraded, path.getNodeCount());
    }

    private static boolean isEscapePathSafe(Mob mob, Path path, ThreatContext threats,
                                            boolean degraded, int nodeLimit) {
        if (path.getNodeCount() == 0 || path.getNextNodeIndex() >= path.getNodeCount()) {
            return false;
        }
        Vec3 origin = mob.position();
        Vec3 previous = origin;
        double previousFloorY = path.getEntityPosAtNode(mob, Math.max(0, path.getNextNodeIndex() - 1)).y;
        for (int index = path.getNextNodeIndex(); index < nodeLimit; index++) {
            Vec3 next = path.getEntityPosAtNode(mob, index);
            // A jump changes the mob's physical height, not the terrain transition
            // already described by the native path's consecutive floor nodes.
            boolean trappingDrop = previousFloorY - next.y > Math.max(1.0D, mob.maxUpStep()) + 1.0E-3D;
            previousFloorY = next.y;
            // Navigation may retain the center of the block already occupied as its
            // first node. Off-center mobs must not invalidate an outward escape just
            // because that stale starting-center point is marginally closer to a threat.
            if (index == path.getNextNodeIndex() && BlockPos.containing(next).equals(mob.blockPosition())) {
                continue;
            }
            if (trappingDrop || !degraded && (!preservesHazardClearance(origin, next, threats.hazards())
                    || !preservesHazardClearanceAlongSegment(previous, next, threats.hazards()))) {
                return false;
            }
            previous = next;
        }
        return !degraded || minimumDistanceSquared(previous, threats.escapeThreats())
                > minimumDistanceSquared(origin, threats.escapeThreats()) + MIN_USEFUL_DISTANCE_GAIN;
    }

    static Optional<MultiTargetPositionTracker> findFiringTarget(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> hazards,
            double attackRangeSquared
    ) {
        return findFiringTarget(entity, target, hazards, attackRangeSquared,
                collectReachableEscapePositions(entity, entity.blockPosition()));
    }

    static Optional<MultiTargetPositionTracker> findRepositionTarget(
            PathfinderMob entity, LivingEntity target, ThreatContext threats, double attackRangeSquared) {
        EscapeGraph graph = collectReachableEscapePositions(entity, entity.blockPosition());
        Optional<MultiTargetPositionTracker> firing = findFiringTarget(
                entity, target, threats.hazards(), attackRangeSquared, graph);
        if (firing.isPresent()) return firing;
        Optional<MultiTargetPositionTracker> recovery = findRecoveryTarget(
                entity, target, threats, attackRangeSquared, graph, false);
        return recovery.isPresent() ? recovery : findFiringTargetOnNativeRoute(entity, target, threats, attackRangeSquared);
    }

    private static Optional<MultiTargetPositionTracker> findFiringTargetOnNativeRoute(
            PathfinderMob entity, LivingEntity target, ThreatContext threats, double attackRangeSquared) {
        // Straight-line range can be short while the route around cover is long.
        // Let the native pathfinder find that detour; do not widen the local graph
        // repeatedly or publish blind pursuit toward an unreachable enemy.
        Path route = MCAGroundPathNavigation.probePath(entity.getNavigation(), target.blockPosition(), 0);
        if (route == null || !route.canReach()) return Optional.empty();
        double minimumDistanceSquared = Math.min(entity.distanceToSqr(target),
                ArcherMovementTask.KITE_ENTER_DISTANCE_SQUARED);
        for (int index = route.getNextNodeIndex(); index < route.getNodeCount(); index++) {
            BlockPos destination = route.getNodePos(index);
            if (destination.equals(entity.blockPosition())
                    || !isValidFiringPosition(entity, target, threats.hazards(), attackRangeSquared,
                    minimumDistanceSquared, destination)
                    || !isEscapePathSafe(entity, route, threats, false, index + 1)) {
                continue;
            }
            return Optional.of(new FiringPositionTarget(destination, Set.of(destination), List.of(Set.of(destination)),
                    target, attackRangeSquared, threats));
        }
        return Optional.empty();
    }

    private static Optional<MultiTargetPositionTracker> findFiringTarget(
            PathfinderMob entity, LivingEntity target, List<? extends LivingEntity> hazards,
            double attackRangeSquared, EscapeGraph graph) {
        double minimumTargetDistance = Math.min(entity.distanceTo(target), Math.sqrt(ArcherMovementTask.KITE_ENTER_DISTANCE_SQUARED));
        double minimumTargetDistanceSquared = minimumTargetDistance * minimumTargetDistance;
        Set<BlockPos> candidates = new LinkedHashSet<>();

        collectPreferredLateralFiringPositions(
                entity,
                target,
                hazards,
                attackRangeSquared,
                minimumTargetDistanceSquared,
                graph,
                candidates
        );

        // Keep preferred lateral cells as top-ranked tiers, but retain toward/BFS
        // fallbacks within the shared cap in case an endpoint's native A* route fails safety.
        if (candidates.size() < ESCAPE_TARGET_LIMIT) {
            Vec3 toward = target.position().subtract(entity.position()).multiply(1, 0, 1).normalize();
            for (int distance = 2; distance <= FIRING_HORIZONTAL_RANGE && candidates.size() < ESCAPE_TARGET_LIMIT; distance += 2) {
                BlockPos position = findReachableStandingCandidateNear(graph, entity.position().add(toward.scale(distance)));
                if (position != null
                        && isValidGraphFiringPosition(entity, target, hazards, attackRangeSquared,
                        minimumTargetDistanceSquared, graph.walkingPosition(entity, position))) {
                    candidates.add(position);
                }
            }
        }

        if (candidates.size() < ESCAPE_TARGET_LIMIT) {
            // The reachable graph is already available. Search its actual standing
            // positions instead of sampling points that can miss a narrow firing slit
            // or climb through solid terrain onto an unreachable roof.
            BlockPos origin = entity.blockPosition();
            List<BlockPos> nearby = graph.travelSteps().keySet().stream()
                    .filter(position -> !position.equals(origin)
                            && !candidates.contains(position)
                            && graph.standingPositions().contains(position)
                            && horizontalDistanceSquared(origin, position) <= FIRING_HORIZONTAL_RANGE * FIRING_HORIZONTAL_RANGE
                            && Math.abs(position.getY() - origin.getY()) <= FIRING_VERTICAL_RANGE)
                    .filter(position -> {
                        Vec3 feet = graph.walkingPosition(entity, position);
                        double distSq = feet.distanceToSqr(target.position());
                        return distSq <= attackRangeSquared
                                && distSq >= minimumTargetDistanceSquared
                                && preservesHazardClearance(entity.position(), feet, hazards);
                    })
                    .sorted(Comparator.comparingInt(graph.travelSteps()::get))
                    .toList();
            for (BlockPos position : nearby) {
                Vec3 feet = graph.walkingPosition(entity, position);
                if (hasLineOfSight(entity, feet, target)
                        && RangedWeaponHelper.canShootFrom(entity, feet, target)) {
                    candidates.add(position);
                    if (candidates.size() >= ESCAPE_TARGET_LIMIT) {
                        break;
                    }
                }
            }
        }

        return createFiringTarget(candidates, target, hazards, attackRangeSquared);
    }

    static Optional<MultiTargetPositionTracker> findRecoveryTarget(
            PathfinderMob entity, LivingEntity target, ThreatContext threats, double attackRangeSquared) {
        return findRecoveryTarget(entity, target, threats, attackRangeSquared,
                collectReachableEscapePositions(entity, entity.blockPosition()), false);
    }

    static Optional<MultiTargetPositionTracker> findRoomierTarget(
            PathfinderMob entity, LivingEntity target, ThreatContext threats, double attackRangeSquared) {
        return findRecoveryTarget(entity, target, threats, attackRangeSquared,
                collectReachableEscapePositions(entity, entity.blockPosition()), true);
    }

    private static Optional<MultiTargetPositionTracker> findRecoveryTarget(
            PathfinderMob entity, LivingEntity target, ThreatContext threats, double attackRangeSquared,
            EscapeGraph graph, boolean requireMoreRoom) {
        BlockPos origin = entity.blockPosition();
        // The body may still be supported while its centre overhangs a ledge.
        // The graph seed then is not a standing cell; measure the actual footing
        // beside it rather than mistaking the same narrow ledge for more room.
        BlockPos standingOrigin = origin;
        if (!graph.originSafe()) {
            standingOrigin = graph.travelSteps().entrySet().stream()
                    .filter(entry -> entry.getValue() == 1)
                    .min(Comparator.comparingDouble(entry ->
                            graph.walkingPosition(entity, entry.getKey()).distanceToSqr(entity.position())))
                    .map(Map.Entry::getKey).orElse(origin);
        }
        int originSpace = requireMoreRoom
                ? measureOnwardReachability(standingOrigin, standingOrigin, graph.edges()).space() : 0;
        List<RecoveryCandidate> candidates = new ArrayList<>();
        for (var entry : graph.travelSteps().entrySet()) {
            BlockPos position = entry.getKey();
            int distance = horizontalDistanceSquared(origin, position);
            if (distance < 4 || distance > ESCAPE_GRAPH_RADIUS * ESCAPE_GRAPH_RADIUS
                    || !graph.standingPositions().contains(position)) {
                continue;
            }
            Vec3 feet = graph.walkingPosition(entity, position);
            double targetDistance = feet.distanceToSqr(target.position());
            if (targetDistance < ArcherMovementTask.KITE_ENTER_DISTANCE_SQUARED
                    || targetDistance > attackRangeSquared
                    || !preservesHazardClearance(entity.position(), feet, threats.hazards())
                    || !preservesHazardClearanceAlongSegment(entity.position(), feet, threats.hazards())) {
                continue;
            }
            OnwardReachability onward = requireMoreRoom
                    ? measureOnwardReachability(position, position, graph.edges()) : null;
            if (onward != null && (!onward.demonstratedContinuation() || onward.space() <= originSpace)) {
                continue;
            }
            candidates.add(new RecoveryCandidate(position, feet,
                    onward == null ? 0 : onward.space(), entry.getValue()));
        }
        candidates.sort(Comparator.comparingInt(RecoveryCandidate::onwardSpace).reversed()
                .thenComparingInt(RecoveryCandidate::travelSteps));
        Set<BlockPos> exits = new LinkedHashSet<>();
        List<BlockPos> roomierFallbacks = requireMoreRoom ? new ArrayList<>(ESCAPE_TARGET_LIMIT) : List.of();
        for (RecoveryCandidate candidate : candidates) {
            boolean usableShot = hasLineOfSight(entity, candidate.feet(), target)
                    && RangedWeaponHelper.canShootFrom(entity, candidate.feet(), target);
            // Covered travel needs a real shooting destination. A higher cell
            // alone can alternate forever with the next supposedly roomier cell.
            // The graph already includes the lookahead beyond the local firing
            // radius, allowing a route around a corner before sight improves.
            if (usableShot) {
                exits.add(candidate.position());
                if (exits.size() >= ESCAPE_TARGET_LIMIT) {
                    break;
                }
            } else if (requireMoreRoom && roomierFallbacks.size() < ESCAPE_TARGET_LIMIT) {
                roomierFallbacks.add(candidate.position());
            }
        }
        if (requireMoreRoom && exits.size() < ESCAPE_TARGET_LIMIT) {
            for (BlockPos fallback : roomierFallbacks) {
                exits.add(fallback);
                if (exits.size() >= ESCAPE_TARGET_LIMIT) {
                    break;
                }
            }
        }
        if (exits.isEmpty()) {
            return Optional.empty();
        }
        // Recovery shares admission and revalidation of the actual native route
        // with strict escapes, without permitting degraded emergency clearance.
        List<Set<BlockPos>> ranked = exits.stream().map(Set::of).toList();
        if (!requireMoreRoom) {
            return Optional.of(new FiringPositionTarget(exits.iterator().next(), Set.copyOf(exits), ranked,
                    target, attackRangeSquared, threats));
        }
        return Optional.of(new EscapePositionTarget(exits.iterator().next(), Set.copyOf(exits), ranked,
                false, false, threats.escapeThreats(), threats.hazards()));
    }

    private static Optional<MultiTargetPositionTracker> createFiringTarget(
            Set<BlockPos> candidates, LivingEntity target, List<? extends LivingEntity> hazards,
            double attackRangeSquared) {
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        List<Set<BlockPos>> ranked = candidates.stream().map(Set::of).toList();
        return Optional.of(new FiringPositionTarget(candidates.iterator().next(), Set.copyOf(candidates), ranked,
                target, attackRangeSquared, new ThreatContext(List.copyOf(hazards), List.of(), null)));
    }

    private static void collectPreferredLateralFiringPositions(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> hazards,
            double attackRangeSquared,
            double minimumTargetDistanceSquared,
            EscapeGraph graph,
            Set<BlockPos> candidates
    ) {
        Vec3 towardTarget = target.position().subtract(entity.position()).multiply(1.0D, 0.0D, 1.0D);
        if (towardTarget.lengthSqr() < 1.0E-6D) {
            return;
        }

        Vec3 lateral = new Vec3(-towardTarget.z, 0.0D, towardTarget.x).normalize();
        double preferredSign = (entity.getUUID().getLeastSignificantBits() & 1L) == 0L ? 1.0D : -1.0D;
        for (double distance = FIRING_LATERAL_STEP; distance <= FIRING_HORIZONTAL_RANGE; distance += FIRING_LATERAL_STEP) {
            BlockPos preferredCandidate = findReachableStandingCandidateNear(graph,
                    entity.position().add(lateral.scale(distance * preferredSign)));
            if (preferredCandidate != null && isValidGraphFiringPosition(
                    entity,
                    target,
                    hazards,
                    attackRangeSquared,
                    minimumTargetDistanceSquared,
                    graph.walkingPosition(entity, preferredCandidate)
            )) {
                candidates.add(preferredCandidate);
            }

            BlockPos oppositeCandidate = findReachableStandingCandidateNear(graph,
                    entity.position().add(-lateral.x * distance * preferredSign, 0.0D, -lateral.z * distance * preferredSign));
            if (oppositeCandidate != null && isValidGraphFiringPosition(
                    entity,
                    target,
                    hazards,
                    attackRangeSquared,
                    minimumTargetDistanceSquared,
                    graph.walkingPosition(entity, oppositeCandidate)
            )) {
                candidates.add(oppositeCandidate);
            }
        }
    }

    private static boolean isValidGraphFiringPosition(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> hazards,
            double attackRangeSquared,
            double minimumTargetDistanceSquared,
            Vec3 candidate
    ) {
        double candidateTargetDistanceSquared = candidate.distanceToSqr(target.position());
        if (candidateTargetDistanceSquared > attackRangeSquared
                || candidateTargetDistanceSquared < minimumTargetDistanceSquared) {
            return false;
        }

        if (!preservesHazardClearance(entity.position(), candidate, hazards)) {
            return false;
        }

        return hasLineOfSight(entity, candidate, target)
                && RangedWeaponHelper.canShootFrom(entity, candidate, target);
    }

    private static boolean isValidFiringPosition(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> hazards,
            double attackRangeSquared,
            double minimumTargetDistanceSquared,
            BlockPos position
    ) {
        Vec3 candidate = PathNodeGeometry.walkingPosition(entity.level(), position, entity);
        if (!isWalkableDestination(entity, position) || !hasStandingSpace(entity, candidate)) {
            return false;
        }

        return isValidGraphFiringPosition(
                entity, target, hazards, attackRangeSquared, minimumTargetDistanceSquared, candidate);
    }

    static Optional<Vec3> findApproachPosition(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> secondaryHazards
    ) {
        if (secondaryHazards.isEmpty()) {
            return Optional.empty();
        }

        Vec3 origin = entity.position();
        double currentTargetDistance = origin.distanceTo(target.position());
        Vec3 towardTarget = target.position().subtract(origin).multiply(1.0D, 0.0D, 1.0D);
        if (towardTarget.lengthSqr() < 1.0E-6D) {
            return Optional.empty();
        }
        towardTarget = towardTarget.normalize();
        Vec3 lateral = new Vec3(-towardTarget.z, 0.0D, towardTarget.x);

        BlockPos originBlock = entity.blockPosition();
        PathNavigationRegion region = new PathNavigationRegion(
                entity.level(),
                originBlock.offset(-10, -6, -10),
                originBlock.offset(10, 6, 10)
        );
        NodeEvaluator evaluator = entity.getNavigation().getNodeEvaluator();
        PathfindingContext context = new PathfindingContext(region, entity);
        BlockPos best = null;
        double bestTargetDistance = Double.POSITIVE_INFINITY;
        double bestHazardDistanceSquared = Double.NEGATIVE_INFINITY;
        if (evaluator != null) {
            evaluator.prepare(region, entity);
        }
        try {
            for (int forwardOffset : APPROACH_FORWARD_OFFSETS) {
                for (int lateralOffset : APPROACH_LATERAL_OFFSETS) {
                    Vec3 desired = origin
                            .add(towardTarget.scale(forwardOffset))
                            .add(lateral.scale(lateralOffset));
                    BlockPos position = findWalkableCandidateNear(entity, region, evaluator, context, desired);
                    if (position == null) {
                        continue;
                    }
                    Vec3 candidate = PathNodeGeometry.walkingPosition(region, position, entity);

                    double targetDistance = candidate.distanceTo(target.position());
                    if (targetDistance > currentTargetDistance + MAX_APPROACH_BACKTRACK
                            || !preservesHazardClearance(origin, candidate, secondaryHazards)
                            || !preservesHazardClearanceAlongSegment(origin, candidate, secondaryHazards)) {
                        continue;
                    }

                    double hazardDistanceSquared = minimumDistanceSquared(candidate, secondaryHazards);
                    if (targetDistance < bestTargetDistance
                            || targetDistance == bestTargetDistance
                            && hazardDistanceSquared > bestHazardDistanceSquared) {
                        best = position;
                        bestTargetDistance = targetDistance;
                        bestHazardDistanceSquared = hazardDistanceSquared;
                    }
                }
            }
        } finally {
            if (evaluator != null) {
                evaluator.done();
            }
        }
        return Optional.ofNullable(best).map(Vec3::atBottomCenterOf);
    }

    @Nullable
    private static BlockPos findReachableStandingCandidateNear(EscapeGraph graph, Vec3 desired) {
        BlockPos base = BlockPos.containing(desired);
        for (int verticalOffset : CANDIDATE_VERTICAL_OFFSETS) {
            BlockPos position = base.above(verticalOffset);
            if (graph.standingPositions().contains(position)) {
                return position;
            }
        }
        return null;
    }

    @Nullable
    private static BlockPos findWalkableCandidateNear(
            PathfinderMob entity,
            PathNavigationRegion region,
            @Nullable NodeEvaluator evaluator,
            PathfindingContext context,
            Vec3 desired
    ) {
        BlockPos base = BlockPos.containing(desired);
        for (int verticalOffset : CANDIDATE_VERTICAL_OFFSETS) {
            BlockPos position = base.above(verticalOffset);
            Vec3 candidate = PathNodeGeometry.walkingPosition(region, position, entity);
            if (isTraversablePathType(pathTypeAt(evaluator, context, position))
                    && hasStandingSpace(entity, region, candidate)) {
                return position;
            }
        }
        return null;
    }

    @Nullable
    static Vec3 findSafeStrafeLanding(PathfinderMob entity, float lateralDirection,
                                      List<? extends LivingEntity> hazards) {
        float sign = Math.signum(lateralDirection);
        if (sign == 0) return null;
        Vec3 landing = StrafeTerrain.findLanding(entity, strafeOffset(entity, sign, STRAFE_PROBE_STEP));
        if (landing != null && preservesHazardClearance(entity.position(), landing, hazards)) {
            return landing;
        }
        if (ArcherMovementTask.DEBUG_LOGGING && MCA.platformHelper.isDevelopmentEnvironment()) {
            MCA.LOGGER.info("[MCA Archer Strafe Safety] entity={} reason={} pos={} body={} onGround={} velocity={} yaw={} direction={} landing={} hazards={}",
                    entity.getStringUUID(), landing == null ? "terrain_or_collision" : "threat_clearance",
                    entity.position(), entity.getBoundingBox(), entity.onGround(), entity.getDeltaMovement(),
                    entity.getYRot(), sign, landing, hazards.stream().map(LivingEntity::position).toList());
        }
        return null;
    }

    static float findBestStrafeDirection(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> hazards
    ) {
        return findBestStrafeDirection(entity, target, hazards, 0.0F);
    }

    static float findBestStrafeDirection(
            PathfinderMob entity,
            LivingEntity target,
            List<? extends LivingEntity> hazards,
            float preferredDirection
    ) {
        StrafeCandidate left = scoreStrafeSide(entity, target, -1.0F, hazards);
        StrafeCandidate right = scoreStrafeSide(entity, target, 1.0F, hazards);
        if (left == null) {
            return right == null ? 0.0F : right.direction();
        }
        if (right == null) {
            return left.direction();
        }
        // Keep a usable previous side when terrain offers at least as much
        // room; hazard-distance tie noise should not reverse every new burst.
        if (preferredDirection != 0.0F) {
            StrafeCandidate preferred = preferredDirection > 0.0F ? right : left;
            StrafeCandidate other = preferredDirection > 0.0F ? left : right;
            if (preferred.clearance() >= other.clearance()) {
                return preferred.direction();
            }
        }
        if (left.clearance() != right.clearance()) {
            return left.clearance() > right.clearance() ? left.direction() : right.direction();
        }
        if (left.hazardDistanceSquared() != right.hazardDistanceSquared()) {
            return left.hazardDistanceSquared() > right.hazardDistanceSquared()
                    ? left.direction()
                    : right.direction();
        }
        return (entity.getUUID().getLeastSignificantBits() & 1L) == 0L ? 1.0F : -1.0F;
    }

    static boolean hasVisibleStrafeStep(PathfinderMob entity, LivingEntity target, Vec3 landing) {
        double rangeSquared = RangedWeaponHelper.getAttackRangeSquared(entity,
                RangedWeaponHelper.GUARD_ATTACK_RANGE * RangedWeaponHelper.GUARD_ATTACK_RANGE);
        // Releasing strafe input does not cancel existing lateral velocity.
        // Leave room for that travel after the last admitted step.
        double safeRange = Math.max(0.0D, Math.sqrt(rangeSquared) - STRAFE_PROBE_STEP);
        return landing.distanceToSqr(target.position()) <= safeRange * safeRange
                && hasLineOfSight(entity, landing, target);
    }

    private static StrafeCandidate scoreStrafeSide(
            PathfinderMob entity,
            LivingEntity target,
            float lateralDirection,
            List<? extends LivingEntity> hazards
    ) {
        float sign = Math.signum(lateralDirection);
        if (sign == 0.0F) {
            return null;
        }

        Vec3 origin = entity.position();
        double clearance = 0.0D;
        Vec3 furthest = origin;

        for (double distance = STRAFE_PROBE_STEP;
             distance <= MAX_STRAFE_CLEARANCE + 1.0E-6D;
             distance += STRAFE_PROBE_STEP) {
            Vec3 candidate = StrafeTerrain.findLanding(entity, strafeOffset(entity, sign, distance));
            if (candidate == null || !preservesHazardClearance(origin, candidate, hazards)
                    || !hasVisibleStrafeStep(entity, target, candidate)) {
                break;
            }
            clearance = distance;
            furthest = candidate;
        }

        // Running STRAFE revalidates this same probe every tick, so startup only needs one safe step.
        // The longer sweep still matters for ranking: prefer the side with more room when both are usable.
        if (clearance < STRAFE_PROBE_STEP) {
            return null;
        }
        return new StrafeCandidate(
                sign,
                clearance,
                minimumDistanceSquared(furthest, hazards)
        );
    }

    private static Vec3 strafeOffset(PathfinderMob entity, float sign, double distance) {
        float yawRadians = entity.getYRot() * (float)(Math.PI / 180.0D);
        // LivingEntity travels with lateral input in X and forward input in Z.
        return new Vec3(
                sign * Math.cos(yawRadians) * distance,
                0.0D,
                sign * Math.sin(yawRadians) * distance
        );
    }

    private static boolean isNearbyMovementThreat(Mob entity, LivingEntity candidate) {
        return candidate != entity
                && RangedWeaponHelper.isValidAttackTarget(entity, candidate)
                && (isCloseRangeMovementThreat(entity, candidate) || isActiveRangedMovementThreat(entity, candidate))
                && !candidate.isRemoved();
    }

    static boolean isRangedAttacker(Mob entity, LivingEntity candidate) {
        return candidate instanceof RangedAttackMob && candidate instanceof Mob attacker
                && (attacker.getTarget() == entity || entity.getLastHurtByMob() == candidate);
    }

    static boolean isActiveRangedMovementThreat(Mob entity, LivingEntity candidate) {
        return isRangedAttacker(entity, candidate)
                && entity.distanceToSqr(candidate) <= NEARBY_THREAT_RANGE_SQUARED
                && entity.getSensing().hasLineOfSight(candidate);
    }

    static boolean isCloseRangeMovementThreat(Mob entity, LivingEntity candidate) {
        // An armed ranged mob hidden by terrain must not re-enter evasion via
        // the generic nearby-melee rule after its firing line was ruled out.
        if (candidate instanceof RangedAttackMob && RangedWeaponHelper.isHoldingSupportedWeapon(candidate)
                && !entity.getSensing().hasLineOfSight(candidate)) {
            return false;
        }
        double separation = Math.abs(entity.getY() - candidate.getY());
        if (separation <= ArcherMovementTask.CLOSE_RANGE_VERTICAL_THREAT_DISTANCE) {
            return true;
        }
        if (separation > ESCAPE_VERTICAL_RANGE || !(candidate instanceof Mob pursuer)
                || pursuer.getTarget() != entity) {
            return false;
        }
        Path path = pursuer.getNavigation().getPath();
        if (path == null || path.isDone()) {
            return false;
        }
        // Inspect the pursuer's existing local route, never pathfind on its behalf.
        // A disconnected shelf has no descending route; a staircase or jump does.
        for (int index = path.getNextNodeIndex(); index < Math.min(path.getNodeCount(), path.getNextNodeIndex() + 12); index++) {
            BlockPos node = path.getNodePos(index);
            if (Math.abs(node.getY() - entity.getY()) <= ArcherMovementTask.CLOSE_RANGE_VERTICAL_THREAT_DISTANCE
                    && horizontalDistanceSquared(entity.blockPosition(), node) <= ArcherMovementTask.KITE_ENTER_DISTANCE_SQUARED) {
                return true;
            }
        }
        return false;
    }

    private static boolean isEscapeDriver(Mob entity, LivingEntity candidate, LivingEntity attackTarget) {
        return candidate == attackTarget
                || entity.getLastHurtByMob() == candidate
                || candidate instanceof Mob mob && mob.getTarget() == entity;
    }

    private static double minimumDistanceSquared(Vec3 candidate, List<? extends LivingEntity> threats) {
        double minimum = Double.POSITIVE_INFINITY;
        for (LivingEntity threat : threats) {
            minimum = Math.min(minimum, candidate.distanceToSqr(threat.position()));
        }
        return minimum;
    }

    private static boolean preservesHazardClearance(
            Vec3 origin,
            Vec3 candidate,
            List<? extends LivingEntity> hazards
    ) {
        double desiredClearance = Math.sqrt(ArcherMovementTask.KITE_ENTER_DISTANCE_SQUARED);
        for (LivingEntity hazard : hazards) {
            double requiredDistance = Math.min(origin.distanceTo(hazard.position()), desiredClearance);
            if (candidate.distanceTo(hazard.position()) + 1.0E-6D < requiredDistance) {
                return false;
            }
        }
        return true;
    }

    private static boolean preservesHazardClearanceAlongSegment(
            Vec3 origin,
            Vec3 candidate,
            List<? extends LivingEntity> hazards
    ) {
        double desiredClearance = Math.sqrt(ArcherMovementTask.KITE_ENTER_DISTANCE_SQUARED);
        for (LivingEntity hazard : hazards) {
            double requiredDistance = Math.min(origin.distanceTo(hazard.position()), desiredClearance);
            if (distanceToSegment(hazard.position(), origin, candidate) + 1.0E-6D < requiredDistance) {
                return false;
            }
        }
        return true;
    }

    private static double distanceToSegment(Vec3 point, Vec3 from, Vec3 to) {
        Vec3 segment = to.subtract(from);
        double lengthSquared = segment.lengthSqr();
        if (lengthSquared < 1.0E-12D) {
            return point.distanceTo(from);
        }
        double progress = point.subtract(from).dot(segment) / lengthSquared;
        progress = Math.max(0.0D, Math.min(1.0D, progress));
        return point.distanceTo(from.add(segment.scale(progress)));
    }

    private static boolean opensDistanceFromEveryThreat(
            Vec3 origin,
            Vec3 candidate,
            List<? extends LivingEntity> threats
    ) {
        for (LivingEntity threat : threats) {
            if (candidate.distanceToSqr(threat.position()) <= origin.distanceToSqr(threat.position()) + MIN_USEFUL_DISTANCE_GAIN) {
                return false;
            }
        }
        return true;
    }

    private static boolean isWalkableDestination(PathfinderMob entity, BlockPos position) {
        return isTraversablePathType(pathTypeAt(entity, position));
    }

    private static PathType pathTypeAt(PathfinderMob entity, BlockPos position) {
        NodeEvaluator evaluator = entity.getNavigation().getNodeEvaluator();
        return evaluator == null ? null : evaluator.getPathType(entity, position);
    }

    private static PathType pathTypeAt(
            @Nullable NodeEvaluator evaluator,
            PathfindingContext context,
            BlockPos position
    ) {
        return evaluator == null ? null : evaluator.getPathType(context, position.getX(), position.getY(), position.getZ());
    }

    private static boolean isTraversablePathType(PathType pathType) {
        return pathType == null || pathType == PathType.WALKABLE
                || pathType == PathType.WALKABLE_DOOR || pathType == PathType.DOOR_OPEN;
    }

    private static boolean hasStandingSpace(PathfinderMob entity, Vec3 candidate) {
        Vec3 offset = candidate.subtract(entity.position());
        return entity.level().noCollision(entity, entity.getBoundingBox().move(offset));
    }

    private static boolean hasStandingSpace(PathfinderMob entity, PathNavigationRegion region, Vec3 candidate) {
        Vec3 offset = candidate.subtract(entity.position());
        var movedBox = entity.getBoundingBox().move(offset);
        return region.noCollision(entity, movedBox)
                && entity.level().getEntityCollisions(entity, movedBox).isEmpty();
    }

    private static boolean hasLineOfSight(PathfinderMob entity, Vec3 candidate, LivingEntity target) {
        Vec3 from = candidate.add(0.0D, entity.getEyeHeight(), 0.0D);
        return entity.level().clip(new ClipContext(
                from,
                target.getEyePosition(),
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                entity
        )).getType() == HitResult.Type.MISS;
    }

    private record EscapeCandidate(
            BlockPos position,
            Vec3 feet,
            double minimumDistanceSquared,
            double minimumHazardDistanceSquared,
            int travelSteps,
            ExitEvidence exitEvidence,
            int onwardProgress,
            int onwardSpace,
            boolean demonstratedContinuation,
            int elevationGain
    ) {
    }

    private record RecoveryCandidate(BlockPos position, Vec3 feet, int onwardSpace, int travelSteps) {
    }

    private record OnwardReachability(int progress, int space, boolean demonstratedContinuation) {
    }

    private enum ExitEvidence {
        CONTINUES, UNKNOWN, NONE
    }

    private record EscapeGraph(
            Map<BlockPos, Integer> travelSteps,
            Map<BlockPos, List<BlockPos>> edges,
            Map<BlockPos, Vec3> walkingPositions,
            Set<BlockPos> standingPositions,
            Map<BlockPos, ExitEvidence> boundary,
            boolean originSafe
    ) {
        Map<BlockPos, ExitEvidence> outwardExitEvidence(BlockPos origin) {
            if (boundary.isEmpty()) {
                return Map.of();
            }
            Map<BlockPos, List<BlockPos>> incoming = new HashMap<>();
            edges.forEach((from, neighbors) -> {
                for (BlockPos to : neighbors) {
                    incoming.computeIfAbsent(to, ignored -> new ArrayList<>(4)).add(from);
                }
            });
            Map<BlockPos, ExitEvidence> result = new HashMap<>();
            for (ExitEvidence evidence : List.of(ExitEvidence.CONTINUES, ExitEvidence.UNKNOWN)) {
                // Propagate the largest minimum separation along a directed route.
                // A bend may move inward without giving up the starting waypoint's
                // spacing. A route that must retrace the blind arm to the fork cannot.
                PriorityQueue<FrontierReach> frontier = new PriorityQueue<>(
                        Comparator.comparingInt(FrontierReach::minimumDistanceSquared).reversed());
                boundary.forEach((pos, kind) -> {
                    if (evidence == kind) {
                        frontier.add(new FrontierReach(pos, horizontalDistanceSquared(origin, pos)));
                    }
                });
                Set<BlockPos> visited = new HashSet<>();
                while (!frontier.isEmpty()) {
                    FrontierReach reach = frontier.remove();
                    BlockPos pos = reach.position();
                    if (!visited.add(pos)) {
                        continue;
                    }
                    if (reach.minimumDistanceSquared() == horizontalDistanceSquared(origin, pos)) {
                        result.putIfAbsent(pos, evidence);
                    }
                    for (BlockPos previous : incoming.getOrDefault(pos, List.of())) {
                        if (!visited.contains(previous)) {
                            frontier.add(new FrontierReach(previous, Math.min(reach.minimumDistanceSquared(),
                                    horizontalDistanceSquared(origin, previous))));
                        }
                    }
                }
            }
            return result;
        }

        Vec3 walkingPosition(PathfinderMob entity, BlockPos pos) {
            Vec3 cached = walkingPositions.get(pos);
            return cached != null ? cached : PathNodeGeometry.walkingPosition(entity.level(), pos, entity);
        }
    }

    private record FrontierReach(BlockPos position, int minimumDistanceSquared) {
    }

    private record OnwardSearchNode(BlockPos position, int steps) {
    }

    private record StrafeCandidate(float direction, double clearance, double hazardDistanceSquared) {
    }

    record ThreatContext(
            List<LivingEntity> hazards,
            List<LivingEntity> escapeThreats,
            LivingEntity nearestEscapeThreat
    ) {
    }

}
