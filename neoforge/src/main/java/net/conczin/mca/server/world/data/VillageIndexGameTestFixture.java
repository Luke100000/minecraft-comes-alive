package net.conczin.mca.server.world.data;

import net.conczin.mca.MCA;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.function.Consumer;

/** Installs a deserialized index for one synchronous GameTest operation, without touching saved files. */
public final class VillageIndexGameTestFixture {
    private VillageIndexGameTestFixture() {
    }

    public static void withIndex(ServerLevel level, CompoundTag snapshot, Consumer<VillageManager> operation) {
        VillageManager original = VillageManager.get(level);
        boolean wasDirty = original.isDirty();
        // Vanilla types compare by ID; use the same registry-aware shape as MCA's storage owner.
        var type = new SavedDataType<>(
                MCA.locate("mca_villages"),
                () -> new VillageManager(level),
                CompoundTag.CODEC.xmap(tag -> new VillageManager(level, tag),
                        manager -> manager.save(new CompoundTag(), level.registryAccess())),
                null);
        var storage = level.getDataStorage();
        var reloaded = new VillageManager(level, snapshot);
        storage.set(type, reloaded);
        try {
            operation.accept(reloaded);
        } finally {
            storage.set(type, original);
            original.setDirty(wasDirty);
        }
    }
}
