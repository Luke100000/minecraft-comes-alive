package net.conczin.mca.server.world.data;

import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.EntityRelationship;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

public class FamilyTree extends SavedData {
    private static final String DATA_ID = "MCA-FamilyTree";

    private final Map<UUID, FamilyTreeNode> entries;
    private boolean unreadableSavedData;

    FamilyTree(ServerLevel world) {
        entries = new HashMap<>();
    }

    FamilyTree(CompoundTag nbt, HolderLookup.Provider provider) {
        entries = NbtHelper.toMap(nbt, UUID::fromString, (id, element) -> new FamilyTreeNode(this, (CompoundTag) element));
    }

    public static FamilyTree get(ServerLevel world) {
        ServerLevel overworld = world.getServer().overworld();
        return loadSafely(overworld, overworld.getDataStorage(),
                overworld.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
    }

    static FamilyTree loadSafely(ServerLevel overworld, DimensionDataStorage storage, Path directory) {
        return WorldUtils.loadDataSafely(storage, directory, DATA_ID, () -> new FamilyTree(overworld), (data, registries) -> {
            if (data.isEmpty()) requireEmptyDataEnvelope(storage);
            return new FamilyTree(data, registries);
        }, failed -> {
            failed.unreadableSavedData = true;
            MCA.LOGGER.error("Cannot load data/{}.dat. The original family tree will not be overwritten. Repair it and restart to recover.", DATA_ID);
        });
    }

    private static void requireEmptyDataEnvelope(DimensionDataStorage storage) {
        // Vanilla unwraps both a missing/wrong-type entry and a legitimately empty tree to {}.
        // Only the ambiguous empty result needs a second read, once at storage load.
        try {
            int version = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
            if (!storage.readTagFromDisk(DATA_ID, null, version).contains("data", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Family tree save has no data compound");
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot verify the empty family tree save", e);
        }
    }

    @Override
    public boolean isDirty() {
        // Keep the session usable, but never save a substitute tree over an unreadable original.
        return !unreadableSavedData && super.isDirty();
    }

    @Override
    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        return NbtHelper.fromMap(nbt, entries, UUID::toString, FamilyTreeNode::save);
    }

    public Optional<FamilyTreeNode> getOrEmpty(@Nullable UUID id) {
        return id == null ? Optional.empty() : Optional.ofNullable(entries.get(id));
    }

    public boolean isOrphan(FamilyTreeNode node) {
        return node.streamParents()
                .map(this::getOrEmpty)
                .flatMap(Optional::stream)
                .allMatch(FamilyTreeNode::isDeceased);
    }

    public Stream<FamilyTreeNode> getAllWithName(String name) {
        String query = name.toLowerCase(Locale.ROOT);
        return entries.values().stream().filter(n -> n.getName().toLowerCase(Locale.ROOT).equals(query));
    }

    public Stream<FamilyTreeNode> getAllWithNameContaining(String name) {
        String query = FamilyTreeNode.normalizeSearchName(name.trim());
        if (query.isEmpty()) {
            return Stream.empty();
        }

        return entries.values().stream()
                .map(n -> new NameSearchResult(n, n.normalizedSearchName()))
                .filter(result -> result.normalizedName().contains(query))
                .sorted(nameSearchOrder(query))
                .map(NameSearchResult::node);
    }

    public List<FamilyTreeNode> getAllWithNameContaining(String name, int limit) {
        if (limit <= 0) {
            return List.of();
        }

        String query = FamilyTreeNode.normalizeSearchName(name.trim());
        if (query.isEmpty()) {
            return List.of();
        }

        Comparator<NameSearchResult> order = nameSearchOrder(query);
        PriorityQueue<NameSearchResult> bestMatches = new PriorityQueue<>(limit, order.reversed());
        for (FamilyTreeNode node : entries.values()) {
            String normalizedName = node.normalizedSearchName();
            if (!normalizedName.contains(query)) {
                continue;
            }

            NameSearchResult result = new NameSearchResult(node, normalizedName);
            if (bestMatches.size() < limit) {
                bestMatches.offer(result);
            } else if (order.compare(result, bestMatches.peek()) < 0) {
                bestMatches.poll();
                bestMatches.offer(result);
            }
        }

        List<NameSearchResult> ordered = new ArrayList<>(bestMatches);
        ordered.sort(order);
        return ordered.stream().map(NameSearchResult::node).toList();
    }

    private static Comparator<NameSearchResult> nameSearchOrder(String query) {
        return Comparator
                .comparingInt((NameSearchResult result) -> result.normalizedName().startsWith(query) ? 0 : 1)
                .thenComparing(NameSearchResult::normalizedName)
                .thenComparing(result -> result.node().id());
    }

    private record NameSearchResult(FamilyTreeNode node, String normalizedName) {
    }

    @NotNull
    public FamilyTreeNode getOrCreate(Entity entity) {
        return entries.computeIfAbsent(entity.getUUID(), uuid -> createEntry(
                entity.getUUID(),
                entity.getName().getString(),
                EntityRelationship.of(entity).map(EntityRelationship::getGender).orElse(Gender.MALE),
                entity instanceof Player));
    }

    public void remove(UUID id) {
        entries.remove(id);
        setDirty();
    }

    public void removeUnspawnedChild(UUID id) {
        getOrEmpty(id).ifPresent(entry -> {
            entry.clearParentsAndDiscardPlaceholders();
            remove(id);
        });
    }

    @NotNull
    public FamilyTreeNode getOrCreate(UUID id, String name, Gender gender) {
        return getOrCreate(id, name, gender, false);
    }

    @NotNull
    public FamilyTreeNode getOrCreate(UUID id, String name, Gender gender, boolean isPlayer) {
        return entries.computeIfAbsent(id, uuid -> createEntry(uuid, name, gender, isPlayer));
    }

    private FamilyTreeNode createEntry(UUID uuid, String name, Gender gender, boolean isPlayer) {
        setDirty();
        return new FamilyTreeNode(this,
                uuid,
                name,
                isPlayer,
                gender,
                Util.NIL_UUID,
                Util.NIL_UUID
        );
    }
}
