package net.conczin.mca.entity.ai.navigation;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Owns the climb-specific interpretation and execution of an already-computed path.
 * Path construction stays in {@link MCAWalkNodeEvaluator}; the navigation only asks
 * this controller whether the current path segment needs climb handling.
 */
final class ClimbTraversal {
    private static final double VERTICAL_SPEED = 0.16D;
    private static final double HORIZONTAL_SPEED = 0.12D;
    private static final double HORIZONTAL_GAIN = 0.35D;
    private static final double ASCENT_NODE_TOLERANCE = 0.20D;
    private static final double DESCENT_NODE_TOLERANCE = 0.08D;
    private static final double EXIT_HEIGHT_TOLERANCE = 0.25D;
    private static final double EXIT_VERTICAL_BIAS = 0.08D;
    private static final double UPWARD_EXIT_CLEARANCE_SPEED = 0.1D;
    private static final double EXIT_CROSSING_TOLERANCE = 0.001D;

    private final Mob mob;
    private final Level level;
    private int lastMovementControlTick = Integer.MIN_VALUE;
    private double lastControlledVerticalVelocity;

    ClimbTraversal(Mob mob, Level level) {
        this.mob = mob;
        this.level = level;
    }

    boolean hasPathContext(@Nullable Path path, int navigationTick) {
        return this.lastMovementControlTick == navigationTick || resolve(path) != null;
    }

    boolean ownsMovement(@Nullable Path path, int navigationTick) {
        if (this.lastMovementControlTick == navigationTick) {
            return true;
        }

        Context context = resolve(path);
        return context != null && ownsMotion(context) && !needsLadderJump(path, context);
    }

    Vec3 adjustTravelMovement(Vec3 movement, int navigationTick) {
        if (this.lastMovementControlTick != navigationTick) {
            return movement;
        }
        return new Vec3(movement.x(), this.lastControlledVerticalVelocity, movement.z());
    }

    boolean isDescendingScaffolding(@Nullable Path path, int navigationTick) {
        if (this.lastMovementControlTick != navigationTick || this.lastControlledVerticalVelocity >= 0.0D) {
            return false;
        }

        Context context = resolve(path);
        return context != null
                && this.level.getBlockState(context.climbableNode().asBlockPos()).is(Blocks.SCAFFOLDING);
    }

    void holdPosition(int navigationTick) {
        if (!this.mob.onClimbable()) {
            return;
        }
        // The brain runs after navigation and before travel. Claim this travel step
        // immediately; a queued request would be consumed one navigation tick late.
        this.lastMovementControlTick = navigationTick;
        this.lastControlledVerticalVelocity = 0.0D;
        Vec3 movement = this.mob.getDeltaMovement();
        this.mob.setDeltaMovement(movement.x, 0.0D, movement.z);
    }

    void tick(@Nullable Path path, double speedModifier, int navigationTick) {
        Context context = resolve(path);
        if (context == null || !ownsMotion(context)) {
            return;
        }

        // A ladder one rung above the hall requires a normal jump. Do not
        // claim climb velocity before contact or the villager suppresses it.
        if (needsLadderJump(path, context)) {
            if (this.mob.onGround() && this.mob.blockPosition().equals(BlockPos.containing(context.anchor()).below())) {
                this.mob.getJumpControl().jump();
            }
            return;
        }

        boolean entering = !this.mob.onClimbable() && !isContinuingExit(context);
        double controlledY = verticalVelocity(context, entering);
        this.lastMovementControlTick = navigationTick;
        this.lastControlledVerticalVelocity = controlledY;
        applyMotion(context, entering, controlledY, speedModifier);
    }

    /**
     * @return true when the current path segment is climb-owned and vanilla path
     * following must be skipped for this tick.
     */
    boolean followPath(Path path) {
        Context context = resolve(path);
        if (context == null) {
            return false;
        }

        if (!ownsMotion(context)) {
            return false;
        }

        if (this.mob.onClimbable()
                || hasLeftClimbableUpward(context)
                || isContinuingDownwardExit(context)) {
            boolean finalClimbableNode = context.exitsClimbable()
                    || path.getNextNodeIndex() + 1 >= path.getNodeCount();
            boolean reached;
            if (context.exitsClimbable()) {
                reached = hasCompletedClimbableExit(context);
            } else {
                double tolerance = finalClimbableNode
                        ? 0.0D
                        : context.verticalDirection() < 0
                        ? DESCENT_NODE_TOLERANCE
                        : ASCENT_NODE_TOLERANCE;
                reached = hasReachedHeight(context.target().y, context.verticalDirection(), tolerance);
            }

            if (reached) {
                path.advance();
            }
        }
        return true;
    }

    boolean isClimbable(BlockPos pos) {
        return this.level.getBlockState(pos).is(BlockTags.CLIMBABLE);
    }

    @Nullable
    private Context resolve(@Nullable Path path) {
        if (path == null || path.getNodeCount() == 0) {
            return null;
        }

        if (path.isDone()) {
            return resolveCompleted(path);
        }

        int nextNodeIndex = path.getNextNodeIndex();
        if (nextNodeIndex < 0 || nextNodeIndex >= path.getNodeCount()) {
            return null;
        }

        Node nextNode = path.getNode(nextNodeIndex);
        if (isClimbable(nextNode.asBlockPos())) {
            Vec3 anchor = climbPosition(path, nextNodeIndex);
            Node followingNode = nextNodeIndex + 1 < path.getNodeCount()
                    ? path.getNode(nextNodeIndex + 1)
                    : null;
            boolean exitsClimbable = followingNode != null
                    && !isClimbable(followingNode.asBlockPos());
            if (exitsClimbable && followingNode.y > nextNode.y && nextNodeIndex > 0
                    && this.mob.getY() >= anchor.y
                    && this.level.getBlockState(nextNode.asBlockPos()).is(Blocks.SCAFFOLDING)) {
                Node previousNode = path.getNode(nextNodeIndex - 1);
                if (previousNode.x == nextNode.x && previousNode.z == nextNode.z
                        && previousNode.y == nextNode.y + 1) {
                    // Consume the incoming rung even on exact contact before steering toward its higher exit.
                    return new Context(nextNode, nextNode, anchor, anchor, true, -1);
                }
            }
            return new Context(
                    nextNode,
                    exitsClimbable ? followingNode : nextNode,
                    anchor,
                    exitsClimbable ? climbPosition(path, nextNodeIndex + 1) : anchor,
                    true,
                    getVerticalDirection(path, nextNodeIndex)
            );
        }

        if (this.mob.onClimbable() && nextNodeIndex > 0) {
            Node previousNode = path.getNode(nextNodeIndex - 1);
            if (isClimbable(previousNode.asBlockPos())) {
                return new Context(
                        previousNode,
                        nextNode,
                        climbPosition(path, nextNodeIndex - 1),
                        climbPosition(path, nextNodeIndex),
                        false,
                        getVerticalDirection(path, nextNodeIndex - 1)
                );
            }
        }

        return null;
    }

    @Nullable
    private Context resolveCompleted(Path path) {
        // A partial route may end partway up a decorative vine with no exit.
        // Its exhausted endpoint is not an arrived climb target: release motion
        // so gravity can return the mob to support instead of holding it forever.
        if (!path.canReach() || !this.mob.onClimbable()) {
            return null;
        }

        int endNodeIndex = path.getNodeCount() - 1;
        Node endNode = path.getNode(endNodeIndex);
        if (!isClimbable(endNode.asBlockPos())) {
            return null;
        }

        Vec3 anchor = climbPosition(path, endNodeIndex);
        return new Context(endNode, endNode, anchor, anchor, true, getVerticalDirection(path, endNodeIndex));
    }

    private Vec3 climbPosition(Path path, int index) {
        // Sable projects the active waypoint at sub-block precision. Other nodes expose block
        // positions only. Wide mobs also need the rung center instead of vanilla's width offset.
        if (index == path.getNextNodeIndex() && this.mob.getBbWidth() < 1.0F) {
            return path.getNextEntityPos(this.mob);
        }
        return PathNodeGeometry.climbingPosition(path.getNodePos(index));
    }

    private static int getVerticalDirection(Path path, int climbableNodeIndex) {
        Node climbableNode = path.getNode(climbableNodeIndex);
        if (climbableNodeIndex + 1 < path.getNodeCount()) {
            Node followingNode = path.getNode(climbableNodeIndex + 1);
            int direction = Integer.compare(followingNode.y, climbableNode.y);
            // The first exit can be horizontal even when a later segment descends.
            if (direction != 0 || climbableNodeIndex == 0) {
                return direction;
            }
        }

        if (climbableNodeIndex > 0) {
            Node previousNode = path.getNode(climbableNodeIndex - 1);
            return Integer.compare(climbableNode.y, previousNode.y);
        }

        return Integer.compare(path.getTarget().getY(), climbableNode.y);
    }

    private void applyMotion(Context context, boolean entering, double controlledY, double speedModifier) {
        Vec3 anchor = context.anchor();
        double targetY = entering ? anchor.y : context.target().y;
        double targetX = anchor.x();
        double targetZ = anchor.z();
        if (!entering && context.exitsClimbable()
                && (!context.pathTargetsClimbable()
                || isReadyForHorizontalExit(context, targetY)
                || isLowerExit(context))) {
            targetX = context.target().x;
            targetZ = context.target().z;
            // Approach the shared edge, but stay in the shaft until the feet can enter the raised frame.
            if (context.verticalDirection() > 0 && this.mob.getY() + controlledY < targetY - 1.0D
                    && this.level.getBlockState(context.targetNode().asBlockPos().below()).is(Blocks.SCAFFOLDING)) {
                targetX = (anchor.x() + targetX) * 0.5D;
                targetZ = (anchor.z() + targetZ) * 0.5D;
            }
        }

        this.mob.getMoveControl().setWantedPosition(targetX, targetY, targetZ, speedModifier);
        if (!entering) {
            this.mob.setXxa(0.0F);
            this.mob.setZza(0.0F);
        }
        this.mob.setDeltaMovement(
                horizontalVelocity(targetX - this.mob.getX()),
                controlledY,
                horizontalVelocity(targetZ - this.mob.getZ())
        );
    }

    private double verticalVelocity(Context context, boolean entering) {
        double targetY = entering ? context.anchor().y : context.target().y;
        double minVelocity = context.verticalDirection() > 0 ? 0.0D : -VERTICAL_SPEED;
        double maxVelocity = context.verticalDirection() < 0 ? 0.0D : VERTICAL_SPEED;
        double controlledY = Mth.clamp(targetY - this.mob.getY(), minVelocity, maxVelocity);
        if (entering) return controlledY;

        if (context.exitsClimbable()
                && context.verticalDirection() != 0
                && isAtExitHeight(context, targetY)) {
            if (context.verticalDirection() > 0) {
                double minimumUpwardSpeed = isClimbable(this.mob.blockPosition())
                        ? EXIT_VERTICAL_BIAS
                        : UPWARD_EXIT_CLEARANCE_SPEED;
                controlledY = Math.max(controlledY, minimumUpwardSpeed);
            } else if (isLowerExit(context) && !landsOnAdjacentScaffoldTop(context, -1)) {
                controlledY = Math.min(controlledY, -EXIT_VERTICAL_BIAS);
            }
        }

        return controlledY;
    }

    private boolean landsOnAdjacentScaffoldTop(Context context, int rise) {
        BlockPos from = context.climbableNode().asBlockPos();
        BlockPos landing = context.targetNode().asBlockPos();
        if (landing.getY() - from.getY() != rise || from.distManhattan(landing) != 2
                || !this.level.getBlockState(from).is(Blocks.SCAFFOLDING)
                || !this.level.getBlockState(landing).isAir()) return false;
        var support = this.level.getBlockState(landing.below());
        // A hanging frame accepts a landing from above but its bottom plate blocks entry from below.
        return support.is(Blocks.SCAFFOLDING) && (rise < 0 || !support.getValue(ScaffoldingBlock.BOTTOM));
    }

    private boolean ownsMotion(Context context) {
        if (context.verticalDirection() == 0
                && this.level.getBlockState(context.climbableNode().asBlockPos()).is(Blocks.SCAFFOLDING)) {
            return false;
        }
        return this.mob.onClimbable()
                || isContinuingExit(context)
                || isEnteringUpwardClimb(context)
                || isEnteringDownwardScaffoldingClimb(context);
    }

    private boolean needsLadderJump(@Nullable Path path, Context context) {
        if (path == null || path.isDone() || path.getNextNodeIndex() <= 0
                || this.mob.onClimbable() || !isEnteringUpwardClimb(context)) return false;
        Node previous = path.getNode(path.getNextNodeIndex() - 1);
        Node rung = context.climbableNode();
        return previous.x == rung.x && previous.z == rung.z && previous.y + 1 == rung.y
                && this.level.getBlockState(rung.asBlockPos()).is(Blocks.LADDER)
                && this.level.getBlockState(previous.asBlockPos()).isAir();
    }

    private boolean isEnteringUpwardClimb(Context context) {
        return context.pathTargetsClimbable()
                && context.verticalDirection() > 0
                && context.anchor().y > this.mob.getY()
                && isHorizontallyAlignedWithClimbable(context.anchor());
    }

    private boolean isEnteringDownwardScaffoldingClimb(Context context) {
        return context.pathTargetsClimbable()
                && context.verticalDirection() < 0
                && context.anchor().y < this.mob.getY()
                && this.level.getBlockState(context.climbableNode().asBlockPos()).is(Blocks.SCAFFOLDING)
                && isHorizontallyAlignedWithClimbable(context.anchor());
    }

    private boolean isAtExitHeight(Context context, double targetY) {
        return hasReachedHeight(targetY, context.verticalDirection(), EXIT_HEIGHT_TOLERANCE);
    }

    private boolean isReadyForHorizontalExit(Context context, double targetY) {
        if (!context.exitsClimbable()) {
            return false;
        }
        if (context.verticalDirection() < 0
                && context.targetNode().y == context.climbableNode().y) {
            return hasReachedHeight(targetY, context.verticalDirection(), DESCENT_NODE_TOLERANCE);
        }
        // The evaluator lets a climber enter the next open frame before rising above a capped shaft.
        return isAtExitHeight(context, targetY)
                || context.verticalDirection() > 0 && this.mob.getY() >= targetY - 1.0D
                && landsOnAdjacentScaffoldTop(context, 1);
    }

    private boolean hasReachedHeight(double targetY, int verticalDirection, double tolerance) {
        if (verticalDirection > 0) {
            return this.mob.getY() >= targetY - tolerance;
        }
        if (verticalDirection < 0) {
            return this.mob.getY() <= targetY + tolerance;
        }
        return Math.abs(targetY - this.mob.getY()) <= tolerance;
    }

    private boolean hasCompletedClimbableExit(Context context) {
        if (context.targetNode().y == context.climbableNode().y) {
            if (context.verticalDirection() < 0) {
                return hasReachedHeight(
                        context.target().y,
                        context.verticalDirection(),
                        EXIT_CROSSING_TOLERANCE
                ) && hasClearedClimbableSupportTowardExit(context);
            }
            return hasReachedHeight(
                    context.target().y,
                    context.verticalDirection(),
                    ASCENT_NODE_TOLERANCE
            );
        }

        if (isLowerExit(context)
                && hasEnteredClimbableForDescent(context)
                && hasClearedClimbableSupportTowardExit(context)) {
            return true;
        }

        // A stepped scaffold can already support the mob exactly at exit height.
        // Requiring a vertical overshoot here keeps pulling it up from that same tread.
        if (context.verticalDirection() > 0 && this.mob.onGround()
                && this.mob.blockPosition().equals(BlockPos.containing(context.target()))
                && hasClearedClimbableSupportTowardExit(context)
                && Math.abs(this.mob.getY() - context.target().y) < EXIT_CROSSING_TOLERANCE
                && this.level.getBlockState(this.mob.blockPosition().below()).is(Blocks.SCAFFOLDING)) {
            return true;
        }

        return hasCrossedHeight(context.target().y, context.verticalDirection());
    }

    private boolean hasClearedClimbableSupportTowardExit(Context context) {
        return progressTowardExit(context) >= 0.5D + this.mob.getBbWidth() / 2.0D;
    }

    private double progressTowardExit(Context context) {
        double climbX = context.anchor().x;
        double climbZ = context.anchor().z;
        double dx = context.target().x - climbX;
        double dz = context.target().z - climbZ;
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance <= 1.0E-6D) {
            return 0.0D;
        }

        return ((this.mob.getX() - climbX) * dx + (this.mob.getZ() - climbZ) * dz) / distance;
    }

    private static boolean isLowerExit(Context context) {
        return context.exitsClimbable()
                && context.verticalDirection() < 0
                && context.targetNode().y < context.climbableNode().y;
    }

    private boolean hasCrossedHeight(double targetY, int verticalDirection) {
        if (verticalDirection > 0) {
            return this.mob.getY() > targetY + EXIT_CROSSING_TOLERANCE;
        }
        if (verticalDirection < 0) {
            return this.mob.getY() < targetY - EXIT_CROSSING_TOLERANCE;
        }
        return Math.abs(targetY - this.mob.getY()) <= ASCENT_NODE_TOLERANCE;
    }

    private boolean hasLeftClimbableUpward(Context context) {
        return context.exitsClimbable()
                && context.verticalDirection() > 0
                && context.targetNode().y > context.climbableNode().y
                && this.mob.getY() > context.anchor().y;
    }

    private boolean isContinuingExit(Context context) {
        return hasLeftClimbableUpward(context)
                && this.mob.getY() <= context.target().y + EXIT_CROSSING_TOLERANCE
                || isContinuingDownwardExit(context);
    }

    private boolean isContinuingDownwardExit(Context context) {
        return !this.mob.onClimbable()
                && context.exitsClimbable()
                && context.verticalDirection() < 0
                && hasEnteredClimbableForDescent(context)
                && (progressTowardExit(context) > 0.0D
                || isLowerExit(context) && isAtExitHeight(context, context.target().y));
    }

    private boolean hasEnteredClimbableForDescent(Context context) {
        // Horizontal progress toward a lower exit is only a downward exit after the mob has
        // descended below the top of the climbable block; approaching from an overhang above
        // the exit shares the same X/Z side and must enter the climbable first.
        return this.mob.getY() < context.anchor().y + 1.0D - EXIT_CROSSING_TOLERANCE;
    }

    private static double horizontalVelocity(double delta) {
        return Mth.clamp(delta * HORIZONTAL_GAIN, -HORIZONTAL_SPEED, HORIZONTAL_SPEED);
    }

    private boolean isHorizontallyAlignedWithClimbable(Vec3 anchor) {
        double maxDistanceToWaypoint = this.mob.getBbWidth() > 0.75F
                ? this.mob.getBbWidth() / 2.0F
                : 0.75F - this.mob.getBbWidth() / 2.0F;
        return Math.abs(this.mob.getX() - anchor.x) < maxDistanceToWaypoint
                && Math.abs(this.mob.getZ() - anchor.z) < maxDistanceToWaypoint;
    }

    // Nodes describe the stored blocks and their adjacency. Positions describe this tick's world motion.
    private record Context(
            Node climbableNode,
            Node targetNode,
            Vec3 anchor,
            Vec3 target,
            boolean pathTargetsClimbable,
            int verticalDirection
    ) {
        boolean exitsClimbable() {
            return climbableNode.x != targetNode.x
                    || climbableNode.y != targetNode.y
                    || climbableNode.z != targetNode.z;
        }
    }
}
