package net.conczin.mca.server.world.data;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.advancement.criterion.CriterionMCA;
import net.conczin.mca.resources.BuildingTypes;
import net.conczin.mca.resources.data.BuildingType;
import net.conczin.mca.server.ReaperSpawner;
import net.conczin.mca.server.SpawnQueue;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class VillageManager extends SavedData implements Iterable<Village> {
    private final Map<Integer, Village> villages = new HashMap<>();

    public final Set<BlockPos> cache = ConcurrentHashMap.newKeySet();

    private final List<BlockPos> buildingQueue = new LinkedList<>();

    private int lastBuildingId;
    private int lastVillageId;

    private final ServerLevel world;

    private final ReaperSpawner reapers;

    private int buildingCooldown = 21;

    public static VillageManager get(ServerLevel world) {
        return WorldUtils.loadData(world, nbt -> new VillageManager(world, nbt), VillageManager::new, "mca_villages");
    }

    VillageManager(ServerLevel world) {
        this.world = world;
        reapers = new ReaperSpawner(this);
    }

    VillageManager(ServerLevel world, CompoundTag nbt) {
        this.world = world;
        lastBuildingId = nbt.getInt("lastBuildingId");
        lastVillageId = nbt.getInt("lastVillageId");
        reapers = nbt.contains("reapers", Tag.TAG_COMPOUND) ? new ReaperSpawner(this, nbt.getCompound("reapers")) : new ReaperSpawner(this);

        ListTag villageList = nbt.getList("villages", Tag.TAG_COMPOUND);
        for (int i = 0; i < villageList.size(); i++) {
            Village village = new Village(villageList.getCompound(i), world);
            if (village.getBuildings().isEmpty()) {
                MCA.LOGGER.warn("Empty village detected (" + village.getName() + "), removing...");
                setDirty();
            } else {
                villages.put(village.getId(), village);
            }
        }
    }

    public ReaperSpawner getReaperSpawner() {
        return reapers;
    }

    public Optional<Village> getOrEmpty(int id) {
        return Optional.ofNullable(villages.get(id));
    }

    public boolean removeVillage(int id) {
        if (villages.remove(id) != null) {
            cache.clear();
            return true;
        }
        return false;
    }

    @Override
    public Iterator<Village> iterator() {
        return villages.values().iterator();
    }

    public Stream<Village> findVillages(Predicate<Village> predicate) {
        return villages.values().stream().filter(predicate);
    }

    public Optional<Village> findNearestVillage(Entity entity) {
        BlockPos p = entity.blockPosition();
        return findVillages(v -> v.isWithinBorder(entity)).min((a, b) -> (int)(a.getCenter().distSqr(p) - b.getCenter().distSqr(p)));
    }

    public Optional<Village> findNearestVillage(BlockPos p, int margin) {
        return findVillages(v -> v.isWithinBorder(p, margin)).min((a, b) -> (int)(a.getCenter().distSqr(p) - b.getCenter().distSqr(p)));
    }

    public boolean isWithinHorizontalBoundaries(BlockPos p) {
        return villages.values().stream().anyMatch(v -> v.getBox().expand(0, 1000, 0).isInside(p));
    }

    @Override
    public CompoundTag save(CompoundTag nbt) {
        nbt.putInt("lastBuildingId", lastBuildingId);
        nbt.putInt("lastVillageId", lastVillageId);
        nbt.put("villages", NbtHelper.fromList(villages.values(), Village::save));
        nbt.put("reapers", reapers.writeNbt());
        return nbt;
    }

    /**
     * Updates all the villages in the world.
     */
    public void tick() {
        //keep track of where player are currently
        if (world.getDayTime() % 100 == 0) {
            world.players().forEach(player ->
                    PlayerSaveData.get(player).updateLastSeenVillage(this, player)
            );
        }

        //send bounty hunters
        int bountyHunterInterval = Config.getInstance().bountyHunterInterval;
        if (bountyHunterInterval > 0
                && world.getDayTime() % Math.max(1, bountyHunterInterval / 10) == 0
                && world.getDifficulty() != Difficulty.PEACEFUL) {
            world.players().forEach(player -> {
                if (world.random.nextInt(10) == 0 && !isWithinHorizontalBoundaries(player.blockPosition()) && !player.isCreative()) {
                    villages.values().stream()
                            .filter(v -> v.getPopulation() >= 3)
                            .filter(v -> v.getReputation(player) < Config.getInstance().bountyHunterHearts)
                            .min(Comparator.comparingInt(v -> v.getReputation(player)))
                            .ifPresent(buildings -> startBountyHunterWave(player, buildings));
                }
            });
        }

        long time = world.getGameTime();

        for (Village v : this) {
            v.tick(world, time);
        }

        //process a single building
        if (time % buildingCooldown == 0 && !buildingQueue.isEmpty()) {
            processBuilding(buildingQueue.remove(0));
        }

        reapers.tick(world);
        SpawnQueue.getInstance().tick();
    }

    private void startBountyHunterWave(ServerPlayer player, Village sender) {
        int count = Math.min(30, -sender.getReputation(player) / 100 + 2);

        if (sender.getPopulation() == 0) {
            //the village has been wiped out, lets send one last wave
            sender.cleanReputation();

            count *= 2;
        } else {
            //slightly increase your reputation
            sender.pushHearts(player, count * 50);
        }

        //trigger advancement
        CriterionMCA.GENERIC_EVENT_CRITERION.trigger(player, "bounty_hunter");

        //spawn the bois
        for (int c = 0; c < count; c++) {
            if (world.random.nextBoolean()) {
                spawnBountyHunter(EntityType.PILLAGER, player);
            } else {
                spawnBountyHunter(EntityType.VINDICATOR, player);
            }
        }

        //warn the player
        player.displayClientMessage(Component.translatable(sender.getPopulation() == 0 ? "events.bountyHuntersFinal" : "events.bountyHunters", sender.getName()).withStyle(ChatFormatting.RED), false);

        //civil entry
        sender.getCivilRegistry().ifPresent(r -> r.addText(Component.translatable("civil_registry.bounty_hunters", player.getName())));
    }

    private <T extends AbstractIllager> void spawnBountyHunter(EntityType<T> t, ServerPlayer player) {
        AbstractIllager pillager = t.create(world);
        if (pillager != null) {
            for (int attempt = 0; attempt < 32; attempt++) {
                float f = this.world.random.nextFloat() * 6.2831855F;
                int x = (int)(player.getX() + Mth.cos(f) * 32.0f);
                int z = (int)(player.getZ() + Mth.sin(f) * 32.0f);
                int y = world.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                BlockPos pos = new BlockPos(x, y, z);
                if (NaturalSpawner.isSpawnPositionOk(SpawnPlacements.Type.ON_GROUND, world, pos, t)) {
                    pillager.setPos(x, y, z);
                    pillager.setTarget(player);
                    WorldUtils.spawnEntity(world, pillager, MobSpawnType.EVENT);
                    break;
                }
            }
        }
    }

    //adds a potential block to the processing queue
    public void reportBuilding(BlockPos pos) {
        //mark in cache
        cache.add(pos);

        buildingQueue.add(pos);
    }

    public Building.validationResult processBuilding(BlockPos pos) {
        return processBuilding(pos, false, true);
    }

    //checks weather the given block contains a grouped building block, e.g., a town bell or gravestone
    private BuildingType getGroupedBuildingType(BlockPos pos) {
        Block block = world.getBlockState(pos).getBlock();
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
        for (BuildingType bt : BuildingTypes.getInstance()) {
            if (bt.grouped() && bt.matchesBlock(blockId)) {
                return bt;
            }
        }
        return null;
    }

    //returns the scan-source blocks of all buildings, used to check for overlaps
    public Set<BlockPos> getBlockedSet(Village village) {
        return village.getBuildings().values().stream()
                .filter(b -> !b.getBuildingType().grouped())
                .map(Building::getSourceBlock)
                .collect(Collectors.toSet());
    }

    /**
     * Resolves the village context, occupied scan sources and any existing non-grouped
     * building that contains the supplied position. This is shared by the preview and
     * commit paths so both operate on the same overlap information.
     */
    public BuildingBlockedResult getBlockedResult(BlockPos pos) {
        Optional<Village> optionalVillage = findNearestVillage(pos, Village.MERGE_MARGIN);
        Set<BlockPos> blocked = new HashSet<>();
        Building existingBuilding = null;
        if (optionalVillage.isPresent()) {
            Village village = optionalVillage.get();
            blocked = getBlockedSet(village);
            for (Building building : village.getBuildings().values()) {
                if (building.containsPos(pos) && !building.getBuildingType().grouped()) {
                    existingBuilding = building;
                    break;
                }
            }
        }
        return new BuildingBlockedResult(blocked, existingBuilding, optionalVillage.orElse(null));
    }

    /**
     * Scans a potential building without mutating village data. The result can be sent
     * to the client when more than one visible building type matches and committed after
     * the player chooses a type.
     */
    public BuildingScanResult analyzeBuilding(BlockPos pos, boolean strictScan) {
        BuildingBlockedResult blockResult = getBlockedResult(pos);
        Building building = new Building(pos, strictScan);
        Building.validationResult result = building.validateBuilding(world, blockResult.blocked());
        List<String> matchingTypes = new ArrayList<>();
        if (result == Building.validationResult.SUCCESS) {
            building.getVisibleMatchingTypes().forEach(type -> matchingTypes.add(type.name()));
        }
        return new BuildingScanResult(
                result,
                building.getSourceBlock(),
                building.isStrictScan(),
                building,
                matchingTypes,
                blockResult.village()
        );
    }

    public Building.validationResult commitBuilding(BuildingScanResult scan, String forcedType) {
        if (scan.result() != Building.validationResult.SUCCESS) {
            return scan.result();
        }
        if (forcedType != null && !scan.matchesType(forcedType)) {
            return Building.validationResult.INVALID_TYPE;
        }
        if (forcedType == null && scan.isAmbiguous()) {
            return Building.validationResult.INVALID_TYPE;
        }
        return commitBuilding(scan.building(), scan.village(), forcedType);
    }

    private Building.validationResult commitBuilding(Building building, Village village, String forcedType) {
        Village targetVillage = village;
        if (targetVillage == null) {
            targetVillage = new Village(lastVillageId++, world);
        }

        Building existing = targetVillage.getBuildings().values().stream()
                .filter(entry -> entry.getSourceBlock().equals(building.getSourceBlock()))
                .findFirst()
                .orElse(null);

        if (existing != null) {
            existing.getBlocks().clear();
            existing.getBlocks().putAll(building.getBlocks());
            existing.setLastScan(world.getGameTime());
            if (forcedType != null) {
                existing.setTypeForced(true);
                existing.setType(forcedType);
            } else {
                existing.setTypeForced(false);
                existing.determineType();
            }
            existing.validateBuilding(world, getBlockedSet(targetVillage));
        } else {
            if (forcedType != null) {
                building.setTypeForced(true);
                building.setType(forcedType);
            } else {
                building.setTypeForced(false);
                building.determineType();
            }

            BuildingBlockedResult blockResult = getBlockedResult(building.getSourceBlock());
            Building.validationResult result = building.validateBuilding(world, blockResult.blocked());
            if (result != Building.validationResult.SUCCESS) {
                return result;
            }

            // The building is valid, but it might be identical to an existing one.
            if (targetVillage.getBuildings().values().stream().anyMatch(entry -> entry.isIdentical(building))) {
                return Building.validationResult.IDENTICAL;
            }

            villages.put(targetVillage.getId(), targetVillage);
            building.setId(lastBuildingId++);
            targetVillage.getBuildings().put(building.getId(), building);
        }

        targetVillage.calculateDimensions();
        Village finalVillage = targetVillage;

        // Attempt to merge villages whose expanded borders now overlap.
        villages.values().stream()
                .filter(candidate -> candidate != finalVillage)
                .filter(candidate -> candidate.getBox().inflatedBy(Village.MERGE_MARGIN).intersects(finalVillage.getBox()))
                .findAny()
                .ifPresent(candidate -> {
                    if (candidate.getPopulation() > finalVillage.getPopulation()) {
                        merge(candidate, finalVillage);
                        villages.remove(finalVillage.getId());
                    } else {
                        merge(finalVillage, candidate);
                        villages.remove(candidate.getId());
                    }
                });

        setDirty();
        return Building.validationResult.SUCCESS;
    }

    public void refreshBuildings(Village village) {
        for (Building building : List.copyOf(village.getBuildings().values())) {
            if (building.isTypeForced()) {
                Building.validationResult result = building.validateBuilding(world, getBlockedSet(village));
                // Restricted access is a player choice, not a type inferred from furniture.
                if (result == Building.validationResult.SUCCESS
                        || (result == Building.validationResult.INVALID_TYPE && "blocked".equals(building.getType()))) {
                    village.calculateDimensions();
                    setDirty();
                    continue;
                }
            }
            processBuilding(building.getSourceBlock(), true, building.isStrictScan());
        }
    }

    //processed a building at given position
    public Building.validationResult processBuilding(BlockPos pos, boolean enforce, boolean strictScan) {
        return processBuilding(pos, enforce, strictScan, null);
    }

    public Building.validationResult processBuilding(BlockPos pos, boolean enforce, boolean strictScan, String forcedType) {
        // Check first whether this is a grouped building, e.g. a town bell or gravestone.
        BuildingType groupedBuildingType = getGroupedBuildingType(pos);
        if (groupedBuildingType != null) {
            Optional<Village> optionalVillage = findNearestVillage(pos, Village.MERGE_MARGIN);
            if (optionalVillage.isPresent()) {
                Village village = optionalVillage.get();
                String name = groupedBuildingType.name();
                double range = groupedBuildingType.mergeRange() * groupedBuildingType.mergeRange();

                // Add the POI to the nearest compatible grouped building.
                Optional<Building> building = village.getBuildings().values().stream()
                        .filter(entry -> entry.getType().equals(name))
                        .min((a, b) -> Double.compare(a.getCenter().distSqr(pos), b.getCenter().distSqr(pos)))
                        .filter(entry -> entry.getCenter().distSqr(pos) < range);
                if (building.isPresent()) {
                    building.get().addPOI(world, pos);
                    setDirty();
                    return Building.validationResult.SUCCESS;
                }
            }

            // No nearby grouped building exists, so create one in the nearest/new village.
            Village village = optionalVillage.orElse(new Village(lastVillageId++, world));
            Building building = new Building(pos, strictScan);
            building.setType(groupedBuildingType.name());
            building.addPOI(world, pos);
            villages.put(village.getId(), village);
            building.setId(lastBuildingId++);
            village.getBuildings().put(building.getId(), building);
            village.calculateDimensions();
            setDirty();
            return Building.validationResult.SUCCESS;
        }

        BuildingScanResult scan = analyzeBuilding(pos, strictScan);
        if (scan.result() != Building.validationResult.SUCCESS) {
            // Enforced rescans remove a now-invalid existing building just like the legacy path.
            if (enforce) {
                BuildingBlockedResult blockResult = getBlockedResult(pos);
                if (blockResult.existingBuilding() != null) {
                    Village village = blockResult.village();
                    if (village != null) {
                        village.removeBuilding(blockResult.existingBuilding().getId());
                        if (village.getBuildings().isEmpty()) {
                            villages.remove(village.getId());
                        }
                        setDirty();
                    }
                }
            }
            return scan.result();
        }
        return commitBuilding(scan, forcedType);
    }

    public void setBuildingCooldown(int buildingCooldown) {
        this.buildingCooldown = buildingCooldown;
    }

    public void merge(Village into, Village from) {
        into.merge(from);
    }
}
