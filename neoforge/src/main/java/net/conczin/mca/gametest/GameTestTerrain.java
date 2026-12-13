package net.conczin.mca.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class GameTestTerrain {
    private GameTestTerrain() {
    }

    /** Place both halves at absolute positions; callers own the support and POI checks. */
    public static BlockPos placeBed(ServerLevel level, BlockPos foot, Direction facing, BlockState bed) {
        BlockPos head = foot.relative(facing);
        BlockState oriented = bed.setValue(BedBlock.FACING, facing);
        level.setBlock(foot, oriented.setValue(BedBlock.PART, BedPart.FOOT), 3);
        level.setBlock(head, oriented.setValue(BedBlock.PART, BedPart.HEAD), 3);
        return head;
    }

    /** Wait for queued roof lighting before checking the behavior under test. */
    public static void whenSkyLightBlocked(GameTestHelper helper, BlockPos position,
                                           int remainingTicks, Runnable continuation) {
        if (!helper.getLevel().canSeeSky(position)) {
            continuation.run();
            return;
        }
        helper.assertTrue(remainingTicks > 0,
                "GameTest fixture lighting never settled beneath its roof at " + position
                        + "; skyLight=" + helper.getLevel().getBrightness(
                                net.minecraft.world.level.LightLayer.SKY, position));
        helper.runAfterDelay(1, () -> whenSkyLightBlocked(helper, position, remainingTicks - 1, continuation));
    }

    public static void prepareFlatArea(GameTestHelper helper, BlockPos center, int radius) {
        prepareFlatArea(helper, center, radius, 2);
    }

    public static void prepareFlatArea(GameTestHelper helper, BlockPos center, int radius, int clearanceHeight) {
        prepareFlatArea(helper, center, radius, clearanceHeight, null);
    }

    public static void prepareFlatArea(GameTestHelper helper, BlockPos center, int radius, int clearanceHeight,
                                       @Nullable List<ChunkPos> ownedChunks) {
        ChunkPos minChunk = ChunkPos.containing(center.offset(-radius, 0, -radius));
        ChunkPos maxChunk = ChunkPos.containing(center.offset(radius, 0, radius));
        ensureEntityTickingChunks(helper, minChunk, maxChunk, ownedChunks);

        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                BlockPos feet = center.offset(x, 0, z);
                helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
                for (int y = 0; y < clearanceHeight; y++) {
                    helper.getLevel().setBlock(feet.above(y), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    public static void prepareFlatPath(GameTestHelper helper, BlockPos start, BlockPos target) {
        int minX = Math.min(start.getX(), target.getX()) - 1;
        int maxX = Math.max(start.getX(), target.getX()) + 1;
        ChunkPos minChunk = ChunkPos.containing(new BlockPos(minX, start.getY(), start.getZ() - 1));
        ChunkPos maxChunk = ChunkPos.containing(new BlockPos(maxX, start.getY(), start.getZ() + 1));
        ensureEntityTickingChunks(helper, minChunk, maxChunk, null);

        for (int x = minX; x <= maxX; x++) {
            for (int z = start.getZ() - 1; z <= start.getZ() + 1; z++) {
                BlockPos feet = new BlockPos(x, start.getY(), z);
                helper.getLevel().setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 3);
                helper.getLevel().setBlock(feet, Blocks.AIR.defaultBlockState(), 3);
                helper.getLevel().setBlock(feet.above(), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    /** Wait for a fixture's distant spawn chunk to become entity-ticking before adding a mob. */
    public static void ensureEntityTickingChunk(GameTestHelper helper, BlockPos position) {
        ChunkPos chunk = ChunkPos.containing(position);
        ensureEntityTickingChunks(helper, chunk, chunk, null);
    }

    public static void ensureEntityTickingChunks(GameTestHelper helper, ChunkPos minChunk, ChunkPos maxChunk,
                                                 @Nullable List<ChunkPos> ownedChunks) {
        ServerLevel level = helper.getLevel();
        List<ChunkPos> chunks = new ArrayList<>();
        for (int chunkX = minChunk.x(); chunkX <= maxChunk.x(); chunkX++) {
            for (int chunkZ = minChunk.z(); chunkZ <= maxChunk.z(); chunkZ++) {
                ChunkPos chunk = new ChunkPos(chunkX, chunkZ);
                chunks.add(chunk);
                if (level.setChunkForced(chunkX, chunkZ, true) && ownedChunks != null) {
                    ownedChunks.add(chunk);
                }
            }
        }

        // GameTest only waits for the tiny template's own chunks before starting.
        // Our fixtures intentionally extend outside that template, so load those
        // chunks and apply the newly-added forced tickets before spawning AI mobs.
        for (ChunkPos chunk : chunks) {
            level.getChunk(chunk.x(), chunk.z());
        }
        // Only flush ticket updates here. An unlimited unload budget can repeatedly
        // reschedule an unfinished chunk save and starve the next arena's futures.
        level.getChunkSource().tick(() -> false, false);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        level.getServer().managedBlock(() -> {
            if (allEntityTicking(level, chunks) || System.nanoTime() >= deadline) return true;
            // MinecraftServer only polls chunk tasks while it has tick time left.
            // A synchronous fixture wait must keep the chunk processor advancing.
            level.getChunkSource().pollTask();
            return false;
        });
        helper.assertTrue(
                allEntityTicking(level, chunks),
                "GameTest arena chunks did not become entity-ticking after being forced: " + chunks
        );
    }

    private static boolean allEntityTicking(ServerLevel level, List<ChunkPos> chunks) {
        return chunks.stream().allMatch(chunk -> level.isPositionEntityTicking(
                new BlockPos(chunk.getMinBlockX(), level.getMinY(), chunk.getMinBlockZ())
        ));
    }
}
