package net.conczin.mca.entity.ai.navigation;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import java.util.Map;

/** A synchronous path query's view of proposed replacements in the loaded terrain. */
final class ProjectedPathNavigationRegion extends PathNavigationRegion {
    private final Map<BlockPos, BlockState> proposedStates;

    ProjectedPathNavigationRegion(Level level, BlockPos min, BlockPos max, Map<BlockPos, BlockState> proposedStates) {
        super(level, min, max);
        this.proposedStates = proposedStates;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        BlockState replacement = this.proposedStates.get(pos);
        return replacement != null ? replacement : super.getBlockState(pos);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        BlockState replacement = this.proposedStates.get(pos);
        return replacement != null ? replacement.getFluidState() : super.getFluidState(pos);
    }

    @Override
    public BlockGetter getChunkForCollisions(int x, int z) {
        return this;
    }
}
