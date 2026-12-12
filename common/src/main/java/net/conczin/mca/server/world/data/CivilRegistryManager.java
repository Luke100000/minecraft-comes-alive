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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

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
import java.util.PrimitiveIterator;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

public class CivilRegistryManager extends SavedData {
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
        if (!(nbt.get("entries") instanceof ListTag list) || !list.isEmpty() && list.getElementType() != Tag.TAG_STRING) {
            throw new IllegalArgumentException("Invalid civil journal entry list");
        }
        // Reject the whole file before exposing a partially decoded journal.
        for (Tag entry : list) entries.add(Objects.requireNonNull(Component.Serializer.fromJson(entry.getAsString(), provider)));
        legacyImported = nbt.getBoolean("importedLegacyJournal");
    }

    public static CivilRegistryManager get(ServerLevel world, Village village) {
        if (world.dimension() == Level.OVERWORLD) return overworldJournal(world, village.getId());
        return loadJournal(world, village.getId());
    }

    public List<CivilRegistryManager> openReader(ServerPlayer player, Village village) {
        readerRevisions.put(player, village.journalRevision());
        return readHistory(player.serverLevel(), village);
    }

    public Optional<List<CivilRegistryManager>> continueReader(ServerPlayer player, Village village) {
        // Appending an archive changes the paging basis. A previously open book has to reopen.
        if (!Objects.equals(readerRevisions.get(player), village.journalRevision())) return Optional.empty();
        return Optional.of(readHistory(player.serverLevel(), village));
    }

    private List<CivilRegistryManager> readHistory(ServerLevel world, Village village) {
        List<CivilRegistryManager> history = new ArrayList<>();
        history.add(this);
        // Older files have no per-entry dates. Preserve each archive's order, after the active journal.
        for (int id : village.absorbedVillageIds()) {
            history.add(world.dimension() == Level.OVERWORLD ? overworldJournal(world, id) : loadJournal(world, id));
        }
        return history;
    }

    private static CivilRegistryManager loadJournal(ServerLevel world, int id) {
        Path directory = DimensionType.getStorageFolder(world.dimension(), world.getServer().getWorldPath(LevelResource.ROOT))
                .resolve("data");
        String key = CURRENT_PREFIX + id;
        return WorldUtils.loadDataSafely(world.getDataStorage(), directory, key,
                () -> new CivilRegistryManager(world), CivilRegistryManager::new, failed -> {
                    failed.unreadableDestination = true;
                    MCA.LOGGER.error("Cannot load {} in {}. Leaving the original journal untouched.",
                            key, world.dimension().location());
                });
    }

    // The old single global store has no source dimension. Treat its contents as Overworld history
    // by compatibility policy, without copying any current Nether/End entries or writing to the archive.
    static CivilRegistryManager overworldJournal(ServerLevel world, int id) {
        var current = loadJournal(world, id);
        if (current.unreadableDestination || current.legacyImported || current.checkedThisSession) return current;
        current.checkedThisSession = true;
        String oldKey = LEGACY_PREFIX + id;
        Path directory = world.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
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
