package net.conczin.mca.entity.ai;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.WalkTargetFailureMemory;
import net.conczin.mca.entity.ai.brain.tasks.ExtendedWalkTowardsTask;
import net.conczin.mca.entity.ai.navigation.BedApproachTarget;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillageManager;
import net.conczin.mca.util.WorldUtils;
import net.conczin.mca.util.network.datasync.CDataManager;
import net.conczin.mca.util.network.datasync.CDataParameter;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.pathfinder.Path;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Villagers need a place to live too.
 */
public class Residency {
    private static final CDataParameter<Integer> VILLAGE = CParameter.create("HomeVillage", -1);
    private static final CDataParameter<String> VILLAGE_DIMENSION = CParameter.create("HomeVillageDimension", "");
    private static final int WORKPLACE_SEARCH_RADIUS = 8;
    private final VillagerEntityMCA entity;

    public Residency(VillagerEntityMCA entity) {
        this.entity = entity;
    }

    public static <E extends Entity> CDataManager.Builder<E> createTrackedData(CDataManager.Builder<E> builder) {
        return builder.addAll(VILLAGE, VILLAGE_DIMENSION);
    }

    public BlockPos getWorkplace() {
        return entity.getBrain()
                .getMemory(MemoryModuleType.JOB_SITE)
                .map(GlobalPos::pos)
                .orElse(BlockPos.ZERO);
    }

    public void setWorkplace(ServerPlayer player) {
        ServerLevel level = player.level();
        PoiManager poiManager = level.getPoiManager();
        VillagerProfession currentProfession = entity.getVillagerData().profession().value();
        boolean keepsProfession = !entity.getVillagerData().profession().is(VillagerProfession.NONE)
                && !Config.getServerConfig().villagersChangeProfession;
        Predicate<Holder<PoiType>> jobSiteFilter = keepsProfession
                ? currentProfession.heldJobSite()
                : VillagerProfession.ALL_ACQUIRABLE_JOBS;
        Optional<BlockPos> freeSite = poiManager.findClosest(
                jobSiteFilter,
                a -> true,
                entity.blockPosition(),
                WORKPLACE_SEARCH_RADIUS,
                PoiManager.Occupancy.HAS_SPACE
        );
        Optional<BlockPos> potentialJobSite = getRememberedWorkplace(level, MemoryModuleType.POTENTIAL_JOB_SITE, jobSiteFilter);
        Optional<BlockPos> currentJobSite = getRememberedWorkplace(level, MemoryModuleType.JOB_SITE, jobSiteFilter);

        selectWorkplaceCandidate(entity.blockPosition(), freeSite, potentialJobSite, currentJobSite).ifPresentOrElse(blockPos -> {
            boolean alreadyOwned = potentialJobSite.filter(blockPos::equals).isPresent()
                    || currentJobSite.filter(blockPos::equals).isPresent();
            if (!alreadyOwned && poiManager.take(
                    jobSiteFilter,
                    (registryEntry, candidatePos) -> candidatePos.equals(blockPos),
                    blockPos,
                    1
            ).isEmpty()) {
                entity.sendChatMessage(player, "interaction.setworkplace.failed");
                return;
            }

            GlobalPos globalPos = GlobalPos.of(level.dimension(), blockPos);
            clearWorkplaceMemory(MemoryModuleType.POTENTIAL_JOB_SITE, globalPos);
            clearWorkplaceMemory(MemoryModuleType.JOB_SITE, globalPos);
            entity.getBrain().setMemory(MemoryModuleType.JOB_SITE, globalPos);
            level.broadcastEntityEvent(entity, (byte) 14);

            poiManager.getType(blockPos).flatMap(registryEntry -> BuiltInRegistries.VILLAGER_PROFESSION.stream()
                    .filter(profession -> profession.heldJobSite().test(registryEntry))
                    .findFirst()).ifPresent(profession -> {
                if (currentProfession == profession || keepsProfession) {
                    return;
                }
                int villagerLevel = entity.getVillagerData().level();
                entity.setVillagerData(entity.getVillagerData().withProfession(BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(profession)).withLevel(1));
                entity.setOffers(null);
                entity.getOffers();
                for (int l = 1; l < villagerLevel; l++) {
                    entity.customLevelUp();
                }
                entity.refreshBrain(level);
            });

            entity.sendChatMessage(player, "interaction.setworkplace.success");
        }, () -> entity.sendChatMessage(player, "interaction.setworkplace.failed"));
    }

    static Optional<BlockPos> selectWorkplaceCandidate(
            BlockPos origin,
            Optional<BlockPos> freeSite,
            Optional<BlockPos> potentialJobSite,
            Optional<BlockPos> currentJobSite
    ) {
        if (freeSite.isPresent() && potentialJobSite.isPresent()) {
            BlockPos freePos = freeSite.get();
            BlockPos potentialPos = potentialJobSite.get();
            return Optional.of(origin.distSqr(potentialPos) <= origin.distSqr(freePos) ? potentialPos : freePos);
        }

        return potentialJobSite.or(() -> freeSite).or(() -> currentJobSite);
    }

    private Optional<BlockPos> getRememberedWorkplace(ServerLevel level, MemoryModuleType<GlobalPos> memoryType, Predicate<Holder<PoiType>> jobSiteFilter) {
        return entity.getBrain().getMemory(memoryType)
                .filter(globalPos -> globalPos.dimension().equals(level.dimension()))
                .map(GlobalPos::pos)
                .filter(pos -> pos.distSqr(entity.blockPosition()) <= (double) WORKPLACE_SEARCH_RADIUS * WORKPLACE_SEARCH_RADIUS)
                .filter(pos -> level.getPoiManager().exists(pos, jobSiteFilter));
    }

    private void clearWorkplaceMemory(MemoryModuleType<GlobalPos> memoryType, GlobalPos selectedWorkplace) {
        if (entity.getBrain().hasMemoryValue(memoryType)
                && !entity.getBrain().isMemoryValue(memoryType, selectedWorkplace)) {
            entity.releasePoi(memoryType);
        }
        entity.getBrain().eraseMemory(memoryType);
    }

    public Optional<Village> getHomeVillage() {
        int id = entity.getTrackedValue(VILLAGE);
        if (id < 0 || !(entity.level() instanceof ServerLevel level)
                || !resolveVillageDimension(level, id).equals(level.dimension().identifier().toString())) {
            return Optional.empty();
        }
        return VillageManager.get(level).resolveResidentVillage(id, entity.getUUID());
    }

    // Older saves stored only the number. Persist the dimension on first conclusive evidence.
    private String resolveVillageDimension(ServerLevel currentLevel, int id) {
        String dimension = entity.getTrackedValue(VILLAGE_DIMENSION);
        if (id < 0 || !dimension.isEmpty()) return dimension;

        GlobalPos bed = getHome().orElse(null);
        ServerLevel candidate = bed == null ? currentLevel : currentLevel.getServer().getLevel(bed.dimension());
        if (candidate == null) return "";
        VillageManager manager = VillageManager.get(candidate);
        if (manager.hasUnreadableSavedData()) return "";
        var resident = entity.getUUID();
        Village village = manager.resolveResidentVillage(id, resident).orElse(null);
        if (village == null) return "";

        if (bed != null) {
            // Before the bed index existed, a resident could own an otherwise unassigned bed.
            boolean confirmed = village.ownsResidentHome(resident, bed.pos())
                    || (village.getResidentNames().containsKey(resident)
                            && village.isWithinBorder(bed.pos(), Village.BORDER_MARGIN)
                            && !village.hasResidentHomeAssignment(bed.pos()));
            if (!confirmed) return "";
        } else {
            // A portal visit may have left two rosters. Don't guess when either cannot be checked.
            if (!village.getResidentNames().containsKey(resident)) return "";
            for (ServerLevel level : currentLevel.getServer().getAllLevels()) {
                if (level == currentLevel) continue;
                VillageManager other = VillageManager.get(level);
                if (other.hasUnreadableSavedData() || other.resolveResidentVillage(id, resident)
                        .filter(v -> v.getResidentNames().containsKey(resident)).isPresent()) return "";
            }
        }

        dimension = candidate.dimension().identifier().toString();
        entity.setTrackedValue(VILLAGE_DIMENSION, dimension);
        return dimension;
    }

    private boolean removeResidentFrom(ServerLevel currentLevel, int id, String dimension) {
        if (id < 0 || dimension.isEmpty()) return true;
        Identifier location = Identifier.tryParse(dimension);
        if (location == null) return false;
        ServerLevel source = currentLevel.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, location));
        if (source == null) return false;
        VillageManager manager = VillageManager.get(source);
        if (manager.hasUnreadableSavedData()) return false;
        manager.resolveResidentVillage(id, entity.getUUID()).ifPresent(village -> village.removeResident(entity));
        return true;
    }

    /**
     * Reconciles MCA village membership and its home index with the current HOME and location.
     */
    public void reconcileVillageMembership() {
        reconcileVillageMembership(false);
    }

    /**
     * Records the current HOME after its POI ticket has been successfully acquired.
     */
    public void onHomeClaimed() {
        if (entity.requiresHome()) {
            reconcileVillageMembership(true);
        } else if (entity.level() instanceof ServerLevel level) {
            VillageManager manager = VillageManager.get(level);
            if (manager.hasUnreadableSavedData()) return;
            clearGuestHomeClaims(manager);
            getHome().filter(home -> home.dimension().equals(level.dimension())).ifPresent(home ->
                    manager.findNearestVillage(home.pos(), Village.BORDER_MARGIN)
                            .ifPresent(village -> village.recordHomeClaim(entity.getUUID(), home)));
        }
    }

    public void clearGuestHomeClaims() {
        if (entity.level() instanceof ServerLevel level) {
            clearGuestHomeClaims(VillageManager.get(level));
        }
    }

    private void clearGuestHomeClaims(VillageManager manager) {
        if (manager.hasUnreadableSavedData()) return;
        for (Village village : manager) {
            village.clearGuestHomeClaim(entity.getUUID());
        }
    }

    private void reconcileVillageMembership(boolean authoritativeHomeClaim) {
        if (!entity.requiresHome() || !(entity.level() instanceof ServerLevel level)) return;
        int previousId = entity.getTrackedValue(VILLAGE);
        String previousDimension = resolveVillageDimension(level, previousId);
        String localDimension = level.dimension().identifier().toString();
        boolean awayOrUnresolved = previousId >= 0 && !localDimension.equals(previousDimension);
        if (awayOrUnresolved && !authoritativeHomeClaim) return;

        VillageManager manager = VillageManager.get(level);
        if (manager.hasUnreadableSavedData()) return;
        Village current = awayOrUnresolved ? null : manager.resolveResidentVillage(previousId, entity.getUUID()).orElse(null);
        Village next = getHome()
                .filter(home -> home.dimension() == level.dimension())
                .flatMap(home -> manager.findNearestVillage(home.pos(), Village.BORDER_MARGIN))
                .orElse(null);
        if (!awayOrUnresolved && next == null) {
            next = current != null && current.isWithinBorder(entity) ? current : manager.findNearestVillage(entity).orElse(null);
        }
        if (next == null) return;

        if (awayOrUnresolved && !removeResidentFrom(level, previousId, previousDimension)) return;
        if (current != null && current != next) current.removeResident(entity);
        if (authoritativeHomeClaim) {
            next.updateResidentAfterClaim(entity);
        } else if (!next.updateResident(entity)) {
            // A duplicate memory does not own this position's POI ticket. Forget it without
            // releasing the ticket retained for the canonical resident.
            getHome().ifPresent(this::invalidateHome);
        }
        entity.setTrackedValue(VILLAGE, next.getId());
        entity.setTrackedValue(VILLAGE_DIMENSION, localDimension);
    }

    /**
     * Invalidates this HOME and its derived state without releasing a ticket now owned by another resident.
     */
    public void invalidateHome(GlobalPos invalidHome) {
        if (!entity.getBrain().isMemoryValue(MemoryModuleType.HOME, invalidHome)) {
            return;
        }
        ExtendedWalkTowardsTask.retractOwnedMovement(entity, MemoryModuleType.HOME);
        WalkTargetFailureMemory.clearForProducer(entity, MemoryModuleType.HOME, invalidHome);
        clearHomeMemories(entity.getBrain());
        if (invalidHome.dimension() == entity.level().dimension()
                && entity.getSleepingPos().filter(invalidHome.pos()::equals).isPresent()) {
            entity.stopSleeping();
        }
    }

    static void clearHomeMemories(Brain<?> brain) {
        brain.eraseMemory(MemoryModuleType.HOME);
        brain.eraseMemory(MemoryModuleTypeMCA.FORCED_HOME);
    }

    /**
     * Removes MCA village membership without changing HOME or its POI ticket.
     */
    public void leaveVillage() {
        if (!(entity.level() instanceof ServerLevel level)) return;
        int id = entity.getTrackedValue(VILLAGE);
        if (id < 0 || !removeResidentFrom(level, id, resolveVillageDimension(level, id))) return;
        entity.setTrackedValue(VILLAGE, -1);
        entity.setTrackedValue(VILLAGE_DIMENSION, "");
    }

    public void tick() {
        boolean reconcileHome = (entity.tickCount == 1 || entity.tickCount % 600 == 0) && entity.requiresHome();
        boolean updateReputation = entity.tickCount % 1200 == 0;
        if (!reconcileHome && !updateReputation) return;
        if (!(entity.level() instanceof ServerLevel level)) return;
        int id = entity.getTrackedValue(VILLAGE);
        if (id >= 0 && !resolveVillageDimension(level, id).equals(level.dimension().identifier().toString())) return;
        VillageManager manager = VillageManager.get(level);
        if (manager.hasUnreadableSavedData()) return;
        // Report buildings close by.
        if (reconcileHome) {
            Optional<Village> village = manager.resolveResidentVillage(id, entity.getUUID());
            if (entity.tickCount % 600 == 0
                    && (village.isEmpty() && Config.getInstance().enableAutoScanByDefault
                    || village.filter(Village::isAutoScan).isPresent())) {
                reportBuildings();
            }

            if (village.filter(v -> v.getId() == id && v.isResidentHomeCurrent(entity)).isEmpty()) {
                reconcileVillageMembership();
            }
        }

        //slowly inject village boni
        if (updateReputation) {
            getHomeVillage().ifPresentOrElse(village -> {
                //update the reputation
                entity.level().players().forEach(player -> {
                    //currently, only hearts are considered, maybe additional factors can affect that too
                    int hearts = entity.getVillagerBrain().getMemoriesForPlayer(player).getHearts();
                    village.setReputation(player, entity, hearts);
                });
            }, this::leaveVillage);
        }
    }

    //report potential buildings within this villagers reach
    private void reportBuildings() {
        VillageManager manager = VillageManager.get((ServerLevel) entity.level());

        //fetch all near POIs
        Stream<BlockPos> stream = ((ServerLevel) entity.level()).getPoiManager().findAll(
                type -> true,
                p -> !manager.cache.contains(p),
                entity.blockPosition(),
                48,
                PoiManager.Occupancy.ANY);

        //check if it is a building
        stream.forEach(manager::reportBuilding);

        // also add tombstones
        GraveyardManager.get((ServerLevel) entity.level()).reportToVillageManager(entity);
    }

    public Optional<GlobalPos> getHome() {
        return entity.getMCABrain().getMemoryInternal(MemoryModuleType.HOME);
    }

    public void setHome(ServerPlayer player) {
        ServerLevel level = player.level();
        if (entity.level() != level || VillageManager.get(level).hasUnreadableSavedData()) return;
        if (!entity.requiresHome()) {
            entity.sendChatMessage(player, "interaction.sethome.temporary");
            return;
        }

        Optional<GlobalPos> previousHome = getHome();
        if (assignReachableHome(level, player.blockPosition(), player)) {
            entity.sendChatMessage(player, getHome().equals(previousHome)
                    ? "interaction.sethome.already_assigned"
                    : "interaction.sethome.success");
        } else {
            getHomeVillage().flatMap(v -> v.getBuildingAt(entity.blockPosition()).map(v::getEffectiveBuildingType)).filter(bt -> bt.noBeds()).ifPresentOrElse(buildingType -> {
                entity.sendChatMessage(player, "interaction.sethome.bedfail." + buildingType.name());
            }, () -> {
                entity.sendChatMessage(player, "interaction.sethome.bedfail");
            });
        }
    }

    boolean trySetHome(ServerLevel level, BlockPos searchOrigin) {
        return assignReachableHome(level, searchOrigin, null);
    }

    private boolean assignReachableHome(ServerLevel level, BlockPos searchOrigin, @Nullable ServerPlayer player) {
        PoiManager poiManager = level.getPoiManager();
        Optional<GlobalPos> previousHome = getHome();
        Optional<BlockPos> rememberedHome = previousHome
                .filter(home -> home.dimension().equals(level.dimension()))
                .map(GlobalPos::pos)
                .filter(home -> home.distSqr(searchOrigin) <= 64.0D)
                .filter(home -> poiManager.exists(home, type -> type.is(PoiTypes.HOME)))
                .filter(home -> mayReleaseHomePoiAt(level, home));
        var candidates = Stream.concat(
                        poiManager.findAll(type -> type.is(PoiTypes.HOME), pos -> true,
                                searchOrigin, 8, PoiManager.Occupancy.HAS_SPACE),
                        rememberedHome.stream()
                )
                .distinct()
                .sorted(Comparator.comparingDouble(pos -> pos.distSqr(searchOrigin)))
                .toList();

        BlockPos firstUnloadedBed = null;
        for (BlockPos home : candidates) {
            var state = WorldUtils.getLoadedBlockState(level, home);
            if (state == null) {
                if (firstUnloadedBed == null) firstUnloadedBed = home;
            } else if (BedPoiCompatibility.isAvailableHomePoiState(state) && canReachBed(level, home)) {
                return claimHome(level, poiManager, previousHome, home);
            }
        }

        if (player == null || firstUnloadedBed == null) return false;
        var chunk = ChunkPos.containing(firstUnloadedBed);
        // Only the explicit Set Home interaction may wait for a saved chunk. An old POI
        // record alone does not justify generating missing terrain.
        if (!level.getChunkSource().chunkMap.isExistingChunkFull(chunk)) return false;
        var loaded = level.getChunk(chunk.x(), chunk.z());
        return entity.level() == level && entity.isAlive() && entity.requiresHome()
                && player.level() == level && player.blockPosition().equals(searchOrigin)
                && getHome().equals(previousHome)
                && BedPoiCompatibility.isAvailableHomePoiState(loaded.getBlockState(firstUnloadedBed))
                && canReachBed(level, firstUnloadedBed)
                && claimHome(level, poiManager, previousHome, firstUnloadedBed);
    }

    private boolean claimHome(ServerLevel level, PoiManager poiManager, Optional<GlobalPos> previousHome, BlockPos home) {
        boolean reusingPreviousHome = previousHome
                .map(previous -> previous.dimension().equals(level.dimension()) && previous.pos().equals(home))
                .orElse(false);
        // Replacing a bed recreates its POI ticket even when HOME still remembers the same position.
        Optional<BlockPos> claimedHome = poiManager.take(
                type -> type.is(PoiTypes.HOME),
                (type, pos) -> pos.equals(home),
                home,
                1
        );
        if (reusingPreviousHome) {
            if (!entity.getBrain().isMemoryValue(MemoryModuleTypeMCA.FORCED_HOME, true)) {
                entity.getBrain().setMemory(MemoryModuleTypeMCA.FORCED_HOME, true);
            }
            if (claimedHome.filter(home::equals).isPresent()) {
                onHomeClaimed();
            } else {
                reconcileVillageMembership();
            }
            return true;
        }
        if (claimedHome.filter(home::equals).isEmpty()) {
            return false;
        }
        // A legacy resident's old HOME may be the only evidence of which dimension owns its roster.
        resolveVillageDimension(level, entity.getTrackedValue(VILLAGE));
        entity.releasePoi(MemoryModuleType.HOME);

        entity.getBrain().eraseMemory(MemoryModuleType.HOME);
        entity.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), home));
        entity.getBrain().setMemory(MemoryModuleTypeMCA.FORCED_HOME, true);
        onHomeClaimed();
        return true;
    }

    /** Check MCA's assignment before vanilla releases a remembered HOME ticket. */
    public boolean mayReleaseHomePoi() {
        if (!(entity.level() instanceof ServerLevel currentLevel)) {
            return false;
        }
        return getHome().map(home -> {
            ServerLevel level = currentLevel.getServer().getLevel(home.dimension());
            return level != null && mayReleaseHomePoiAt(level, home.pos());
        }).orElse(true);
    }

    /** Unlike the memory-based check, this also works after vanilla erased HOME. */
    public boolean mayReleaseHomePoiAt(ServerLevel level, BlockPos position) {
        VillageManager manager = VillageManager.get(level);
        Optional<Village> village = manager.findNearestVillage(position, Village.BORDER_MARGIN);
        if (village.filter(v -> v.ownsResidentHome(entity.getUUID(), position)).isPresent()) {
            return true;
        }

        // Village boundaries can change before the resident's assignment is reconciled.
        boolean ownsRecordedHome = false;
        for (Village registeredVillage : manager) {
            if (registeredVillage.ownsResidentHome(entity.getUUID(), position)) {
                ownsRecordedHome = true;
            } else if (registeredVillage.hasResidentHomeAssignment(position)) {
                return false;
            }
        }
        if (ownsRecordedHome) {
            return true;
        }
        // A missing village cannot disprove ownership when part or all of the index was unreadable.
        if (manager.hasUnreadableSavedData()) {
            return false;
        }

        // A bed can already be claimed when its MCA village is registered. Without an indexed
        // assignment, preserve the anonymous POI ticket if another villager remembers this HOME.
        for (Villager villager : manager.getLoadedVillagers()) {
            if (villager != entity
                    && villager.getBrain().getMemoryInternal(MemoryModuleType.HOME)
                    .filter(home -> home.dimension().equals(level.dimension()) && home.pos().equals(position))
                    .isPresent()) {
                return false;
            }
        }
        return true;
    }

    private boolean canReachBed(ServerLevel level, BlockPos home) {
        return BedApproachTarget.create(level, home)
                .map(target -> {
                    if (target.isReached(entity, 0)) {
                        return true;
                    }
                    Path path = MCAGroundPathNavigation.probePath(entity.getNavigation(), target.getPathTargets(entity), 0);
                    return path != null && path.canReach();
                })
                .orElse(false);
    }

    public void goHome(Player player) {
        entity.getVillagerBrain().setMoveState(MoveState.MOVE, player);
        entity.getInteractions().stopInteracting();
        getHome().filter(p -> p.dimension() == entity.level().dimension()).ifPresentOrElse(home -> {
            if (MCA.LOGGER.isDebugEnabled()) {
                MCA.LOGGER.debug(
                        "[MCA Go Home Debug] request entity={} pos={} home={} distance={}",
                        entity.getUUID(),
                        entity.blockPosition(),
                        home.pos(),
                        Math.sqrt(entity.blockPosition().distSqr(home.pos()))
                );
            }
            entity.moveTowardsPersistent(home.pos(), 0.5F, 1);
            entity.sendChatMessage(player, "interaction.gohome.success");
        }, () -> entity.sendChatMessage(player, "interaction.gohome.fail.nohome"));
    }
}
