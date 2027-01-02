package net.conczin.mca.entity.ai.navigation;

import it.unimi.dsi.fastutil.longs.Long2BooleanMap;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.conczin.mca.entity.ai.PathingBlockInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.pathfinder.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.IdentityHashMap;

public class MCAWalkNodeEvaluator extends WalkNodeEvaluator {
    // Matches Direction.Plane.HORIZONTAL's iteration order exactly; avoid
    // Guava Iterators$ArrayItr allocations on every path node expansion.
    private static final Direction[] HORIZONTAL_DIRECTIONS = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final int MAX_CLIMBABLE_VERTICAL_OFFSET = 2;
    private static final double FLOOR_EPSILON = PathNodeGeometry.FLOOR_EPSILON;
    private static final double BOX_EPSILON = 1.0E-7D;
    private static final double RAISED_START_EPSILON = 1.0E-3D;
    private static final byte SCAFFOLDING_SUPPORT_NONE = 1;
    private static final byte SCAFFOLDING_SUPPORT_GROUNDED = 2;
    private static final byte SCAFFOLDING_SUPPORT_BOTTOM = 3;
    private final Long2BooleanMap clearanceCache = new Long2BooleanOpenHashMap();
    private double liveOverhangDepartureFloor = Double.NEGATIVE_INFINITY;
    private boolean departFromSettledStart;
    private boolean strolling;
    private final Long2ObjectMap<Terrain> terrainByPos = new Long2ObjectOpenHashMap<>();
    private final IdentityHashMap<BlockState, Terrain> terrainByState = new IdentityHashMap<>();
    private final LongSet terminalClimbNodes = new LongOpenHashSet();
    private final BlockPos.MutableBlockPos climbablePos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos collisionPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos descendingPos = new BlockPos.MutableBlockPos();
    private PathfindingContext candidateContext;
    private long candidateFeet;
    private PathType candidateFootType;
    private Node startNode;
    private boolean countExpandedNodes;
    private int expandedNodes;

    @Override
    public void prepare(PathNavigationRegion region, Mob mob) {
        this.terminalClimbNodes.clear();
        this.expandedNodes = 0;
        this.countExpandedNodes = PathRequestDiagnostics.enabled();
        super.prepare(region, mob);
        if (region instanceof ProjectedPathNavigationRegion
                || !this.currentContext.mobPosition().equals(mob.blockPosition())) {
            this.currentContext = createProjectedContext(region, mob);
        }
    }

    static PathfindingContext createProjectedContext(PathNavigationRegion region, Mob mob) {
        return new PathfindingContext(region, mob) {
            @Override
            public PathType getPathTypeFromState(int x, int y, int z) {
                // The shared ServerLevel cache represents live blocks at these coordinates.
                return MCAWalkNodeEvaluator.getPathTypeFromState(region, this.mutablePos.set(x, y, z));
            }
        };
    }

    /** Neighbor expansions, not heap pops: reached goals and range-cutoff nodes are excluded. */
    int expandedNodes() {
        return this.expandedNodes;
    }

    /** Evidence from expanded nodes survives done() until the pathfinder returns its result. */
    boolean consumeTerminalClimb(@Nullable Node endpoint) {
        boolean terminal = endpoint != null && this.terminalClimbNodes.contains(BlockPos.asLong(endpoint.x, endpoint.y, endpoint.z));
        this.terminalClimbNodes.clear();
        return terminal;
    }

    @Override
    public void done() {
        this.clearanceCache.clear();
        this.terrainByPos.clear();
        this.terrainByState.clear();
        this.startNode = null;
        super.done();
    }

    @Override
    public @NotNull Node getStart() {
        if (!this.currentContext.mobPosition().equals(this.mob.blockPosition())) {
            // Sable localizes vanilla's start, but the live bounding box remains in world space.
            // Use modeled geometry for the first edge too, so neither sweep crosses frames.
            this.startNode = null;
            return super.getStart();
        }
        if (this.canFloat() && this.mob.isInWater()) {
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            int y = this.mob.getBlockY();
            BlockState state = this.currentContext.getBlockState(pos.set(this.mob.getX(), y, this.mob.getZ()));
            if (!this.mob.canStandOnFluid(state.getFluidState()) && state.getFluidState().is(FluidTags.WATER)) {
                while (state.getFluidState().is(FluidTags.WATER)) {
                    state = this.currentContext.getBlockState(pos.set(this.mob.getX(), ++y, this.mob.getZ()));
                }
                return captureStartNode(this.getStartNodeAtY(pos, y - 1));
            }
        }

        BlockPos mobPos = this.mob.blockPosition();
        if (isClimbable(mobPos)) {
            return captureStartNode(getClimbableNode(mobPos));
        }

        if (this.mob.onClimbable()) {
            for (int drop = 1; drop <= MAX_CLIMBABLE_VERTICAL_OFFSET; drop++) {
                BlockPos candidate = mobPos.below(drop);

                if (isClimbable(candidate)) {
                    return captureStartNode(getClimbableNode(candidate));
                }

                if (!terrainAt(candidate).state.isPathfindable(PathComputationType.LAND)) {
                    break;
                }
            }
        }

        // A controlled step onto a scaffold lip can be rising when a block update
        // triggers a replan. Vanilla's airborne scan skips the shaft all the way to ground.
        if (!this.mob.onGround() && this.mob.getNavigation() instanceof MCAGroundPathNavigation navigation
                && navigation.isControllingClimbableMovement()) {
            boolean descending = this.mob.getDeltaMovement().y < 0.0D;
            int searchDepth = descending ? MAX_CLIMBABLE_VERTICAL_OFFSET : 0;
            for (int drop = 0; drop <= searchDepth; drop++) {
                BlockPos landing = mobPos.below(drop);
                if (!this.currentContext.getBlockState(landing).isAir()) break;
                if (getScaffoldingSupport(landing) == SCAFFOLDING_SUPPORT_GROUNDED
                        && (descending || stableDryScaffold(this.currentContext.getBlockState(landing.below())))) {
                    return captureStartNode(this.getStartNode(landing));
                }
            }
        }

        return captureStartNode(super.getStart());
    }

    private Node correctRaisedStartNode(Node selectedStart) {
        if (selectedStart == null || !this.mob.onGround() || this.mob.onClimbable()) {
            return selectedStart;
        }

        BlockPos mobPos = this.mob.blockPosition();
        if (this.mob.isInWater() && selectedStart.y < mobPos.getY()
                && this.currentContext.getBlockState(mobPos).getFluidState().isEmpty()) {
            // Water brushing the body must not put a grounded start inside its solid support.
            return this.getStartNode(mobPos);
        }
        AABB startBox = this.mob.getBoundingBox();
        boolean sameCell = selectedStart.asBlockPos().equals(mobPos);
        if (sameCell
                && startBox.minY > mobPos.getY() + RAISED_START_EPSILON
                && !hasBlockClearance(selectedStart)) {
            // A blocked start can be on a partial surface or inside a hollow shape.
            // Normalize to its top only when the live body can rise there; movement
            // already uses the same surface height and vanilla's collision-triggered jump.
            Node supportedStart = this.getStartNode(mobPos.above());
            AABB supportedBox = getMobBoxAt(supportedStart);
            double riseToSurface = supportedBox.minY - FLOOR_EPSILON - startBox.minY;
            if (riseToSurface >= -RAISED_START_EPSILON && riseToSurface <= PathNodeGeometry.jumpHeight(this.mob)
                    && supportedStart.costMalus >= 0.0F && hasBlockClearance(supportedStart)
                    && canSweepTo(startBox, supportedBox, this.currentContext.level())) {
                return supportedStart;
            }
        }
        double modeledFloor = this.getFloorLevel(mobPos);
        if (sameCell) {
            return selectedStart;
        }

        boolean unreachedClimbableStart = selectedStart.x == mobPos.getX()
            && selectedStart.z == mobPos.getZ()
            && selectedStart.y > mobPos.getY()
            && startBox.minY < selectedStart.y - RAISED_START_EPSILON
            && isClimbable(selectedStart.asBlockPos());
        if (startBox.minY > modeledFloor + RAISED_START_EPSILON) {
            // A raised start must be reachable from the real box without assuming a jump already happened.
            // A rounded BLOCKED start can also overstate the occupied height above a partial floor.
            // Start from the mob cell so A* evaluates the actual exits from partial blocks.
            if (selectedStart.type == PathType.BLOCKED || unreachedClimbableStart) {
                return this.getStartNode(mobPos);
            }

            AABB selectedBox = getMobBoxAt(selectedStart);
            if (selectedBox.minY - startBox.minY > this.mob.maxUpStep()
                    || !canSweepTo(startBox, selectedBox, this.currentContext.level())) {
                return this.getStartNode(mobPos);
            }
        }
        return selectedStart;
    }

    private Node captureStartNode(Node selectedStart) {
        this.startNode = correctRaisedStartNode(selectedStart);
        return this.startNode;
    }

    private Node getStartNodeAtY(BlockPos.MutableBlockPos pos, int y) {
        BlockPos mobPos = this.mob.blockPosition();
        if (!this.canStartAt(pos.set(mobPos.getX(), y, mobPos.getZ()))) {
            AABB box = this.mob.getBoundingBox();
            if (this.canStartAt(pos.set(box.minX, y, box.minZ))
                || this.canStartAt(pos.set(box.minX, y, box.maxZ))
                || this.canStartAt(pos.set(box.maxX, y, box.minZ))
                || this.canStartAt(pos.set(box.maxX, y, box.maxZ))) {
                return this.getStartNode(pos);
            }
        }

        return this.getStartNode(new BlockPos(mobPos.getX(), y, mobPos.getZ()));
    }

    @Override
    public int getNeighbors(Node[] nodes, Node origin) {
        if (this.countExpandedNodes) {
            this.expandedNodes++;
        }
        int nodeCount = collectGroundNeighbors(nodes, origin);
        if (!isClimbable(origin.x, origin.y, origin.z)) {
            BlockPos feet = origin.asBlockPos();
            if (origin.type == PathType.WALKABLE) {
                nodeCount = addFirstLadderRung(nodes, nodeCount, origin, feet);
            }
            nodeCount = addDescendingClimbableEntries(nodes, nodeCount, feet);
            return addClosedHatchDescent(nodes, nodeCount, origin);
        }

        nodeCount = removeLargeVerticalTransitions(nodes, nodeCount, origin);
        BlockPos originPos = origin.asBlockPos();
        BlockPos above = originPos.above();
        boolean continuesUp = isClimbable(above);
        if (continuesUp) {
            nodeCount = addClimbableNode(nodes, nodeCount, getClimbableNode(above), above);
        } else {
            nodeCount = addUpperFloorExits(nodes, nodeCount, originPos);
        }

        // An unexpanded endpoint may be the frontier of a bounded search. Only
        // record an evaluated climb that has no upward or lateral continuation.
        boolean terminal = true;
        for (int i = 0; i < nodeCount; i++) {
            Node next = nodes[i];
            if (next.y >= origin.y || next.x != origin.x || next.z != origin.z) {
                terminal = false;
                break;
            }
        }
        if (terminal) this.terminalClimbNodes.add(originPos.asLong());

        BlockPos below = originPos.below();
        if (isClimbable(below)) {
            nodeCount = addClimbableNode(nodes, nodeCount, getClimbableNode(below), below);
        }

        return nodeCount;
    }

    // A ladder may start one block above the floor, leaving the hall clear.
    // Only bridge the entry from a real standing surface within jump height.
    private int addFirstLadderRung(Node[] nodes, int count, Node origin, BlockPos feet) {
        BlockState rung = terrainAt(origin.x, origin.y + 1, origin.z).state;
        if (!rung.is(Blocks.LADDER)) return count;
        BlockPos first = feet.above();
        Direction facing = rung.getValue(LadderBlock.FACING);
        BlockPos backing = first.relative(facing.getOpposite());
        if (origin == this.startNode && !this.mob.onGround()
                || !this.currentContext.getBlockState(feet).isAir() || !rung.getFluidState().isEmpty()
                || !this.currentContext.getBlockState(backing).isFaceSturdy(this.currentContext.level(), backing, facing)) return count;
        AABB from = origin == this.startNode ? this.mob.getBoundingBox()
                : PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.walkingPosition(this.currentContext.level(), feet, this.mob));
        if (first.getY() - from.minY > PathNodeGeometry.jumpHeight(this.mob)
                || !PathNodeGeometry.hasStandingSupport(this.currentContext.level(), this.mob, from)) return count;
        return addClimbableEntry(nodes, count, feet, first);
    }

    private int collectGroundNeighbors(Node[] nodes, Node origin) {
        if (origin == this.startNode && this.mob.onGround() && !this.mob.onClimbable()
                && !this.mob.isInWater() && !this.mob.isInLava()) {
            BlockPos feet = this.mob.blockPosition();
            AABB body = this.mob.getBoundingBox();
            if (feet.equals(origin.asBlockPos())
                    && body.minY > this.getFloorLevel(feet) + RAISED_START_EPSILON) {
                if (PathNodeGeometry.hasStandingSupport(this.currentContext.level(), this.mob, body)) {
                    // Actual footing is higher than the floor modeled beneath the body's center.
                    // Correct vanilla's departure height for this expansion before checking the live sweep.
                    this.liveOverhangDepartureFloor = body.minY;
                    try {
                        return rejectBlockedTransitions(nodes, super.getNeighbors(nodes, origin), origin, true);
                    } finally {
                        this.liveOverhangDepartureFloor = Double.NEGATIVE_INFINITY;
                    }
                }
            }
        }
        return rejectBlockedTransitions(nodes, super.getNeighbors(nodes, origin), origin, false);
    }

    void setStrolling(boolean strolling) {
        this.strolling = strolling;
    }

    /** A casual stroll should not take a drop the villager cannot jump back up. */
    private int maxGroundDrop() {
        return strolling ? Math.min(1, this.mob.getMaxFallDistance()) : this.mob.getMaxFallDistance();
    }

    /** A closed hatch beneath the feet is a valid route only to safe ground in its own column. */
    private int addClosedHatchDescent(Node[] nodes, int nodeCount, Node origin) {
        if (nodeCount >= nodes.length) return nodeCount;

        BlockPos hatch = origin.asBlockPos().below();
        BlockState state = this.currentContext.getBlockState(hatch);
        if (!PathingBlockInteraction.isHandOpenableTrapDoor(state)
                || state.getValue(TrapDoorBlock.OPEN)
                || state.getValue(TrapDoorBlock.POWERED)) return nodeCount;

        BlockPos landing = hatch.below();
        Node destination = this.getStartNode(landing);
        if (destination.closed || (destination.type != PathType.WALKABLE && destination.type != PathType.TRAPDOOR)
                || destination.costMalus < 0.0F)
            return nodeCount;

        // Validate the destination with the hatch hypothetically opened, not
        // with the currently closed panel that caused the deadlock. The actual
        // toggle remains entirely the Brain task's responsibility.
        CollisionGetter projection = new PathingCollisionView(
                this.currentContext.level(), origin, destination, this.mob);
        AABB from = getDepartureBox(origin);
        AABB to = getMobBoxAt(destination);
        if (from.minY < to.minY || from.minY - to.minY > maxGroundDrop()
                || !projection.noBlockCollision(this.mob, to)) return nodeCount;

        for (int step = 1; step <= 16; step++) {
            AABB alongDrop = from.move(0.0D, (to.minY - from.minY) * step / 16.0D, 0.0D);
            if (!projection.noBlockCollision(this.mob, alongDrop)) return nodeCount;
        }
        nodes[nodeCount++] = destination;
        return nodeCount;
    }

    int addDescendingClimbableEntries(Node[] nodes, int nodeCount, BlockPos origin) {
        byte support = getScaffoldingSupport(origin);
        if (support == SCAFFOLDING_SUPPORT_GROUNDED) {
            BlockPos below = origin.below();
            Node destination = getClimbableNode(below);
            AABB to = PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.climbingPosition(below))
                    .move(0.0D, FLOOR_EPSILON, 0.0D);
            if (hasScaffoldingClimbClearance(destination,
                    to.expandTowards(0.0D, 1.0D, 0.0D), this.currentContext.level())) {
                nodeCount = addClimbableNode(nodes, nodeCount, destination, below);
            }
        }
        // Entering the neighboring shaft can start an ascent before the body leaves this
        // platform. Check room to rise here regardless of how the platform is supported.
        boolean platform = support != SCAFFOLDING_SUPPORT_NONE && stableDryScaffold(terrainAt(origin.below()).state);
        for (Direction direction : HORIZONTAL_DIRECTIONS) {
            if (platform) {
                BlockPos next = origin.relative(direction);
                if (stableDryScaffold(this.currentContext.getBlockState(next))
                        && stableDryScaffold(this.currentContext.getBlockState(next.below()))
                        && hasExactBlockClearance(PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.climbingPosition(origin.above())))) {
                    nodeCount = addClimbableEntry(nodes, nodeCount, origin, next);
                }
            }
            for (int drop = 1; drop <= MAX_CLIMBABLE_VERTICAL_OFFSET; drop++) {
                BlockPos candidate = this.descendingPos.set(
                        origin.getX() + direction.getStepX(),
                        origin.getY() - drop,
                        origin.getZ() + direction.getStepZ());
                Terrain terrain = terrainAt(candidate);
                if (terrain.climbable) {
                    nodeCount = addClimbableEntry(nodes, nodeCount, origin, candidate);
                    break;
                }
                if (!PathingBlockInteraction.isHandOpenableTrapDoor(terrain.state)
                        && !terrain.state.isPathfindable(PathComputationType.LAND)) {
                    break;
                }
            }
        }
        return nodeCount;
    }

    private static boolean stableDryScaffold(BlockState state) {
        return state.is(Blocks.SCAFFOLDING) && state.getFluidState().isEmpty()
                && state.getValue(ScaffoldingBlock.DISTANCE) < ScaffoldingBlock.STABILITY_MAX_DISTANCE;
    }

    private int addClimbableEntry(Node[] nodes, int nodeCount, BlockPos origin, BlockPos target) {
        BlockState targetState = this.currentContext.getBlockState(target);
        if (targetState.is(Blocks.SCAFFOLDING) && targetState.getValue(ScaffoldingBlock.BOTTOM)) {
            return nodeCount;
        }
        Node departure = this.getNode(origin);
        Node destination = getClimbableNode(target);
        AABB from = getDepartureBox(departure);
        AABB to = PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.climbingPosition(target))
                .move(0.0D, FLOOR_EPSILON, 0.0D);
        CollisionGetter collisions = new PathingCollisionView(
                this.currentContext.level(), departure, destination, this.mob);
        double drop = from.minY - to.minY;
        if (departure != this.startNode && targetState.is(Blocks.SCAFFOLDING) && drop >= -RAISED_START_EPSILON) {
            // Sweep this modeled cardinal step at departure height, then down inside the shaft. The live
            // mob may still be a block higher, where the entered frame acts as a solid lid.
            if (!hasScaffoldingClimbClearance(destination, from.minmax(to.move(0.0D, drop, 0.0D)), collisions)
                    || !hasScaffoldingClimbClearance(destination, to.expandTowards(0.0D, drop, 0.0D), collisions)) {
                return nodeCount;
            }
        } else if (!canSweepTo(from, to, collisions)
                || !hasScaffoldingClimbClearance(destination,
                        to.expandTowards(0.0D, Math.max(0.0D, from.minY - to.minY), 0.0D), collisions)) {
            return nodeCount;
        }
        return addClimbableNode(nodes, nodeCount, destination, target);
    }

    private boolean requiresRaisedSurfaceSweep(Node origin) {
        boolean live = origin == this.startNode && !this.departFromSettledStart;
        if (live && (!this.mob.onGround() || this.mob.onClimbable())) {
            return false;
        }

        BlockPos originPos = origin.asBlockPos();
        if (terrainAt(origin.x, origin.y - 1, origin.z).barrier) {
            return true;
        }
        // Air cannot raise a modeled node above its vanilla floor. Only the live start
        // can have a raised body position here without a supporting shape in the node.
        if (!live && terrainAt(originPos).state.isAir()) {
            return false;
        }
        double modeledFloor = this.getFloorLevel(originPos);
        double standingFloor = live ? this.mob.getBoundingBox().minY
                : PathNodeGeometry.walkingFloorY(this.currentContext.level(), originPos, this.mob, modeledFloor);
        return standingFloor > modeledFloor + RAISED_START_EPSILON;
    }

    private AABB getDepartureBox(Node origin) {
        // Only the actual first edge has a live pose; later edges start from their modeled node.
        return origin == this.startNode && !this.departFromSettledStart && this.mob.onGround() ? this.mob.getBoundingBox() : getMobBoxAt(origin);
    }

    private int rejectBlockedTransitions(Node[] nodes, int nodeCount, Node origin, boolean overhangingDeparture) {
        Node[] offered = overhangingDeparture ? Arrays.copyOf(nodes, nodeCount) : null;
        int accepted = filterBlockedTransitions(nodes, nodeCount, origin, overhangingDeparture);
        if (offered == null || accepted == nodeCount || !canSettleOnStart(origin)) return accepted;

        // A straight line from an off-center body can clip a post that it slides past while settling on its own tread.
        this.departFromSettledStart = true;
        int settled;
        try {
            settled = filterBlockedTransitions(offered, nodeCount, origin, false);
        } finally {
            this.departFromSettledStart = false;
        }
        int direct = accepted;
        double settledFloor = getMobBoxAt(origin).minY;
        for (int i = 0; i < settled; i++) {
            Node candidate = offered[i];
            // Settling gives up the higher footing, so an ascent has to be a jump from the settled floor.
            // The body can still leave from its present height, so that is the fall to measure.
            if (getMobBoxAt(candidate).minY <= settledFloor + PathNodeGeometry.jumpHeight(this.mob) + BOX_EPSILON
                    && !Arrays.asList(nodes).subList(0, direct).contains(candidate) && !hasUnsafeDrop(origin, candidate)) {
                nodes[accepted++] = candidate;
            }
        }
        return accepted;
    }

    private boolean canSettleOnStart(Node origin) {
        AABB body = this.mob.getBoundingBox();
        AABB settled = getMobBoxAt(origin);
        CollisionGetter level = this.currentContext.level();
        return canSweepTo(body, settled, level)
                && level.noBlockCollision(this.mob, settled.expandTowards(0.0D, Math.max(0.0D, body.minY - settled.minY), 0.0D));
    }

    private int filterBlockedTransitions(Node[] nodes, int nodeCount, Node origin, boolean overhangingDeparture) {
        boolean raisedSurface = requiresRaisedSurfaceSweep(origin);
        AABB originBox = null;
        int writeIndex = 0;
        for (int readIndex = 0; readIndex < nodeCount; readIndex++) {
            Node candidate = nodes[readIndex];
            if (candidate == null) {
                continue;
            }
            if (requiresGroundJumpFromFlowingWater(origin, candidate) || hasUnsafeDrop(origin, candidate)
                    || hitsTopSlabBeforeDrop(origin, candidate)) {
                continue;
            }

            boolean risingDiagonal = candidate.y > origin.y && candidate.x != origin.x && candidate.z != origin.z;
            AABB destinationBox = null;
            if (raisedSurface || risingDiagonal) {
                if (originBox == null) originBox = getDepartureBox(origin);
                destinationBox = getMobBoxAt(candidate);
            }
            if (raisedSurface) {
                var collisions = new PathingCollisionView(this.currentContext.level(), origin, candidate, this.mob);
                if (!canSweepTo(originBox, destinationBox, collisions, overhangingDeparture)) {
                    continue;
                }
                // The native guard is live-body-only and sees actual closed blocks.
                // Operable nodes use the projected sweep, as in findAcceptedNode.
                boolean liveJump = origin == this.startNode
                        && destinationBox.minY - FLOOR_EPSILON - originBox.minY > this.mob.maxUpStep();
                if (liveJump && shouldCheckBlockClearance(candidate.type) && !super.canReachWithoutCollision(candidate)) {
                    continue;
                }
            }

            if (risingDiagonal) {
                BlockPos originPos = this.collisionPos.set(origin.x, origin.y, origin.z);
                if (destinationBox.minY - originBox.minY > this.mob.maxUpStep()
                        && this.currentContext.getBlockState(originPos)
                                .getCollisionShape(this.currentContext.level(), originPos).isEmpty()
                        && !canApproachDiagonalJump(origin, candidate, originBox, destinationBox)) {
                    continue;
                }
            }

            if (!raisedSurface && requiresRaisedSurfaceSweep(candidate)) {
                if (originBox == null) originBox = getDepartureBox(origin);
                if (destinationBox == null) destinationBox = getMobBoxAt(candidate);
                boolean raisedDestination = destinationBox.minY > originBox.minY + RAISED_START_EPSILON;
                if (raisedDestination && !canSweepTo(originBox, destinationBox,
                        new PathingCollisionView(this.currentContext.level(), origin, candidate, this.mob))) {
                    continue;
                }
            }

            if ((raisedSurface || hasStepHeadroom(origin, candidate))
                    && hasPassableTrapdoorEdge(origin, candidate, originBox, destinationBox)
                    && hasSupportedFenceDiagonal(origin, candidate, originBox, destinationBox)) {
                nodes[writeIndex++] = candidate;
            }
        }

        for (int index = writeIndex; index < nodeCount; index++) {
            nodes[index] = null;
        }
        return writeIndex;
    }

    /** classifyBody fits a drop under a top slab from its lower floor, but the body leaves the ledge at its present height. */
    private boolean hitsTopSlabBeforeDrop(Node origin, Node candidate) {
        if (candidate.y >= origin.y || candidate.x == origin.x && candidate.z == origin.z
                || isClimbable(origin.x, origin.y, origin.z) || isClimbable(candidate.x, candidate.y, candidate.z)) {
            return false;
        }
        AABB landing = getMobBoxAt(candidate);
        AABB crossing = landing.move(0.0D, getDepartureBox(origin).minY - landing.minY, 0.0D);
        BlockPos ceiling = this.collisionPos.set(candidate.x, Mth.floor(crossing.maxY), candidate.z);
        BlockState state = this.currentContext.getBlockState(ceiling);
        return state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.TOP
                && hitsBlockCollisionShape(crossing, ceiling, state);
    }

    private boolean hasStepHeadroom(Node origin, Node candidate) {
        if (origin.y != candidate.y || Math.abs(origin.x - candidate.x) + Math.abs(origin.z - candidate.z) != 1
                || (!hasOverheadBlock(origin) && !hasOverheadBlock(candidate))) {
            return true;
        }

        // Equal node Y can hide a half-step. On descent the body must also clear the lip
        // before it can drop, so check the same crossing from its lower side in either direction.
        AABB from = getDepartureBox(origin);
        AABB to = getMobBoxAt(candidate);
        double step = Math.abs(to.minY - from.minY);
        if (step <= FLOOR_EPSILON + BOX_EPSILON || step > this.mob.maxUpStep() + FLOOR_EPSILON) {
            return true;
        }
        boolean ascending = from.minY < to.minY;
        AABB low = ascending ? from : to;
        AABB high = ascending ? to : from;
        var collisions = new PathingCollisionView(this.currentContext.level(), origin, candidate, this.mob);
        // A short overhang can end before the actual step. Do not require lifting in place.
        return PathNodeGeometry.clearsStep(collisions, this.mob, low.expandTowards(0.0D, step, 0.0D), high)
                || canStepUpTo(low, high, new Vec3(high.minX - low.minX, 0.0D, high.minZ - low.minZ), collisions, false)
                || PathNodeGeometry.canOpenStepHatch(this.currentContext.level(), this.mob,
                        (ascending ? origin : candidate).asBlockPos(), (ascending ? candidate : origin).asBlockPos(), low, high);
    }

    private boolean hasOverheadBlock(Node node) {
        for (int dy = 1; dy < this.entityHeight; dy++) {
            if (!this.currentContext.getBlockState(this.collisionPos.set(node.x, node.y + dy, node.z)).isAir()) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean isNeighborValid(@Nullable Node neighbor, Node origin) {
        // A villager may start in danger, but must leave it via a valid destination.
        return neighbor != null && !neighbor.closed && neighbor.type != PathType.BLOCKED
                && neighbor.costMalus >= 0.0F;
    }

    private boolean hasUnsafeDrop(Node origin, Node destination) {
        if (destination.y >= origin.y || isClimbable(destination.x, destination.y, destination.z)) {
            return false;
        }
        boolean leavingClimbable = isClimbable(origin.x, origin.y, origin.z);
        BlockState landing = this.currentContext.getBlockState(
                this.collisionPos.set(destination.x, destination.y - 1, destination.z));
        // The point of a stalagmite adds two blocks to the fall.
        boolean point = landing.is(Blocks.POINTED_DRIPSTONE)
                && landing.getValue(PointedDripstoneBlock.TIP_DIRECTION) == Direction.UP
                && landing.getValue(PointedDripstoneBlock.THICKNESS) == SpeleothemThickness.TIP;
        int limit = maxGroundDrop() - (point ? 2 : 0);
        if (!leavingClimbable && origin.y - destination.y > limit) return true;
        // A web catches any part of the falling body. A suspended scaffold plate only catches the feet.
        AABB body = getDepartureBox(origin);
        for (int y = floorMax(body.maxY); y >= destination.y; y--) {
            BlockState state = this.currentContext.getBlockState(this.collisionPos.set(destination.x, y, destination.z));
            if (state.is(Blocks.COBWEB) || y <= origin.y && y > destination.y
                    && state.is(Blocks.SCAFFOLDING) && state.getValue(ScaffoldingBlock.BOTTOM)) {
                return true;
            }
        }
        // Vanilla counts whole node levels. An actor can land on a lower tread, including by overhanging
        // the far edge of the block, or start from a fence top. Together those can hide one more level.
        boolean panel = destination.type == PathType.TRAPDOOR || destination.type == PathType.ON_TOP_OF_TRAPDOOR;
        if (leavingClimbable || origin.y - destination.y < limit - 1
                || destination.type != PathType.WALKABLE && !panel && !point) return false;

        var level = this.currentContext.level();
        BlockPos support = this.collisionPos.set(destination.x, destination.y - 1, destination.z);
        VoxelShape shape = this.currentContext.getBlockState(support)
                .getCollisionShape(level, support, CollisionContext.of(this.mob));
        if (shape.isEmpty()) return false;

        // Even a full landing can be too low if the departure stands above its node
        // (for example, on a wall top). Use the same physical threshold for both shapes.
        double safeLandingY = highestFootingBeforeDrop(origin, destination, body.minY) - limit - 2 * FLOOR_EPSILON;
        if (Block.isFaceFull(shape, Direction.UP)) return destination.y < safeLandingY;

        // Could the body fit just below the safe height while still overlapping this tile?
        // The collision region also includes proposed blocks and any neighboring stops.
        double y = safeLandingY + body.getYsize() / 2;
        Vec3 center = new Vec3(destination.x + 0.5D, y, destination.z + 0.5D);
        var centers = AABB.ofSize(center, 1 + body.getXsize() - 2 * FLOOR_EPSILON, FLOOR_EPSILON,
                1 + body.getZsize() - 2 * FLOOR_EPSILON);
        return hasFreeLandingCenter(level, centers, body);
    }

    private boolean hasFreeLandingCenter(CollisionGetter level, AABB centers, AABB body) {
        // Use findFreePosition's clearance and border rules. We only need to know whether
        // any center remains, so subtract obstacles directly and stop when none do.
        VoxelShape free = Shapes.create(centers);
        var border = level.getWorldBorder();
        AABB search = centers.inflate(body.getXsize(), body.getYsize(), body.getZsize());
        for (VoxelShape collision : level.getBlockCollisions(this.mob, search)) {
            if (border != null && !border.isWithinBounds(collision.bounds())) continue;
            for (AABB box : collision.toAabbs()) {
                AABB blocked = box.inflate(body.getXsize() * 0.5D, body.getYsize() * 0.5D, body.getZsize() * 0.5D);
                if (!centers.intersects(blocked)) continue;
                free = Shapes.joinUnoptimized(free, Shapes.create(blocked), BooleanOp.ONLY_FIRST);
                if (free.isEmpty()) return false;
            }
        }
        return true;
    }

    /** The body can still rest on, or step onto, any slightly taller neighbor as it leaves, so the fall starts from there. */
    private double highestFootingBeforeDrop(Node origin, Node destination, double departureY) {
        var level = this.currentContext.level();
        double reachable = departureY + this.mob.maxUpStep() + 2 * FLOOR_EPSILON;
        double highest = departureY;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                // Footing behind the body is left before it reaches the edge.
                if (dx * (destination.x - origin.x) + dz * (destination.z - origin.z) < 0) continue;
                BlockPos side = new BlockPos(origin.x + dx, origin.y, origin.z + dz);
                double floor = this.getFloorLevel(side);
                if (floor <= reachable) highest = Math.max(highest, floor);
                BlockState state = this.currentContext.getBlockState(side);
                // An open hatch can be shut again before the villager gets here.
                if (state.getBlock() instanceof TrapDoorBlock) state = state.setValue(TrapDoorBlock.OPEN, false);
                VoxelShape shape = state.getCollisionShape(level, side, CollisionContext.of(this.mob));
                if (shape.isEmpty()) continue;
                highest = Math.max(highest, side.getY() + highestStepAtMost(shape, reachable - side.getY()));
            }
        }
        return highest;
    }

    /** A stair may expose a reachable lower tread. A slab underside or an internal boundary is not footing. */
    private static double highestStepAtMost(VoxelShape shape, double limit) {
        double top = shape.max(Direction.Axis.Y);
        if (top <= limit) return top;
        if (shape.getCoords(Direction.Axis.Y).size() <= 2) return Double.NEGATIVE_INFINITY;

        // Sample each distinct vertical column once. For Y, VoxelShape.max takes Z then X.
        var xs = shape.getCoords(Direction.Axis.X);
        var zs = shape.getCoords(Direction.Axis.Z);
        double highest = Double.NEGATIVE_INFINITY;
        for (int i = 1; i < xs.size(); i++) {
            double x = (xs.getDouble(i - 1) + xs.getDouble(i)) * 0.5D;
            for (int j = 1; j < zs.size(); j++) {
                double z = (zs.getDouble(j - 1) + zs.getDouble(j)) * 0.5D;
                double surface = shape.max(Direction.Axis.Y, z, x);
                if (surface <= limit) highest = Math.max(highest, surface);
            }
        }
        return highest;
    }

    private boolean requiresGroundJumpFromFlowingWater(Node origin, Node candidate) {
        if (candidate.y <= origin.y) {
            return false;
        }
        BlockPos departurePos = this.collisionPos.set(origin.x, origin.y, origin.z);
        BlockState departure = this.currentContext.getBlockState(departurePos);
        if (!(departure.getBlock() instanceof LiquidBlock)
                || !departure.getFluidState().is(FluidTags.WATER)
                || departure.getFluidState().isSource()
                || isClimbable(candidate.x, candidate.y, candidate.z)) {
            return false;
        }
        // The floating evaluator's extra water floor height is not solid support for a jump.
        double departureFloor = WalkNodeEvaluator.getFloorLevel(this.currentContext.level(),
                this.collisionPos.set(origin.x, origin.y, origin.z));
        double immersion = origin.y + departure.getFluidState().getHeight(this.currentContext.level(),
                this.collisionPos) - departureFloor;
        if (departureFloor > origin.y - 1.0D
                && immersion <= this.mob.getFluidJumpThreshold()) {
            // Shallow water over real support still uses LivingEntity's grounded jump.
            return false;
        }
        return getMobBoxAt(candidate).minY - departureFloor > this.mob.maxUpStep();
    }

    private boolean canApproachDiagonalJump(Node origin, Node candidate, AABB originBox, AABB destinationBox) {
        double dx = candidate.x + 0.5D - (originBox.minX + originBox.maxX) * 0.5D;
        double dz = candidate.z + 0.5D - (originBox.minZ + originBox.maxZ) * 0.5D;
        double jumpRangeSqr = Math.max(1.0F, this.mob.getBbWidth());
        double approachFraction = 1.0D - Math.sqrt(jumpRangeSqr / (dx * dx + dz * dz));
        if (approachFraction <= 0.0D) {
            return true;
        }
        // Entity collision can step over low edges; one tall edge also permits sliding into
        // MoveControl's jump range. Only tall edging on both sides blocks the diagonal approach.
        AABB approachBox = originBox.move(dx * approachFraction, this.mob.maxUpStep(), dz * approachFraction);
        // Sliding past a low corner cannot clear an overhead block before the jump begins.
        for (int y = origin.y + 1; y < Mth.ceil(approachBox.maxY); y++) {
            if (blocksJumpApproach(candidate.x, y, origin.z, approachBox)
                    || blocksJumpApproach(origin.x, y, candidate.z, approachBox)) {
                return false;
            }
        }
        if (blocksJumpApproach(candidate.x, origin.y, origin.z, approachBox)
                && blocksJumpApproach(origin.x, origin.y, candidate.z, approachBox)) {
            return false;
        }
        return canJumpFromRaisedFlank(origin, candidate, originBox, destinationBox,
                new BlockPos(candidate.x, origin.y, origin.z))
                && canJumpFromRaisedFlank(origin, candidate, originBox, destinationBox,
                        new BlockPos(origin.x, origin.y, candidate.z));
    }

    private boolean canJumpFromRaisedFlank(Node origin, Node candidate, AABB originBox, AABB destinationBox, BlockPos flank) {
        BlockState state = this.currentContext.getBlockState(flank);
        if (state.isAir() || !state.isPathfindable(PathComputationType.LAND)) {
            return true;
        }
        Vec3 standing = PathNodeGeometry.walkingPosition(this.currentContext.level(), flank, this.mob, this.getFloorLevel(flank));
        double rise = standing.y - originBox.minY + FLOOR_EPSILON;
        if (rise <= RAISED_START_EPSILON || rise > this.mob.maxUpStep() + FLOOR_EPSILON) {
            return true;
        }
        // The approach can step onto this flank before MoveControl requests the jump.
        AABB departureBox = PathNodeGeometry.bodyAt(this.mob, standing).move(0.0D, FLOOR_EPSILON, 0.0D);
        return canSweepTo(departureBox, destinationBox,
                new PathingCollisionView(this.currentContext.level(), origin, candidate, this.mob));
    }

    private boolean blocksJumpApproach(int x, int y, int z, AABB approachBox) {
        BlockPos pos = this.collisionPos.set(x, y, z);
        VoxelShape shape = this.currentContext.getBlockState(pos).getCollisionShape(this.currentContext.level(), pos);
        return intersectsBlockShape(approachBox, x, y, z, shape);
    }

    private boolean hasPassableTrapdoorEdge(Node origin, Node candidate,
                                            @Nullable AABB departure, @Nullable AABB destination) {
        int dx = Math.abs(origin.x - candidate.x);
        int dz = Math.abs(origin.z - candidate.z);
        if (dx > 1 || dz > 1 || dx + dz == 0) {
            return true;
        }

        // Cross the lip at the higher floor. A jump clears a lower panel but not one above it.
        int crossingY = Math.max(origin.y, candidate.y);
        boolean crossesTrapdoor = isOpenTrapdoor(origin.x, crossingY, origin.z)
                || isOpenTrapdoor(candidate.x, candidate.y, candidate.z)
                || (dx == 1 && dz == 1
                    && (isOpenTrapdoor(origin.x, crossingY, candidate.z)
                        || isOpenTrapdoor(candidate.x, crossingY, origin.z)));
        if (!crossesTrapdoor) {
            return true;
        }
        double stepUp = uprightDoorwayStepHeight(origin, candidate);

        if (departure == null) departure = getDepartureBox(origin);
        if (destination == null) destination = getMobBoxAt(candidate);
        CollisionGetter collisions = new PathingCollisionView(this.currentContext.level(), origin, candidate, this.mob);
        if (candidate.y > origin.y) {
            departure = departure.move(0.0D, destination.minY - departure.minY, 0.0D);
        }
        double travelX = destination.minX - departure.minX;
        double travelZ = destination.minZ - departure.minZ;
        // A clear sweep covers every sample. If it clips a corner or a step, check the exact footprints below.
        AABB sweep = departure.expandTowards(travelX, 0.0D, travelZ);
        if (collisions.noBlockCollision(this.mob, sweep)) return true;
        if (stepUp > 0.0D && stepUp <= this.mob.maxUpStep()
                && collisions.noBlockCollision(this.mob, sweep.move(0.0D, stepUp + FLOOR_EPSILON, 0.0D))) return true;

        int steps = Mth.ceil(Math.max(Math.abs(travelX), Math.abs(travelZ)) * 16.0D);
        for (int step = 1; step <= steps; step++) {
            double fraction = (double) step / steps;
            AABB footprint = departure.move(travelX * fraction, 0.0D, travelZ * fraction);
            if (!collisions.noBlockCollision(this.mob, footprint)
                    && (stepUp <= 0.0D || stepUp > this.mob.maxUpStep()
                    || !collisions.noBlockCollision(this.mob, footprint.move(0.0D, stepUp + FLOOR_EPSILON, 0.0D)))) {
                return false;
            }
        }
        return true;
    }

    private double uprightDoorwayStepHeight(Node origin, Node candidate) {
        BlockPos previous = origin.asBlockPos();
        BlockPos next = candidate.asBlockPos();
        BlockState panel = this.currentContext.getBlockState(previous);
        if (!PathingBlockInteraction.canFoldUprightTrapdoor(panel, previous, next)) {
            panel = this.currentContext.getBlockState(next);
            if (!PathingBlockInteraction.canFoldUprightTrapdoor(panel, next, previous)) {
                return 0.0D;
            }
        }
        return panel.getValue(TrapDoorBlock.HALF) == Half.TOP
                ? 1.0D : 0.1875D;
    }

    boolean isOpenTrapdoor(int x, int y, int z) {
        return isOpenTrapdoor(terrainAt(x, y, z).state);
    }

    private boolean hasSupportedFenceDiagonal(Node origin, Node candidate,
                                               @Nullable AABB originBox, @Nullable AABB destinationBox) {
        if (origin.y != candidate.y || Math.abs(origin.x - candidate.x) != 1
                || Math.abs(origin.z - candidate.z) != 1
                || (!terrainAt(origin.x, origin.y - 1, origin.z).fence
                && !terrainAt(candidate.x, candidate.y - 1, candidate.z).fence)) {
            return true;
        }

        AABB departure = originBox == null ? getDepartureBox(origin) : originBox;
        AABB destination = destinationBox == null ? getMobBoxAt(candidate) : destinationBox;
        // Clearance offsets belong to collision boxes, not the physical support heights.
        double departureFloor = departure.minY
                - (origin == this.startNode && this.mob.onGround() ? 0.0D : FLOOR_EPSILON);
        double destinationFloor = destination.minY - FLOOR_EPSILON;
        if (Math.abs(departureFloor - destinationFloor) > 1.0E-4D) {
            return true;
        }

        // The body cannot safely cut a fence-top corner if it loses its narrow support.
        AABB feet = new AABB(departure.minX, departure.minY - 0.05D, departure.minZ,
                departure.maxX, departure.minY, departure.maxZ);
        double dx = destination.minX - departure.minX;
        double dz = destination.minZ - departure.minZ;
        for (int step = 1; step < 16; step++) {
            double fraction = step / 16.0D;
            if (this.currentContext.level().noBlockCollision(this.mob,
                    feet.move(dx * fraction, 0.0D, dz * fraction))) {
                return false;
            }
        }
        return true;
    }

    private int removeLargeVerticalTransitions(Node[] nodes, int nodeCount, Node origin) {
        int writeIndex = 0;
        for (int i = 0; i < nodeCount; i++) {
            Node node = nodes[i];
            if (Math.abs(node.y - origin.y) <= 1) {
                nodes[writeIndex++] = node;
            }
        }

        for (int i = writeIndex; i < nodeCount; i++) {
            nodes[i] = null;
        }
        return writeIndex;
    }

    private int addUpperFloorExits(Node[] nodes, int nodeCount, BlockPos climbable) {
        boolean scaffold = this.currentContext.getBlockState(climbable).is(Blocks.SCAFFOLDING);
        if (scaffold) {
            Node top = getStartNode(climbable.above());
            if (top.type != PathType.OPEN && top.costMalus >= 0.0F && hasBlockClearance(top)
                    && !top.closed && nodeCount < nodes.length) {
                nodes[nodeCount++] = top;
            }
        }
        for (Direction direction : HORIZONTAL_DIRECTIONS) {
            for (int rise = 1; rise <= MAX_CLIMBABLE_VERTICAL_OFFSET; rise++) {
                BlockPos landing = climbable.relative(direction).above(rise);
                Node node = getStartNode(landing);
                if (node.type == PathType.OPEN || node.costMalus < 0.0F || !hasBlockClearance(node)) {
                    continue;
                }
                // A fence lip can be half a block taller than the waypoint. Use
                // the same jump limit as walking from the top of the scaffold.
                if (scaffold && getFloorLevel(landing) - (climbable.getY() + 1) > PathNodeGeometry.jumpHeight(this.mob)) {
                    break;
                }
                // A neighboring scaffold can be entered lower down and climbed from inside.
                // A solid ledge or the bottom plate of a hanging scaffold cannot.
                BlockState below = this.currentContext.getBlockState(landing.below());
                if (scaffold && (!below.is(Blocks.SCAFFOLDING) || below.getValue(ScaffoldingBlock.BOTTOM))
                        && !canRiseInShaft(climbable, Math.max(getFloorLevel(landing), landing.getY()))) {
                    break;
                }

                if (!node.closed && nodeCount < nodes.length) {
                    nodes[nodeCount++] = node;
                }
                break;
            }
        }
        return nodeCount;
    }

    /** The body lifts inside the shaft before it can step across, so a ceiling above the shaft closes its raised exits. */
    private boolean canRiseInShaft(BlockPos climbable, double feetY) {
        double rise = feetY - climbable.getY();
        if (rise <= 0.0D) return true;
        AABB body = PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.climbingPosition(climbable)).move(0.0D, FLOOR_EPSILON, 0.0D);
        // The villager opens a wooden hatch directly above its last rung before leaving.
        return hasScaffoldingClimbClearance(this.getNode(climbable), body.expandTowards(0.0D, rise, 0.0D),
                new PathingCollisionView(this.currentContext.level(), climbable, climbable.above(2), this.mob));
    }

    private int addClimbableNode(Node[] nodes, int nodeCount, Node node, BlockPos pos) {
        // Unlike a walking node, a suspended climb node has no supporting floor:
        // the mob's feet must actually reach this node's Y, not the last ground
        // surface reported by getFloorLevel below it.
        if (!node.closed && nodeCount < nodes.length && hasClimbableBodyClearance(node)) {
            AABB body = PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.climbingPosition(pos));
            if (!applyClimbHazards(node, body)) return nodeCount;
            nodes[nodeCount++] = node;
        }
        return nodeCount;
    }

    private boolean applyClimbHazards(Node node, AABB body) {
        // Read raw occupied cells: walking path types also inspect supporting and
        // neighboring blocks, which can be safe below a suspended climber.
        PathType hazard = null;
        float hazardMalus = 0.0F;
        for (int x = floorMin(body.minX); x <= floorMax(body.maxX); x++) {
            for (int y = floorMin(body.minY); y <= floorMax(body.maxY); y++) {
                for (int z = floorMin(body.minZ); z <= floorMax(body.maxZ); z++) {
                    PathType type = this.currentContext.getPathTypeFromState(x, y, z);
                    if (type != PathType.FIRE && type != PathType.LAVA) continue;
                    float malus = this.mob.getPathfindingMalus(type);
                    if (malus < 0.0F) return false;
                    if (hazard == null || malus > hazardMalus || (malus == hazardMalus && type == PathType.FIRE)) {
                        hazard = type;
                        hazardMalus = malus;
                    }
                }
            }
        }
        if (hazard != null) {
            node.type = hazard;
            node.costMalus = Math.max(node.costMalus, hazardMalus);
        }
        return true;
    }

    private boolean hasClimbableBodyClearance(Node node) {
        AABB box = PathNodeGeometry.bodyAt(this.mob, PathNodeGeometry.climbingPosition(node.asBlockPos()))
                .move(0.0D, FLOOR_EPSILON, 0.0D);
        if (this.currentContext.getBlockState(this.collisionPos.set(node.x, node.y, node.z))
                .is(Blocks.SCAFFOLDING)) {
            return hasScaffoldingClimbClearance(node, box, this.currentContext.level());
        }
        if (hasExactBlockClearance(box)) {
            return true;
        }

        // The climb must be reachable before the Brain can open its hatch.
        // Project only a hand-openable hatch immediately above the rungs in this column.
        BlockPos feet = node.asBlockPos();
        for (BlockPos hatch = feet.above(); hatch.getY() <= floorMax(box.maxY); hatch = hatch.above()) {
            BlockState state = this.currentContext.getBlockState(hatch);
            if (state.is(BlockTags.CLIMBABLE)) {
                continue;
            }
            if (!PathingBlockInteraction.isHandOpenableTrapDoor(state) || state.getValue(TrapDoorBlock.OPEN)) {
                return false;
            }
            CollisionGetter projected = new PathingCollisionView(
                    this.currentContext.level(), feet, hatch.above(), this.mob);
            return projected.noBlockCollision(this.mob, box);
        }
        return false;
    }

    private boolean hasScaffoldingClimbClearance(Node node, AABB box, CollisionGetter collisions) {
        // Scaffold platforms and frames may be passed while climbing/descending.
        // Ignore only this column's scaffolding, not a roof or another obstacle.
        for (int x = floorMin(box.minX); x <= floorMax(box.maxX); x++) {
            for (int y = floorMin(box.minY); y <= floorMax(box.maxY); y++) {
                for (int z = floorMin(box.minZ); z <= floorMax(box.maxZ); z++) {
                    BlockPos pos = this.collisionPos.set(x, y, z);
                    BlockState state = collisions.getBlockState(pos);
                    if (state.isAir() || state.is(Blocks.SCAFFOLDING)
                            && x == node.x && z == node.z) {
                        continue;
                    }
                    VoxelShape shape = state.getCollisionShape(
                            collisions, pos, CollisionContext.of(this.mob));
                    if (intersectsBlockShape(box, x, y, z, shape)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private Node getClimbableNode(BlockPos pos) {
        Node node = this.getNode(pos);
        node.type = PathType.WALKABLE;
        node.costMalus = Math.max(node.costMalus, 0.0F);
        return node;
    }

    @Override
    public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob mob) {
        // Vanilla samples the feet in the body scan, then checks them again for
        // OPEN. Reuse the raw classification only within this one evaluation.
        this.candidateContext = context;
        this.candidateFeet = BlockPos.asLong(x, y, z);
        try {
            return classifyBody(context, x, y, z, mob);
        } finally {
            this.candidateContext = null;
            this.candidateFootType = null;
        }
    }

    private PathType classifyBody(PathfindingContext context, int x, int y, int z, Mob mob) {
        PathType type = super.getPathTypeOfMob(context, x, y, z, mob);
        int sampledHeight = this.entityHeight;
        if (type != PathType.BLOCKED || context != this.currentContext || mob != this.mob
                || this.entityWidth != 1 || this.entityDepth != 1 || sampledHeight < 2) {
            return type;
        }

        int ceilingY = y + sampledHeight - 1;
        BlockState ceiling = context.getBlockState(this.collisionPos.set(x, ceilingY, z));
        if (!(ceiling.getBlock() instanceof SlabBlock) || ceiling.getValue(SlabBlock.TYPE) != SlabType.TOP) {
            return type;
        }

        // A rounded cell sample blocks the whole top slab, even when the body fits below it.
        AABB body = getMobBoxAt(this.collisionPos.set(x, y, z));
        if (hitsBlockCollisionShape(body, this.collisionPos.set(x, ceilingY, z), ceiling)) {
            return type;
        }

        // Reuse vanilla's door, rail and hazard rules for every remaining sample.
        this.entityHeight = sampledHeight - 1;
        try {
            return super.getPathTypeOfMob(context, x, y, z, mob);
        } finally {
            this.entityHeight = sampledHeight;
        }
    }

    @Override
    public PathType getPathType(PathfindingContext context, int x, int y, int z) {
        if (context == this.candidateContext && BlockPos.asLong(x, y, z) == this.candidateFeet) {
            if (this.candidateFootType == null) {
                this.candidateFootType = getPathType(context, x, y, z, this.mob);
            }
            return this.candidateFootType;
        }
        return getPathType(context, x, y, z, this.mob);
    }

    @Override
    public PathType getPathType(Mob mob, BlockPos pos) {
        return getPathType(mob, pos, new PathfindingContext(mob.level(), mob));
    }

    PathType getPathType(Mob mob, BlockPos pos, PathfindingContext context) {
        return getPathType(context, pos.getX(), pos.getY(), pos.getZ(), mob);
    }

    private PathType getPathType(PathfindingContext context, int x, int y, int z, @Nullable Mob mob) {
        Terrain terrain = context == this.currentContext ? terrainAt(x, y, z) : null;
        BlockState state = terrain != null ? terrain.state : context.getBlockState(this.climbablePos.set(x, y, z));
        if (state.is(Blocks.SCAFFOLDING)) {
            return super.getPathType(context, x, y, z);
        }
        if (terrain != null ? terrain.climbable : state.is(BlockTags.CLIMBABLE)) {
            return PathType.WALKABLE;
        }

        if (state.getBlock() instanceof DoorBlock
                && !state.getValue(BlockStateProperties.OPEN)) {
            // Pathfinding and SmarterOpenDoorsTask must agree on the same door policy.
            // Vanilla's evaluator otherwise accepts every hand-openable DoorBlock even
            // when vanilla's door AI would refuse to operate it.
            return PathingBlockInteraction.canInteractWithDoor(state)
                    ? PathType.WALKABLE_DOOR
                    : PathType.DOOR_IRON_CLOSED;
        }

        if (PathingBlockInteraction.isDramaticDoorOpenable(state)
                && !state.getValue(BlockStateProperties.OPEN)) {
            return PathType.WALKABLE_DOOR;
        }

        if (PathingBlockInteraction.canInteractWithFenceGate(state)
                && !state.getValue(BlockStateProperties.OPEN)) {
            // Vanilla treats closed fence gates as FENCE, so a path can never contain
            // the gate node for SmarterOpenDoorsTask to open. Treat hand-operated gates
            // like walkable doors: path through them, then let the brain toggle them.
            return PathType.WALKABLE_DOOR;
        }

        PathType type = super.getPathType(context, x, y, z);
        if (isOverOpenTrapdoor(context, type, state, x, y, z)) type = PathType.OPEN;
        if (type == PathType.OPEN && mob != null && y > context.level().getMinY()) {
            BlockPos supportPos = this.collisionPos.set(x, y - 1, z);
            BlockState support = terrain != null ? terrainAt(supportPos).state : context.getBlockState(supportPos);
            byte kind = scaffoldingSupportKind(support);
            // Some modded top plates inherit Block's LAND pathfindability despite
            // having a full-footprint walking surface. Vanilla then calls the
            // air above them OPEN rather than WALKABLE, breaking a level crossing.
            // Check actual support geometry; narrow rails and walls are not floors.
            if (!support.isAir() && support.isPathfindable(PathComputationType.LAND)
                    && (kind != SCAFFOLDING_SUPPORT_NONE
                    || PathNodeGeometry.walkingFloorY(context.level(), supportPos, mob,
                            supportPos.getY()) >= y - FLOOR_EPSILON)) {
                return WalkNodeEvaluator.checkNeighbourBlocks(context, x, y, z, PathType.WALKABLE);
            }
        }
        return type;
    }

    /** Vanilla calls any trapdoor a floor. An open one stands upright, so only what is under it can hold a villager. */
    private boolean isOverOpenTrapdoor(PathfindingContext context, PathType type, BlockState feet, int x, int y, int z) {
        int hatchY = type == PathType.TRAPDOOR ? y : type == PathType.ON_TOP_OF_TRAPDOOR ? y - 1 : Integer.MIN_VALUE;
        if (hatchY <= context.level().getMinY()) return false;
        BlockState hatch = hatchY == y ? feet : context.getBlockState(this.collisionPos.set(x, hatchY, z));
        if (!isOpenTrapdoor(hatch)) return false;
        BlockState below = context.getBlockState(this.collisionPos.set(x, hatchY - 1, z));
        // A ladder or scaffold under the hatch is a way down, and the climb rules judge it.
        if (below.is(BlockTags.CLIMBABLE)) return false;
        if (hatchY < y || isOpenTrapdoor(below)) return true;
        // Match vanilla's unsupported air cells so the search evaluates the fluid or floor below the panel.
        return switch (context.getPathTypeFromState(x, hatchY - 1, z)) {
            case OPEN, WATER, LAVA, WALKABLE -> true;
            default -> false;
        };
    }

    private static boolean isOpenTrapdoor(BlockState state) {
        return state.getBlock() instanceof TrapDoorBlock && state.getValue(TrapDoorBlock.OPEN);
    }

    private byte getScaffoldingSupport(BlockPos origin) {
        return scaffoldingSupportKind(terrainAt(origin.getX(), origin.getY() - 1, origin.getZ()).state);
    }

    private static byte scaffoldingSupportKind(BlockState state) {
        if (!state.is(Blocks.SCAFFOLDING)) {
            return SCAFFOLDING_SUPPORT_NONE;
        }
        return state.getValue(ScaffoldingBlock.BOTTOM) ? SCAFFOLDING_SUPPORT_BOTTOM : SCAFFOLDING_SUPPORT_GROUNDED;
    }

    private boolean isClimbable(BlockPos pos) {
        return isClimbable(pos.getX(), pos.getY(), pos.getZ());
    }

    private boolean isClimbable(int x, int y, int z) {
        return terrainAt(x, y, z).climbable;
    }

    // Only state properties are shared. Hazards, collision shapes and interaction
    // policy still use the live evaluator and its (possibly projected) context.
    private record Terrain(BlockState state, boolean climbable, boolean fence, boolean barrier) {
        static Terrain classify(BlockState state) {
            boolean fence = state.is(BlockTags.FENCES);
            boolean barrier = PathingBlockInteraction.isFenceGate(state)
                    ? !state.getValue(BlockStateProperties.OPEN) : fence || state.is(BlockTags.WALLS);
            return new Terrain(state, state.is(BlockTags.CLIMBABLE), fence, barrier);
        }
    }

    private Terrain terrainAt(BlockPos pos) {
        return terrainAt(pos.getX(), pos.getY(), pos.getZ());
    }

    private Terrain terrainAt(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        Terrain cached = terrainByPos.get(key);
        if (cached != null) return cached;
        BlockState state = currentContext.getBlockState(climbablePos.set(x, y, z));
        Terrain terrain = terrainByState.computeIfAbsent(state, Terrain::classify);
        terrainByPos.put(key, terrain);
        return terrain;
    }

    @Nullable
    @Override
    protected Node findAcceptedNode(int x, int y, int z, int jumpSize, double nodeHeight, Direction travelDirection, PathType blockPathTypeCurrent) {
        double departureFloor = Math.max(nodeHeight, this.liveOverhangDepartureFloor);
        Node node = super.findAcceptedNode(x, y, z, jumpSize, departureFloor, travelDirection, blockPathTypeCurrent);
        if (node == null || node.costMalus < 0.0F) {
            return node;
        }

        if (shouldCheckBlockClearance(node.type)) {
            return hasBlockClearance(node) ? node : null;
        }
        if ((node.type == PathType.TRAPDOOR || node.type == PathType.ON_TOP_OF_TRAPDOOR)
                && hitsClosedOverheadTrapdoor(node)) {
            return null;
        }
        return node;
    }

    private boolean hitsClosedOverheadTrapdoor(Node node) {
        // Vanilla can assign TRAPDOOR from head space. Only a panel at the feet
        // can use the doorway handling for this walking transition.
        AABB body = getMobBoxAt(node);
        for (int y = Math.max(node.y + 1, floorMin(body.minY)); y <= floorMax(body.maxY); y++) {
            BlockPos pos = this.collisionPos.set(node.x, y, node.z);
            BlockState state = this.currentContext.getBlockState(pos);
            if (state.getBlock() instanceof TrapDoorBlock && !state.getValue(TrapDoorBlock.OPEN)
                    && hitsBlockCollisionShape(body, pos, state)) {
                return true;
            }
        }
        return false;
    }

    private boolean hitsBlockCollisionShape(AABB body, BlockPos pos, BlockState state) {
        return intersectsBlockShape(body, pos.getX(), pos.getY(), pos.getZ(),
                state.getCollisionShape(this.currentContext.level(), pos, CollisionContext.of(this.mob)));
    }

    private static boolean intersectsBlockShape(AABB body, int x, int y, int z, VoxelShape shape) {
        return !shape.isEmpty() && Shapes.joinIsNotEmpty(
                Shapes.create(body.move(-x, -y, -z)), shape, BooleanOp.AND);
    }

    private static boolean shouldCheckBlockClearance(PathType type) {
        return type != PathType.WALKABLE_DOOR
                && type != PathType.DOOR_OPEN
                && type != PathType.TRAPDOOR
                && type != PathType.ON_TOP_OF_TRAPDOOR;
    }

    private boolean hasBlockClearance(Node node) {
        long key = BlockPos.asLong(node.x, node.y, node.z);
        if (this.clearanceCache.containsKey(key)) {
            return this.clearanceCache.get(key);
        }

        boolean hasClearance = hasExactBlockClearance(getMobBoxAt(node));
        this.clearanceCache.put(key, hasClearance);
        return hasClearance;
    }

    private boolean hasExactBlockClearance(AABB clearanceBox) {
        int minX = floorMin(clearanceBox.minX);
        int maxX = floorMax(clearanceBox.maxX);
        int minY = floorMin(clearanceBox.minY);
        int maxY = floorMax(clearanceBox.maxY);
        int minZ = floorMin(clearanceBox.minZ);
        int maxZ = floorMax(clearanceBox.maxZ);
        boolean hasPartialCollision = false;

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockState state = this.currentContext.getBlockState(this.collisionPos.set(x, y, z));
                    if (state.isAir()) {
                        continue;
                    }

                    if (state.isCollisionShapeFullBlock(this.currentContext.level(), this.collisionPos)) {
                        return false;
                    }

                    if (!state.getCollisionShape(this.currentContext.level(), this.collisionPos).isEmpty()) {
                        hasPartialCollision = true;
                    }
                }
            }
        }

        return !hasPartialCollision
               || new PathingCollisionView(this.currentContext.level(), clearanceBox.minY, this.mob).noBlockCollision(this.mob, clearanceBox);
    }

    @Override
    protected double getFloorLevel(BlockPos pos) {
        if (this.currentContext != null
                && !this.currentContext.getBlockState(pos).is(Blocks.SCAFFOLDING)
                && getScaffoldingSupport(pos) != SCAFFOLDING_SUPPORT_NONE) {
            return pos.getY();
        }
        return super.getFloorLevel(pos);
    }

    private AABB getMobBoxAt(Node node) {
        return getMobBoxAt(this.collisionPos.set(node.x, node.y, node.z));
    }

    private AABB getMobBoxAt(BlockPos pos) {
        Vec3 standing = PathNodeGeometry.walkingPosition(this.currentContext.level(), pos, this.mob, this.getFloorLevel(pos));
        return PathNodeGeometry.bodyAt(this.mob, standing).move(0.0D, FLOOR_EPSILON, 0.0D);
    }

    private static final int MAX_JUMP_SWEEP_TICKS = 20;

    private boolean canSweepTo(AABB startBox, AABB destinationBox, CollisionGetter collisions) {
        return canSweepTo(startBox, destinationBox, collisions, false);
    }

    private boolean canSweepTo(AABB startBox, AABB destinationBox, CollisionGetter collisions,
                               boolean overhangingDeparture) {
        double rise = destinationBox.minY - startBox.minY;
        Vec3 travel = new Vec3(
                destinationBox.minX - startBox.minX,
                0.0D,
                destinationBox.minZ - startBox.minZ
        );
        int steps = Mth.ceil(travel.length() / startBox.getSize());
        if (steps <= 0) {
            return rise <= RAISED_START_EPSILON
                    || collisions.noBlockCollision(this.mob, startBox.expandTowards(0.0D, rise, 0.0D));
        }
        if (rise > this.mob.maxUpStep()) {
            if (canStepUpTo(startBox, destinationBox, travel, collisions, overhangingDeparture)) {
                return true;
            }
            AABB jumpStart = startBox;
            Vec3 jumpTravel = travel;
            int jumpSteps = steps;
            if (overhangingDeparture) {
                double travelSqr = travel.x * travel.x + travel.z * travel.z;
                double jumpRangeSqr = Math.max(1.0F, this.mob.getBbWidth());
                if (travelSqr > jumpRangeSqr) {
                    // MoveControl does not jump until within jumpRangeSqr; verify continuous footing
                    // along the pre-jump approach so an overhang does not drop onto a lower floor first.
                    double approachFraction = 1.0D - Math.sqrt(jumpRangeSqr / travelSqr);
                    Vec3 approach = travel.scale(approachFraction);
                    AABB approachTarget = startBox.move(approach);
                    if (!canStepUpTo(startBox, approachTarget, approach, collisions, true)) {
                        return false;
                    }
                    jumpStart = approachTarget;
                    jumpTravel = travel.subtract(approach);
                    jumpSteps = Math.max(1, Mth.ceil(jumpTravel.length() / jumpStart.getSize()));
                }
            }
            if (!collisions.noBlockCollision(this.mob, jumpStart.expandTowards(0.0D, rise, 0.0D))) {
                return false;
            }
            return canJumpSweepTo(jumpStart, rise, jumpTravel, jumpSteps, collisions);
        }

        if (overhangingDeparture && rise > RAISED_START_EPSILON) {
            // MoveControl does not jump a step within maxUpStep. Carrying the body
            // at the destination height would admit a gap the villager falls into.
            return canStepUpTo(startBox, destinationBox, travel, collisions, true);
        }

        AABB sweepBox = startBox;
        if (rise > RAISED_START_EPSILON) {
            if (!collisions.noBlockCollision(this.mob, startBox.expandTowards(0.0D, rise, 0.0D))) {
                return false;
            }
            sweepBox = startBox.move(0.0D, rise, 0.0D);
        }
        return canSweepHorizontally(sweepBox, travel, steps, collisions);
    }

    /**
     * Multi-tread obstacles such as stairs can exceed {@code maxUpStep()} overall while remaining
     * walkable via consecutive step-ups without jumping.
     */
    private boolean canStepUpTo(AABB startBox, AABB destinationBox, Vec3 travel, CollisionGetter collisions,
                                boolean needsContinuousFooting) {
        double maxStep = this.mob.maxUpStep();
        if (maxStep <= 0.0D) {
            return false;
        }

        int stepCount = Math.max(4, Mth.ceil(travel.length() * 4.0D));
        double stepX = travel.x / stepCount;
        double stepZ = travel.z / stepCount;
        AABB current = startBox;
        for (int index = 0; index < stepCount; index++) {
            AABB next = current.move(stepX, 0.0D, stepZ);
            var blockingShapes = collisions.getBlockCollisions(this.mob, next).iterator();
            if (!blockingShapes.hasNext()) {
                if (needsContinuousFooting && !PathNodeGeometry.hasStandingSupport(collisions, this.mob, next)) {
                    return false;
                }
                current = next;
                continue;
            }

            double bestStepUp = Double.POSITIVE_INFINITY;
            while (blockingShapes.hasNext()) {
                VoxelShape shape = blockingShapes.next();
                for (double yCoord : shape.getCoords(Direction.Axis.Y)) {
                    double stepUp = yCoord - current.minY;
                    if (stepUp <= BOX_EPSILON || stepUp > maxStep + BOX_EPSILON || stepUp >= bestStepUp) {
                        continue;
                    }
                    if (collisions.noBlockCollision(this.mob, current.expandTowards(0.0D, stepUp, 0.0D))
                            && collisions.noBlockCollision(this.mob, next.move(0.0D, stepUp, 0.0D))) {
                        bestStepUp = stepUp;
                    }
                }
            }
            if (!Double.isFinite(bestStepUp)) {
                return false;
            }
            current = next.move(0.0D, bestStepUp, 0.0D);
        }
        return current.minY >= destinationBox.minY - FLOOR_EPSILON - BOX_EPSILON;
    }

    /**
     * A sheer step taller than {@code maxUpStep()} crosses only on discrete vanilla jump ticks.
     * Raised partial floors can overshoot a tight ceiling window that continuous min-rise sweeps admit.
     */
    private boolean canJumpSweepTo(
            AABB startBox,
            double rise,
            Vec3 travel,
            int steps,
            CollisionGetter collisions
    ) {
        double jumpPower = getJumpPowerAt(startBox, collisions);
        if (jumpPower <= 1.0E-5F) {
            return false;
        }
        double gravity = this.mob.getGravity();
        if (gravity <= 0.0D) {
            return canSweepHorizontally(startBox.move(0.0D, rise, 0.0D), travel, steps, collisions);
        }

        double yOffset = 0.0D;
        double velocityY = jumpPower;
        for (int tick = 0; tick < MAX_JUMP_SWEEP_TICKS; tick++) {
            AABB current = startBox.move(0.0D, yOffset, 0.0D);
            double dy = velocityY;
            double collidedDy = Shapes.collide(
                    Direction.Axis.Y,
                    current,
                    collisions.getBlockCollisions(this.mob, current.expandTowards(0.0D, dy, 0.0D)),
                    dy
            );
            yOffset += collidedDy;
            boolean verticalCollision = Math.abs(collidedDy - dy) > BOX_EPSILON;
            if (verticalCollision) {
                if (dy > 0.0D) {
                    velocityY = 0.0D;
                } else {
                    break;
                }
            }
            if (yOffset >= rise - FLOOR_EPSILON
                    && canSweepHorizontally(startBox.move(0.0D, yOffset, 0.0D), travel, steps, collisions)) {
                return true;
            }
            velocityY = (velocityY - gravity) * 0.98D;
            if (yOffset <= 0.0D && velocityY <= 0.0D) {
                break;
            }
        }
        return false;
    }

    private double getJumpPowerAt(AABB startBox, CollisionGetter collisions) {
        int x = Mth.floor((startBox.minX + startBox.maxX) * 0.5D);
        int z = Mth.floor((startBox.minZ + startBox.maxZ) * 0.5D);
        float inBlockFactor = collisions.getBlockState(this.collisionPos.set(x, Mth.floor(startBox.minY), z))
                .getBlock().getJumpFactor();
        float jumpFactor = inBlockFactor != 1.0F ? inBlockFactor
                : collisions.getBlockState(this.collisionPos.set(x, Mth.floor(startBox.minY - 0.500001F), z))
                        .getBlock().getJumpFactor();
        return (float) this.mob.getAttributeValue(Attributes.JUMP_STRENGTH) * jumpFactor
                + this.mob.getJumpBoostPower();
    }

    private boolean canSweepHorizontally(AABB sweepBox, Vec3 travel, int steps, CollisionGetter collisions) {
        Vec3 step = travel.scale(1.0D / steps);
        for (int index = 0; index < steps; index++) {
            sweepBox = sweepBox.move(step);
            if (!collisions.noBlockCollision(this.mob, sweepBox)) {
                return false;
            }
        }
        return true;
    }

    private static int floorMin(double value) {
        return (int)Math.floor(value);
    }

    private static int floorMax(double value) {
        return (int)Math.floor(value - BOX_EPSILON);
    }
}
