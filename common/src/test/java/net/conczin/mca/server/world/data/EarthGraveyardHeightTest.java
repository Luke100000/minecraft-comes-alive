package net.conczin.mca.server.world.data;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import java.util.List;

import static net.conczin.mca.server.world.data.GraveyardManager.TombstoneState.EMPTY;
import static net.conczin.mca.server.world.data.GraveyardManager.TombstoneState.FILLED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EarthGraveyardHeightTest {
    private static final BlockPos UPPER = new BlockPos(8, 2050, 9);
    private static final BlockPos LOWER = new BlockPos(8, -2046, 9);
    private static final BlockPos LEGACY = new BlockPos(9, 64, 9);

    @Test
    void gravesSeparatedBy4096BlocksHaveIndependentSearchAndRemoval() {
        var index = new GraveyardManager(new CompoundTag(), null);
        index.setTombstoneState(LOWER, EMPTY);
        index.setTombstoneState(UPPER, EMPTY);

        assertEquals(UPPER, index.findNearest(UPPER, EMPTY, 0).orElseThrow());
        assertEquals(LOWER, index.findNearest(LOWER, EMPTY, 0).orElseThrow());

        index.setTombstoneState(UPPER, FILLED);
        assertEquals(List.of(LOWER), index.findAll(new AABB(LOWER), true, false));
        index.removeTombstoneState(UPPER);
        assertEquals(LOWER, index.findNearest(LOWER, EMPTY, 0).orElseThrow());
        assertTrue(index.findNearest(UPPER, FILLED, 0).isEmpty());
    }

    @Test
    void fullHeightAndLegacyGravesCoexistAfterReload() {
        var legacyPositions = new ListTag();
        legacyPositions.add(LongTag.valueOf(LEGACY.asLong()));
        var legacyChunks = new CompoundTag();
        legacyChunks.put(Long.toString(new ChunkPos(LEGACY).toLong()), legacyPositions);
        var legacy = new CompoundTag();
        legacy.put(EMPTY.name(), legacyChunks);

        var index = new GraveyardManager(legacy, null);
        assertEquals(LEGACY, index.findNearest(LEGACY, EMPTY, 0).orElseThrow());
        index.setTombstoneState(LOWER, EMPTY);
        index.setTombstoneState(UPPER, FILLED);

        var reloaded = new GraveyardManager(index.save(new CompoundTag(), null), null);
        assertEquals(LEGACY, reloaded.findNearest(LEGACY, EMPTY, 0).orElseThrow());
        assertEquals(LOWER, reloaded.findNearest(LOWER, EMPTY, 0).orElseThrow());
        assertEquals(UPPER, reloaded.findNearest(UPPER, FILLED, 0).orElseThrow());
    }
}
