package net.conczin.mca.server.world.data;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.util.WorldUtils;
import net.conczin.mca.entity.ai.chatAI.ChatAI;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import java.io.File;
import java.nio.file.Path;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class ChatAIResourceData extends SavedData {
    private static final String DATA_ID = MCA.MOD_ID + "_chat_ai_resources";
    private static final String RESOURCES_KEY = "resources";

    private final Map<UUID, String> resourceNames;
    private final ChatAI.Sessions sessions = new ChatAI.Sessions();
    private boolean readOnly;

    public ChatAI.Sessions sessions() { return sessions; }

    ChatAIResourceData(ServerLevel world) {
        this(Config.legacyInworldAIResourceNames());
        if (!resourceNames.isEmpty()) {
            setDirty();
        }
    }

    ChatAIResourceData(Map<UUID, String> resourceNames) {
        this.resourceNames = new HashMap<>(resourceNames);
    }

    ChatAIResourceData(CompoundTag nbt, HolderLookup.Provider provider) {
        this.resourceNames = new HashMap<>();
        if (!nbt.contains(RESOURCES_KEY, Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Unrecognized MCA AI mapping format");
        CompoundTag resources = nbt.getCompound(RESOURCES_KEY);
        for (String key : resources.getAllKeys()) {
            if (!resources.contains(key, Tag.TAG_STRING))
                throw new IllegalArgumentException("Unrecognized MCA AI mapping value");
            UUID id = UUID.fromString(key);
            String name = resources.getString(key);
            if (!name.isBlank()) resourceNames.put(id, name);
        }
    }

    public static ChatAIResourceData get(ServerLevel world) {
        var overworld = world.getServer().overworld();
        return loadSafely(overworld, overworld.getDataStorage(),
                overworld.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
    }

    static ChatAIResourceData loadSafely(ServerLevel world, DimensionDataStorage storage, Path directory) {
        return WorldUtils.loadDataSafely(storage, directory, DATA_ID, () -> new ChatAIResourceData(world),
                ChatAIResourceData::new, data -> {
                    data.resourceNames.clear();
                    data.setDirty(false);
                    data.readOnly = true;
                    MCA.LOGGER.error("Could not read MCA AI mappings. The existing file will not be overwritten.");
                });
    }

    @Override public void save(File file, HolderLookup.Provider provider) {
        if (readOnly) {
            setDirty(false);
            return;
        }
        super.save(file, provider);
    }

    public String getResourceName(UUID villagerId) {
        return resourceNames.getOrDefault(villagerId, "");
    }

    public boolean putResourceName(UUID villagerId, String resourceName) {
        if (readOnly) return false;
        String previous;
        if (resourceName == null || resourceName.isBlank()) {
            previous = resourceNames.remove(villagerId);
        } else {
            previous = resourceNames.put(villagerId, resourceName);
        }
        if (!Objects.equals(previous, resourceName == null || resourceName.isBlank() ? null : resourceName)) {
            setDirty();
        }
        return true;
    }

    @Override
    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        CompoundTag resources = new CompoundTag();
        resourceNames.forEach((uuid, resourceName) -> resources.putString(uuid.toString(), resourceName));
        nbt.put(RESOURCES_KEY, resources);
        return nbt;
    }
}
