package net.conczin.mca.server.world.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.Strictness;
import com.mojang.serialization.JsonOps;
import net.conczin.mca.MCA;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;

public class CivilRegistryManager extends SavedData {
    private static final Gson JOURNAL_JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final String LEGACY_PREFIX = "mca_civil_registry_";
    private static final String CURRENT_PREFIX = "mca_village_journal_";
    public static final int PAGE_ENTRIES = 14;

    private final LinkedList<Component> entries = new LinkedList<>();
    private final Map<ServerPlayer, Integer> readerRevisions = new WeakHashMap<>();
    private boolean legacyImported;
    private boolean checkedThisSession;
    private boolean unreadableDestination;

    CivilRegistryManager(ServerLevel world) {
    }

    CivilRegistryManager(CompoundTag nbt, HolderLookup.Provider provider) {
        if (!(nbt.get("entries") instanceof ListTag list)) {
            throw new IllegalArgumentException("Invalid civil journal entry list");
        }
        // Reject the whole file before exposing a partially decoded journal.
        for (var entry : list) {
            String json = entry.asString().orElseThrow();
            entries.add(ComponentSerialization.CODEC
                    .parse(provider.createSerializationContext(JsonOps.INSTANCE), JOURNAL_JSON.fromJson(json, JsonElement.class))
                    .getOrThrow());
        }
        legacyImported = nbt.getBoolean("importedLegacyJournal").orElse(false);
    }

    public static CivilRegistryManager get(ServerLevel world, Village village) {
        return journal(world, village.getId());
    }

    public List<CivilRegistryManager> openReader(ServerPlayer player, Village village) {
        readerRevisions.put(player, village.journalRevision());
        return readHistory(player.level(), village);
    }

    public Optional<List<CivilRegistryManager>> continueReader(ServerPlayer player, Village village) {
        // Appending an archive changes the paging basis. A previously open book has to reopen.
        if (!Objects.equals(readerRevisions.get(player), village.journalRevision())) return Optional.empty();
        return Optional.of(readHistory(player.level(), village));
    }

    private List<CivilRegistryManager> readHistory(ServerLevel world, Village village) {
        List<CivilRegistryManager> history = new ArrayList<>();
        history.add(this);
        // Older files have no per-entry dates. Preserve each archive's order, after the active journal.
        for (int id : village.absorbedVillageIds()) {
            history.add(journal(world, id));
        }
        return history;
    }

    private static CivilRegistryManager loadJournal(ServerLevel world, int id) {
        var storage = world.getDataStorage();
        String key = CURRENT_PREFIX + id;
        return WorldUtils.loadDataSafely(world, storage, WorldUtils.getSavedDataFolder(storage), key,
                CivilRegistryManager::new, CivilRegistryManager::new, (failed, path) -> {
                    failed.unreadableDestination = true;
                    failed.setDirty(false);
                    MCA.LOGGER.error("Cannot load civil journal {}. Leaving original journal and legacy history untouched.", path);
                }, WorldUtils.VALIDATE_DATA_VERSION);
    }

    // Global backups are intentionally imported into Overworld, never into another dimension with the same ID.
    private static CivilRegistryManager journal(ServerLevel world, int id) {
        var current = loadJournal(world, id);
        if (!world.dimension().equals(Level.OVERWORLD) || current.unreadableDestination
                || current.legacyImported || current.checkedThisSession) return current;
        current.checkedThisSession = true;
        String oldFile = LEGACY_PREFIX + id + ".dat";
        for (Path directory : legacyDirectories(WorldUtils.getSavedDataFolder(world.getDataStorage()))) {
            Path archive = directory.resolve(oldFile);
            if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                // Read directly; never attach the archive to a write cache.
                var snapshot = WorldUtils.readRawSavedData(archive);
                WorldUtils.requireSupportedSavedDataVersion(snapshot.get("DataVersion"));
                var old = new CivilRegistryManager(snapshot.getCompound("data").orElseThrow(), world.registryAccess());
                current.entries.addAll(old.entries); // Newer events stay first; identical texts are distinct events.
                current.legacyImported = true;
                current.setDirty(); // Imported entries and marker save together.
            } catch (IOException | RuntimeException e) {
                MCA.LOGGER.error("Cannot import {}. The legacy journal remains untouched; retry after repair and restart.", archive, e);
            }
            break; // Prefer the newest storage layout rather than importing multiple copies.
        }
        return current;
    }

    private static List<Path> legacyDirectories(Path directory) {
        var paths = new ArrayList<Path>(3);
        paths.add(MCA.locate(LEGACY_PREFIX).resolveAgainst(directory).getParent());
        paths.add(directory);
        Path legacy = WorldUtils.legacySavedDataFolder(directory);
        if (legacy != null) paths.add(legacy);
        return paths;
    }
    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        ListTag elements = NbtHelper.fromList(entries, a -> StringTag.valueOf(GsonHelper.toStableString(
                ComponentSerialization.CODEC.encodeStart(provider.createSerializationContext(JsonOps.INSTANCE), a).getOrThrow())));
        nbt.put("entries", elements);
        if (legacyImported) nbt.putBoolean("importedLegacyJournal", true);
        return nbt;
    }

    @Override
    public void setDirty(boolean dirty) {
        super.setDirty(dirty && !unreadableDestination);
    }

    public void addText(Component text) {
        if (unreadableDestination) return;
        entries.addFirst(text);
        setDirty();
    }

    public int entryCount() { return entries.size(); }

    public List<Component> getPage(int from, int to) {
        if (from < 0 || from >= entries.size() || to <= from) return List.of();
        int count = Math.min(PAGE_ENTRIES, Math.min(to - from, entries.size() - from));
        return List.copyOf(entries.subList(from, from + count));
    }
}
