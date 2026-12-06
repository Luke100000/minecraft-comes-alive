package net.conczin.mca.server.world.data;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.SavedDataStorage;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

public class CustomClothingManager {
    static final Storage<Clothing> CLOTHING_DUMMY = new Storage<>();
    static final Storage<Hair> HAIR_DUMMY = new Storage<>();

    /** Global entries belong to the server; a client-side button is not authorization. */
    public static boolean canManage(ServerPlayer player) {
        return player.permissions().hasPermission(new Permission.HasCommandLevel(
                PermissionLevel.byId(Config.getInstance().addContentGloballyPermissionLevel)
        )) || player.level().getServer().isSingleplayerOwner(player.nameAndId());
    }

    public static boolean canAdd(ServerPlayer player, boolean alreadyExists) {
        return canManage(player) || !alreadyExists && Config.getInstance().allowEveryoneToAddContentGlobally;
    }

    public static Storage<Clothing> getClothing() {
        return MCA.getServer().map(CustomClothingManager::getClothing).orElse(CLOTHING_DUMMY);
    }

    public static Storage<Clothing> getClothing(MinecraftServer server) {
        var world = server.overworld();
        var storage = world.getDataStorage();
        return loadSafely(storage, WorldUtils.getSavedDataFolder(storage), world.registryAccess(),
                "immersive_library_clothing", Clothing::new);
    }

    public static Storage<Hair> getHair() {
        return MCA.getServer().map(CustomClothingManager::getHair).orElse(HAIR_DUMMY);
    }

    public static Storage<Hair> getHair(MinecraftServer server) {
        var world = server.overworld();
        var storage = world.getDataStorage();
        return loadSafely(storage, WorldUtils.getSavedDataFolder(storage), world.registryAccess(),
                "immersive_library_hair", Hair::new);
    }

    static <T extends SkinListEntry> Storage<T> loadSafely(SavedDataStorage storage, Path dataFolder,
                                                              HolderLookup.Provider registries, String dataId,
                                                              BiFunction<String, JsonObject, T> entryFromNbt) {
        return WorldUtils.loadDataSafely(
                storage,
                dataFolder,
                registries,
                dataId,
                Storage::new,
                (nbt, provider) -> new Storage<>(nbt, entryFromNbt),
                (data, path) -> {
                    data.unreadableSavedData = true;
                    data.setDirty(false);
                    MCA.LOGGER.error("MCA custom skin data {} could not be loaded. Original save will not be overwritten.", path);
                }
        );
    }

    public static class Storage<T extends SkinListEntry> extends SavedData {
        final Map<String, T> entries = new HashMap<>();
        private boolean unreadableSavedData;

        public Storage() {
        }

        public Storage(CompoundTag nbt, BiFunction<String, JsonObject, T> entryFromNbt) {
            Gson gson = new Gson();
            for (String identifier : nbt.keySet()) {
                entries.put(identifier, entryFromNbt.apply(identifier, gson.fromJson(nbt.getString(identifier).orElse("{}"), JsonObject.class)));
            }
        }

        @Override
        public void setDirty(boolean dirty) {
            super.setDirty(dirty && !unreadableSavedData);
        }

        public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
            return toTag();
        }

        public CompoundTag toTag() {
            CompoundTag c = new CompoundTag();
            for (Map.Entry<String, T> entry : entries.entrySet()) {
                c.putString(entry.getKey(), entry.getValue().toJson().toString());
            }
            return c;
        }

        public Map<String, T> getEntries() {
            return entries;
        }

        public boolean addEntry(String id, T entry) {
            T previous = entries.get(id);
            if (previous != null && previous.toJson().equals(entry.toJson())) {
                return false;
            }
            entries.put(id, entry);
            setDirty();
            return true;
        }

        public boolean removeEntry(String id) {
            if (entries.remove(id) == null) {
                return false;
            }
            setDirty();
            return true;
        }
    }
}

