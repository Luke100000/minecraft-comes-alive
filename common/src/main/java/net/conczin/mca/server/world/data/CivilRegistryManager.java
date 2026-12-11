package net.conczin.mca.server.world.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.Strictness;
import com.mojang.serialization.JsonOps;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import net.conczin.mca.MCA;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.PrimitiveIterator;
import java.util.concurrent.CompletableFuture;

public class CivilRegistryManager extends SavedData {
    private static final Gson JOURNAL_JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final String LEGACY_PREFIX = "mca_civil_registry_";
    private static final String CURRENT_PREFIX = "mca_village_journal_";
    public static final int PAGE_ENTRIES = 14;

    private final LinkedList<Component> entries = new LinkedList<>();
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
        if (world.dimension().equals(Level.OVERWORLD)) return overworldJournal(world, village.getId());
        return loadCurrent(world, village.getId());
    }

    private static CivilRegistryManager loadCurrent(ServerLevel world, int id) {
        var storage = world.getDataStorage();
        String key = CURRENT_PREFIX + id;
        return WorldUtils.loadDataSafely(world, storage, WorldUtils.getSavedDataFolder(storage), key,
                CivilRegistryManager::new, CivilRegistryManager::new, (failed, path) -> {
                    failed.unreadableDestination = true;
                    failed.setDirty(false);
                    MCA.LOGGER.error("Cannot load civil journal {}. Leaving original journal and legacy history untouched.", path);
                });
    }

    // Global backups are intentionally imported into Overworld, never into another dimension with the same ID.
    static CivilRegistryManager overworldJournal(ServerLevel world, int id) {
        var current = loadCurrent(world, id);
        if (current.unreadableDestination || current.legacyImported || current.checkedThisSession) return current;
        current.checkedThisSession = true;
        String oldFile = LEGACY_PREFIX + id + ".dat";
        for (Path directory : legacyDirectories(WorldUtils.getSavedDataFolder(world.getDataStorage()))) {
            Path archive = directory.resolve(oldFile);
            if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                // Both vanilla save layouts write gzip NBT. Read directly; never attach the archive to a write cache.
                var snapshot = NbtIo.readCompressed(archive, NbtAccounter.unlimitedHeap());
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

    /** Enumerate names off-thread; registries and SavedData are accessed on the level thread. */
    static CompletableFuture<PrimitiveIterator.OfInt> discoverLegacy(Path directory) {
        return CompletableFuture.supplyAsync(() -> {
            var ids = new IntLinkedOpenHashSet();
            for (Path candidate : legacyDirectories(directory)) {
                if (Files.notExists(candidate)) continue;
                try (var files = Files.newDirectoryStream(candidate, LEGACY_PREFIX + "*.dat")) {
                    for (Path file : files) {
                        String name = file.getFileName().toString();
                        try {
                            int id = Integer.parseInt(name.substring(LEGACY_PREFIX.length(), name.length() - 4));
                            if (name.equals(LEGACY_PREFIX + id + ".dat") && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) ids.add(id);
                        } catch (NumberFormatException ignored) {
                            // Not a village-number file. Never touch unrelated records.
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    MCA.LOGGER.warn("Could not enumerate legacy civil journals in {}. Individual journals can still import on access.", candidate, e);
                }
            }
            return ids.iterator();
        }, Util.ioPool());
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
