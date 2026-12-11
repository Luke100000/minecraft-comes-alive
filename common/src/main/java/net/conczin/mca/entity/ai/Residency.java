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
import net.conczin.mca.util.network.datasync.CDataManager;
import net.conczin.mca.util.network.datasync.CDataParameter;
import net.conczin.mca.util.network.datasync.CParameter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.minecraft.world.level.pathfinder.Path;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Villagers need a place to live too.
 */
public class Residency {
    private static final CDataParameter<Integer> VILLAGE = CParameter.create("HomeVillage", -1);
    private static final int WORKPLACE_SEARCH_RADIUS = 8;
    private final VillagerEntityMCA entity;

    public Residency(VillagerEntityMCA entity) {
        this.entity = entity;
    }

    public static <E extends Entity> CDataManager.Builder<E> createTrackedData(CDataManager.Builder<E> builder) {
        return builder.addAll(VILLAGE);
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
        VillageManager manager = VillageManager.get((ServerLevel) entity.level());
        return manager.getOrEmpty(entity.getTrackedValue(VILLAGE));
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
        if (entity.requiresHome()) {
            VillageManager manager = VillageManager.get((ServerLevel) entity.level());
            if (manager.hasUnreadableSavedData()) return;
            Optional<Village> current = getHomeVillage();
            Optional<Village> target = getHome()
                    .filter(home -> home.dimension() == entity.level().dimension())
                    .flatMap(home -> manager.findNearestVillage(home.pos(), Village.BORDER_MARGIN))
                    .or(() -> current.filter(village -> village.isWithinBorder(entity)))
                    .or(() -> manager.findNearestVillage(entity));

            target.ifPresent(v -> {
                if (current.filter(existing -> existing.getId() == v.getId()).isEmpty()) {
                    leaveVillage();
                }
                if (authoritativeHomeClaim) {
                    v.updateResidentAfterClaim(entity);
                } else if (!v.updateResident(entity)) {
                    // A duplicate memory does not own this position's POI ticket. Forget it without
                    // releasing the ticket retained for the canonical resident.
                    getHome().ifPresent(this::invalidateHome);
                }
                entity.setTrackedValue(VILLAGE, v.getId());
            });
        }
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
        if (VillageManager.get((ServerLevel) entity.level()).hasUnreadableSavedData()) return;
        getHomeVillage().ifPresent(village -> village.removeResident(entity));
        entity.setTrackedValue(VILLAGE, -1);
    }

    public void tick() {
        boolean reconcileHome = (entity.tickCount == 1 || entity.tickCount % 600 == 0) && entity.requiresHome();
        boolean updateReputation = entity.tickCount % 1200 == 0;
        if (!reconcileHome && !updateReputation) return;
        if (VillageManager.get((ServerLevel) entity.level()).hasUnreadableSavedData()) return;
        //report buildings close by
        if (reconcileHome) {
            Optional<Village> village = getHomeVillage();
            if (entity.tickCount % 600 == 0
                    && (village.isEmpty() && Config.getInstance().enableAutoScanByDefault
                    || village.filter(Village::isAutoScan).isPresent())) {
                reportBuildings();
            }

            if (village.filter(v -> v.isResidentHomeCurrent(entity)).isEmpty()) {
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
        if (VillageManager.get((ServerLevel) entity.level()).hasUnreadableSavedData()) return;
        if (!entity.requiresHome()) {
            entity.sendChatMessage(player, "interaction.sethome.temporary");
            return;
        }

        reconcileVillageMembership();

        ServerLevel level = (ServerLevel) player.level();
        Optional<GlobalPos> previousHome = getHome();
        if (trySetHome(level, player.blockPosition())) {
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
        PoiManager poiManager = level.getPoiManager();
        Optional<GlobalPos> previousHome = entity.getBrain().getMemoryInternal(MemoryModuleType.HOME);
        Optional<BlockPos> rememberedHome = previousHome
                .filter(home -> home.dimension().equals(level.dimension()))
                .map(GlobalPos::pos)
                .filter(home -> mayReleaseHomePoiAt(level, home))
                .filter(home -> home.distSqr(searchOrigin) <= 64.0D)
                .filter(home -> poiManager.exists(home, type -> type.is(PoiTypes.HOME)))
                .filter(home -> BedPoiCompatibility.isAvailableHomePoiState(level.getBlockState(home)));

        Optional<BlockPos> selectedHome = Stream.concat(
                        poiManager.findAll(
                                type -> type.is(PoiTypes.HOME),
                                pos -> BedPoiCompatibility.isAvailableHomePoiState(level.getBlockState(pos)),
                                searchOrigin,
                                8,
                                PoiManager.Occupancy.HAS_SPACE
                        ),
                        rememberedHome.stream()
                )
                .distinct()
                .sorted(Comparator.comparingDouble(pos -> pos.distSqr(searchOrigin)))
                .filter(pos -> canReachBed(level, pos))
                .findFirst();
        if (selectedHome.isEmpty()) {
            return false;
        }

        BlockPos home = selectedHome.orElseThrow();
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
            }
            return true;
        }
        if (claimedHome.filter(home::equals).isEmpty()) {
            return false;
        }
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
