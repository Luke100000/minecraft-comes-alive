package net.conczin.mca.server.world.data;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArraySet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.function.LongFunction;
import java.util.function.Predicate;
import java.util.stream.StreamSupport;

/**
 * Tracks the positions where a tombstone may be found and whether it is filled or empty.
 */
public class GraveyardManager extends SavedData {
    private static final String OCCUPIED_GRAVES_KEY = "OccupiedGraves";

    private final Map<TombstoneState, Long2ObjectMap<ChunkBase>> tombstones = new EnumMap<>(TombstoneState.class);
    private final Map<UUID, GlobalPos> occupiedGraves = new HashMap<>();

    public GraveyardManager(ServerLevel world) {
    }

    public GraveyardManager(CompoundTag nbt, HolderLookup.Provider provider) {
        for (TombstoneState state : TombstoneState.values()) {
            Optional<CompoundTag> stored = nbt.getCompound(state.name());
            if (stored.isEmpty()) {
                continue;
            }
            CompoundTag vv = stored.orElseThrow();
            Long2ObjectMap<ChunkBase> map = new Long2ObjectOpenHashMap<>();
            vv.keySet().forEach(key -> {
                map.put(Long.parseLong(key), new Chunk((ListTag) vv.get(key)));
            });
            tombstones.put(state, map);
        }
        nbt.getList(OCCUPIED_GRAVES_KEY).ifPresent(entries -> entries.forEach(value -> {
                CompoundTag entry = (CompoundTag) value;
                Optional<UUID> uuid = entry.read("Uuid", UUIDUtil.CODEC);
                if (uuid.isEmpty() || !entry.contains("Grave")) {
                    return;
                }
                GlobalPos.CODEC.parse(NbtOps.INSTANCE, entry.get("Grave"))
                        .result()
                        .ifPresent(grave -> occupiedGraves.put(uuid.orElseThrow(), grave));
            }));
    }

    public static GraveyardManager get(ServerLevel world) {
        return WorldUtils.loadData(world, GraveyardManager::new, GraveyardManager::new, "mca_graveyard");
    }

    public static GraveyardManager getGlobal(ServerLevel world) {
        return get(world.getServer().overworld());
    }

    private static long getChunkPos(BlockPos pos) {
        return ChunkPos.pack(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }

    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        synchronized (tombstones) {
            tombstones.forEach((state, chunks) -> {
                CompoundTag chunkList = new CompoundTag();

                chunks.long2ObjectEntrySet().forEach(entry -> {
                    if (!entry.getValue().isEmpty()) {
                        chunkList.put(String.valueOf(entry.getLongKey()), entry.getValue().toNbt());
                    }
                });

                if (!chunkList.isEmpty()) {
                    nbt.put(state.name(), chunkList);
                }
            });
        }
        synchronized (occupiedGraves) {
            ListTag entries = new ListTag();
            occupiedGraves.forEach((uuid, grave) -> {
                CompoundTag entry = new CompoundTag();
                entry.store("Uuid", UUIDUtil.CODEC, uuid);
                GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, grave).result().ifPresent(tag -> entry.put("Grave", tag));
                if (entry.contains("Grave")) {
                    entries.add(entry);
                }
            });
            if (!entries.isEmpty()) {
                nbt.put(OCCUPIED_GRAVES_KEY, entries);
            }
        }
        return nbt;
    }

    public Optional<GlobalPos> getOccupiedGrave(UUID deceasedId) {
        synchronized (occupiedGraves) {
            return Optional.ofNullable(occupiedGraves.get(deceasedId));
        }
    }

    public void setOccupiedGrave(UUID deceasedId, GlobalPos grave) {
        synchronized (occupiedGraves) {
            if (!Objects.equals(occupiedGraves.put(deceasedId, grave), grave)) {
                setDirty();
            }
        }
    }

    public void registerMissingGrave(UUID deceasedId, GlobalPos grave) {
        synchronized (occupiedGraves) {
            if (occupiedGraves.putIfAbsent(deceasedId, grave) == null) {
                setDirty();
            }
        }
    }

    public void clearOccupiedGrave(UUID deceasedId, GlobalPos grave) {
        synchronized (occupiedGraves) {
            if (occupiedGraves.remove(deceasedId, grave)) {
                setDirty();
            }
        }
    }

    public void setTombstoneState(BlockPos pos, TombstoneState state) {
        synchronized (tombstones) {
            long l = getChunkPos(pos);
            getChunk(state.opposite(), l, ChunkBase::empty).removePos(pos);
            getChunk(state, l, Chunk::new).addPos(pos);
            setDirty();
        }
    }

    public void removeTombstoneState(BlockPos pos) {
        synchronized (tombstones) {
            long l = getChunkPos(pos);
            getChunk(TombstoneState.EMPTY, l, ChunkBase::empty).removePos(pos);
            getChunk(TombstoneState.FILLED, l, ChunkBase::empty).removePos(pos);
            setDirty();
        }
    }

    public List<BlockPos> findAll(AABB box, boolean includeEmpty, boolean includeFilled) {
        List<BlockPos> positions = new ArrayList<>();

        if (includeEmpty || includeFilled) {
            int minX = Mth.floor((box.minX - 2) / 16D);
            int maxX = Mth.ceil((box.maxX + 2) / 16D);
            int minZ = Mth.floor((box.minZ - 2) / 16D);
            int maxZ = Mth.ceil((box.maxZ + 2) / 16D);

                BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();

                synchronized (tombstones) {
                    for (int x = minX; x < maxX; x++) {
                        for (int z = minZ; z < maxZ; z++) {
                            long l = ChunkPos.pack(x, z);

                        if (includeEmpty) {
                            getChunk(TombstoneState.EMPTY, l, ChunkBase::empty).appendAll(box, mutable, positions);
                        }
                        if (includeFilled) {
                            getChunk(TombstoneState.FILLED, l, ChunkBase::empty).appendAll(box, mutable, positions);
                        }
                    }
                }
            }
        }

        return positions;
    }

    public Optional<BlockPos> findNearest(BlockPos pos, TombstoneState state, int maxChunkRange) {
        return findNearest(pos, state, maxChunkRange, grave -> true);
    }

    public Optional<BlockPos> findNearest(BlockPos pos, TombstoneState state, int maxChunkRange, Predicate<BlockPos> eligible) {
        synchronized (tombstones) {
            BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
            LongFunction<Optional<BlockPos>> nearestInChunk = key ->
                    getChunk(state, key, ChunkBase::empty).findNearest(pos, mutable, eligible);

            // Only an eligible local hit can bound the search across the chunk edge.
            long origin = getChunkPos(pos);
            var local = nearestInChunk.apply(origin);
            int range = maxChunkRange;
            if (local.isPresent()) {
                range = Math.min(range, Mth.ceil(Math.sqrt(local.get().distSqr(pos)) / 16.0));
            }
            if (range == 0) return local;
            BlockPos center = new BlockPos(SectionPos.blockToSectionCoord(pos.getX()), 0, SectionPos.blockToSectionCoord(pos.getZ()));
            return StreamSupport.stream(BlockPos.withinBoxByManhattanDistance(center, range, 0, range).spliterator(), false)
                    .map(p -> ChunkPos.pack(p.getX(), p.getZ()))
                    .flatMap(chunk -> (chunk == origin ? local : nearestInChunk.apply(chunk)).stream())
                    .min(Comparator.comparingDouble(grave -> grave.distSqr(pos)));
        }
    }

    private ChunkBase getChunk(TombstoneState state, long pos, LongFunction<ChunkBase> fallback) {
        Long2ObjectMap<ChunkBase> chunks = tombstones.computeIfAbsent(state, n -> new Long2ObjectOpenHashMap<>());

        ChunkBase chunk = chunks.get(pos);

        if (chunk == null) {
            chunk = fallback.apply(pos);
            if (chunk != ChunkBase.EMPTY) {
                chunks.put(pos, chunk);
            }
        }

        return chunk;
    }

    public void reportToVillageManager(Entity entity) {
        VillageManager manager = VillageManager.get((ServerLevel) entity.level());
        GraveyardManager.get((ServerLevel) entity.level())
                .findAll(entity.getBoundingBox().inflate(24D), true, true)
                .stream()
                .filter(p -> !manager.cache.contains(p))
                .forEach(manager::processBuilding);
    }

    public enum TombstoneState {
        EMPTY,
        FILLED;

        TombstoneState opposite() {
            return this == EMPTY ? FILLED : EMPTY;
        }
    }

    private static class ChunkBase {
        static final ChunkBase EMPTY = new ChunkBase();

        static ChunkBase empty(long l) {
            return EMPTY;
        }

        public boolean isEmpty() {
            return true;
        }

        public ListTag toNbt() {
            return new ListTag();
        }

        public void removePos(BlockPos pos) {
        }

        public void addPos(BlockPos pos) {
        }

        public Optional<BlockPos> findNearest(BlockPos pos, BlockPos.MutableBlockPos mutable, Predicate<BlockPos> eligible) {
            return Optional.empty();
        }

        public void appendAll(AABB box, BlockPos.MutableBlockPos mutable, List<BlockPos> positions) {

        }
    }

    private static class Chunk extends ChunkBase {
        private final LongSet tombstones = new LongArraySet();

        Chunk(long l) {
        }

        Chunk(ListTag list) {
            list.forEach(l -> tombstones.add(l.asLong().orElse(0L).longValue()));
        }

        @Override
        public boolean isEmpty() {
            return tombstones.isEmpty();
        }

        @Override
        public ListTag toNbt() {
            ListTag list = new ListTag();
            tombstones.forEach((long l) -> list.add(LongTag.valueOf(l)));
            return list;
        }

        @Override
        public void removePos(BlockPos pos) {
            tombstones.remove(pos.asLong());
        }

        @Override
        public void addPos(BlockPos pos) {
            tombstones.add(pos.asLong());
        }

        @Override
        public Optional<BlockPos> findNearest(BlockPos pos, BlockPos.MutableBlockPos mutable, Predicate<BlockPos> eligible) {
            double distance = Double.MAX_VALUE;
            long nearest = -1;
            boolean found = false;

            // we do it old-school to preserve thread safety
            for (long l : tombstones) {
                mutable.set(l);
                double d = pos.distSqr(mutable);
                if (d < distance && eligible.test(mutable)) {
                    distance = d;
                    nearest = l;
                    found = true;
                }
            }

            return found ? Optional.of(BlockPos.of(nearest)) : Optional.empty();
        }

        @Override
        public void appendAll(AABB box, BlockPos.MutableBlockPos mutable, List<BlockPos> positions) {
            for (long l : tombstones) {
                mutable.set(l);
                if (box.contains(mutable.getX(), mutable.getY(), mutable.getZ())) {
                    positions.add(mutable.immutable());
                }
            }
        }
    }
}

