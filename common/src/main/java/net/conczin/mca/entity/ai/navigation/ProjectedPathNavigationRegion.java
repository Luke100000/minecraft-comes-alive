package net.conczin.mca.entity.ai.navigation;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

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
        if (replacement != null) {
            return replacement;
        }
        if (isOutsideBuildHeight(pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        ChunkAccess chunk = availableChunk(pos);
        return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        BlockState replacement = this.proposedStates.get(pos);
        if (replacement != null) {
            return replacement.getFluidState();
        }
        if (isOutsideBuildHeight(pos)) {
            return Fluids.EMPTY.defaultFluidState();
        }
        ChunkAccess chunk = availableChunk(pos);
        return chunk == null ? Fluids.EMPTY.defaultFluidState() : chunk.getFluidState(pos);
    }

    private ChunkAccess availableChunk(BlockPos pos) {
        int x = SectionPos.blockToSectionCoord(pos.getX()) - this.centerX;
        int z = SectionPos.blockToSectionCoord(pos.getZ()) - this.centerZ;
        if (x < 0 || x >= this.chunks.length || z < 0 || z >= this.chunks[x].length) {
            return null;
        }
        return this.chunks[x][z];
    }

    @Override
    public BlockGetter getChunkForCollisions(int x, int z) {
        return this;
    }
}
