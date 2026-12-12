package net.conczin.mca.server.world.data;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.registry.CriterionMCA;
import net.conczin.mca.resources.BuildingTypes;
import net.conczin.mca.resources.data.BuildingType;
import net.conczin.mca.server.ReaperSpawner;
import net.conczin.mca.server.SpawnQueue;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.AbstractIllager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

public class VillageManager extends SavedData implements Iterable<Village> {
    private static final String DATA_ID = "mca_villages";
    static final long ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY = 20L;
    static final long ORIGIN_GEOMETRY_REFRESH_MAX_DELAY = 20L * 60L;
    private static final int ORIGIN_GEOMETRY_REFRESH_MAX_FAILURES = 6;

    public final Set<BlockPos> cache = ConcurrentHashMap.newKeySet();
    private final Map<Integer, Village> villages = new HashMap<>();
    private final List<BlockPos> buildingQueue = new LinkedList<>();
    private final Map<OriginGeometryRefreshKey, OriginGeometryRefreshRetry> originGeometryRefreshRetries = new HashMap<>();
    private final ServerLevel world;
    private final IndoorRoomCache indoorRooms;
    // Transient type index only. Position, HOME and WALK_TARGET remain entity-owned.
    private final Map<UUID, Villager> loadedVillagers = new HashMap<>();
    private final ReaperSpawner reapers;
    private int lastBuildingId;
    private int lastVillageId;
    private int buildingCooldown = 21;
    private boolean unreadableSavedData;
    private boolean legacyJournalScanStarted;
    private CompletableFuture<PrimitiveIterator.OfInt> pendingLegacyJournals;

    VillageManager(ServerLevel world) {
        this.world = world;
        this.indoorRooms = new IndoorRoomCache(world);
        reapers = new ReaperSpawner(this);
    }

    VillageManager(ServerLevel world, CompoundTag nbt) {
        this.world = world;
        this.indoorRooms = new IndoorRoomCache(world);
        lastBuildingId = nbt.getInt("lastBuildingId");
        lastVillageId = nbt.getInt("lastVillageId");
        reapers = nbt.contains("reapers", Tag.TAG_COMPOUND)
                ? new ReaperSpawner(this, nbt.getCompound("reapers")) : new ReaperSpawner(this);
        Tag savedVillages = nbt.get("villages");
        if (!(savedVillages instanceof ListTag villageList)
                || (!villageList.isEmpty() && villageList.getElementType() != Tag.TAG_COMPOUND)) {
            unreadableSavedData = true;
            setDirty(false);
            MCA.LOGGER.error("Invalid village collection in mca_villages.dat. Refusing to overwrite the original save.");
            return;
        }
        try {
            for (int i = 0; i < villageList.size(); i++) {
                CompoundTag villageTag = villageList.getCompound(i);
                try {
                    Village village = new Village(villageTag, world);
                    if (village.hasQuarantinedBuildingData()) {
                        unreadableSavedData = true;
                        MCA.LOGGER.error("Village {} contains quarantined building data. The original mca_villages.dat will be preserved.",
                                village.getId());
                    }
                    if (village.repairDuplicateResidentHomes()) {
                        setDirty();
                    }
                    if (village.getBuildings().isEmpty() && village.getStructures().isEmpty()
                            && village.getExternalBuildingMap().isEmpty()) {
                        MCA.LOGGER.warn("Empty village detected ({}), removing...", village.getName());
                        setDirty();
                    } else {
                        villages.put(village.getId(), village);
                    }
                } catch (RoomDFU.UnsupportedVersionException versionException) {
                    throw versionException;
                } catch (RuntimeException villageException) {
                    MCA.LOGGER.error("Could not load village entry {} (id={}) in mca_villages.dat. Loaded villages remain available; the original file is protected.",
                            i, villageTag.getInt("id"), villageException);
                    unreadableSavedData = true;
                }
            }
        } catch (RoomDFU.UnsupportedVersionException exception) {
            villages.clear();
            setDirty(false);
            unreadableSavedData = true;
            MCA.LOGGER.error("MCA village data could not be loaded. Village changes will NOT be saved to protect mca_villages.dat. Restore or migrate the data before continuing.", exception);
        }
        if (unreadableSavedData) setDirty(false);
        else if (world != null) scheduleOriginGeometryRefreshes(world.getGameTime());
    }

    public static VillageManager get(ServerLevel world) {
        Path dataFolder = DimensionType.getStorageFolder(world.dimension(),
                world.getServer().getWorldPath(LevelResource.ROOT)).resolve("data");
        var manager = loadSafely(world, world.getDataStorage(), dataFolder);
        if (world.dimension() == Level.OVERWORLD && !manager.legacyJournalScanStarted) {
            manager.legacyJournalScanStarted = true;
            manager.pendingLegacyJournals = CivilRegistryManager.discoverLegacy(dataFolder);
        }
        return manager;
    }

    static VillageManager loadSafely(ServerLevel world, DimensionDataStorage storage, Path dataFolder) {
        Path savedFile = dataFolder.resolve(DATA_ID + ".dat");
        return WorldUtils.loadDataSafely(
                storage,
                dataFolder,
                DATA_ID,
                () -> new VillageManager(world),
                (nbt, provider) -> new VillageManager(world, nbt),
                manager -> {
                    // Vanilla catches disk/DFU failures before invoking our deserializer. Preserve that file too.
                    manager.unreadableSavedData = true;
                    MCA.LOGGER.error("Unable to load MCA village data from {}. Refusing to overwrite the original save.", savedFile);
                }
        );
    }

    public static String getRelativeSavePath(ServerLevel world) {
        Path worldFolder = world.getServer().getWorldPath(LevelResource.ROOT);
        Path file = DimensionType.getStorageFolder(world.dimension(), worldFolder)
                .resolve("data").resolve(DATA_ID + ".dat");
        return worldFolder.relativize(file).toString().replace('\\', '/');
    }

    public ReaperSpawner getReaperSpawner() { return reapers; }
    public boolean hasUnreadableSavedData() { return unreadableSavedData; }
    public IndoorRoomCache getIndoorRooms() { return indoorRooms; }

    public void trackVillager(Villager villager) {
        loadedVillagers.put(villager.getUUID(), villager);
    }

    public void untrackVillager(Villager villager) {
        // Tracking can end while a chunk is hidden, before the entity is actually removed.
        // Keep it indexed until removal so becoming visible again needs no new join event.
        if (villager.isRemoved()) loadedVillagers.remove(villager.getUUID(), villager);
    }

    public List<Villager> getLoadedVillagers() {
        List<Villager> result = new ArrayList<>();
        for (Villager villager : loadedVillagers.values()) {
            if (villager.isAlive() && !villager.isRemoved() && villager.level() == world
                    && world.getEntity(villager.getUUID()) == villager) result.add(villager);
        }
        return result;
    }

    ResourceLocation dimensionId() { return world.dimension().location(); }

    public Optional<Village> getOrEmpty(int id) { return Optional.ofNullable(villages.get(id)); }
    /** Resolve a resident's reference in this dimension, including a village retired by a merge. */
    public Optional<Village> resolveResidentVillage(int id, UUID resident) {
        if (id < 0) return Optional.empty();
        Village current = villages.get(id);
        if (current != null) return Optional.of(current);
        if (unreadableSavedData) return Optional.empty();

        Village mergedOwner = null;
        Village legacyOwner = null;
        boolean knownMerge = false;
        boolean ambiguousLegacyOwner = false;
        for (Village candidate : villages.values()) {
            boolean ownsResident = candidate.getResidentNames().containsKey(resident);
            if (candidate.absorbedVillageIds().contains(id)) {
                if (knownMerge) return Optional.empty();
                knownMerge = true;
                if (ownsResident) mergedOwner = candidate;
            }
            if (ownsResident) {
                if (legacyOwner != null) ambiguousLegacyOwner = true;
                legacyOwner = candidate;
            }
        }
        // Older versions removed merged IDs without recording the survivor.
        // Only a unique roster entry in the already-known dimension can corroborate that case.
        if (knownMerge) return Optional.ofNullable(mergedOwner);
        return ambiguousLegacyOwner ? Optional.empty() : Optional.ofNullable(legacyOwner);
    }


    public boolean removeVillage(int id) {
        if (villages.remove(id) != null) {
            cache.clear();
            setDirty();
            return true;
        }
        return false;
    }

    @Override
    public Iterator<Village> iterator() { return villages.values().iterator(); }
    public Stream<Village> findVillages(Predicate<Village> predicate) { return villages.values().stream().filter(predicate); }

    public Optional<Village> findNearestVillage(Entity entity) {
        BlockPos pos = entity.blockPosition();
        return findVillages(village -> village.isWithinBorder(entity))
                .min(Comparator.comparingDouble(village -> village.getCenter().distSqr(pos)));
    }

    public Optional<Village> findNearestVillage(BlockPos pos, int margin) {
        return findVillages(village -> village.isWithinBorder(pos, margin))
                .min(Comparator.comparingDouble(village -> village.getCenter().distSqr(pos)));
    }

    public boolean isWithinHorizontalBoundaries(BlockPos pos) {
        return villages.values().stream().anyMatch(village -> village.getBox().expand(0, 1000, 0).isInside(pos));
    }

    @Override
    public CompoundTag save(CompoundTag nbt, HolderLookup.Provider provider) {
        nbt.putInt("lastBuildingId", lastBuildingId);
        nbt.putInt("lastVillageId", lastVillageId);
        nbt.put("villages", NbtHelper.fromList(villages.values(), Village::save));
        nbt.put("reapers", reapers.writeNbt());
        return nbt;
    }

    @Override
    public void save(File file, HolderLookup.Provider provider) {
        if (unreadableSavedData) {
            if (isDirty()) {
                MCA.LOGGER.error("Refusing to overwrite unreadable MCA village data at {}", file);
                setDirty(false);
            }
            return;
        }
        super.save(file, provider);
    }

    public void tick() {
        SpawnQueue.getInstance().tick(world);
        if (pendingLegacyJournals != null && pendingLegacyJournals.isDone() && world.getGameTime() % 5 == 0) {
            // At most one archive per five ticks. Another startup can resume from each journal's own marker.
            var ids = pendingLegacyJournals.join();
            if (ids.hasNext()) CivilRegistryManager.overworldJournal(world, ids.nextInt());
            if (!ids.hasNext()) pendingLegacyJournals = null;
        }
        if (unreadableSavedData) return;
        long time = world.getGameTime();
        boolean simulating = world.tickRateManager().runsNormally();
        if (simulating && time % 100 == 0) {
            world.players().forEach(player -> PlayerSaveData.get(player).updateLastSeenVillage(this, player));
        }
        int interval = Config.getInstance().bountyHunterInterval;
        if (simulating && interval > 0 && time % Math.max(1, interval / 10) == 0
                && world.getDifficulty() != Difficulty.PEACEFUL) {
            world.players().forEach(player -> {
                if (world.random.nextInt(10) == 0 && !isWithinHorizontalBoundaries(player.blockPosition()) && !player.isCreative()) {
                    villages.values().stream().filter(village -> village.getPopulation() >= 3)
                            .filter(village -> village.getReputation(player) < Config.getInstance().bountyHunterHearts)
                            .min(Comparator.comparingInt(village -> village.getReputation(player)))
                            .ifPresent(village -> startBountyHunterWave(player, village));
                }
            });
        }

        if (time % 200L == 0) {
            loadedVillagers.values().removeIf(villager -> villager.isRemoved() || villager.level() != world);
        }
        tickOriginGeometryRefresh(time);
        indoorRooms.tick(time);
        for (Village village : this) village.tick(world, time);
        if (time % buildingCooldown == 0 && !buildingQueue.isEmpty()) {
            processBuilding(buildingQueue.removeFirst());
        }
        reapers.tick(world);
    }

    static long originGeometryRefreshDelay(int failures) {
        int boundedFailures = Math.max(0, Math.min(failures, ORIGIN_GEOMETRY_REFRESH_MAX_FAILURES));
        long delay = ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY << boundedFailures;
        return Math.min(delay, ORIGIN_GEOMETRY_REFRESH_MAX_DELAY);
    }

    private void scheduleOriginGeometryRefreshes(long time) {
        for (Village village : villages.values()) {
            for (Structure structure : village.getStructures().values()) {
                if (!structure.hasOriginGeometryApproximation()) continue;
                OriginGeometryRefreshKey key = new OriginGeometryRefreshKey(village.getId(), structure.getId());
                originGeometryRefreshRetries.putIfAbsent(
                        key, new OriginGeometryRefreshRetry(time + ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY, 0));
            }
        }
    }

    void tickOriginGeometryRefresh(long time) {
        if (originGeometryRefreshRetries.isEmpty()) return;
        Map.Entry<OriginGeometryRefreshKey, OriginGeometryRefreshRetry> due = originGeometryRefreshRetries.entrySet()
                .stream()
                .filter(entry -> entry.getValue().retryAt() <= time)
                .min(Comparator
                        .comparingLong((Map.Entry<OriginGeometryRefreshKey, OriginGeometryRefreshRetry> entry) ->
                                entry.getValue().retryAt())
                        .thenComparingInt(entry -> entry.getKey().villageId())
                        .thenComparingInt(entry -> entry.getKey().structureId()))
                .orElse(null);
        if (due == null) return;

        OriginGeometryRefreshKey key = due.getKey();
        Village village = villages.get(key.villageId());
        Structure structure = village == null ? null : village.getStructure(key.structureId()).orElse(null);
        if (structure == null || !structure.hasOriginGeometryApproximation()) {
            originGeometryRefreshRetries.remove(key);
            return;
        }

        Building room = village.getRooms()
                .filter(candidate -> candidate.getStructureId() == structure.getId())
                .filter(candidate -> candidate.getFloorId() == 0)
                .min(Comparator.comparingInt(Building::getId))
                .orElse(null);
        if (room == null) {
            rescheduleOriginGeometryRefresh(key, due.getValue(), time);
            return;
        }
        BlockPos source = room.getSourceBlock();
        if (world.getChunkSource().getChunkNow(source.getX() >> 4, source.getZ() >> 4) == null) {
            originGeometryRefreshRetries.put(
                    key, new OriginGeometryRefreshRetry(time + ORIGIN_GEOMETRY_REFRESH_INITIAL_DELAY,
                            due.getValue().failures()));
            return;
        }

        RoomWorkflow.RoomUpdate update = new RoomWorkflow(this, world).analyzeRegisteredRoomUpdate(
                village, room.getId(), source);
        Building.validationResult result = applyRegisteredRoomUpdate(update, null, false);
        if (result == Building.validationResult.SUCCESS) {
            originGeometryRefreshRetries.remove(key);
            finalizeVillageMutation(village);
            return;
        }
        rescheduleOriginGeometryRefresh(key, due.getValue(), time);
    }

    private void rescheduleOriginGeometryRefresh(OriginGeometryRefreshKey key,
                                                 OriginGeometryRefreshRetry previous,
                                                 long time) {
        int failures = Math.min(previous.failures() + 1, ORIGIN_GEOMETRY_REFRESH_MAX_FAILURES);
        originGeometryRefreshRetries.put(
                key, new OriginGeometryRefreshRetry(time + originGeometryRefreshDelay(failures), failures));
    }

    private void startBountyHunterWave(ServerPlayer player, Village sender) {
        int heartsPerHunter = 100;
        int count = Math.min(15, -sender.getReputation(player) / heartsPerHunter + 2);
        if (sender.getPopulation() == 0) {
            sender.cleanReputation();
            count *= 2;
        } else {
            sender.pushHearts(player, count * heartsPerHunter / 2);
        }
        CriterionMCA.GENERIC_EVENT.trigger(player, "bounty_hunter");
        for (int i = 0; i < count; i++) {
            if (world.random.nextBoolean()) spawnBountyHunter(EntityType.PILLAGER, player);
            else spawnBountyHunter(EntityType.VINDICATOR, player);
        }
        player.displayClientMessage(Component.translatable(sender.getPopulation() == 0
                ? "events.bountyHuntersFinal" : "events.bountyHunters", sender.getName()).withStyle(ChatFormatting.RED), false);
        sender.getCivilRegistry().ifPresent(registry -> registry.addText(Component.translatable("civil_registry.bounty_hunters", player.getName())));
    }

    private <T extends AbstractIllager> void spawnBountyHunter(EntityType<T> type, ServerPlayer player) {
        T illager = type.create(world);
        if (illager == null) return;
        for (int attempt = 0; attempt < 32; attempt++) {
            float angle = world.random.nextFloat() * 6.2831855F;
            int x = (int) (player.getX() + Mth.cos(angle) * 32.0f);
            int z = (int) (player.getZ() + Mth.sin(angle) * 32.0f);
            int y = world.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            if (SpawnPlacements.isSpawnPositionOk(type, world, pos)) {
                illager.setPos(x, y, z);
                illager.setTarget(player);
                WorldUtils.spawnEntity(world, illager, MobSpawnType.EVENT);
                break;
            }
        }
    }

    public void reportBuilding(BlockPos pos) {
        if (unreadableSavedData || pos == null) return;
        BlockPos immutable = pos.immutable();
        if (cache.add(immutable)) {
            buildingQueue.add(immutable);
        }
    }

    public Building.validationResult processBuilding(BlockPos pos) {
        if (unreadableSavedData) return Building.validationResult.TARGET_CHANGED;
        if (world != null && !world.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
            cache.remove(pos);
            return Building.validationResult.NOT_IN_BUILDING;
        }
        BuildingType externalType = getGroupedBuildingType(pos);
        if (externalType != null) {
            Building.validationResult result = processExternalBuilding(pos, externalType);
            if (result != Building.validationResult.SUCCESS) {
                cache.remove(pos);
            }
            return result;
        }

        Village village = findNearestVillage(pos, Village.MERGE_MARGIN).orElse(null);
        if (village != null && isRegisteredBuildingPosition(village, pos)) {
            // Auto Scan never registers optional Rooms inside or on the wall perimeter of known Structures.
            return Building.validationResult.SUCCESS;
        }
        RoomWorkflow.Addition scan = new RoomWorkflow(this, world).analyzeReportedBuildingAddition(pos);
        if (scan.result() != Building.validationResult.SUCCESS || scan.isAmbiguous()) {
            cache.remove(pos);
            return scan.result();
        }
        Building.validationResult result = commitRoomAddition(scan, null);
        if (result != Building.validationResult.SUCCESS) {
            cache.remove(pos);
        }
        return result;
    }

    /** Registers a grouped building of the requested type if the loaded seed matches its definition. */
    public Building.validationResult processGroupedBuilding(BlockPos pos, String typeName) {
        if (unreadableSavedData) return Building.validationResult.TARGET_CHANGED;
        if (world == null || !world.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
            return Building.validationResult.NOT_IN_BUILDING;
        }
        BuildingType type = BuildingTypes.getInstance().getServerBuildingTypes().get(typeName);
        if (type == null || !type.grouped() || !type.matchesBlock(world.getBlockState(pos))) {
            return Building.validationResult.NOT_IN_BUILDING;
        }
        return processExternalBuilding(pos, type);
    }

    private boolean isRegisteredBuildingPosition(Village village, BlockPos pos) {
        if (village.getInteractionStructureAt(pos).isPresent()) return true;
        for (Building building : village) {
            if (building.getBlockPosStream().anyMatch(pos::equals)) {
                return true;
            }
        }
        if (world == null || !world.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)
                || world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()) {
            return false;
        }
        for (Structure structure : village.getStructures().values()) {
            if (!structure.containsPosHorizontally(pos)
                    && (pos.getX() < structure.getRawPos0().getX() - 1 || pos.getX() > structure.getRawPos1().getX() + 1
                    || pos.getZ() < structure.getRawPos0().getZ() - 1 || pos.getZ() > structure.getRawPos1().getZ() + 1)) {
                continue;
            }
            if (bordersPhysicalFloor(pos, neighbor -> structure.physicalFloorAt(neighbor).isPresent())) return true;
        }
        return false;
    }

    private static boolean bordersPhysicalFloor(BlockPos pos, Predicate<BlockPos> hasPhysicalFloor) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = pos.relative(direction);
            if (hasPhysicalFloor.test(neighbor) || hasPhysicalFloor.test(neighbor.below())) return true;
        }
        return false;
    }

    private BuildingType getGroupedBuildingType(BlockPos pos) {
        Block block = world.getBlockState(pos).getBlock();
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        for (BuildingType type : BuildingTypes.getInstance()) {
            if (type.grouped() && type.matchesBlock(id)) return type;
        }
        return null;
    }

    private Building.validationResult processExternalBuilding(BlockPos pos, BuildingType type) {
        Optional<Village> nearest = findNearestVillage(pos, Village.MERGE_MARGIN);
        if (nearest.isPresent()) {
            double range = type.mergeRange() * type.mergeRange();
            ExternalBuilding existing = nearest.get().getExternalBuildings()
                    .filter(building -> building.getType().equals(type.name()))
                    .min(Comparator.comparingDouble(building -> building.getCenter().distSqr(pos)))
                    .filter(building -> building.getCenter().distSqr(pos) < range).orElse(null);
            if (existing != null) {
                existing.addPOI(world, pos);
                nearest.get().calculateDimensions();
                setDirty();
                return Building.validationResult.SUCCESS;
            }
        }
        Village village = nearest.orElseGet(() -> new Village(lastVillageId++, world));
        ExternalBuilding building = new ExternalBuilding(pos);
        building.setId(lastBuildingId++);
        building.setType(type.name());
        building.addPOI(world, pos);
        village.registerExternalBuilding(building);
        village.calculateDimensions();
        villages.put(village.getId(), village);
        finalizeVillageMutation(village);
        return Building.validationResult.SUCCESS;
    }

    Building.validationResult commitRoomAddition(RoomWorkflow.Addition scan, String forcedType) {
        if (unreadableSavedData) return Building.validationResult.TARGET_CHANGED;
        if (scan == null || scan.result() != Building.validationResult.SUCCESS) return scan == null
                ? Building.validationResult.TOO_SMALL : scan.result();
        if (forcedType != null && !scan.matchesType(forcedType)) return Building.validationResult.INVALID_TYPE;
        if (forcedType == null && scan.isAmbiguous()) return Building.validationResult.INVALID_TYPE;
        Structure pending = scan.pendingStructure();
        Building room = scan.building();
        if (pending == null || room == null || room.getStructureId() != pending.getId()
                || pending.getFloor(room.getFloorId()).isEmpty()) return Building.validationResult.NOT_IN_BUILDING;
        RoomWorkflow.Plan plan = scan.plan();
        return switch (plan.mode()) {
            case ADD_ROOM -> pending.getId() == plan.targetStructureId() && room.getFloorId() == plan.targetFloorId()
                    ? commitExpandedRoom(scan, forcedType) : Building.validationResult.NOT_IN_BUILDING;
            case ADD_ATTACHMENT -> commitAttachedFloorRoom(scan, forcedType);
            case ADD_BUILDING -> commitInitialRoom(scan, forcedType);
            case UPDATE_ROOM -> Building.validationResult.NOT_IN_BUILDING;
        };
    }

    private Building.validationResult commitExpandedRoom(RoomWorkflow.Addition scan, String forcedType) {
        Village village = scan.village();
        Structure refreshed = scan.pendingStructure();
        Building room = scan.building();
        if (village == null || refreshed == null || room == null) {
            return Building.validationResult.NOT_IN_BUILDING;
        }

        Structure current = village.getStructure(refreshed.getId()).orElse(null);
        if (current == null || current.getFloor(scan.plan().targetFloorId()).isEmpty()
                || current.getLogicalBuildingId() != refreshed.getLogicalBuildingId()) {
            return Building.validationResult.NOT_IN_BUILDING;
        }
        if (room.getId() >= 0) {
            return Building.validationResult.OVERLAP;
        }

        String category = chooseRoomCategory(scan, forcedType);
        if (category == null) return Building.validationResult.INVALID_TYPE;

        Building committed = room.copy();
        committed.setId(lastBuildingId);
        committed.setType(category);
        committed.setTypeForced(forcedType != null);
        if (!village.replaceStructureAndRegisterRoom(refreshed, committed)) {
            return Building.validationResult.OVERLAP;
        }
        lastBuildingId++;
        finalizeVillageMutation(village);
        return Building.validationResult.SUCCESS;
    }

    private Building.validationResult commitAttachedFloorRoom(RoomWorkflow.Addition scan, String forcedType) {
        Structure pending = scan.pendingStructure();
        int targetBuildingId = scan.targetBuildingId();
        int expectedNumber = scan.plan().prospectiveFloorNumber();
        Village village = scan.village();
        if (village == null || targetBuildingId < 0
                || pending.getId() >= 0 || pending.getFloors().size() != 1
                || pending.getLogicalBuildingId() != targetBuildingId
                || pending.getFloors().getFirst().floorNumber() != expectedNumber
                || village.getBuildingStructures(targetBuildingId).isEmpty()) {
            return Building.validationResult.NOT_IN_BUILDING;
        }

        StructureFloor candidateFloor = pending.getFloors().getFirst();
        if (village.hasAttachmentFloorOverlap(targetBuildingId, candidateFloor)) {
            return Building.validationResult.IDENTICAL;
        }

        String category = chooseRoomCategory(scan, forcedType);
        if (category == null) return Building.validationResult.INVALID_TYPE;

        RoomWorkflow.NumberDecision numbering = RoomWorkflow.prospectiveFloorNumber(
                village, targetBuildingId, candidateFloor);
        if (numbering.result() != Building.validationResult.SUCCESS) return numbering.result();
        if (numbering.number().orElseThrow() != candidateFloor.floorNumber()) {
            return Building.validationResult.TARGET_CHANGED;
        }

        Building committedRoom = scan.building().copy();
        committedRoom.setId(lastBuildingId);
        committedRoom.setType(category);
        committedRoom.setTypeForced(forcedType != null);
        if (!village.attachFloorAndRegisterRoom(targetBuildingId, candidateFloor.floorNumber(),
                candidateFloor.anchorY(), candidateFloor.geometry(), numbering.shiftedNumbers(), committedRoom)) {
            return Building.validationResult.OVERLAP;
        }
        lastBuildingId++;
        villages.put(village.getId(), village);
        finalizeVillageMutation(village);
        return Building.validationResult.SUCCESS;
    }

    private Building.validationResult commitInitialRoom(RoomWorkflow.Addition scan, String forcedType) {
        Structure structure = scan.pendingStructure();
        if (structure.getId() >= 0 || structure.getFloors().size() != 1
                || structure.getLogicalBuildingId() != structure.getId()
                || structure.getFloors().getFirst().floorNumber() != 0) {
            return Building.validationResult.NOT_IN_BUILDING;
        }
        Village village = scan.village();
        if (village == null) village = new Village(lastVillageId++, world);

        if (village.hasRegisteredFloorOverlap(structure)) {
            return Building.validationResult.IDENTICAL;
        }

        Building room = scan.building();
        String category = chooseRoomCategory(scan, forcedType);
        if (category == null) return Building.validationResult.INVALID_TYPE;

        Structure committedStructure = structure.copy();
        committedStructure.setId(lastBuildingId);
        Building committedRoom = room.copy();
        committedRoom.setId(lastBuildingId + 1);
        committedRoom.setStructureId(committedStructure.getId());
        committedRoom.setType(category);
        committedRoom.setTypeForced(forcedType != null);
        Village targetVillage = village;
        targetVillage.publishBuildingMutation(() -> targetVillage.registerStructure(committedStructure, committedRoom));
        lastBuildingId += 2;
        villages.put(village.getId(), village);
        finalizeVillageMutation(village);
        return Building.validationResult.SUCCESS;
    }

    Building.validationResult commitRegisteredRoomUpdate(RoomWorkflow.RoomUpdate update,
                                                         String forcedType) {
        if (unreadableSavedData) return Building.validationResult.TARGET_CHANGED;
        Building.validationResult result = applyRegisteredRoomUpdate(update, forcedType, true);
        if (result == Building.validationResult.SUCCESS) {
            finalizeVillageMutation(update.village());
        }
        return result;
    }

    private Building.validationResult applyRegisteredRoomUpdate(RoomWorkflow.RoomUpdate update,
                                                                String forcedType,
                                                                boolean requireTypeChoice) {
        if (update == null || update.result() != Building.validationResult.SUCCESS) {
            return update == null ? Building.validationResult.TOO_SMALL : update.result();
        }
        if (forcedType != null && !update.matchesType(forcedType)) {
            return Building.validationResult.INVALID_TYPE;
        }
        if (requireTypeChoice && forcedType == null && update.requiresTypeSelection()) {
            return Building.validationResult.INVALID_TYPE;
        }

        Village village = update.village();
        Building current = village == null ? null : village.getBuilding(update.expectedRoomId()).orElse(null);
        if (current == null || !current.isFunctionalRoom()) {
            return Building.validationResult.OVERLAP;
        }
        Structure structure = village.getStructureFor(current).orElse(null);
        if (structure == null || structure.getFloor(current.getFloorId()).isEmpty()) {
            return Building.validationResult.NOT_IN_BUILDING;
        }
        Structure refreshed = update.refreshedStructure();
        Building replacement = update.replacementRoom() == null ? null : update.replacementRoom().copy();
        StructureFloor refreshedFloor = refreshed == null || refreshed.getId() != current.getStructureId()
                ? null : refreshed.getFloor(current.getFloorId()).orElse(null);
        if (replacement == null || refreshedFloor == null
                || replacement.getId() != current.getId()
                || replacement.getStructureId() != current.getStructureId()
                || replacement.getFloorId() != current.getFloorId()
                || refreshedFloor.geometry().roomIdentityOverlapCount(
                current.getFloorCells(), replacement.getFloorCells()) == 0) {
            return Building.validationResult.OVERLAP;
        }

        List<Building> siblingRooms = village.getRooms()
                .filter(room -> room.getStructureId() == current.getStructureId())
                .filter(room -> room.getFloorId() == current.getFloorId())
                .filter(room -> room.getId() != current.getId())
                .toList();
        if (siblingRooms.stream().anyMatch(room -> refreshedFloor.geometry().roomIdentityOverlapCount(
                room.getFloorCells(), replacement.getFloorCells()) > 0)) {
            return Building.validationResult.OVERLAP;
        }
        if (forcedType != null) {
            replacement.setType(forcedType);
            replacement.setTypeForced(true);
        } else if (current.isTypeForced()) {
            replacement.setType(current.getType());
            replacement.setTypeForced(true);
        } else {
            List<Building> prospectiveRooms = village.getRooms()
                    .filter(room -> room.getId() != current.getId())
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            prospectiveRooms.add(replacement);
            String resolvedType = RoomTypeResolver.create(village, prospectiveRooms)
                    .resolve(replacement).updatedType(null);
            if (resolvedType == null) return Building.validationResult.INVALID_TYPE;
            replacement.setType(resolvedType);
            replacement.setTypeForced(false);
        }
        replacement.setContributesToMain(current.contributesToMain());

        List<Building> replacementRooms = new ArrayList<>(siblingRooms);
        replacementRooms.add(replacement);
        if (!village.publishFloorRefresh(refreshed, current.getFloorId(), replacementRooms)) {
            return Building.validationResult.OVERLAP;
        }
        return Building.validationResult.SUCCESS;
    }

    private void evictCachedBuildingPositions(Building building) {
        if (building == null) return;
        cache.remove(building.getSourceBlock());
        building.getFloorCells().forEach(cache::remove);
        building.getBlockPosStream().forEach(cache::remove);
    }

    private static String chooseRoomCategory(RoomWorkflow.Addition scan, String forcedType) {
        return RoomTypeResolver.resolveTypeChoice(scan.matchingTypes(), forcedType, "building");
    }

    static Map<Integer, List<Integer>> fullScanFloorIds(Village village) {
        if (village == null) return Map.of();
        Map<Integer, SortedSet<Integer>> grouped = new TreeMap<>();
        village.getRooms().forEach(room -> grouped.computeIfAbsent(room.getStructureId(), ignored -> new TreeSet<>())
                .add(room.getFloorId()));
        Map<Integer, List<Integer>> floors = new LinkedHashMap<>();
        grouped.forEach((structureId, floorIds) -> floors.put(structureId, List.copyOf(floorIds)));
        return Collections.unmodifiableMap(floors);
    }

    public Building.validationResult fullScan(Village village) {
        if (village == null) return Building.validationResult.NOT_IN_BUILDING;
        // Floors see preceding updates. Only the completed batch schedules a save.
        Village.BuildingStateSnapshot snapshot = village.snapshotBuildingState();

        try {
            RoomWorkflow workflow = new RoomWorkflow(this, world);
            for (var entry : fullScanFloorIds(village).entrySet()) {
                for (int floorId : entry.getValue()) {
                    RoomWorkflow.RegisteredFloorUpdate update = workflow.analyzeRegisteredFloorUpdate(
                            village, entry.getKey(), floorId);
                    if (update.result() != Building.validationResult.SUCCESS) {
                        village.restoreBuildingState(snapshot);
                        return update.result();
                    }
                    if (!village.publishFloorRefresh(update.refreshedStructure(), floorId, update.replacementRooms(), true)) {
                        village.restoreBuildingState(snapshot);
                        return Building.validationResult.OVERLAP;
                    }
                }
            }
        } catch (RuntimeException exception) {
            village.restoreBuildingState(snapshot);
            throw exception;
        }
        finalizeVillageMutation(village);
        return Building.validationResult.SUCCESS;
    }

    public BuildingEditResult forceRoomType(BlockPos pos, String type) {
        return forceRoomType(pos, type, -1);
    }

    public BuildingEditResult forceRoomType(BlockPos pos, String type, int expectedRoomId) {
        Village village = findNearestVillage(pos, Village.PLAYER_BORDER_MARGIN).orElse(null);
        Building room = village == null ? null : village.findInteractionRoomAt(pos).orElse(null);
        if (room == null) return BuildingEditResult.NO_BUILDING;
        if (expectedRoomId >= 0 && room.getId() != expectedRoomId) return BuildingEditResult.TARGET_CHANGED;
        boolean forced = type != null && !type.equals(room.getType());
        if (forced && !isValidForcedRoomType(type)) {
            return BuildingEditResult.INVALID_TYPE;
        }
        String resolvedType = forced ? type : RoomTypeResolver.create(village).resolve(room).updatedType(null);
        village.setRoomType(room, resolvedType, forced);
        return BuildingEditResult.SUCCESS;
    }

    static boolean isValidForcedRoomType(String type) {
        if (type == null || type.isBlank()) return false;
        BuildingTypes types = BuildingTypes.getInstance();
        if (!types.hasBuildingType(type)) {
            return "blocked".equals(type)
                    && types.getBuildingTypes().isEmpty()
                    && types.getServerBuildingTypes().isEmpty();
        }
        return !types.getBuildingType(type).grouped();
    }

    public BuildingEditResult removeRoom(BlockPos pos) {
        return removeRoom(pos, -1);
    }

    public BuildingEditResult removeRoom(BlockPos pos, int expectedRoomId) {
        Village village = findNearestVillage(pos, Village.PLAYER_BORDER_MARGIN).orElse(null);
        if (village == null) return BuildingEditResult.NO_BUILDING;
        Village.ResolvedInteraction interaction = village.resolveInteractionPosition(world, pos).orElse(null);
        Building room = interaction != null && interaction.position().room() != null
                ? interaction.position().room()
                : village.findPhysicalRoomAt(pos).orElse(null);
        if (room == null) {
            return interaction != null ? BuildingEditResult.NO_ROOM : BuildingEditResult.NO_BUILDING;
        }
        if (expectedRoomId >= 0 && room.getId() != expectedRoomId) return BuildingEditResult.TARGET_CHANGED;
        if (village.isMainRoom(room)) return BuildingEditResult.MAIN_ROOM;
        if (!village.removeRoom(room.getId())) return BuildingEditResult.NO_ROOM;
        evictCachedBuildingPositions(room);
        return BuildingEditResult.SUCCESS;
    }

    public BuildingEditResult removeFloor(BlockPos pos, int floorNumber) {
        return removeFloor(pos, floorNumber, -1);
    }

    public BuildingEditResult removeFloor(BlockPos pos, int floorNumber, int expectedBuildingId) {
        return removeFloor(pos, floorNumber, expectedBuildingId, -1, -1);
    }

    public BuildingEditResult removeFloor(BlockPos pos,
                                          int floorNumber,
                                          int expectedBuildingId,
                                          int expectedStructureId,
                                          int expectedFloorId) {
        Village village = findNearestVillage(pos, Village.PLAYER_BORDER_MARGIN).orElse(null);
        if (village == null) return BuildingEditResult.NO_BUILDING;
        if (floorNumber == Integer.MIN_VALUE) return BuildingEditResult.NO_FLOOR;

        Village.ResolvedInteraction interaction = village.resolveInteractionPosition(world, pos).orElse(null);
        Structure structure = interaction == null ? null : interaction.structure();
        if (structure == null) return BuildingEditResult.NO_BUILDING;
        StructureFloor playerFloor = interaction.position().floor();
        if (playerFloor == null || playerFloor.floorNumber() != floorNumber) {
            return BuildingEditResult.TARGET_CHANGED;
        }
        if (expectedBuildingId >= 0
                && structure.getLogicalBuildingId() != expectedBuildingId) {
            return BuildingEditResult.TARGET_CHANGED;
        }
        if (expectedStructureId >= 0 || expectedFloorId >= 0) {
            Structure expectedStructure = village.getStructure(expectedStructureId).orElse(null);
            StructureFloor expectedFloor = expectedStructure == null
                    ? null : expectedStructure.getFloor(expectedFloorId).orElse(null);
            if (expectedStructure == null
                    || expectedFloor == null
                    || expectedStructure.getLogicalBuildingId() != structure.getLogicalBuildingId()
                    || expectedFloor.floorNumber() != floorNumber) {
                return BuildingEditResult.TARGET_CHANGED;
            }
        }

        int logicalBuildingId = structure.getLogicalBuildingId();
        List<StructureFloor> removedFloors = village.getBuildingStructures(logicalBuildingId).stream()
                .flatMap(member -> member.getFloors().stream())
                .filter(floor -> floor.floorNumber() == floorNumber)
                .toList();
        if (!village.removeFloor(logicalBuildingId, floorNumber)) {
            return BuildingEditResult.NO_FLOOR;
        }
        cache.removeIf(cachedPos -> removedFloors.stream().anyMatch(floor -> touchesReportedFloor(floor, cachedPos))
                && !isRegisteredBuildingPosition(village, cachedPos));
        return BuildingEditResult.SUCCESS;
    }

    private static boolean touchesReportedFloor(StructureFloor floor, BlockPos pos) {
        FloorGeometry geometry = floor.geometry();
        return geometry.interactionCellAt(pos.getX(), pos.getY(), pos.getZ()).isPresent()
                || floor.connectors().stream().anyMatch(marker -> marker.pos().equals(pos))
                || bordersPhysicalFloor(pos, neighbor -> geometry.physicalCellAt(
                        neighbor.getX(), neighbor.getY(), neighbor.getZ()).isPresent());
    }

    public BuildingEditResult setMainRoom(BlockPos pos, int expectedRoomId) {
        Village village = findNearestVillage(pos, Village.PLAYER_BORDER_MARGIN).orElse(null);
        if (village == null) return BuildingEditResult.NO_BUILDING;
        Building room = village.findInteractionRoomAt(pos).orElse(null);
        if (room == null) return BuildingEditResult.NO_ROOM;
        if (expectedRoomId >= 0 && room.getId() != expectedRoomId) return BuildingEditResult.TARGET_CHANGED;
        if (village.getStructureFor(room).isEmpty()) return BuildingEditResult.NO_STRUCTURE;
        village.setMainRoom(room);
        return BuildingEditResult.SUCCESS;
    }

    public BuildingEditResult removeBuilding(BlockPos pos) {
        return removeBuilding(pos, -1);
    }

    public BuildingEditResult removeBuilding(BlockPos pos, int expectedBuildingId) {
        Village village = findNearestVillage(pos, Village.PLAYER_BORDER_MARGIN).orElse(null);
        if (village == null) return BuildingEditResult.NO_BUILDING;
        Building target = village.getBuildingAt(pos).orElse(null);
        if (target instanceof ExternalBuilding) {
            if (expectedBuildingId >= 0 && target.getId() != expectedBuildingId) {
                return BuildingEditResult.TARGET_CHANGED;
            }
            if (!village.removeExternalBuilding(target.getId())) {
                return BuildingEditResult.NO_BUILDING;
            }
            evictCachedBuildingPositions(target);
            cleanupOrFinalizeVillage(village);
            return BuildingEditResult.SUCCESS;
        }
        if (target != null && target.isFunctionalRoom()) {
            int logicalBuildingId = village.getLogicalBuildingId(target.getStructureId());
            if (expectedBuildingId >= 0 && logicalBuildingId != expectedBuildingId) {
                return BuildingEditResult.TARGET_CHANGED;
            }
        }
        if (target != null && target.isFunctionalRoom() && village.getStructure(target.getStructureId()).isEmpty()) {
            int orphanedStructureId = target.getStructureId();
            List<Building> orphanedRooms = village.getBuildings().values().stream()
                    .filter(building -> building.getStructureId() == orphanedStructureId)
                    .toList();
            List<Integer> orphanedRoomIds = orphanedRooms.stream().map(Building::getId).toList();
            village.publishBuildingMutation(() -> village.removeRooms(orphanedRoomIds));
            orphanedRooms.forEach(this::evictCachedBuildingPositions);
            cleanupOrFinalizeVillage(village);
            return BuildingEditResult.SUCCESS;
        }
        Structure structure = target != null && target.isFunctionalRoom()
                ? village.getStructure(target.getStructureId()).orElse(null)
                : village.getExactStructureAt(pos)
                        .or(() -> village.getInteractionStructureAt(pos))
                        .orElse(null);
        if (structure == null) return BuildingEditResult.NO_BUILDING;
        if (expectedBuildingId >= 0 && structure.getLogicalBuildingId() != expectedBuildingId) {
            return BuildingEditResult.TARGET_CHANGED;
        }

        int logicalId = structure.getLogicalBuildingId();
        List<Building> removedRooms = village.getRooms()
                .filter(room -> village.getLogicalBuildingId(room.getStructureId()) == logicalId)
                .toList();
        List<Structure> removedStructures = village.getBuildingStructures(logicalId);
        village.publishBuildingMutation(() -> village.removeLogicalBuilding(logicalId));
        removedRooms.forEach(this::evictCachedBuildingPositions);
        for (Structure removed : removedStructures) {
            cache.remove(removed.getSource());
            removed.getFloors().forEach(f -> f.geometry().cells().forEach(c -> cache.remove(c.feet())));
        }

        cleanupOrFinalizeVillage(village);
        return BuildingEditResult.SUCCESS;
    }

    private void cleanupOrFinalizeVillage(Village village) {
        if (village.getBuildings().isEmpty() && village.getExternalBuildingMap().isEmpty()
                && village.getStructures().isEmpty()) {
            removeVillage(village.getId());
            setDirty();
        } else {
            finalizeVillageMutation(village);
        }
    }

    public void removeStructure(Village village, int structureId) {
        if (village == null) return;
        village.getStructure(structureId).ifPresent(structure -> {
            cache.remove(structure.getSource());
            structure.getFloors().forEach(f -> f.geometry().cells().forEach(c -> cache.remove(c.feet())));
        });
        village.getRooms().filter(r -> r.getStructureId() == structureId)
                .forEach(this::evictCachedBuildingPositions);
        village.removeStructure(structureId);
        if (village.getBuildings().isEmpty() && village.getExternalBuildingMap().isEmpty()
                && village.getStructures().isEmpty()) removeVillage(village.getId());
        setDirty();
    }

    private void finalizeVillageMutation(Village target) {
        Village finalVillage = target;
        villages.values().stream().filter(village -> village != finalVillage)
                .filter(village -> village.getBox().inflatedBy(Village.MERGE_MARGIN).intersects(finalVillage.getBox()))
                .findAny().ifPresent(village -> {
                    if (village.getPopulation() > finalVillage.getPopulation()) {
                        merge(village, finalVillage);
                        villages.remove(finalVillage.getId());
                    } else {
                        merge(finalVillage, village);
                        villages.remove(village.getId());
                    }
                });
        setDirty();
    }

    public enum BuildingEditResult {
        SUCCESS,
        NO_BUILDING,
        NO_ROOM,
        NO_FLOOR,
        MAIN_ROOM,
        NO_STRUCTURE,
        TARGET_CHANGED,
        INVALID_TYPE
    }

    public void setBuildingCooldown(int buildingCooldown) {
        if (buildingCooldown <= 0) {
            throw new IllegalArgumentException("Building cooldown must be positive");
        }
        this.buildingCooldown = buildingCooldown;
    }

    public void merge(Village into, Village from) {
        if (into.getId() == from.getId()) return;
        into.merge(from);

        List<Map.Entry<OriginGeometryRefreshKey, OriginGeometryRefreshRetry>> movedRetries =
                originGeometryRefreshRetries.entrySet().stream()
                        .filter(entry -> entry.getKey().villageId() == from.getId())
                        .toList();
        for (Map.Entry<OriginGeometryRefreshKey, OriginGeometryRefreshRetry> entry : movedRetries) {
            originGeometryRefreshRetries.remove(entry.getKey());
            int structureId = entry.getKey().structureId();
            Structure moved = into.getStructure(structureId).orElse(null);
            if (moved == null || !moved.hasOriginGeometryApproximation()) continue;

            OriginGeometryRefreshKey movedKey = new OriginGeometryRefreshKey(into.getId(), structureId);
            originGeometryRefreshRetries.merge(movedKey, entry.getValue(),
                    (first, second) -> first.retryAt() <= second.retryAt() ? first : second);
        }
    }

    private record OriginGeometryRefreshKey(int villageId, int structureId) {
    }

    private record OriginGeometryRefreshRetry(long retryAt, int failures) {
    }
}
