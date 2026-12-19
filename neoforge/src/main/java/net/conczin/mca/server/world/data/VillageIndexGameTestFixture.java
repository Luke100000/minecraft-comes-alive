package net.conczin.mca.server.world.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

import java.util.function.Consumer;

/** Installs a deserialized index for one synchronous GameTest operation, without touching saved files. */
public final class VillageIndexGameTestFixture {
    private VillageIndexGameTestFixture() {
    }

    public static void withIndex(ServerLevel level, CompoundTag snapshot, Consumer<VillageManager> operation) {
        VillageManager original = VillageManager.get(level);
        VillageManager reloaded = new VillageManager(level, snapshot);
        var storage = level.getDataStorage();
        storage.set("mca_villages", reloaded);
        try {
            operation.accept(reloaded);
        } finally {
            storage.set("mca_villages", original);
        }
    }
}
