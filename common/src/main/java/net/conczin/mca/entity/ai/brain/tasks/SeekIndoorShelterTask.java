package net.conczin.mca.entity.ai.brain.tasks;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.brain.sensor.ConfiguredHostilesSensor;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.conczin.mca.entity.ai.navigation.PathNodeGeometry;
import net.conczin.mca.server.world.data.IndoorRoomCache;
import net.conczin.mca.server.world.data.VillageManager;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.stream.Stream;

/** Bed POIs select shelter; floor topology supplies house admission without claiming HOME. */
public final class SeekIndoorShelterTask extends EnterBuildingTask {
    private static final int MAX_HOUSES = 10;
    private static final int PROBES_PER_TICK = 2;
    private static final double MAX_ADDITIONAL_TRAVEL = 64.0D;
    private static final int MAX_EXTRA_OCCUPANTS = 5;
    private static final int FLOOR_CELLS_PER_OCCUPANT = 2;
    private static final long FAILED_SEARCH_RETRY_TICKS = 100L;
    private static final long UNREACHABLE_RETRY_TICKS = 400L;
    private static final ConfiguredHostilesSensor HOSTILES = new ConfiguredHostilesSensor();
    private long nextAttemptTime;
    private BlockPos failedOrigin;
    private List<Set<BlockPos>> failedFloors = List.of();
    private long retryRoutesAt;
    private long retryDelay = FAILED_SEARCH_RETRY_TICKS;
    private enum Failure { SHAFT, SHARED, INDIVIDUAL }
    private Failure lastFailure;
    private PendingSearch pending;
    private MCAGroundPathNavigation.ProbeWatch routes;

    // Reuse only the probes. Each slice reads live houses, occupancy and standing space again.
    private record PendingSearch(GlobalPos origin, Optional<Activity> activity, long started,
                                 Map<Set<BlockPos>, Path> paths) {
        PendingSearch(VillagerEntityMCA villager) {
            this(GlobalPos.of(villager.level().dimension(), villager.blockPosition()),
                    villager.getBrain().getActiveNonCoreActivity(), villager.level().getGameTime(), new HashMap<>());
        }
    }

    public SeekIndoorShelterTask(float speed) {
        super("house", speed);
    }

    @Override
    protected boolean canStillUse(ServerLevel level, VillagerEntityMCA villager, long time) {
        if (pending == null || !hasRequiredMemories(villager) || villager.isSleeping()) return false;
        var brain = villager.getBrain();
        return !brain.hasMemoryValue(MemoryModuleType.HOME)
                && pending.origin.dimension().equals(level.dimension())
                && pending.origin.pos().equals(villager.blockPosition())
                && pending.activity.equals(brain.getActiveNonCoreActivity())
                && time - pending.started <= MAX_HOUSES;
    }

    @Override
    protected void tick(ServerLevel level, VillagerEntityMCA villager, long time) {
        // Brain also ticks a behavior on the tick it starts.
        if (time > pending.started) super.start(level, villager, time);
    }

    @Override
    protected void stop(ServerLevel level, VillagerEntityMCA villager, long time) {
        if (pending != null) {
            pending = null;
            clearFailedRoutes();
            nextAttemptTime = 0;
        }
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, VillagerEntityMCA villager) {
        discardChangedRoutes();
        if (failedOrigin != null && (!failedOrigin.equals(villager.blockPosition())
                || lastFailure == Failure.SHAFT && !enclosed(villager)
                || hasDetectedDanger(villager)
                || villager.getBrain().hasMemoryValue(MemoryModuleType.HOME))) {
            // A step in the cave permits an immediate search, but must not keep
            // postponing the per-house fallback after a bounded shared miss.
            boolean movedAfterSharedMiss = lastFailure == Failure.SHARED
                    && !villager.getBrain().hasMemoryValue(MemoryModuleType.HOME);
            clearFailedRoutes();
            if (movedAfterSharedMiss) lastFailure = Failure.SHARED;
            nextAttemptTime = 0;
        }
        if (villager.isSleeping() || villager.getBrain().hasMemoryValue(MemoryModuleType.HOME)
                || villager.getBrain().isActive(Activity.PANIC) || villager.getBrain().isActive(Activity.HIDE)
                || level.getGameTime() < nextAttemptTime) return false;
        nextAttemptTime = level.getGameTime() + 20L + level.getRandom().nextInt(20);
        boolean alreadyIndoors = currentRoom(villager).isPresent()
                && isUsableFloor(level, villager, villager.blockPosition());
        return !alreadyIndoors;
    }

    /** A selected bed identifies a house; local wandering stays in the actual current room. */
    static Optional<IndoorRoomCache.Room> currentRoom(VillagerEntityMCA villager) {
        ServerLevel level = (ServerLevel) villager.level();
        var cache = VillageManager.get(level).getIndoorRooms();
        var selected = villager.getBrain().getMemory(MemoryModuleTypeMCA.SHELTER_BED)
                .filter(bed -> bed.dimension().equals(level.dimension())).map(GlobalPos::pos);
        if (selected.isPresent()) {
            var room = cache.resolveRoom(selected.orElseThrow(), villager.blockPosition());
            if (room.isPresent() && room.orElseThrow().floorCells().contains(villager.blockPosition())) return room;
        }
        var beds = Stream.concat(selected.stream(), nearbyBeds(level, villager)).distinct().toList();
        for (var house : cache.resolveHouses(beds, MAX_HOUSES)) {
            for (var room : house.rooms()) {
                if (room.floorCells().contains(villager.blockPosition())) {
                    villager.getBrain().setMemory(MemoryModuleTypeMCA.SHELTER_BED,
                            GlobalPos.of(level.dimension(), house.anchorFor(villager.blockPosition())));
                    return Optional.of(room);
                }
            }
        }
        if (selected.isEmpty() || cache.resolve(selected.orElseThrow()).isEmpty()) {
            villager.getBrain().eraseMemory(MemoryModuleTypeMCA.SHELTER_BED);
        }
        return Optional.empty();
    }

    private static Stream<BlockPos> nearbyBeds(ServerLevel level, VillagerEntityMCA villager) {
        return level.getPoiManager().findAllClosestFirstWithType(
                poi -> poi.is(PoiTypes.HOME), pos -> WorldUtils.isBlockLoaded(level, pos),
                villager.blockPosition(), 48, PoiManager.Occupancy.ANY).map(bed -> bed.getSecond());
    }

    @Override
    protected Optional<BlockPos> getNextPosition(VillagerEntityMCA villager) {
        discardChangedRoutes();
        ServerLevel level = (ServerLevel) villager.level();
        PendingSearch search = pending;
        pending = null;
        var manager = VillageManager.get(level);
        var beds = nearbyBeds(level, villager).toList();
        var houses = manager.getIndoorRooms().resolveHouses(beds, MAX_HOUSES);
        boolean danger = hasDetectedDanger(villager);
        if (failedOrigin != null && (danger || !villager.blockPosition().equals(failedOrigin)
                || lastFailure == Failure.SHAFT && !enclosed(villager))) clearFailedRoutes();
        boolean retryDue = failedOrigin != null && level.getGameTime() >= retryRoutesAt;
        List<ShelterFloor> floors = new ArrayList<>(houses.size());
        int lowestFloor = Integer.MAX_VALUE;
        for (var house : houses) {
            Set<BlockPos> floor = new HashSet<>();
            for (var room : house.rooms()) floor.addAll(room.floorCells());
            int usableFloorCells = 0;
            Set<BlockPos> candidates = new HashSet<>();
            for (BlockPos pos : floor) {
                if (!WorldUtils.isBlockLoaded(level, pos)) continue;
                if (isUsableFloor(level, villager, pos)) {
                    candidates.add(pos);
                    lowestFloor = Math.min(lowestFloor, pos.getY());
                } else if (!isUsableFloorGeometry(level, villager, pos)) {
                    continue;
                }
                // Occupied cells still count toward capacity. Free cells already passed the block check.
                usableFloorCells++;
            }
            if (!candidates.isEmpty()) floors.add(new ShelterFloor(house, candidates, usableFloorCells));
        }
        if (floors.isEmpty()) {
            clearFailedRoutes();
            villager.getBrain().eraseMemory(MemoryModuleTypeMCA.SHELTER_BED);
            backOffFailedSearch(level);
            return Optional.empty();
        }
        boolean sealed = !danger && enclosed(villager);
        boolean unchanged = failedOrigin != null && floors.stream().allMatch(f -> failedFloors.contains(f.candidates));
        if (unchanged && !retryDue) {
            retryDelay = Math.min(UNREACHABLE_RETRY_TICKS, retryDelay * 2);
            backOffFailedSearch(level);
            return Optional.empty();
        }
        // When every floor is overhead, first look for any way up. Elevation alone
        // never rejects a house. A bounded miss gets an independent retry next time.
        boolean belowHouses = villager.getBoundingBox().maxY < lowestFloor;
        int budget = PROBES_PER_TICK;
        if (search == null && !danger && floors.size() > 1
                && (sealed || lastFailure != Failure.SHARED && (unchanged || belowHouses))) {
            Set<BlockPos> targets = new HashSet<>();
            for (var floor : floors) targets.addAll(floor.candidates);
            Path probe = probeFloors(villager, targets);
            budget--;
            if (probe == null || !probe.canReach()) {
                rememberFailure(level, villager, floors, sealed ? Failure.SHAFT : Failure.SHARED);
                return Optional.empty();
            }
        }
        if (danger) {
            search = null;
        } else if (search == null && floors.size() > budget) {
            search = new PendingSearch(villager);
        }
        int probeLimit = search == null ? 0 : search.paths.size() + budget;
        List<Villager> loaded = !danger ? manager.getLoadedVillagers() : List.of();
        Map<UUID, BlockPos> homes = !danger ? new HashMap<>() : Map.of();
        if (!danger) {
            for (var village : manager) village.forEachResidentHome(homes::put);
            for (Villager resident : loaded) {
                var home = resident.getBrain().getMemory(MemoryModuleType.HOME)
                        .filter(pos -> pos.dimension().equals(level.dimension()));
                if (home.isPresent()) homes.put(resident.getUUID(), home.orElseThrow().pos());
                else homes.remove(resident.getUUID());
            }
        }

        List<ReachableHouse> reachable = new ArrayList<>();
        List<ShelterFloor> deferred = new ArrayList<>();
        ReachableHouse nearest = null;
        Occupancy guaranteed = null;
        for (var floor : floors) {
            var house = floor.house;
            var candidates = floor.candidates;
            if (!retryDue && failedFloors.contains(candidates)) continue;
            Occupancy occupancy = !danger && house.membershipKnown()
                    ? occupancy(level, villager, house, loaded, homes, floor.usableFloorCells)
                    : null;
            // A known free place within the allowance qualifies even if the nearest route
            // later turns out to have length zero. Equal scores still need the distance tie-break.
            if (guaranteed != null && (occupancy == null || !occupancy.hasSpace()
                    || guaranteed.compareSpace(occupancy) > 0)) {
                deferred.add(floor);
                continue;
            }
            if (deferProbe(search, candidates, probeLimit)) return Optional.empty();
            ReachableHouse route = findReachable(level, villager, floor, occupancy, search);
            if (route == null) continue;
            if (occupancy != null && occupancy.hasSpace() && route.distance <= MAX_ADDITIONAL_TRAVEL
                    && (guaranteed == null || occupancy.compareSpace(guaranteed) > 0)) {
                guaranteed = occupancy;
            }
            reachable.add(route);
            // Strict comparison preserves discovery order for equal-length routes.
            if (nearest == null || route.distance < nearest.distance) nearest = route;
        }
        if (nearest == null) {
            rememberFailure(level, villager, floors, danger ? null : sealed ? Failure.SHAFT : Failure.INDIVIDUAL);
            return Optional.empty();
        }
        // A losing house can still tighten the travel limit for a distant contender.
        // Only its distance matters because a guaranteed admitted house beats it.
        if (!deferred.isEmpty() && reachable.stream().anyMatch(route -> route.distance > MAX_ADDITIONAL_TRAVEL)) {
            for (var floor : deferred) {
                if (deferProbe(search, floor.candidates, probeLimit)) return Optional.empty();
                ReachableHouse route = findReachable(level, villager, floor, null, search);
                if (route != null && route.distance < nearest.distance) nearest = route;
            }
        }
        clearFailedRoutes();
        ReachableHouse chosen = nearest;
        if (!danger) {
            ReachableHouse admitted = null;
            ReachableHouse unknown = null;
            ReachableHouse overflow = nearest;
            for (ReachableHouse route : reachable) {
                if (route.distance > nearest.distance + MAX_ADDITIONAL_TRAVEL) continue;
                if (route.occupancy == null) {
                    if (unknown == null || route.distance < unknown.distance) unknown = route;
                    continue;
                }
                if (route.hasCapacity() && (admitted == null || isBetterShelter(route, admitted))) admitted = route;
                if (overflow.occupancy == null || isBetterShelter(route, overflow)) overflow = route;
            }
            if (admitted != null) {
                chosen = admitted;
            } else if (unknown != null) {
                chosen = unknown;
            } else {
                chosen = overflow;
            }
        }
        villager.getBrain().setMemory(MemoryModuleTypeMCA.SHELTER_BED,
                GlobalPos.of(level.dimension(), chosen.house.anchorFor(chosen.standing)));
        return Optional.of(chosen.endpoint);
    }

    private boolean deferProbe(PendingSearch search, Set<BlockPos> candidates, int limit) {
        if (search == null || search.paths.size() < limit || search.paths.containsKey(candidates)) return false;
        pending = search;
        if (routes != null) routes.retainUntil(search.started + MAX_HOUSES);
        return true;
    }

    private static boolean isBetterShelter(ReachableHouse candidate, ReachableHouse current) {
        int space = candidate.occupancy.compareSpace(current.occupancy);
        return space > 0 || space == 0 && candidate.distance < current.distance;
    }

    private record ShelterFloor(IndoorRoomCache.House house, Set<BlockPos> candidates, int usableFloorCells) {}

    private static boolean enclosed(VillagerEntityMCA villager) {
        return villager.getNavigation() instanceof MCAGroundPathNavigation navigation && navigation.isEnclosedAtFeet();
    }

    private void rememberFailure(ServerLevel level, VillagerEntityMCA villager, List<ShelterFloor> floors,
                                 Failure failure) {
        if (failure == null) {
            clearFailedRoutes();
        } else {
            if (failedOrigin == null || level.getGameTime() >= retryRoutesAt) {
                retryRoutesAt = level.getGameTime() + (failure == Failure.SHARED
                        ? FAILED_SEARCH_RETRY_TICKS : UNREACHABLE_RETRY_TICKS);
            }
            failedOrigin = villager.blockPosition().immutable();
            if (routes != null) routes.retainUntil(retryRoutesAt);
            failedFloors = floors.stream().map(ShelterFloor::candidates).toList();
            lastFailure = failure;
        }
        villager.getBrain().eraseMemory(MemoryModuleTypeMCA.SHELTER_BED);
        backOffFailedSearch(level);
    }

    private void clearFailedRoutes() {
        if (routes != null) {
            routes.close();
            routes = null;
        }
        failedOrigin = null;
        lastFailure = null;
        retryDelay = FAILED_SEARCH_RETRY_TICKS;
        failedFloors = List.of();
        retryRoutesAt = 0;
    }

    private void backOffFailedSearch(ServerLevel level) {
        long next = level.getGameTime() + retryDelay;
        if (failedOrigin != null) next = Math.min(next, retryRoutesAt);
        nextAttemptTime = Math.max(nextAttemptTime, next);
    }

    private void discardChangedRoutes() {
        if (routes != null && routes.changed()) {
            pending = null;
            clearFailedRoutes();
            nextAttemptTime = 0;
        }
    }

    private Path probeFloors(VillagerEntityMCA villager, Set<BlockPos> candidates) {
        if (!(villager.getNavigation() instanceof MCAGroundPathNavigation navigation)) {
            return villager.getNavigation().createPath(candidates, 0);
        }
        if (routes == null) routes = navigation.new ProbeWatch();
        return routes.probe(candidates);
    }

    private ReachableHouse findReachable(ServerLevel level, VillagerEntityMCA villager,
                                         ShelterFloor floor, Occupancy occupancy, PendingSearch search) {
        var house = floor.house;
        var candidates = floor.candidates;
        Path path;
        if (search != null && search.paths.containsKey(candidates)) {
            path = search.paths.get(candidates);
        } else {
            path = probeFloors(villager, candidates);
            if (search != null) search.paths.put(candidates, path);
        }
        if (path == null || !path.canReach()) {
            return null;
        }

        BlockPos endpoint = path.getTarget();
        if (!candidates.contains(endpoint) || !isUsableFloor(level, villager, endpoint)) {
            return null;
        }
        if (path.getNodeCount() == 0 && !villager.blockPosition().equals(endpoint)) {
            return null;
        }
        Vec3 standingPosition;
        if (path.getNodeCount() == 0) {
            standingPosition = villager.position();
        } else {
            int lastNode = path.getNodeCount() - 1;
            Vec3 nodePosition = path.getEntityPosAtNode(villager, lastNode);
            double walkingY = PathNodeGeometry.walkingPosition(level, path.getNodePos(lastNode), villager).y;
            standingPosition = new Vec3(nodePosition.x, walkingY, nodePosition.z);
        }
        BlockPos standing = BlockPos.containing(standingPosition);
        if (!WorldUtils.isBlockLoaded(level, standing) || !house.floorCells().contains(standing)
                || !isUsableFloor(level, villager, standing)
                || !level.noCollision(villager,
                villager.getBoundingBox().move(standingPosition.subtract(villager.position())))) {
            return null;
        }
        return new ReachableHouse(house, endpoint, standing, routeLength(villager, path),
                occupancy);
    }

    private static Occupancy occupancy(ServerLevel level, VillagerEntityMCA selecting,
                                       IndoorRoomCache.House house, List<? extends Villager> loaded,
                                       Map<UUID, BlockPos> homes, int usableFloorCells) {
        Set<BlockPos> reservedBeds = new HashSet<>();
        Map<BlockPos, UUID> ownerByBed = new HashMap<>();
        for (var entry : homes.entrySet()) {
            if (house.bedHeads().contains(entry.getValue())) {
                reservedBeds.add(entry.getValue());
                ownerByBed.putIfAbsent(entry.getValue(), entry.getKey());
            }
        }
        for (BlockPos bed : house.bedHeads()) {
            var poiInfo = level.getPoiManager().getDebugPoiInfo(bed);
            if (level.getPoiManager().existsAtPosition(PoiTypes.HOME, bed)
                    && poiInfo != null && poiInfo.freeTicketCount() == 0) reservedBeds.add(bed);
        }
        Set<UUID> owners = new HashSet<>(ownerByBed.values());
        int occupants = reservedBeds.size();
        int capacity = Math.min(house.bedHeads().size() + MAX_EXTRA_OCCUPANTS,
                usableFloorCells / FLOOR_CELLS_PER_OCCUPANT);
        for (Villager resident : loaded) {
            if (resident == selecting || owners.contains(resident.getUUID())) continue;
            var target = resident.getBrain().getMemory(MemoryModuleType.WALK_TARGET);
            boolean inside = house.contains(resident.blockPosition());
            if (inside || target
                    .filter(walk -> house.contains(walk.getTarget().currentBlockPosition())).isPresent()) {
                occupants++;
            }
        }
        return new Occupancy(occupants, capacity, usableFloorCells);
    }

    static double routeLength(VillagerEntityMCA villager, Path path) {
        if (path.isDone()) return 0.0D;
        // Use the live waypoint for the approach, then measure the remaining indexed segments.
        double length = villager.position().distanceTo(path.getNextEntityPos(villager));
        Vec3 previous = path.getEntityPosAtNode(villager, path.getNextNodeIndex());
        for (int i = path.getNextNodeIndex() + 1; i < path.getNodeCount(); i++) {
            Vec3 next = path.getEntityPosAtNode(villager, i);
            length += previous.distanceTo(next);
            previous = next;
        }
        return length;
    }

    private static boolean hasDetectedDanger(VillagerEntityMCA villager) {
        var brain = villager.getBrain();
        boolean hostile = brain.getMemory(MemoryModuleType.NEAREST_HOSTILE).filter(threat -> isLiveThreat(villager, threat))
                .filter(threat -> threat instanceof Creeper creeper ? creeper.isIgnited()
                        || isNearbyVillagerTargeter(villager, threat)
                        : HOSTILES.isMatchingEntity((ServerLevel) villager.level(), villager, threat) || isNearbyVillagerTargeter(villager, threat)).isPresent();
        boolean nearbyDanger = brain.getMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES).orElse(List.of()).stream()
                .anyMatch(threat -> isLiveThreat(villager, threat)
                        && (isNearbyVillagerTargeter(villager, threat)
                        || threat instanceof Creeper creeper && creeper.isIgnited()
                        && threat.distanceToSqr(villager) <= 256.0D));
        return hostile || nearbyDanger || brain.getMemory(MemoryModuleType.HURT_BY_ENTITY).filter(threat -> isLiveThreat(villager, threat))
                .filter(threat -> threat.distanceToSqr(villager) <= 36.0D).isPresent();
    }

    private static boolean isNearbyVillagerTargeter(VillagerEntityMCA villager, LivingEntity threat) {
        return threat instanceof Mob mob && mob.getTarget() instanceof Villager
                && threat.distanceToSqr(villager) <= 256.0D;
    }

    private static boolean isLiveThreat(VillagerEntityMCA villager, LivingEntity threat) {
        return threat.isAlive() && !threat.isRemoved() && threat.level() == villager.level();
    }

    private record Occupancy(int occupants, int capacity, int usableFloorCells) {
        private boolean hasSpace() { return occupants < capacity; }

        private int compareSpace(Occupancy other) {
            return Long.compare(usableFloorCells * (other.occupants + 1L), other.usableFloorCells * (occupants + 1L));
        }
    }

    private record ReachableHouse(IndoorRoomCache.House house, BlockPos endpoint, BlockPos standing,
                                  double distance, Occupancy occupancy) {
        private boolean hasCapacity() { return occupancy == null || occupancy.hasSpace(); }
    }

    @Override
    protected int getCompletionRange() {
        return 0;
    }
}
