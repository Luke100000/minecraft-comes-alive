package net.conczin.mca.server;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.GrimReaperEntity;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.SoundsMCA;
import net.conczin.mca.server.world.data.VillageManager;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class ReaperSpawner {
    private static final int SUMMON_DURATION = 100;
    private static final Direction[] HORIZONTALS = new Direction[]{
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    private final Map<Long, ActiveSummon> activeSummons = new ConcurrentHashMap<>();
    private final ListTag quarantinedSummons = new ListTag();
    @Nullable private final Tag unreadableSummonCollection;
    private final VillageManager manager;

    public ReaperSpawner(VillageManager manager) {
        this(manager, (Tag) null);
    }

    public ReaperSpawner(VillageManager manager, CompoundTag nbt) {
        this(manager, (Tag) nbt);
    }

    public ReaperSpawner(VillageManager manager, @Nullable Tag saved) {
        this.manager = manager;
        if (saved == null) {
            unreadableSummonCollection = null;
            return;
        }
        if (!(saved instanceof CompoundTag nbt)
                || !isSummonList(nbt.get("summons")) || !isSummonList(nbt.get("quarantinedSummons"))) {
            unreadableSummonCollection = saved.copy();
            MCA.LOGGER.error("Invalid Reaper ritual collection in mca_villages.dat. Rituals are disabled; the original ritual data will be preserved.");
            return;
        }
        unreadableSummonCollection = null;

        if (nbt.get("quarantinedSummons") instanceof ListTag quarantine) {
            quarantinedSummons.addAll(quarantine.copy());
        }
        if (nbt.get("summons") instanceof ListTag summons) {
            for (int i = 0; i < summons.size(); i++) {
                CompoundTag entry = summons.getCompound(i).orElseThrow();
                try {
                    ActiveSummon summon = new ActiveSummon(entry);
                    if (activeSummons.putIfAbsent(summon.position.spawnPosition.asLong(), summon) != null) {
                        throw new IllegalArgumentException("Duplicate Reaper spawn position");
                    }
                } catch (IllegalArgumentException e) {
                    MCA.LOGGER.warn("Preserving malformed Reaper ritual #{} without resuming it: {}", i, e.getMessage());
                    quarantinedSummons.add(entry.copy());
                }
            }
        }
    }

    private static boolean isSummonList(Tag tag) {
        return tag == null || tag instanceof ListTag list && list.stream().allMatch(CompoundTag.class::isInstance);
    }

    public boolean hasUnreadableSummonCollection() {
        return unreadableSummonCollection != null;
    }

    private void warn(Level world, BlockPos pos, String phrase) {
        world.players().stream()
                .min(Comparator.comparingInt(a -> a.blockPosition().distManhattan(pos)))
                .ifPresent(player -> {
                    Component message = Component.translatable(phrase).withStyle(ChatFormatting.RED);
                    player.sendOverlayMessage(message);
                });
    }

    public void trySpawnReaper(ServerLevel world, BlockPos pos) {
        if (!Config.getInstance().allowGrimReaper || hasUnreadableSummonCollection() || manager.hasUnreadableSavedData()) {
            return;
        }

        ChunkPos chunkPos = ChunkPos.containing(pos);

        // Make sure the neighboring chunks are loaded
        if (!WorldUtils.isAreaLoaded(world, chunkPos, 1)) {
            return;
        }

        if (world.getBlockState(pos).getBlock() != Blocks.EMERALD_BLOCK) {
            return;
        }

        MCA.LOGGER.info("Attempting to spawn reaper at {} in {}", pos, world.dimension().identifier());

        if (!isNightTime(world)) {
            warn(world, pos, "reaper.day");
            return;
        }

        Set<BlockPos> totems = getTotemsFires(world, pos);

        MCA.LOGGER.info("It is night time, found {} totems", totems.size());

        if (totems.size() < 3) {
            warn(world, pos, "reaper.totems");
            return;
        }

        start(new SummonPosition(pos.above(), totems));

        EntityTypes.LIGHTNING_BOLT.spawn(world, pos, EntitySpawnReason.TRIGGERED);

        world.setBlock(pos, Blocks.SOUL_SOIL.defaultBlockState(), Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS);
        world.setBlock(pos.above(), BlocksMCA.INFERNAL_FLAME.defaultBlockState(), Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS);
        totems.forEach(totem ->
                world.setBlock(totem, BlocksMCA.INFERNAL_FLAME.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)
        );
    }

    private void start(SummonPosition pos) {
        activeSummons.computeIfAbsent(pos.spawnPosition.asLong(), ignored -> new ActiveSummon(pos));
        manager.setDirty();
    }

    public void tick(ServerLevel world) {
        if (hasUnreadableSummonCollection()) return;
        boolean advanced = false;
        for (Iterator<ActiveSummon> iterator = activeSummons.values().iterator(); iterator.hasNext();) {
            ActiveSummon summon = iterator.next();
            // Entity-ticking chunks have fully loaded neighbors for block updates
            // and entity spawning. An absent altar is not an extinguished altar.
            if (!summon.position.isReady(world)) continue;
            advanced = true;
            try {
                if (summon.tick(world)) iterator.remove();
            } catch (RuntimeException e) {
                MCA.LOGGER.error("Exception ticking summon", e);
                iterator.remove();
            }
        }
        if (advanced) manager.setDirty();
    }

    private boolean isNightTime(Level world) {
        long time = world.getOverworldClockTime() % 24000L;
        MCA.LOGGER.info("Current time is {}", time);
        return time >= 13000 && time <= 23000;
    }

    private Set<BlockPos> getTotemsFires(Level world, BlockPos pos) {
        int groundY = pos.getY() - 1;
        int leftSkyHeight = world.getMaxY() - groundY;
        int minPillarHeight = Math.min(Config.getInstance().minPillarHeight, leftSkyHeight);
        BlockPos.MutableBlockPos target = new BlockPos.MutableBlockPos();
        return Stream.of(HORIZONTALS).map(d -> target.set(pos).setY(groundY).move(d, 3)).filter(pillarPos -> {
            for (int height = 1; height <= leftSkyHeight; height++) {
                pillarPos.setY(groundY + height);
                if (world.getBlockState(pillarPos).is(Blocks.OBSIDIAN)) {
                    continue;
                } else if (world.getBlockState(pillarPos).is(BlockTags.FIRE)) {
                    return height - 1 >= minPillarHeight; // except fire one height
                } else {
                    return false;
                }
            }
            return false;
        }).map(BlockPos::immutable).collect(Collectors.toSet());
    }

    public void saveTo(CompoundTag parent) {
        parent.put("reapers", unreadableSummonCollection == null ? writeNbt() : unreadableSummonCollection.copy());
    }

    public CompoundTag writeNbt() {
        CompoundTag nbt = new CompoundTag();
        nbt.put("summons", NbtHelper.fromList(activeSummons.values(), ActiveSummon::write));
        if (!quarantinedSummons.isEmpty()) {
            nbt.put("quarantinedSummons", quarantinedSummons.copy());
        }
        return nbt;
    }

    static class SummonPosition {
        public final BlockPos spawnPosition;
        public final BlockPos fire;
        public final Set<BlockPos> totems;

        public SummonPosition(CompoundTag tag) {
            spawnPosition = readBlockPos(tag.get("spawnPosition"));
            fire = readBlockPos(tag.get("fire"));
            if (!spawnPosition.equals(fire.above(10)) || !(tag.get("totems") instanceof ListTag list)
                    || list.size() < 3 || list.size() > HORIZONTALS.length) {
                throw new IllegalArgumentException("Invalid Reaper totem list");
            }
            totems = new HashSet<>();
            for (Tag totem : list) {
                if (!totems.add(readBlockPos(totem))) {
                    throw new IllegalArgumentException("Duplicate Reaper totem position");
                }
            }
        }

        public SummonPosition(BlockPos fire, Set<BlockPos> totems) {
            this.fire = fire;
            this.spawnPosition = fire.above(10);
            this.totems = totems;
        }

        boolean isReady(ServerLevel world) {
            // The saved spawn position is ten blocks above the fire in the same chunk.
            return WorldUtils.isChunkLoaded(world, fire)
                    && totems.stream().allMatch(totem -> WorldUtils.isChunkLoaded(world, totem));
        }

        private static BlockPos readBlockPos(@Nullable Tag tag) {
            if (tag instanceof IntArrayTag coords && coords.size() == 3) {
                int[] xyz = coords.getAsIntArray();
                return new BlockPos(xyz[0], xyz[1], xyz[2]);
            }
            if (tag instanceof CompoundTag legacy && legacy.get("X") instanceof IntTag x
                    && legacy.get("Y") instanceof IntTag y && legacy.get("Z") instanceof IntTag z) {
                return new BlockPos(x.value(), y.value(), z.value());
            }
            throw new IllegalArgumentException("Invalid Reaper ritual block position");
        }

        public boolean isCancelled(Level world) {
            return !check(fire, world);
        }

        private boolean check(BlockPos pos, Level world) {
            return world.getBlockState(pos).is(BlocksMCA.INFERNAL_FLAME);
        }

        public CompoundTag toNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putIntArray("fire", new int[]{fire.getX(), fire.getY(), fire.getZ()});
            tag.put("totems", NbtHelper.fromList(totems, pos -> new IntArrayTag(new int[]{pos.getX(), pos.getY(), pos.getZ()})));
            tag.putIntArray("spawnPosition", new int[]{spawnPosition.getX(), spawnPosition.getY(), spawnPosition.getZ()});
            return tag;
        }
    }

    static class ActiveSummon {
        private int ticks;
        private final SummonPosition position;

        ActiveSummon(SummonPosition position) {
            this.position = position;
            ticks = SUMMON_DURATION;
        }

        ActiveSummon(CompoundTag nbt) {
            if (!(nbt.get("ticks") instanceof IntTag remaining) || remaining.value() <= 0
                    || remaining.value() > SUMMON_DURATION || !(nbt.get("position") instanceof CompoundTag savedPosition)) {
                throw new IllegalArgumentException("Invalid Reaper ritual state or time remaining");
            }
            ticks = remaining.value();
            position = new SummonPosition(savedPosition);
        }

        /**
         * Updates this summoning instance. Returns true once complete.
         */
        public boolean tick(ServerLevel world) {

            if (position.isCancelled(world)) {
                position.totems.forEach(totem -> {
                    if (position.check(totem, world)) {
                        world.setBlockAndUpdate(totem, Blocks.FIRE.defaultBlockState());
                    }
                });

                return true;
            }

            if (--ticks % 20 == 0) {
                EntityTypes.LIGHTNING_BOLT.spawn(world, position.spawnPosition, EntitySpawnReason.TRIGGERED);
            }

            if (ticks == 0) {
                GrimReaperEntity reaper = EntitiesMCA.GRIM_REAPER.spawn(world, position.spawnPosition, EntitySpawnReason.TRIGGERED);
                if (reaper != null) {
                    reaper.playSound(SoundsMCA.REAPER_SUMMON, 1.0F, 1.0F);
                }

                return true;
            }

            return false;
        }

        public CompoundTag write() {
            CompoundTag nbt = new CompoundTag();
            nbt.putInt("ticks", ticks);
            nbt.put("position", position.toNbt());
            return nbt;
        }
    }
}
