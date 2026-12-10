package net.conczin.mca.server.world.data;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.conczin.mca.MCA;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.PrimitiveIterator;
import java.util.concurrent.CompletableFuture;

public class CivilRegistryManager extends SavedData {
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
        if (!(nbt.get("entries") instanceof ListTag list) || !list.isEmpty() && list.getElementType() != Tag.TAG_STRING) {
            throw new IllegalArgumentException("Invalid civil journal entry list");
        }
        // Reject the whole file before exposing a partially decoded journal.
        for (Tag entry : list) entries.add(Objects.requireNonNull(Component.Serializer.fromJson(entry.getAsString(), provider)));
        legacyImported = nbt.getBoolean("importedLegacyJournal");
    }

    public static CivilRegistryManager get(ServerLevel world, Village village) {
        if (world.dimension() == Level.OVERWORLD) return overworldJournal(world, village.getId());
        return WorldUtils.loadData(world, CivilRegistryManager::new, CivilRegistryManager::new, CURRENT_PREFIX + village.getId());
    }

    // The old single global store has no source dimension. Treat its contents as Overworld history
    // by compatibility policy, without copying any current Nether/End entries or writing to the archive.
    static CivilRegistryManager overworldJournal(ServerLevel world, int id) {
        Path directory = world.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
        String currentKey = CURRENT_PREFIX + id;
        var current = WorldUtils.loadDataSafely(world.getDataStorage(), directory, currentKey,
                () -> new CivilRegistryManager(world), CivilRegistryManager::new, failed -> {
                    failed.unreadableDestination = true;
                    MCA.LOGGER.error("Cannot load {}. Leaving original journal and legacy history untouched.", currentKey);
                });
        if (current.unreadableDestination || current.legacyImported || current.checkedThisSession) return current;
        current.checkedThisSession = true;
        String oldKey = LEGACY_PREFIX + id;
        if (!Files.isRegularFile(directory.resolve(oldKey + ".dat"), LinkOption.NOFOLLOW_LINKS)) return current;
        try {
            // Read only: don't attach the legacy journal to SavedData's write cache or create a missing one.
            var snapshot = world.getDataStorage().readTagFromDisk(oldKey, null,
                    SharedConstants.getCurrentVersion().getDataVersion().getVersion());
            var old = new CivilRegistryManager(snapshot.getCompound("data"), world.registryAccess());
            current.entries.addAll(old.entries); // newer qualified entries stay first; identical texts are distinct events.
            current.legacyImported = true;
            current.setDirty(); // Imported entries and marker are saved together, or neither is saved.
        } catch (IOException | RuntimeException e) {
            MCA.LOGGER.error("Cannot import {}. The legacy journal remains untouched; retry after repair and restart.", oldKey, e);
        }
        return current;
    }

    /** Enumerate only names off-thread; registries and SavedData are accessed on the level thread. */
    static CompletableFuture<PrimitiveIterator.OfInt> discoverLegacy(Path directory) {
        return CompletableFuture.supplyAsync(() -> {
            var ids = new IntArrayList();
            try (var files = Files.newDirectoryStream(directory, LEGACY_PREFIX + "*.dat")) {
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
                MCA.LOGGER.warn("Could not enumerate all legacy civil journals. Individual journals can still import on access.", e);
            }
            return ids.iterator();
        }, Util.ioPool());
    }

    @Override
    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        ListTag elements = NbtHelper.fromList(entries, a -> StringTag.valueOf(Component.Serializer.toJson(a, provider)));
        nbt.put("entries", elements);
        if (legacyImported) nbt.putBoolean("importedLegacyJournal", true);
        return nbt;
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
