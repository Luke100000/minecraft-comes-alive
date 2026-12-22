package net.conczin.mca.server;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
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
        assertEquals(0, saved.getList("quarantinedSummons", Tag.TAG_COMPOUND).size());
        var savedSummons = saved.getList("summons", Tag.TAG_COMPOUND);
        var savedAltars = new HashSet<BlockPos>();
        for (int i = 0; i < savedSummons.size(); i++) {
            var active = savedSummons.getCompound(i);
            assertEquals(61, active.getInt("ticks"));
            savedAltars.add(NbtUtils.readBlockPos(active.getCompound("position"), "fire").orElseThrow());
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
        assertEquals(1, saved.getList("summons", Tag.TAG_COMPOUND).size());
        assertEquals(1, saved.getList("quarantinedSummons", Tag.TAG_COMPOUND).size());
    }

    private static CompoundTag savedRitual(BlockPos altar) {
        var totems = new ListTag();
        totems.add(NbtUtils.writeBlockPos(altar.north(3).above(2)));
        totems.add(NbtUtils.writeBlockPos(altar.east(3).above(2)));
        totems.add(NbtUtils.writeBlockPos(altar.west(3).above(2)));
        var position = new CompoundTag();
        position.put("fire", NbtUtils.writeBlockPos(altar));
        position.put("totems", totems);
        position.put("spawnPosition", NbtUtils.writeBlockPos(altar.above(10)));
        var active = new CompoundTag();
        active.putInt("ticks", 61);
        active.put("position", position);
        return active;
    }
}
