package net.conczin.mca.server;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EarthReaperHeightTest {
    @Test
    void twoDifferentRitualAltitudesResumeWithoutQuarantine() {
        var low = new BlockPos(8, -2056, 8);
        var high = new BlockPos(8, 2040, 8);
        var summons = new ListTag();
        summons.add(savedRitual(low));
        summons.add(savedRitual(high));
        var data = new CompoundTag();
        data.put("summons", summons);

        var saved = new ReaperSpawner(null, data).writeNbt();
        assertEquals(0, saved.getListOrEmpty("quarantinedSummons").size());
        var savedSummons = saved.getList("summons").orElseThrow();
        var savedAltars = new HashSet<BlockPos>();
        for (int i = 0; i < savedSummons.size(); i++) {
            var active = savedSummons.getCompound(i).orElseThrow();
            assertEquals(61, active.getIntOr("ticks", -1));
            savedAltars.add(active.getCompound("position").orElseThrow().read("fire", BlockPos.CODEC).orElseThrow());
        }
        assertEquals(Set.of(low, high), savedAltars);
    }

    @Test
    void exactDuplicateRitualIsStillQuarantined() {
        var altar = new BlockPos(8, 2040, 8);
        var summons = new ListTag();
        summons.add(savedRitual(altar));
        summons.add(savedRitual(altar));
        var data = new CompoundTag();
        data.put("summons", summons);

        var saved = new ReaperSpawner(null, data).writeNbt();
        assertEquals(1, saved.getList("summons").orElseThrow().size());
        assertEquals(1, saved.getList("quarantinedSummons").orElseThrow().size());
    }

    private static CompoundTag savedRitual(BlockPos altar) {
        var totems = new ListTag();
        totems.add(BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, altar.north(3).above(2)).getOrThrow());
        totems.add(BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, altar.east(3).above(2)).getOrThrow());
        totems.add(BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, altar.west(3).above(2)).getOrThrow());
        var position = new CompoundTag();
        position.put("fire", BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, altar).getOrThrow());
        position.put("totems", totems);
        position.put("spawnPosition", BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, altar.above(10)).getOrThrow());
        var active = new CompoundTag();
        active.putInt("ticks", 61);
        active.put("position", position);
        return active;
    }
}
