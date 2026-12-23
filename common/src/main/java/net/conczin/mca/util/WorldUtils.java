package net.conczin.mca.util;

import com.mojang.datafixers.util.Pair;
import net.minecraft.SharedConstants;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public interface WorldUtils {
    static List<Entity> getCloseEntities(Level world, Entity e, double range) {
        Vec3 pos = e.position();
        return world.getEntities(e, new AABB(pos, pos).inflate(range));
    }

    static <T extends Entity> List<T> getCloseEntities(Level world, Entity e, double range, Class<T> c) {
        return getCloseEntities(world, e.position(), range, c);
    }

    static <T extends Entity> List<T> getCloseEntities(Level world, Vec3 pos, double range, Class<T> c) {
        return world.getEntitiesOfClass(c, new AABB(pos, pos).inflate(range));
    }

    /** A full-status ticket alone does not mean that the chunk is ready to read. */
    static boolean isBlockLoaded(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        // Cubic levels can serve loaded positions outside the carrier chunk's sections.
        return level.isOutsideBuildHeight(pos) || level.getChunkSource().getChunkNow(
                SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ())) != null;
    }

    /** Check the same voxel walk as clip, including diagonal crossings and the final block. */
    static boolean isSegmentLoaded(Level level, Vec3 start, Vec3 end) {
        return BlockGetter.traverseBlocks(start, end, level,
                (world, block) -> LoadedTerrain.at(world, block) != null ? null : Boolean.FALSE,
                world -> LoadedTerrain.at(world, BlockPos.containing(end)) != null);
    }

    @Nullable
    static BlockState getLoadedBlockState(ServerLevel level, BlockPos pos) {
        return isBlockLoaded(level, pos) ? level.getBlockState(pos) : null;
    }

    /** Whether the level serves terrain beyond the vertical range of its chunk sections. */
    static boolean hasExtendedHeight(Level level, int x, int z) {
        return level.isInWorldBounds(new BlockPos(x, level.getMaxBuildHeight(), z))
                || level.isInWorldBounds(new BlockPos(x, level.getMinBuildHeight() - 1, z));
    }

    @SuppressWarnings("DataFlowIssue")
    static <T extends SavedData> T loadData(ServerLevel world, BiFunction<CompoundTag, HolderLookup.Provider, T> loader, Function<ServerLevel, T> factory, String dataId) {
        return world.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(
                        () -> factory.apply(world),
                        loader,
                        null
                ),
                dataId);
    }

    @SuppressWarnings("DataFlowIssue")
    static <T extends SavedData> T loadDataSafely(
            DimensionDataStorage storage,
            Path dataFolder,
            String dataId,
            Supplier<T> emptyFactory,
            BiFunction<CompoundTag, HolderLookup.Provider, T> loader,
            Consumer<T> markUnreadable
    ) {
        return storage.computeIfAbsent(new SavedData.Factory<>(() -> {
            T data = emptyFactory.get();
            if (Files.exists(dataFolder.resolve(dataId + ".dat"))) {
                markUnreadable.accept(data);
            }
            return data;
        }, loader, null), dataId);
    }

    // Vanilla unwraps a missing or mistyped data field to {}. Recheck only ambiguous empty loads.
    static void requireDataEnvelope(DimensionDataStorage storage, String dataId) {
        try {
            int version = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
            if (!storage.readTagFromDisk(dataId, null, version).contains("data", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException(dataId + " has no data compound");
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot verify empty saved data: " + dataId, e);
        }
    }

    static void spawnEntity(Level world, Mob entity, MobSpawnType reason) {
        trySpawnEntity(world, entity, reason);
    }

    @SuppressWarnings("deprecation")
    static boolean trySpawnEntity(Level world, Mob entity, MobSpawnType reason) {
        // A chunk can have a full-status ticket while its generation is still pending.
        ChunkPos pos = new ChunkPos(entity.blockPosition());
        LevelChunk chunk = world.getChunkSource().getChunkNow(pos.x, pos.z);
        DifficultyInstance difficulty = new DifficultyInstance(world.getDifficulty(), world.getDayTime(),
                chunk == null ? 0L : chunk.getInhabitedTime(),
                chunk == null ? 0.0F : world.getMoonBrightness());
        entity.finalizeSpawn((ServerLevelAccessor) world, difficulty, reason, null);
        return world.addFreshEntity(entity);
    }

    //a wrapper for the unnecessary complex query provided by minecraft
    static Optional<BlockPos> getClosestStructurePosition(ServerLevel world, BlockPos center, ResourceLocation structure, int radius) {
        Registry<Structure> registry = world.registryAccess().registryOrThrow(Registries.STRUCTURE);
        Structure feature = registry.get(structure);
        Optional<Holder.Reference<Structure>> entry = registry.getHolder(registry.getId(feature));
        if (entry.isPresent()) {
            HolderSet.Direct<Structure> of = HolderSet.direct(entry.get());
            Pair<BlockPos, Holder<Structure>> pair = world.getChunkSource().getGenerator().findNearestMapStructure(world, of, center, radius, false);
            return pair == null ? Optional.empty() : Optional.ofNullable(pair.getFirst());
        } else {
            return Optional.empty();
        }
    }

    static Optional<BlockPos> getClosestStructurePosition(ServerLevel world, BlockPos center, TagKey<Structure> tag, int radius) {
        Registry<Structure> registry = world.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var entryList = registry.getTag(tag);
        if (entryList.isPresent()) {
            var chunkGenerator = world.getChunkSource().getGenerator();
            Pair<BlockPos, Holder<Structure>> pair = chunkGenerator.findNearestMapStructure(world, entryList.get(), center, radius, false);
            return pair == null ? Optional.empty() : Optional.ofNullable(pair.getFirst());
        } else {
            return Optional.empty();
        }
    }

    static boolean isChunkLoaded(ServerLevel world, Vec3i pos) {
        return isChunkLoaded(world, new BlockPos(pos));
    }

    static boolean isChunkLoaded(ServerLevel world, BlockPos pos) {
        ChunkPos chunkPos = new ChunkPos(pos);
        LevelChunk worldChunk = world.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        if (worldChunk != null) {
            return worldChunk.getFullStatus() == FullChunkStatus.ENTITY_TICKING && world.areEntitiesLoaded(chunkPos.toLong());
        }
        return false;
    }

    static boolean isAreaLoaded(ServerLevel world, ChunkPos pos, int radius) {
        ServerChunkCache chunkManager = world.getChunkSource();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (!chunkManager.hasChunk(pos.x + x, pos.z + z)) {
                    return false;
                }
            }
        }
        return true;
    }
}
