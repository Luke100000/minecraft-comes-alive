package net.conczin.mca.entity.ai.navigation;

import net.conczin.mca.entity.ai.PathingBlockInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Physical node poses shared by search clearance, movement targets, and arrival. */
public final class PathNodeGeometry {
    static final double FLOOR_EPSILON = 1.0E-3D;

    private PathNodeGeometry() { }

    /** Matches 1.21.1 WalkNodeEvaluator without requiring an active search context. */
    public static double jumpHeight(Mob mob) {
        return Math.max(1.125D, mob.maxUpStep());
    }

    public static Vec3 walkingPosition(BlockGetter level, BlockPos node, Mob mob) {
        return walkingPosition(level, node, mob, WalkNodeEvaluator.getFloorLevel(level, node));
    }

    static Vec3 walkingPosition(BlockGetter level, BlockPos node, Mob mob, double fallbackFloorY) {
        return new Vec3(node.getX() + 0.5D, walkingFloorY(level, node, mob, fallbackFloorY), node.getZ() + 0.5D);
    }

    /** A suspended climber must reach the node itself rather than a walking floor below it. */
    static Vec3 climbingPosition(BlockPos node) {
        return Vec3.atBottomCenterOf(node);
    }

    static AABB bodyAt(Mob mob, Vec3 feet) {
        AABB box = mob.getBoundingBox();
        return box.move(feet.x - (box.minX + box.maxX) * 0.5D,
                feet.y - box.minY, feet.z - (box.minZ + box.maxZ) * 0.5D);
    }

    /** Recheck a horizontal step against the live blocks before the Brain operates its hatch. */
    public static boolean canOpenStepHatch(CollisionGetter level, Mob mob, BlockPos lower, BlockPos upper) {
        if (lower.getY() != upper.getY() || lower.distManhattan(upper) != 1) return false;
        AABB low = bodyAt(mob, walkingPosition(level, lower, mob));
        AABB high = bodyAt(mob, walkingPosition(level, upper, mob));
        return canOpenStepHatch(level, mob, lower, upper, low, high);
    }

    static boolean canOpenStepHatch(CollisionGetter level, Mob mob, BlockPos lower, BlockPos upper, AABB low, AABB high) {
        BlockPos hatch = lower.above();
        BlockState state = level.getBlockState(hatch);
        double rise = high.minY - low.minY;
        if (!PathingBlockInteraction.isHandOpenableTrapDoor(state) || state.getValue(TrapDoorBlock.OPEN)
                || state.getValue(TrapDoorBlock.HALF) != Half.TOP || state.getValue(TrapDoorBlock.POWERED)
                || state.getValue(TrapDoorBlock.WATERLOGGED) || rise <= FLOOR_EPSILON
                || rise > mob.maxUpStep() + FLOOR_EPSILON) return false;

        AABB lift = low.expandTowards(0, rise, 0);
        VoxelShape panel = state.getCollisionShape(level, hatch, CollisionContext.of(mob));
        if (!Shapes.joinIsNotEmpty(panel.move(hatch.getX(), hatch.getY(), hatch.getZ()), Shapes.create(lift), BooleanOp.AND)) {
            return false; // The villager already fits under the closed panel.
        }
        // Opening can turn an overhead obstruction into a wall across the step.
        var opened = new PathingCollisionView(level, lower, upper, mob, hatch);
        return clearsStep(opened, mob, lift, high);
    }

    static boolean clearsStep(CollisionGetter level, Mob mob, AABB lift, AABB high) {
        // An upright panel can split two clear endpoints. Sweep the high body back over the low tread.
        return level.noBlockCollision(mob, lift)
                && level.noBlockCollision(mob, high.expandTowards(lift.minX - high.minX, 0, lift.minZ - high.minZ));
    }

    static boolean hasStandingSupport(CollisionGetter level, Mob mob, AABB body) {
        AABB footSlice = new AABB(body.minX, body.minY - FLOOR_EPSILON, body.minZ,
                body.maxX, body.minY, body.maxZ);
        return !level.noBlockCollision(mob, footSlice);
    }

    public static double walkingFloorY(BlockGetter level, BlockPos pos, Mob mob, double floorY) {
        BlockState state = level.getBlockState(pos);
        if (state.is(Blocks.SCAFFOLDING)) return floorY;
        if (level.getBlockState(pos.below()).is(Blocks.SCAFFOLDING)) {
            floorY = Math.max(floorY, pos.getY());
        }
        if (state.isAir() || !state.isPathfindable(PathComputationType.LAND)) return floorY;

        VoxelShape collisionShape = state.getCollisionShape(level, pos, CollisionContext.of(mob));
        if (collisionShape.isEmpty()) return floorY;

        double surfaceY = collisionShape.max(Direction.Axis.Y);
        if (surfaceY <= 0.0D || surfaceY > 1.0D) return floorY;

        AABB mobBox = mob.getBoundingBox();
        double halfWidth = mobBox.getXsize() * 0.5D;
        double halfDepth = mobBox.getZsize() * 0.5D;
        // Keep the support slice thicker than Shapes.EPSILON: an empty slice
        // otherwise makes a vertical door panel appear to cover the whole footprint.
        VoxelShape footprint = Shapes.box(0.5D - halfWidth, Math.max(0.0D, surfaceY - FLOOR_EPSILON),
                0.5D - halfDepth, 0.5D + halfWidth, surfaceY, 0.5D + halfDepth);
        return Shapes.joinIsNotEmpty(footprint, collisionShape, BooleanOp.ONLY_FIRST)
                ? floorY : Math.max(floorY, pos.getY() + surfaceY);
    }
}
