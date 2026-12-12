package net.conczin.mca.entity.ai.navigation;

import net.conczin.mca.entity.ai.BedPoiCompatibility;
import net.conczin.mca.entity.ai.PathingBlockInteraction;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Represents a bed as a semantic interaction target rather than a single navigation
 * coordinate. The logical position remains the bed head while pathfinding may choose
 * any physically valid bedside approach.
 */
public final class BedApproachTarget implements MultiTargetPositionTracker {
    private final BlockPos bedHead;
    private final Vec3 centerPosition;

    private BedApproachTarget(BlockPos bedHead) {
        this.bedHead = bedHead.immutable();
        this.centerPosition = Vec3.atCenterOf(bedHead);
    }

    public static Optional<BedApproachTarget> create(ServerLevel level, BlockPos bedPos) {
        BlockState state = WorldUtils.getLoadedBlockState(level, bedPos);
        if (state == null || !BedPoiCompatibility.isCompatibleBedState(state)) {
            return Optional.empty();
        }

        Direction facing = state.getValue(BedBlock.FACING);
        BlockPos head = state.getValue(BedBlock.PART) == BedPart.HEAD
                ? bedPos
                : bedPos.relative(facing);
        BlockState headState = head.equals(bedPos) ? state : WorldUtils.getLoadedBlockState(level, head);
        return headState != null && BedPoiCompatibility.isHomePoiState(headState) && headState.getValue(BedBlock.FACING) == facing
                ? Optional.of(new BedApproachTarget(head))
                : Optional.empty();
    }

    @Override
    public Vec3 currentPosition() {
        return centerPosition;
    }

    @Override
    public BlockPos currentBlockPosition() {
        return bedHead;
    }

    @Override
    public boolean isVisibleBy(LivingEntity livingEntity) {
        return true;
    }

    @Override
    public Set<BlockPos> getPathTargets(Mob mob) {
        BlockState bedState = getBedHeadState(mob);
        if (bedState == null) {
            return Set.of();
        }

        Set<BlockPos> targets = new HashSet<>();
        for (BlockPos approach : getApproachPositions(bedState)) {
            BlockPos target = resolvePathTarget(mob, approach);
            if (target != null) {
                targets.add(target);
            }
        }
        return targets;
    }

    @Override
    public boolean isReached(Mob mob, int closeEnoughDistance) {
        BlockState bedState = getBedHeadState(mob);
        if (bedState == null) {
            return false;
        }

        BlockPos navigationPos = navigationPosition(mob);
        BlockPos behindFoot = getBehindFootPosition(bedState);
        for (BlockPos approach : getApproachPositions(bedState)) {
            if (isAtApproach(mob, navigationPos, approach, closeEnoughDistance)
                    && (approach.equals(behindFoot)
                    || bedHead.closerToCenterThan(mob.position(), 2.0D))
                    && mob.level().noCollision(mob, mob.getBoundingBox())) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private BlockState getBedHeadState(Mob mob) {
        BlockState state = getBlockStateWithoutLoading(mob, bedHead);
        return state != null && BedPoiCompatibility.isHomePoiState(state) ? state : null;
    }

    @Nullable
    private static BlockState getBlockStateWithoutLoading(Mob mob, BlockPos pos) {
        return mob.level() instanceof ServerLevel server ? WorldUtils.getLoadedBlockState(server, pos)
                : mob.level().getBlockState(pos);
    }

    private List<BlockPos> getApproachPositions(BlockState bedState) {
        Direction facing = bedState.getValue(BedBlock.FACING);
        BlockPos foot = bedHead.relative(facing.getOpposite());
        return List.of(
                bedHead.relative(facing),
                bedHead.relative(facing.getClockWise()),
                bedHead.relative(facing.getCounterClockWise()),
                foot.relative(facing.getClockWise()),
                foot.relative(facing.getCounterClockWise()),
                getBehindFootPosition(bedState)
        );
    }

    private BlockPos getBehindFootPosition(BlockState bedState) {
        return bedHead.relative(bedState.getValue(BedBlock.FACING).getOpposite(), 2);
    }

    @Nullable
    private static BlockPos resolvePathTarget(Mob mob, BlockPos approach) {
        Vec3 standPosition = findSafeApproachPosition(mob, approach);
        if (standPosition == null) {
            BlockState state = getBlockStateWithoutLoading(mob, approach);
            if (state == null || state.getCollisionShape(mob.level(), approach).isEmpty()
                    || state.isCollisionShapeFullBlock(mob.level(), approach)) {
                return null;
            }

            // Partial-height collision geometry may put the physical feet position in
            // the block above. Full blocks are deliberately excluded so furniture such
            // as bookshelves cannot become a valid "stand on top" bed approach.
            standPosition = findSafeApproachPosition(mob, approach.above());
        }

        if (standPosition == null) {
            return null;
        }

        BlockPos pathTarget = BlockPos.containing(
                standPosition.x,
                standPosition.y + 0.5D,
                standPosition.z
        );
        PathType pathType = MCAGroundPathNavigation.getLivePathType(mob, pathTarget);
        return pathType != PathType.OPEN && mob.getPathfindingMalus(pathType) >= 0.0F
                ? pathTarget
                : null;
    }

    @Nullable
    private static Vec3 findSafeApproachPosition(Mob mob, BlockPos approach) {
        BlockState state = getBlockStateWithoutLoading(mob, approach);
        if (state == null || mob.getType().isBlockDangerous(state)) {
            return null;
        }
        double floor = mob.level().getBlockFloorHeight(
                DismountHelper.nonClimbableShape(mob.level(), approach),
                () -> DismountHelper.nonClimbableShape(mob.level(), approach.below())
        );
        Vec3 standPosition = findSafeStandPosition(mob, approach, floor, mob.level());
        boolean doorway = state.getBlock() instanceof DoorBlock
                || PathingBlockInteraction.canInteractWithFenceGate(state)
                || PathingBlockInteraction.isDramaticDoorOpenable(state);
        if (standPosition == null && doorway) {
            // The closed door panel or gate can obscure the supporting floor.
            // Measure the supporting floor below and project operable doorways open here;
            // isReached still requires live noCollision before sleep can start.
            floor = mob.level().getBlockFloorHeight(
                    Shapes.empty(),
                    () -> DismountHelper.nonClimbableShape(mob.level(), approach.below())
            );
            return findSafeStandPosition(mob, approach, floor,
                    new PathingCollisionView(mob.level(), approach, mob));
        }
        return standPosition;
    }

    @Nullable
    private static Vec3 findSafeStandPosition(Mob mob, BlockPos approach, double floor, CollisionGetter collision) {
        if (!DismountHelper.isBlockFloorValid(floor)
                || (floor <= 0.0D && mob.getType().isBlockDangerous(mob.level().getBlockState(approach.below())))) {
            return null;
        }
        Vec3 candidate = Vec3.upFromBottomCenterOf(approach, floor);
        // Villager genes, age and traits affect clearance. Use the same physical
        // body as navigation instead of DismountHelper's registered entity type size.
        AABB box = PathNodeGeometry.bodyAt(mob, candidate);
        return collision.getWorldBorder().isWithinBounds(box)
                && hasLoadedCollisionChunks(collision, box)
                && collision.noCollision(mob, box) ? candidate : null;
    }

    private static boolean hasLoadedCollisionChunks(CollisionGetter level, AABB box) {
        int minChunkX = SectionPos.blockToSectionCoord(Mth.floor(box.minX - 1.0E-7D) - 1);
        int maxChunkX = SectionPos.blockToSectionCoord(Mth.floor(box.maxX + 1.0E-7D) + 1);
        int minChunkZ = SectionPos.blockToSectionCoord(Mth.floor(box.minZ - 1.0E-7D) - 1);
        int maxChunkZ = SectionPos.blockToSectionCoord(Mth.floor(box.maxZ + 1.0E-7D) + 1);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (level.getChunkForCollisions(chunkX, chunkZ) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private static BlockPos navigationPosition(Mob mob) {
        return BlockPos.containing(mob.getX(), mob.getY() + 0.5D, mob.getZ());
    }

    private static boolean isAtApproach(Mob mob, BlockPos navigationPos, BlockPos approach, int closeEnoughDistance) {
        int horizontalDistance = Math.abs(approach.getX() - navigationPos.getX())
                + Math.abs(approach.getZ() - navigationPos.getZ());
        if (horizontalDistance > closeEnoughDistance) {
            return false;
        }

        BlockPos pathTarget = resolvePathTarget(mob, approach);
        return pathTarget != null
                && pathTarget.distManhattan(navigationPos) <= closeEnoughDistance;
    }
}
