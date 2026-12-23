package net.conczin.mca.server.world.data;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.Mourning;
import net.conczin.mca.resources.API;
import net.conczin.mca.resources.BuildingTypes;
import net.conczin.mca.resources.data.BuildingType;
import net.conczin.mca.server.world.data.villageComponents.*;
import net.conczin.mca.util.BlockBoxExtended;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.util.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class Village implements Iterable<Building> {
    static final int BUILDING_DATA_VERSION = 2;
    public static final int PLAYER_BORDER_MARGIN = 32;
    public static final int BORDER_MARGIN = 48;
    public static final int MERGE_MARGIN = 64;
    private static final int MOVE_IN_COOLDOWN = 1200;
    private static final long BED_SYNC_TIME = 200;
    private static final int MIN_MOURNING_INTERVAL = 4_000;
    private static final int MAX_MOURNING_INTERVAL = 9_000;
    private static final int MOURNING_RETRY = 4_800;
    private static final int MIN_MOURNING_BURST_SIZE = 2;
    private static final int MAX_MOURNING_BURST_SIZE = 4;
    private static final long MOURNING_DAY_START = 1_000L;
    private static final long MOURNING_DAY_END = 11_000L;
    private static final long MINECRAFT_DAY = 24_000L;
    private static final Comparator<AttachmentTarget> ATTACHMENT_TARGET_ORDER = Comparator
            .comparingInt(AttachmentTarget::gap)
            .thenComparingInt(AttachmentTarget::buildingId)
            .thenComparingInt(AttachmentTarget::structureId)
            .thenComparingInt(AttachmentTarget::floorId);
    public final List<ItemStack> storageBuffer = new LinkedList<>();

    private final ServerLevel world;
    /** Registered functional Rooms. Physical Structures and grouped/open-air sites live separately. */
    private final Map<Integer, Building> buildings = new HashMap<>();
    private final Map<Integer, ExternalBuilding> externalBuildings = new HashMap<>();
    private final Map<Integer, Structure> structures = new HashMap<>();
    private final Map<Integer, LogicalBuilding> logicalBuildings = new HashMap<>();
    private final int id;
    private final boolean quarantinedBuildingData;
    private final VillageGuardsManager villageGuardsManager = new VillageGuardsManager(this);
    private final VillageInnManager villageInnManager = new VillageInnManager(this);
    private final VillageMarriageManager villageMarriageManager = new VillageMarriageManager(this);
    private final VillageProcreationManager villageProcreationManager = new VillageProcreationManager(this);
    private final VillageTaxesManager villageTaxesManager = new VillageTaxesManager(this);

    public long lastMoveIn;
    private String name = API.getVillagePool().pickVillageName("village");
    private String chatAIPrompt = "";
    private Map<UUID, Map<UUID, Integer>> reputation = new HashMap<>();
    private int beds;
    private long lastBedSync;
    private Map<UUID, String> residentNames = new HashMap<>();
    private Map<UUID, Long> residentHomes = new HashMap<>();
    private final Set<Integer> absorbedVillageIds = new TreeSet<>();
    private float taxes;
    private float populationThreshold = 0.75f;
    private float marriageThreshold = 0.5f;
    private boolean autoScan = Config.getInstance().enableAutoScanByDefault;
    private BlockBoxExtended box = new BlockBoxExtended(0, 0, 0, 0, 0, 0);
    private long nextMourningTime;

    public Village(int id, ServerLevel world) {
        this.id = id;
        this.world = world;
        this.quarantinedBuildingData = false;
    }

    public Village(CompoundTag tag, ServerLevel world) {
        id = tag.getInt("id").orElse(0);
        name = tag.getString("name").orElse(name);
        chatAIPrompt = tag.getString("chatAIPrompt").orElse("");
        taxes = tag.getFloat("taxesFloat").orElse(0.0F);
        if (world != null && tag.contains("pendingTaxes")) {
            // Reject incomplete balances so the owning manager quarantines the original save.
            storageBuffer.addAll(ItemStack.CODEC.listOf().parse(
                    world.registryAccess().createSerializationContext(NbtOps.INSTANCE),
                    tag.get("pendingTaxes")).getOrThrow());
        }
        beds = tag.getInt("beds").orElse(0);
        reputation = NbtHelper.toMap(tag.getCompound("reputation").orElseGet(CompoundTag::new), UUID::fromString, value ->
                NbtHelper.toMap((CompoundTag) value, UUID::fromString, inner -> ((IntTag) inner).intValue()));
        residentNames = NbtHelper.toMap(tag.getCompound("residentNames").orElseGet(CompoundTag::new), UUID::fromString,
                value -> value.asString().orElse(""));
        residentHomes = NbtHelper.toMap(tag.getCompound("residentHomes").orElseGet(CompoundTag::new), UUID::fromString,
                value -> ((LongTag) value).longValue());
        if (tag.contains("absorbedVillageIds")) {
            int[] previousIds = tag.getIntArray("absorbedVillageIds")
                    .orElseThrow(() -> new IllegalArgumentException("Invalid absorbed village IDs"));
            for (int previousId : previousIds) {
                if (previousId < 0 || previousId == id) throw new IllegalArgumentException("Invalid absorbed village ID " + previousId);
                absorbedVillageIds.add(previousId);
            }
        }
        if (tag.contains("populationThresholdFloat")) populationThreshold = tag.getFloat("populationThresholdFloat").orElse(populationThreshold);
        if (tag.contains("marriageThresholdFloat")) marriageThreshold = tag.getFloat("marriageThresholdFloat").orElse(marriageThreshold);
        autoScan = tag.getBoolean("autoScan").orElse(true);
        nextMourningTime = tag.getLong("nextMourningTime").orElse(0L);
        this.world = world;

        RoomDFU.Result data = RoomDFU.load(tag);
        buildings.putAll(data.buildings());
        externalBuildings.putAll(data.externalBuildings());
        structures.putAll(data.structures());
        logicalBuildings.putAll(data.logicalBuildings());
        quarantinedBuildingData = reconcileLoadedBuildingData() || data.quarantinedData();
        validateBuildingData();
        if (hasRegisteredSites()) calculateDimensions();
    }

    final boolean hasRegisteredSites() {
        return !buildings.isEmpty() || !externalBuildings.isEmpty() || !structures.isEmpty();
    }

    boolean hasQuarantinedBuildingData() {
        return quarantinedBuildingData;
    }

    public static Optional<Village> findNearest(Entity entity) {
        return VillageManager.get((ServerLevel) entity.level()).findNearestVillage(entity);
    }

    public boolean isWithinBorder(Entity entity) {
        return isWithinBorder(entity.blockPosition(), entity instanceof Player ? PLAYER_BORDER_MARGIN : BORDER_MARGIN);
    }

    public String getChatAIPrompt() { return chatAIPrompt; }

    public void setChatAIPrompt(String chatAIPrompt) {
        this.chatAIPrompt = chatAIPrompt;
        markDirty();
    }

    public boolean isWithinBorder(BlockPos pos, int margin) {
        return box.inflatedBy(margin).isInside(pos);
    }

    @Override
    public Iterator<Building> iterator() {
        return Stream.concat(buildings.values().stream(), externalBuildings.values().stream().map(Building.class::cast))
                .iterator();
    }

    public Map<Integer, Building> getBuildings() {
        return Collections.unmodifiableMap(buildings);
    }

    public Map<Integer, Structure> getStructures() {
        return Collections.unmodifiableMap(structures);
    }

    public Stream<Building> getRooms() {
        return buildings.values().stream().filter(Building::isFunctionalRoom);
    }

    public Stream<ExternalBuilding> getExternalBuildings() {
        return externalBuildings.values().stream();
    }

    public Map<Integer, ExternalBuilding> getExternalBuildingMap() {
        return Collections.unmodifiableMap(externalBuildings);
    }

    public Optional<Building> getBuilding(int id) {
        Building room = buildings.get(id);
        return room != null ? Optional.of(room) : Optional.ofNullable(externalBuildings.get(id));
    }

    public Optional<Structure> getStructure(int id) {
        return Optional.ofNullable(structures.get(id));
    }

    public Optional<Structure> getStructureFor(Building room) {
        return room == null ? Optional.empty() : getStructure(room.getStructureId());
    }

    public int getLogicalBuildingId(int structureId) {
        return getStructure(structureId).map(Structure::getLogicalBuildingId).orElse(-1);
    }

    Optional<LogicalBuilding> getLogicalBuilding(int buildingId) {
        return Optional.ofNullable(logicalBuildings.get(buildingId));
    }

    public void registerStructure(Structure structure, Building room) {
        if (structure == null || structure.getId() < 0 || structure.getLogicalBuildingId() < 0) {
            throw new IllegalArgumentException("Structure requires valid canonical IDs");
        }
        if (!roomReferencesStructure(structure, room)) {
            throw new IllegalArgumentException("Room does not reference the Structure being registered");
        }
        if (structures.containsKey(structure.getId())) {
            throw new IllegalArgumentException("Structure id is already registered: " + structure.getId());
        }
        if (buildings.containsKey(room.getId()) || externalBuildings.containsKey(room.getId())) {
            throw new IllegalArgumentException("Building id is already registered: " + room.getId());
        }
        int logicalBuildingId = structure.getLogicalBuildingId();

        structures.put(structure.getId(), structure);
        buildings.put(room.getId(), room);
        logicalBuildings.computeIfAbsent(logicalBuildingId, id ->
                new LogicalBuilding(id, room.getId(), true));
    }

    public void registerRoom(Building room) {
        if (room == null || !room.isFunctionalRoom() || room.getId() < 0) {
            throw new IllegalArgumentException("Only functional Rooms can be registered");
        }
        Structure structure = structures.get(room.getStructureId());
        StructureFloor floor = structure == null ? null : structure.getFloor(room.getFloorId()).orElse(null);
        if (floor == null || !floorContainsRoomCells(floor, room)) {
            throw new IllegalArgumentException("Room references missing Structure/Floor");
        }
        if (buildings.containsKey(room.getId()) || externalBuildings.containsKey(room.getId())) {
            throw new IllegalArgumentException("Building id is already registered: " + room.getId());
        }
        buildings.put(room.getId(), room);
    }

    void registerExternalBuilding(ExternalBuilding building) {
        externalBuildings.put(building.getId(), building);
    }

    boolean replaceStructureAndRegisterRoom(Structure refreshed, Building room) {
        if (refreshed == null || room == null || room.getId() < 0) return false;
        if (buildings.containsKey(room.getId()) || externalBuildings.containsKey(room.getId())) return false;
        List<Building> floorRooms = getRooms()
                .filter(existing -> existing.getStructureId() == refreshed.getId())
                .filter(existing -> existing.getFloorId() == room.getFloorId())
                .collect(Collectors.toCollection(ArrayList::new));
        floorRooms.add(room);
        return publishFloorRefresh(refreshed, room.getFloorId(), floorRooms);
    }

    public boolean attachFloorAndRegisterRoom(int targetBuildingId,
                                              int prospectiveFloorNumber,
                                              int anchorY,
                                              FloorGeometry geometry,
                                              Map<Integer, Integer> shiftedNumbers,
                                              Building room) {
        List<Structure> members = getBuildingStructures(targetBuildingId);
        if (members.isEmpty() || geometry == null || room == null || room.getId() < 0) return false;
        if (buildings.containsKey(room.getId()) || externalBuildings.containsKey(room.getId())) return false;

        Structure primary = members.stream()
                .min(Comparator.comparing((Structure s) -> s.getId() != targetBuildingId)
                        .thenComparingInt(Structure::getId))
                .orElseThrow();
        int newFloorId = primary.nextFloorId();
        StructureFloor addedFloor = new StructureFloor(newFloorId, prospectiveFloorNumber, anchorY, geometry);
        if (hasAttachmentFloorOverlap(targetBuildingId, addedFloor)) return false;

        record PendingShift(Structure structure, int floorId, int floorNumber) {
        }
        List<PendingShift> pendingShifts = new ArrayList<>();
        if (shiftedNumbers != null && !shiftedNumbers.isEmpty()) {
            for (Structure member : members) {
                for (StructureFloor floor : member.getFloors()) {
                    Integer shifted = shiftedNumbers.get(floor.floorNumber());
                    if (shifted != null && shifted != floor.floorNumber()) {
                        pendingShifts.add(new PendingShift(member, floor.id(), shifted));
                    }
                }
            }
        }

        publishBuildingMutation(() -> {
            for (PendingShift shift : pendingShifts) {
                shift.structure().setFloorNumber(shift.floorId(), shift.floorNumber());
            }
            primary.putFloor(addedFloor);
            room.setStructureId(primary.getId());
            room.setFloorId(newFloorId);
            registerRoom(room);
        });
        return true;
    }

    /**
     * Atomically validates and publishes one refreshed Floor together with the complete Room set
     * that owns that Floor. No Village maps are mutated until the replacement state is valid.
     */
    boolean publishFloorRefresh(Structure refreshed,
                                int floorId,
                                Collection<Building> replacementRooms) {
        return publishFloorRefresh(refreshed, floorId, replacementRooms, false);
    }

    boolean publishFloorRefresh(Structure refreshed,
                                int floorId,
                                Collection<Building> replacementRooms,
                                boolean inBatch) {
        if (refreshed == null || replacementRooms == null) return false;
        Structure current = structures.get(refreshed.getId());
        if (current == null || current.getLogicalBuildingId() != refreshed.getLogicalBuildingId()) return false;
        StructureFloor refreshedFloor = refreshed.getFloor(floorId).orElse(null);
        if (refreshedFloor == null) return false;

        Set<Integer> currentFloorRoomIds = getRooms()
                .filter(room -> room.getStructureId() == refreshed.getId())
                .filter(room -> room.getFloorId() == floorId)
                .map(Building::getId)
                .collect(Collectors.toSet());
        List<Building> replacements = List.copyOf(replacementRooms);
        Set<Integer> replacementIds = new HashSet<>();
        Set<BlockPos> ownedCells = new HashSet<>();
        for (Building room : replacements) {
            if (room == null || !room.isFunctionalRoom() || room.getId() < 0
                    || room.getStructureId() != refreshed.getId()
                    || room.getFloorId() != floorId
                    || room.getFloorCells().isEmpty()
                    || !floorContainsRoomCells(refreshedFloor, room)
                    || !replacementIds.add(room.getId())) {
                return false;
            }
            Building registered = buildings.get(room.getId());
            if (registered != null && !currentFloorRoomIds.contains(room.getId())) return false;
            if (externalBuildings.containsKey(room.getId())) return false;
            for (BlockPos cell : room.getFloorCells()) {
                if (!ownedCells.add(cell)) return false;
            }
        }

        LogicalBuilding logical = logicalBuildings.get(current.getLogicalBuildingId());
        if (logical != null && currentFloorRoomIds.contains(logical.mainRoomId())
                && !replacementIds.contains(logical.mainRoomId())) {
            return false;
        }

        Runnable replaceFloor = () -> {
            structures.put(refreshed.getId(), refreshed);
            removeRooms(currentFloorRoomIds);
            for (Building room : replacements) buildings.put(room.getId(), room);
        };
        if (inBatch) {
            applyBuildingMutation(replaceFloor);
        } else {
            publishBuildingMutation(replaceFloor);
        }
        return true;
    }

    void removeRooms(Collection<Integer> roomIds) {
        roomIds.forEach(buildings::remove);
    }

    BuildingStateSnapshot snapshotBuildingState() {
        return new BuildingStateSnapshot(
                buildings.values().stream().map(Building::copy).toList(),
                structures.values().stream().map(Structure::copy).toList(),
                logicalBuildings.values().stream().map(LogicalBuilding::copy).toList());
    }

    void publishBuildingMutation(Runnable mutation) {
        BuildingStateSnapshot snapshot = snapshotBuildingState();
        try {
            applyBuildingMutation(mutation);
            markDirty();
        } catch (RuntimeException exception) {
            restoreBuildingState(snapshot);
            throw exception;
        }
    }

    private void applyBuildingMutation(Runnable mutation) {
        mutation.run();
        refreshLogicalBuildings();
        calculateDimensions();
    }

    void restoreBuildingState(BuildingStateSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        buildings.clear();
        snapshot.rooms.forEach(room -> buildings.put(room.getId(), room));
        structures.clear();
        snapshot.structures.forEach(structure -> structures.put(structure.getId(), structure));
        logicalBuildings.clear();
        snapshot.logicalBuildings.forEach(logical -> logicalBuildings.put(logical.id(), logical));
        calculateDimensions();
    }

    static final class BuildingStateSnapshot {
        private final List<Building> rooms;
        private final List<Structure> structures;
        private final List<LogicalBuilding> logicalBuildings;

        private BuildingStateSnapshot(List<Building> rooms,
                                      List<Structure> structures,
                                      List<LogicalBuilding> logicalBuildings) {
            this.rooms = List.copyOf(rooms);
            this.structures = List.copyOf(structures);
            this.logicalBuildings = List.copyOf(logicalBuildings);
        }
    }

    List<Structure> getBuildingStructures(int buildingId) {
        return structures.values().stream()
                .filter(structure -> structure.getLogicalBuildingId() == buildingId)
                .sorted(Comparator.comparingInt(Structure::getId))
                .toList();
    }

    public boolean canRemoveFloor(int buildingId, int floorNumber) {
        if (floorNumber == 0) return false;

        List<Structure> members = getBuildingStructures(buildingId);
        if (members.stream().flatMap(structure -> structure.getFloors().stream())
                .noneMatch(floor -> floor.floorNumber() == floorNumber)) {
            return false;
        }

        boolean hasRooms = buildings.values().stream().anyMatch(room ->
                structures.containsKey(room.getStructureId())
                        && structures.get(room.getStructureId()).getLogicalBuildingId() == buildingId
                        && structures.get(room.getStructureId()).getFloor(room.getFloorId())
                        .map(floor -> floor.floorNumber() == floorNumber)
                        .orElse(false));
        if (hasRooms) return false;

        return members.stream()
                .flatMap(member -> member.getFloors().stream())
                .noneMatch(candidate -> floorNumber > 0
                        ? candidate.floorNumber() > floorNumber
                        : candidate.floorNumber() < floorNumber);
    }

    boolean removeFloor(int buildingId, int floorNumber) {
        if (!canRemoveFloor(buildingId, floorNumber)) return false;

        publishBuildingMutation(() -> {
            for (Structure structure : getBuildingStructures(buildingId)) {
                List<Integer> floorIds = structure.getFloors().stream()
                        .filter(floor -> floor.floorNumber() == floorNumber)
                        .map(StructureFloor::id)
                        .toList();
                if (floorIds.isEmpty()) continue;
                if (floorIds.size() == structure.getFloors().size()) {
                    structures.remove(structure.getId());
                } else {
                    floorIds.forEach(structure::removeFloor);
                }
            }
        });
        return true;
    }

    public boolean removeRoom(int roomId) {
        Building room = buildings.get(roomId);
        if (room == null || isMainRoom(room)) return false;
        publishBuildingMutation(() -> buildings.remove(roomId));
        return true;
    }

    public boolean removeExternalBuilding(int buildingId) {
        if (externalBuildings.remove(buildingId) == null) return false;
        calculateDimensions();
        markDirty();
        return true;
    }

    public void removeStructure(int structureId) {
        if (!structures.containsKey(structureId)) return;
        publishBuildingMutation(() -> {
            structures.remove(structureId);
            buildings.values().removeIf(room -> room.getStructureId() == structureId);
        });
    }

    void removeLogicalBuilding(int buildingId) {
        Set<Integer> structureIds = getBuildingStructures(buildingId).stream()
                .map(Structure::getId).collect(Collectors.toSet());
        buildings.values().removeIf(room -> structureIds.contains(room.getStructureId()));
        structureIds.forEach(structures::remove);
        logicalBuildings.remove(buildingId);
    }

    public BuildingType getEffectiveBuildingType(Building building) {
        if (building == null) return new BuildingType();
        if (!building.isFunctionalRoom()) return building.getBuildingType();
        BuildingType resolved = RoomTypeResolver.create(this).presentationType(building);
        return resolved != null ? resolved : building.getBuildingType();
    }

    public Map<Identifier, List<BlockPos>> getEffectiveBlocks(Building building) {
        if (building == null) return Map.of();
        if (!building.isFunctionalRoom()) return building.getBlocks();
        return RoomTypeResolver.create(this).resolve(building).effectivePoi();
    }

    public Set<BlockPos> getEffectiveFloorCells(Building building) {
        if (building == null || !building.isFunctionalRoom()) return Set.of();
        if (!isMainRoom(building) || !isBuildingInheritanceEnabled(building)) {
            return building.getFloorCells();
        }
        int buildingId = getLogicalBuildingId(building.getStructureId());
        if (buildingId < 0) return building.getFloorCells();
        Set<BlockPos> combined = new LinkedHashSet<>(building.getFloorCells());
        getRooms()
                .filter(room -> room.getId() != building.getId() && room.contributesToMain())
                .filter(room -> belongsToLogicalBuilding(room, buildingId))
                .forEach(room -> combined.addAll(room.getFloorCells()));
        return Collections.unmodifiableSet(combined);
    }

    public Stream<Building> getBuildingsOfType(String type) {
        BuildingType definition = BuildingTypes.getInstance().getBuildingType(type);
        if (definition.grouped()) {
            return getExternalBuildings().filter(building -> building.getType().equals(type)).map(Building.class::cast);
        }
        RoomTypeResolver resolver = RoomTypeResolver.create(this);
        return getRooms().filter(room -> {
            BuildingType effective = resolver.effectiveType(room);
            return effective != null && effective.name().equals(type);
        });
    }

    public Optional<Building> getBuildingAt(Vec3i pos) {
        return findPhysicalRoomAt(pos).or(() -> getExternalBuildings()
                .filter(building -> building.containsPos(pos))
                .min(Comparator.comparingInt(Building::getId)));
    }

    Optional<Structure> getExactStructureAt(Vec3i pos) {
        Structure selected = null;
        for (Structure structure : structures.values()) {
            if ((selected == null || structure.getId() < selected.getId()) && structure.containsPos(pos)) {
                selected = structure;
            }
        }
        return Optional.ofNullable(selected);
    }

    boolean hasRegisteredFloorOverlap(Structure candidate) {
        if (candidate == null) return false;
        for (StructureFloor candidateFloor : candidate.getFloors()) {
            if (hasAttachmentFloorOverlap(candidate.getLogicalBuildingId(), candidateFloor)) {
                return true;
            }
        }
        return false;
    }

    boolean hasAttachmentFloorOverlap(int targetBuildingId, StructureFloor candidateFloor) {
        if (candidateFloor == null) return false;
        for (Structure registered : structures.values()) {
            for (StructureFloor registeredFloor : registered.getFloors()) {
                boolean exactCellOverlap = candidateFloor.geometry().cells().stream()
                        .anyMatch(cell -> registeredFloor.geometry().cellAt(cell.feet()).isPresent());
                if (!exactCellOverlap) continue;
                boolean permittedAttachmentTransition = targetBuildingId >= 0
                        && targetBuildingId == registered.getLogicalBuildingId()
                        && !candidateFloor.hasNearbyAnchor(registeredFloor);
                if (!permittedAttachmentTransition) return true;
            }
        }
        return false;
    }

    public void calculateDimensions() {
        List<VillageBuilding> all = new ArrayList<>();
        all.addAll(structures.values());
        getExternalBuildings().forEach(all::add);
        if (all.isEmpty()) all.addAll(buildings.values());
        if (all.isEmpty()) {
            box = new BlockBoxExtended(0, 0, 0, 0, 0, 0);
            return;
        }

        int sx = Integer.MAX_VALUE, sy = Integer.MAX_VALUE, sz = Integer.MAX_VALUE;
        int ex = Integer.MIN_VALUE, ey = Integer.MIN_VALUE, ez = Integer.MIN_VALUE;
        for (VillageBuilding building : all) {
            sx = Math.min(sx, building.getPos0().getX());
            sy = Math.min(sy, building.getPos0().getY());
            sz = Math.min(sz, building.getPos0().getZ());
            ex = Math.max(ex, building.getPos1().getX());
            ey = Math.max(ey, building.getPos1().getY());
            ez = Math.max(ez, building.getPos1().getZ());
        }
        box = new BlockBoxExtended(sx, sy, sz, ex, ey, ez);
    }

    public Vec3i getCenter() {
        return box.getCenter();
    }

    public BlockBoxExtended getBox() {
        return box;
    }

    public List<String> getResidents(int building) {
        return getBuilding(building).map(value -> residentHomes.entrySet().stream()
                .filter(entry -> residentNames.containsKey(entry.getKey()))
                .filter(entry -> {
                    BlockPos homePos = BlockPos.of(entry.getValue());
                    if (value.isFunctionalRoom()) {
                        return findPhysicalRoomAt(homePos).map(room -> room.getId() == value.getId()).orElse(false);
                    }
                    return value.containsPos(homePos);
                }).map(entry -> residentNames.get(entry.getKey())).collect(Collectors.toList())).orElseGet(List::of);
    }

    public float getTaxes() { return taxes; }
    public void setTaxes(float taxes) {
        if (Float.compare(this.taxes, taxes) != 0) {
            this.taxes = taxes;
            markDirty();
        }
    }
    public float getPopulationThreshold() { return populationThreshold; }
    public void setPopulationThreshold(float populationThreshold) {
        if (Float.compare(this.populationThreshold, populationThreshold) != 0) {
            this.populationThreshold = populationThreshold;
            markDirty();
        }
    }
    public float getMarriageThreshold() { return marriageThreshold; }
    public void setMarriageThreshold(float marriageThreshold) {
        if (Float.compare(this.marriageThreshold, marriageThreshold) != 0) {
            this.marriageThreshold = marriageThreshold;
            markDirty();
        }
    }
    public boolean isAutoScan() { return autoScan; }
    public void setAutoScan(boolean autoScan) {
        if (this.autoScan != autoScan) {
            this.autoScan = autoScan;
            markDirty();
        }
    }
    public void toggleAutoScan() { setAutoScan(!isAutoScan()); }
    public String getName() { return name; }
    public void setName(String name) {
        if (!Objects.equals(this.name, name)) {
            this.name = name;
            markDirty();
        }
    }
    public int getId() { return id; }
    public boolean hasSpace() { return getPopulation() < getMaxPopulation(); }
    public int getPopulation() { return residentNames.size(); }
    public Stream<UUID> getResidentsUUIDs() { return residentNames.keySet().stream(); }

    public boolean isPositionValidBed(BlockPos pos) {
        return getBuildingAt(pos).filter(building -> getEffectiveBuildingType(building).noBeds()).isEmpty();
    }

    public List<VillagerEntityMCA> getResidents(ServerLevel world) {
        return getResidentsUUIDs().map(world::getEntity)
                .filter(VillagerEntityMCA.class::isInstance)
                .map(VillagerEntityMCA.class::cast).collect(Collectors.toList());
    }

    public void updateMaxPopulation() {
        if (world == null) return;
        Vec3i dimensions = box.getLength();
        int radius = (int) Math.sqrt(dimensions.getX() * dimensions.getX()
                + dimensions.getY() * dimensions.getY() + dimensions.getZ() * dimensions.getZ());
        beds = (int) world.getPoiManager().findAll(entry -> entry.is(PoiTypes.HOME), this::isPositionValidBed,
                new BlockPos(getCenter().getX(), getCenter().getY(), getCenter().getZ()), radius + BORDER_MARGIN, PoiManager.Occupancy.ANY).count();
    }

    public int getMaxPopulation() {
        if (world != null && world.getGameTime() - lastBedSync > BED_SYNC_TIME) {
            lastBedSync = world.getGameTime();
            updateMaxPopulation();
        }
        return beds;
    }

    public boolean hasStoredResource() { return !storageBuffer.isEmpty(); }

    public boolean hasBuilding(String type) {
        BuildingType definition = BuildingTypes.getInstance().getBuildingType(type);
        if (definition.grouped()) {
            return getExternalBuildings().anyMatch(building -> building.getType().equals(type) && building.isComplete());
        }
        return getBuildingsOfType(type).findAny().isPresent();
    }

    /** Snapshot for a group of requirement checks, with each effective room type resolved once. */
    public Set<String> getPresentBuildingTypes() {
        Set<String> types = new HashSet<>();
        RoomTypeResolver resolver = RoomTypeResolver.create(this);
        getRooms().forEach(room -> {
            BuildingType effective = resolver.effectiveType(room);
            if (effective != null && !effective.grouped()) types.add(effective.name());
        });
        getExternalBuildings().filter(Building::isComplete).forEach(building -> {
            if (building.getBuildingType().grouped()) types.add(building.getType());
        });
        return Set.copyOf(types);
    }

    List<BuildingType> getMatchingRoomTypes(Building candidate) {
        return candidate == null ? List.of() : List.copyOf(candidate.getVisibleMatchingTypes());
    }

    public void tick(ServerLevel world, long time) {
        tickMourning(world, time);
        time += getId();
        boolean taxSeason = time % Config.getInstance().taxSeason == 0;
        boolean update = time % MOVE_IN_COOLDOWN == 0;
        if (taxSeason && hasBuilding("storage")) villageTaxesManager.taxes(world);
        if (time % 24000 == 0) cleanReputation();
        if (update && lastMoveIn + MOVE_IN_COOLDOWN < time && WorldUtils.isChunkLoaded(world, getCenter())) {
            villageGuardsManager.spawnGuards(world);
            villageInnManager.updateInn(world);
            villageMarriageManager.marry(world);
            villageProcreationManager.procreate(world);
        }
    }

    long getNextMourningTime() {
        return nextMourningTime;
    }

    static long calculateNextMourningTime(long now, RandomSource random) {
        return now + Mth.nextInt(random, MIN_MOURNING_INTERVAL, MAX_MOURNING_INTERVAL);
    }

    static long calculateMourningRetryTime(long now) {
        return now + MOURNING_RETRY;
    }

    static int calculateMourningBurstSize(RandomSource random) {
        return Mth.nextInt(random, MIN_MOURNING_BURST_SIZE, MAX_MOURNING_BURST_SIZE);
    }

    static List<BlockPos> selectSafeMourningGraves(List<BlockPos> graves, RandomSource random,
                                                   Predicate<BlockPos> isSafe) {
        List<BlockPos> candidates = new ArrayList<>(graves);
        Util.shuffle(candidates, random);
        List<BlockPos> safeGraves = new ArrayList<>();
        int initialChecks = Math.min(MAX_MOURNING_BURST_SIZE, candidates.size());
        for (int index = 0; index < initialChecks; index++) {
            BlockPos grave = candidates.get(index);
            if (isSafe.test(grave)) {
                safeGraves.add(grave);
            }
        }
        if (safeGraves.isEmpty()) {
            for (int index = initialChecks; index < candidates.size(); index++) {
                BlockPos grave = candidates.get(index);
                if (isSafe.test(grave)) {
                    safeGraves.add(grave);
                    break;
                }
            }
        }
        return safeGraves;
    }

    static boolean isAmbientMourningTime(long dayTime) {
        long timeOfDay = Math.floorMod(dayTime, MINECRAFT_DAY);
        return timeOfDay >= MOURNING_DAY_START && timeOfDay <= MOURNING_DAY_END;
    }

    private void tickMourning(ServerLevel world, long time) {
        if (!Config.getInstance().enableMourning) {
            return;
        }

        if (nextMourningTime == 0L) {
            nextMourningTime = calculateNextMourningTime(time, world.getRandom());
            markDirty();
            return;
        }

        if (time < nextMourningTime || !isAmbientMourningTime(world.getOverworldClockTime())) {
            return;
        }

        MourningBurstResult result = releaseMourningBurst(world, time);
        nextMourningTime = result == MourningBurstResult.DEFERRED
                ? calculateMourningRetryTime(time)
                : calculateNextMourningTime(time, world.getRandom());
        markDirty();
    }

    private MourningBurstResult releaseMourningBurst(ServerLevel world, long time) {
        List<BlockPos> graves = Mourning.getMournableGraves(this, world);
        if (graves.isEmpty()) {
            return MourningBurstResult.NO_GRAVES;
        }

        List<BlockPos> safeGraves = selectSafeMourningGraves(graves, world.getRandom(),
                grave -> Mourning.isSafeToMourn(world, grave));
        if (safeGraves.isEmpty()) {
            return MourningBurstResult.DEFERRED;
        }

        List<VillagerEntityMCA> candidates = getResidents(world).stream()
                .filter(Mourning::canMournAmbiently)
                .collect(Collectors.toCollection(ArrayList::new));
        if (candidates.isEmpty()) {
            return MourningBurstResult.DEFERRED;
        }

        Util.shuffle(candidates, world.getRandom());
        candidates.sort(Comparator.comparingLong(villager -> villager.getBrain()
                .getMemoryInternal(MemoryModuleTypeMCA.LAST_AMBIENT_MOURNING)
                .orElse(Long.MIN_VALUE)));

        int count = Math.min(calculateMourningBurstSize(world.getRandom()), candidates.size());
        for (int index = 0; index < count; index++) {
            VillagerEntityMCA villager = candidates.get(index);
            villager.getBrain().setMemory(MemoryModuleTypeMCA.LAST_AMBIENT_MOURNING, time);
            Mourning.startAmbient(villager, safeGraves.get(index % safeGraves.size()));
        }
        return MourningBurstResult.STARTED;
    }

    private enum MourningBurstResult {
        NO_GRAVES,
        DEFERRED,
        STARTED
    }

    public void onEnter(ServerLevel world) { villageTaxesManager.deliverTaxes(world); }

    public void broadCastMessage(ServerLevel world, String event, VillagerEntityMCA suitor, VillagerEntityMCA mate) {
        world.players().stream().filter(player -> PlayerSaveData.get(player).lastSawVillage(world, getId())
                        || suitor.getVillagerBrain().getMemoriesForPlayer(player).getHearts() > Config.getInstance().heartsToBeConsideredAsFriend
                        || mate.getVillagerBrain().getMemoriesForPlayer(player).getHearts() > Config.getInstance().heartsToBeConsideredAsFriend)
                .forEach(player -> player.sendSystemMessage(Component.translatable(event, suitor.getName(), mate.getName()),
                        !Config.getInstance().showNotificationsAsChat));
    }

    public void broadCastMessage(ServerLevel world, String event, String targetName) {
        world.players().stream().filter(player -> PlayerSaveData.get(player).lastSawVillage(world, getId()))
                .forEach(player -> player.sendSystemMessage(Component.translatable(event, targetName),
                        !Config.getInstance().showNotificationsAsChat));
    }

    public void markDirty() {
        if (world != null) VillageManager.get(world).setDirty();
    }

    public void cleanReputation() {
        Set<UUID> residents = getResidentsUUIDs().collect(Collectors.toSet());
        for (Map<UUID, Integer> map : reputation.values()) {
            map.keySet().removeIf(uuid -> !residents.contains(uuid));
        }
    }

    public void setReputation(Player player, VillagerEntityMCA villager, int rep) {
        reputation.computeIfAbsent(player.getUUID(), ignored -> new HashMap<>()).put(villager.getUUID(), rep);
        markDirty();
    }

    public int getReputation(Player player) {
        return reputation.getOrDefault(player.getUUID(), Collections.emptyMap()).values().stream().mapToInt(Integer::intValue).sum();
    }

    public void pushHearts(Player player, int hearts) {
        List<Memories> memories = new ArrayList<>();
        for (UUID uuid : residentNames.keySet()) {
            if (world.getEntity(uuid) instanceof VillagerEntityMCA villager) {
                memories.add(villager.getVillagerBrain().getMemoriesForPlayer(player));
            }
        }
        if (memories.isEmpty()) return;
        int split = (int) Math.ceil((double) hearts / memories.size());
        memories.forEach(memory -> memory.modHearts(split));
        markDirty();
    }

    public void pushMood(int mood) {
        for (UUID uuid : residentNames.keySet()) {
            if (world.getEntity(uuid) instanceof VillagerEntityMCA villager) {
                villager.getVillagerBrain().modifyMoodValue(mood);
            }
        }
        markDirty();
    }

    public CompoundTag save() {
        CompoundTag tag = saveSharedFields();
        if (!absorbedVillageIds.isEmpty()) {
            tag.putIntArray("absorbedVillageIds", absorbedVillageIds.stream().mapToInt(Integer::intValue).toArray());
        }
        if (world != null && !storageBuffer.isEmpty()) {
            tag.put("pendingTaxes", ItemStack.CODEC.listOf().encodeStart(
                    world.registryAccess().createSerializationContext(NbtOps.INSTANCE), storageBuffer).getOrThrow());
        }
        tag.put("reputation", NbtHelper.fromMap(new CompoundTag(), reputation, UUID::toString,
                value -> NbtHelper.fromMap(new CompoundTag(), value, UUID::toString, IntTag::valueOf)));
        tag.put("buildings", NbtHelper.fromList(buildings.values(), Building::save));
        return tag;
    }

    public CompoundTag saveForClient() {
        CompoundTag tag = saveSharedFields();
        tag.put("buildings", NbtHelper.fromList(buildings.values(), room -> {
            Structure structure = structures.get(room.getStructureId());
            StructureFloor floor = structure == null ? null : structure.getFloor(room.getFloorId()).orElse(null);
            boolean ownsEntireFloor = floor != null
                    && room.getFloorCells().size() == floor.geometry().cells().size();
            return room.saveForClient(ownsEntireFloor);
        }));
        return tag;
    }

    private CompoundTag saveSharedFields() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("id", id);
        tag.putString("name", name);
        tag.putString("chatAIPrompt", chatAIPrompt);
        tag.putFloat("taxesFloat", taxes);
        tag.putInt("beds", beds);
        tag.put("residentNames", NbtHelper.fromMap(new CompoundTag(), residentNames, Object::toString, StringTag::valueOf));
        tag.put("residentHomes", NbtHelper.fromMap(new CompoundTag(), residentHomes, Object::toString, LongTag::valueOf));
        tag.putFloat("populationThresholdFloat", populationThreshold);
        tag.putFloat("marriageThresholdFloat", marriageThreshold);
        tag.putInt("buildingDataVersion", BUILDING_DATA_VERSION);
        tag.put("externalBuildings", NbtHelper.fromList(externalBuildings.values(), Building::save));
        tag.put("structures", NbtHelper.fromList(structures.values(), Structure::save));
        tag.put("logicalBuildings", NbtHelper.fromList(logicalBuildings.values(), LogicalBuilding::save));
        tag.putBoolean("autoScan", autoScan);
        tag.putLong("nextMourningTime", nextMourningTime);
        return tag;
    }

    public void merge(Village village) {
        absorbedVillageIds.add(village.id);
        absorbedVillageIds.addAll(village.absorbedVillageIds);
        buildings.putAll(village.buildings);
        externalBuildings.putAll(village.externalBuildings);
        structures.putAll(village.structures);
        logicalBuildings.putAll(village.logicalBuildings);
        village.residentNames.forEach(residentNames::putIfAbsent);
        village.residentHomes.forEach((resident, home) ->
                ResidentHomeAssignments.claim(residentHomes, resident, home));
        village.reputation.forEach((playerId, map) -> {
            Map<UUID, Integer> target = reputation.computeIfAbsent(playerId, ignored -> new HashMap<>());
            map.forEach(target::putIfAbsent);
        });
        if (!village.storageBuffer.isEmpty()) {
            storageBuffer.addAll(village.storageBuffer);
            village.storageBuffer.clear();
        }
        refreshLogicalBuildings();
        calculateDimensions();
        markDirty();
    }

    public int getStructureCount() {
        return (int) structures.values().stream().mapToInt(Structure::getLogicalBuildingId).distinct().count()
                + (int) externalBuildings.values().stream().filter(Building::isComplete).count();
    }

    Optional<AttachmentTarget> selectAttachmentTarget(
            StructureFloor candidate,
            Collection<StructureConnector.VerticalConnection> connections) {
        return selectAttachmentTarget(candidate, connections, Set.of());
    }

    Optional<AttachmentTarget> selectAttachmentTarget(
            StructureFloor candidate,
            Collection<StructureConnector.VerticalConnection> explicitConnections,
            Set<StructureConnector.VerticalConnection> liveContacts) {
        if (candidate == null) return Optional.empty();
        Set<StructureConnector.VerticalConnection> connections = Set.copyOf(explicitConnections);
        boolean alreadyRegistered = structures.values().stream()
                .flatMap(structure -> structure.getFloors().stream())
                .anyMatch(floor -> floor.geometry().sameCellPositions(candidate.geometry()));
        if (alreadyRegistered) return Optional.empty();
        if (hasUnprovenAttachmentOverlap(candidate, connections, liveContacts)) return Optional.empty();

        Map<Integer, AttachmentTarget> nearestByBuilding = new HashMap<>();
        if (!connections.isEmpty()) {
            for (StructureConnector.VerticalConnection connection : connections) {
                Structure structure = connection.structure();
                StructureFloor floor = connection.floor();
                addAttachmentTarget(nearestByBuilding, structure, floor,
                        Math.max(0, candidate.verticalGapTo(floor)));
            }
        } else {
            for (Structure structure : structures.values()) {
                for (StructureFloor floor : structure.getFloors()) {
                    if (candidate.geometry().footprintIntersectionArea(floor.geometry()) == 0) continue;
                    int gap = candidate.attachmentGapTo(floor);
                    if (!liveContacts.contains(new StructureConnector.VerticalConnection(structure, floor))
                            && !hasDirectVerticalAttachmentEvidence(candidate, floor)) continue;
                    addAttachmentTarget(nearestByBuilding, structure, floor, gap);
                }
            }
        }

        AttachmentTarget nearest = nearestByBuilding.values().stream()
                .min(ATTACHMENT_TARGET_ORDER).orElse(null);
        if (nearest == null) return Optional.empty();
        return nearestByBuilding.values().stream()
                .anyMatch(target -> target.buildingId() != nearest.buildingId()
                        && target.gap() == nearest.gap())
                ? Optional.empty() : Optional.of(nearest);
    }

    /**
     * External Floors may attach without a connector only when overlapping exact columns prove that the
     * two vertical structures physically meet. Canonical cell intervals may either meet directly, or the
     * lower cell's first ceiling block may touch the upper cell's supporting block.
     */
    private static boolean hasDirectVerticalAttachmentEvidence(StructureFloor first, StructureFloor second) {
        for (FloorGeometry.Cell firstCell : first.geometry().cells()) {
            for (FloorGeometry.Cell secondCell : second.geometry()
                    .cellsAtColumn(firstCell.feet().getX(), firstCell.feet().getZ())) {
                if (verticalIntervalsMeet(firstCell, secondCell)
                        || structuralShellsTouch(firstCell, secondCell)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean verticalIntervalsMeet(FloorGeometry.Cell first, FloorGeometry.Cell second) {
        return first.ceilingY() == second.feet().getY()
                || second.ceilingY() == first.feet().getY();
    }

    private static boolean structuralShellsTouch(FloorGeometry.Cell first, FloorGeometry.Cell second) {
        FloorGeometry.Cell lower = first.feet().getY() <= second.feet().getY() ? first : second;
        FloorGeometry.Cell upper = lower == first ? second : first;
        int lowerCeilingBlockY = lower.ceilingY();
        int upperSupportBlockY = upper.feet().getY() - 1;
        return lowerCeilingBlockY + 1 == upperSupportBlockY;
    }

    private void addAttachmentTarget(Map<Integer, AttachmentTarget> nearestByBuilding,
                                     Structure structure,
                                     StructureFloor floor,
                                     int gap) {
        if (structures.get(structure.getId()) != structure) return;
        if (gap < 0) return;
        AttachmentTarget target = new AttachmentTarget(
                structure.getLogicalBuildingId(), structure.getId(), floor.id(), gap);
        nearestByBuilding.merge(target.buildingId(), target,
                (first, second) -> ATTACHMENT_TARGET_ORDER.compare(first, second) <= 0 ? first : second);
    }

    private boolean hasUnprovenAttachmentOverlap(
            StructureFloor candidate,
            Set<StructureConnector.VerticalConnection> connections,
            Set<StructureConnector.VerticalConnection> liveContacts) {
        Set<Integer> provenBuildingIds = connections.stream()
                .map(connection -> connection.structure().getLogicalBuildingId())
                .collect(Collectors.toSet());
        for (Structure structure : structures.values()) {
            for (StructureFloor floor : structure.getFloors()) {
                if (!candidate.overlapsFootprint(floor) || candidate.verticalGapTo(floor) >= 0) continue;
                boolean directlyProven = connections.contains(
                        new StructureConnector.VerticalConnection(structure, floor));
                boolean belongsToProvenBuilding = provenBuildingIds.size() == 1
                        && provenBuildingIds.contains(structure.getLogicalBuildingId())
                        && !candidate.hasNearbyAnchor(floor);
                if (!directlyProven && !belongsToProvenBuilding
                        && !(connections.isEmpty()
                        && liveContacts.contains(new StructureConnector.VerticalConnection(structure, floor)))) {
                    return true;
                }
            }
        }
        return false;
    }

    Optional<Structure> getInteractionStructureAt(BlockPos pos) {
        return resolveInteractionPosition(pos).map(ResolvedInteraction::structure);
    }

    /** Server-thread view of authoritative assignments; callers validate live bed state. */
    public void forEachResidentHome(BiConsumer<? super UUID, ? super BlockPos> consumer) {
        residentHomes.forEach((owner, position) -> consumer.accept(owner, BlockPos.of(position)));
    }

    Optional<ResolvedInteraction> resolveInteractionPosition(BlockPos pos) {
        return resolveInteractionPosition(world, pos);
    }

    Optional<ResolvedInteraction> resolveInteractionPosition(Level level, BlockPos pos) {
        Map<Integer, List<Building>> roomsByStructure = getRooms()
                .collect(Collectors.groupingBy(Building::getStructureId));
        BlockState state = level == null || (level instanceof ServerLevel sl && !sl.hasChunk(pos.getX() >> 4, pos.getZ() >> 4))
                ? null : level.getBlockState(pos);
        if (state != null && state.getBlock() instanceof TrapDoorBlock) {
            Direction ownerSide = StructureConnector.ownerSide(state);
            List<BlockPos> connectorColumn = StructureConnector.verticalColumn(level, pos);
            List<ResolvedInteraction> above = verticalSideInteractions(pos.above(), connectorColumn, roomsByStructure);
            List<ResolvedInteraction> below = verticalSideInteractions(pos.below(), connectorColumn, roomsByStructure);
            boolean sharedBoundary = above.stream().anyMatch(first -> below.stream().anyMatch(second ->
                    first.structure().getId() != second.structure().getId()
                            || first.position().floor().id() != second.position().floor().id()));
            if (!connectorColumn.isEmpty() || sharedBoundary) {
                return uniqueRegisteredRoom(ownerSide == Direction.UP ? above : below);
            }
        }
        if (state != null && FloorConnector.Type.fromBlockState(state) == FloorConnector.Type.LADDER) {
            List<ResolvedInteraction> candidates = verticalSideInteractions(
                    pos, StructureConnector.verticalColumn(level, pos), roomsByStructure);
            Optional<ResolvedInteraction> resolved = uniqueRegisteredRoom(candidates);
            if (resolved.isPresent()) return resolved;
        }
        if (level == null) {
            PersistedTrapdoor persistedTrapdoor = persistedTrapdoor(pos);
            if (persistedTrapdoor.present()) {
                List<BlockPos> connectorColumn = List.of(pos);
                List<ResolvedInteraction> above = verticalSideInteractions(pos.above(), connectorColumn, roomsByStructure);
                List<ResolvedInteraction> below = verticalSideInteractions(pos.below(), connectorColumn, roomsByStructure);
                if (persistedTrapdoor.ownerSide() != null) {
                    return uniqueRegisteredRoom(persistedTrapdoor.ownerSide() == Direction.UP ? above : below);
                }
                List<ResolvedInteraction> candidates = Stream.concat(above.stream(), below.stream()).toList();
                Optional<ResolvedInteraction> unique = uniqueRegisteredRoom(candidates);
                if (unique.isPresent() || candidates.size() > 1) return unique;
            }
        }
        return structures.values().stream()
                .map(structure -> new ResolvedInteraction(structure,
                        structure.resolveInteractionPosition(pos,
                                roomsByStructure.getOrDefault(structure.getId(), List.of())).orElse(null)))
                .filter(resolved -> resolved.position() != null)
                .min(Comparator
                        .comparing((ResolvedInteraction resolved) -> resolved.position().room() == null)
                        .thenComparingInt(resolved -> resolved.structure().getId()));
    }

    private PersistedTrapdoor persistedTrapdoor(BlockPos pos) {
        List<FloorConnector.Marker> markers = structures.values().stream()
                .flatMap(structure -> structure.getFloors().stream())
                .flatMap(floor -> floor.connectors().stream())
                .filter(marker -> marker.type() == FloorConnector.Type.TRAPDOOR && marker.pos().equals(pos))
                .toList();
        if (markers.isEmpty()) return new PersistedTrapdoor(false, null);
        List<Direction> ownerSides = markers.stream()
                .map(FloorConnector.Marker::ownerSide)
                .filter(Objects::nonNull)
                .distinct()
                .limit(2)
                .toList();
        return new PersistedTrapdoor(true, ownerSides.size() == 1 ? ownerSides.getFirst() : null);
    }

    private record PersistedTrapdoor(boolean present, Direction ownerSide) {
    }

    private List<ResolvedInteraction> verticalSideInteractions(BlockPos pos, List<BlockPos> connectorColumn,
                                                               Map<Integer, List<Building>> roomsByStructure) {
        return structures.values().stream()
                .map(structure -> new ResolvedInteraction(structure,
                        structure.resolveVerticalSide(pos, connectorColumn,
                                roomsByStructure.getOrDefault(structure.getId(), List.of())).orElse(null)))
                .filter(resolved -> resolved.position() != null)
                .toList();
    }

    private static Optional<ResolvedInteraction> uniqueRegisteredRoom(List<ResolvedInteraction> candidates) {
        ResolvedInteraction owner = null;
        for (ResolvedInteraction candidate : candidates) {
            Building room = candidate.position().room();
            if (room == null) continue;
            if (owner != null && owner.position().room().getId() != room.getId()) return Optional.empty();
            if (owner == null) owner = candidate;
        }
        return Optional.ofNullable(owner);
    }

    public Optional<Building> getMainRoom(Structure structure) {
        if (structure == null) return Optional.empty();
        LogicalBuilding logical = logicalBuildings.get(structure.getLogicalBuildingId());
        if (logical == null || logical.mainRoomId() < 0) return Optional.empty();
        Building room = buildings.get(logical.mainRoomId());
        return room != null && room.isFunctionalRoom() ? Optional.of(room) : Optional.empty();
    }

    public Optional<Building> findPhysicalRoomAt(Vec3i pos) {
        Optional<Structure> structure = getExactStructureAt(pos);
        if (structure.isEmpty()) return Optional.empty();
        Structure.FloorCell resolved = structure.get().resolvePhysicalFloorCell(pos).orElse(null);
        if (resolved == null) return Optional.empty();
        return getRooms().filter(room -> room.getStructureId() == structure.get().getId())
                .filter(room -> room.getFloorId() == resolved.floor().id())
                .filter(room -> room.ownsFloorCell(resolved.cell().feet()))
                .min(Comparator.comparingInt(Building::getId));
    }

    public Optional<Building> findInteractionRoomAt(BlockPos pos) {
        Optional<Building> resolved = resolveInteractionPosition(pos)
                .map(ResolvedInteraction::position)
                .map(Structure.InteractionPosition::room);
        if (world != null && world.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)
                && world.getBlockState(pos).getBlock() instanceof TrapDoorBlock) {
            return resolved;
        }
        return resolved.or(() -> findPhysicalRoomAt(pos));
    }

    public record ClientPositionTarget(Optional<Building> room, int structureId, int floorId) {
        public static final ClientPositionTarget NONE = new ClientPositionTarget(Optional.empty(), -1, -1);
    }

    /** O(1) persisted-only lookup for Blueprint UI; never scans world blocks. */
    public ClientPositionTarget resolveClientTarget(BlockPos pos) {
        if (pos == null) return ClientPositionTarget.NONE;
        ResolvedInteraction resolved = resolveInteractionPosition(null, pos).orElse(null);
        if (resolved != null) {
            return new ClientPositionTarget(
                    Optional.ofNullable(resolved.position().room()),
                    resolved.structure().getId(),
                    resolved.position().floor().id());
        }
        Building physical = findPhysicalRoomAt(pos).orElse(null);
        if (physical != null) {
            return new ClientPositionTarget(
                    Optional.of(physical), physical.getStructureId(), physical.getFloorId());
        }
        return ClientPositionTarget.NONE;
    }

    record ResolvedInteraction(Structure structure, Structure.InteractionPosition position) {
    }

    public boolean isMainRoom(Building room) {
        if (room == null || !room.isFunctionalRoom()) return false;
        Structure structure = getStructure(room.getStructureId()).orElse(null);
        return structure != null && getMainRoom(structure)
                .map(main -> main.getId() == room.getId()).orElse(false);
    }

    public boolean setMainRoom(Building room) {
        Structure structure = getStructureFor(room).orElse(null);
        if (structure == null) return false;
        LogicalBuilding logical = logicalBuildings.get(structure.getLogicalBuildingId());
        if (logical == null || logical.mainRoomId() == room.getId()
                || !belongsToLogicalBuilding(room, logical.id())) return false;
        int groundNumber = structure.getFloor(room.getFloorId()).orElseThrow().floorNumber();
        publishBuildingMutation(() -> {
            logical.setMainRoomId(room.getId());
            for (Structure member : getBuildingStructures(logical.id())) {
                for (StructureFloor floor : member.getFloors()) {
                    member.setFloorNumber(floor.id(), Math.subtractExact(floor.floorNumber(), groundNumber));
                }
            }
        });
        return true;
    }

    public boolean setBuildingInheritanceEnabled(Building room, boolean enabled) {
        Structure structure = getStructureFor(room).orElse(null);
        if (structure == null) return false;
        LogicalBuilding logical = logicalBuildings.get(structure.getLogicalBuildingId());
        if (logical == null || logical.inheritanceEnabled() == enabled) return false;
        publishBuildingMutation(() -> logical.setInheritanceEnabled(enabled));
        return true;
    }

    public boolean setRoomContributesToMain(Building room, boolean contributes) {
        if (room == null || !buildings.containsKey(room.getId())
                || room.contributesToMain() == contributes) return false;
        publishBuildingMutation(() -> room.setContributesToMain(contributes));
        return true;
    }

    void setRoomType(Building room, String type, boolean forced) {
        publishBuildingMutation(() -> {
            room.setType(type);
            room.setTypeForced(forced);
        });
    }

    InheritanceChange updateRoomInheritance(Building room, boolean enabled, String forcedType) {
        if (room == null || !room.isFunctionalRoom() || buildings.get(room.getId()) != room) {
            return InheritanceChange.completed(Building.validationResult.NOT_IN_BUILDING);
        }
        boolean mainRoom = isMainRoom(room);
        boolean currentEnabled = mainRoom
                ? isBuildingInheritanceEnabled(room)
                : room.contributesToMain();
        if (currentEnabled == enabled && forcedType == null) {
            return InheritanceChange.completed(Building.validationResult.SUCCESS);
        }
        List<String> matchingTypes = enabled ? List.of() : getMatchingRoomTypes(room).stream()
                .map(BuildingType::name)
                .toList();
        if (forcedType != null && !RoomTypeResolver.matchesTypeChoice(matchingTypes, forcedType)) {
            return InheritanceChange.completed(Building.validationResult.INVALID_TYPE);
        }
        if (currentEnabled == enabled) return InheritanceChange.completed(Building.validationResult.SUCCESS);
        if (!enabled && forcedType == null && RoomTypeResolver.requiresTypeChoice(matchingTypes)) {
            return new InheritanceChange(Building.validationResult.INVALID_TYPE, matchingTypes);
        }


        LogicalBuilding logical = mainRoom
                ? getStructureFor(room).map(Structure::getLogicalBuildingId).map(logicalBuildings::get).orElse(null)
                : null;
        if (mainRoom && logical == null) return InheritanceChange.completed(Building.validationResult.OVERLAP);
        String automaticType = null;
        if (!enabled && forcedType == null) {
            automaticType = matchingTypes.isEmpty()
                    ? RoomTypeResolver.create(this).defaultDirectType(room)
                    : matchingTypes.getFirst();
        }
        String nextType = forcedType != null ? forcedType : automaticType;

        publishBuildingMutation(() -> {
            if (logical != null) logical.setInheritanceEnabled(enabled);
            else room.setContributesToMain(enabled);
            if (!enabled) {
                room.setType(nextType);
                room.setTypeForced(forcedType != null);
            }
        });
        return InheritanceChange.completed(Building.validationResult.SUCCESS);
    }

    record InheritanceChange(Building.validationResult result, List<String> choices) {
        InheritanceChange {
            choices = List.copyOf(choices);
        }

        static InheritanceChange completed(Building.validationResult result) {
            return new InheritanceChange(result, List.of());
        }
    }

    public boolean isBuildingInheritanceEnabled(Building room) {
        Structure structure = getStructureFor(room).orElse(null);
        if (structure == null) return false;
        return getLogicalBuilding(structure.getLogicalBuildingId())
                .map(LogicalBuilding::inheritanceEnabled).orElse(false);
    }

    private boolean reconcileLoadedBuildingData() {
        int loadedStructures = structures.size();
        int loadedLogicalBuildings = logicalBuildings.size();
        refreshLogicalBuildings();
        List<Integer> orphanedStructures = structures.values().stream()
                .filter(structure -> !logicalBuildings.containsKey(structure.getLogicalBuildingId()))
                .map(Structure::getId)
                .toList();
        for (int structureId : orphanedStructures) {
            MCA.LOGGER.warn("Removing orphaned structure {} in village {}", structureId, id);
            structures.remove(structureId);
            buildings.values().removeIf(room -> room.getStructureId() == structureId);
        }
        if (!orphanedStructures.isEmpty()) {
            refreshLogicalBuildings();
        }
        return structures.size() < loadedStructures || logicalBuildings.size() < loadedLogicalBuildings;
    }

    void refreshLogicalBuildings() {
        logicalBuildings.keySet().stream().toList().forEach(this::reconcileLogicalBuilding);
    }

    private void reconcileLogicalBuilding(int buildingId) {
        List<Structure> members = getBuildingStructures(buildingId);
        if (members.isEmpty()) {
            logicalBuildings.remove(buildingId);
            return;
        }
        LogicalBuilding logical = logicalBuildings.get(buildingId);
        if (logical == null) return;

        if (!validMainRoom(logical)) logical.setMainRoomId(lowestRoomId(buildingId));
        if (logical.mainRoomId() < 0) {
            removeLogicalBuilding(buildingId);
        }
    }

    private boolean validMainRoom(LogicalBuilding logical) {
        if (logical.mainRoomId() < 0) return lowestRoomId(logical.id()) < 0;
        return belongsToLogicalBuilding(buildings.get(logical.mainRoomId()), logical.id());
    }

    private boolean belongsToLogicalBuilding(Building room, int buildingId) {
        Structure structure = room == null ? null : structures.get(room.getStructureId());
        return structure != null && structure.getLogicalBuildingId() == buildingId
                && structure.getFloor(room.getFloorId()).isPresent();
    }

    private int lowestRoomId(int buildingId) {
        return buildings.values().stream()
                .filter(Building::isFunctionalRoom)
                .filter(room -> belongsToLogicalBuilding(room, buildingId))
                .mapToInt(Building::getId).min().orElse(-1);
    }

    private void validateBuildingData() {
        for (Structure structure : structures.values()) {
            if (!logicalBuildings.containsKey(structure.getLogicalBuildingId())) {
                throw new IllegalArgumentException("Structure " + structure.getId()
                        + " references missing logical building " + structure.getLogicalBuildingId());
            }
        }
        for (Building room : buildings.values()) {
            Structure structure = structures.get(room.getStructureId());
            StructureFloor floor = structure == null ? null : structure.getFloor(room.getFloorId()).orElse(null);
            if (!room.isFunctionalRoom() || floor == null || !floorContainsRoomCells(floor, room)) {
                throw new IllegalArgumentException("Room " + room.getId() + " references missing Structure/Floor");
            }
        }
        for (LogicalBuilding logical : logicalBuildings.values()) {
            if (!validMainRoom(logical)) {
                throw new IllegalArgumentException("Logical building " + logical.id()
                        + " has invalid Main Room " + logical.mainRoomId());
            }
            if (groundFloor(logical).isEmpty()) {
                throw new IllegalArgumentException("Logical building " + logical.id()
                        + " cannot derive Ground Floor from Main Room " + logical.mainRoomId());
            }
        }
    }

    public boolean updateResident(VillagerEntityMCA e) {
        return updateResident(e, false);
    }

    public void updateResidentAfterClaim(VillagerEntityMCA e) {
        updateResident(e, true);
    }

    private boolean updateResident(VillagerEntityMCA e, boolean authoritativeHomeClaim) {
        UUID resident = e.getUUID();
        String residentName = e.getName().getString();
        String previousName = residentNames.put(resident, residentName);
        Long previousHome = residentHomes.get(resident);

        Optional<GlobalPos> home = e.getResidency().getHome();
        boolean accepted = true;
        if (home.isPresent() && home.get().dimension().equals(world.dimension())) {
            long homePosition = home.get().pos().asLong();
            if (authoritativeHomeClaim) {
                recordHomeClaim(resident, home.get());
            } else if (!ResidentHomeAssignments.claim(residentHomes, resident, homePosition)) {
                accepted = false;
                // Reconciliation rejects this memory. Retire its old index entry,
                // not its anonymous POI ticket, which might have a new claimant.
                residentHomes.remove(resident);
            }
        } else {
            residentHomes.remove(resident);
        }

        if (!Objects.equals(previousName, residentName) || !Objects.equals(previousHome, residentHomes.get(resident))) {
            markDirty();
        }
        return accepted;
    }

    public void clearGuestHomeClaim(UUID guest) {
        if (!residentNames.containsKey(guest) && residentHomes.remove(guest) != null) {
            markDirty();
        }
    }

    /** Records a successful POI claim without changing village membership. */
    public void recordHomeClaim(UUID claimant, GlobalPos home) {
        long homePosition = home.pos().asLong();
        // A replaced bed has a fresh POI ticket. Retire the previous loaded owner's
        // derived state before the new claimant can sleep, without releasing its ticket.
        for (Map.Entry<UUID, Long> assignment : residentHomes.entrySet()) {
            if (!assignment.getKey().equals(claimant) && assignment.getValue() == homePosition) {
                if (world.getEntity(assignment.getKey()) instanceof VillagerEntityMCA displaced) {
                    displaced.getResidency().invalidateHome(home);
                }
                markDirty();
            }
        }
        if (!ownsResidentHome(claimant, home.pos())) {
            markDirty();
        }
        ResidentHomeAssignments.claimAuthoritatively(residentHomes, claimant, homePosition);
    }

    public boolean isResidentHomeCurrent(VillagerEntityMCA resident) {
        Optional<GlobalPos> home = resident.getResidency().getHome();
        if (home.isEmpty()) {
            return !residentHomes.containsKey(resident.getUUID());
        }
        GlobalPos currentHome = home.get();
        return currentHome.dimension() == world.dimension()
                && ownsResidentHome(resident.getUUID(), currentHome.pos());
    }

    public boolean ownsResidentHome(UUID resident, BlockPos position) {
        return Objects.equals(residentHomes.get(resident), position.asLong());
    }

    public boolean hasResidentHomeAssignment(BlockPos position) {
        return residentHomes.containsValue(position.asLong());
    }

    boolean repairDuplicateResidentHomes() {
        return ResidentHomeAssignments.deduplicate(residentHomes) > 0;
    }

    private static boolean floorContainsRoomCells(StructureFloor floor, Building room) {
        return !room.getFloorCells().isEmpty()
                && room.getFloorCells().stream().allMatch(cell -> floor.geometry().cellAt(cell).isPresent());
    }

    private static boolean roomReferencesStructure(Structure structure, Building room) {
        if (structure == null || room == null || !room.isFunctionalRoom() || room.getId() < 0
                || room.getStructureId() != structure.getId()) {
            return false;
        }
        StructureFloor floor = structure.getFloor(room.getFloorId()).orElse(null);
        return floor != null && floorContainsRoomCells(floor, room);
    }

    record AttachmentTarget(int buildingId, int structureId, int floorId, int gap) {
    }

    public enum RoomScanMode {
        ADD_BUILDING, ADD_ROOM, UPDATE_ROOM, ADD_ATTACHMENT;

        public boolean isAttachment() {
            return this == ADD_ATTACHMENT;
        }
    }

    private Optional<StructureFloor> groundFloor(LogicalBuilding logical) {
        if (logical == null || logical.mainRoomId() < 0) return Optional.empty();
        Building main = buildings.get(logical.mainRoomId());
        if (!belongsToLogicalBuilding(main, logical.id())) return Optional.empty();
        Structure structure = structures.get(main.getStructureId());
        return structure.getFloor(main.getFloorId());
    }

    public boolean isVillage() {
        return getStructureCount() >= Config.getInstance().minimumBuildingsToBeConsideredAVillage;
    }

    public Map<UUID, String> getResidentNames() { return residentNames; }
    public void removeResident(VillagerEntityMCA villager) { removeResident(villager.getUUID()); }

    public void removeResident(UUID uuid) {
        residentNames.remove(uuid);
        residentHomes.remove(uuid);
        cleanReputation();
        markDirty();
    }

    public VillageGuardsManager getVillageGuardsManager() { return villageGuardsManager; }

    Set<Integer> absorbedVillageIds() {
        return Collections.unmodifiableSet(absorbedVillageIds);
    }

    /** The archive set only grows while this village ID remains active. */
    public int journalRevision() {
        return absorbedVillageIds.size();
    }

    public Optional<CivilRegistryManager> getCivilRegistry() {
        return world != null ? Optional.of(CivilRegistryManager.get(world, this)) : Optional.empty();
    }
}
