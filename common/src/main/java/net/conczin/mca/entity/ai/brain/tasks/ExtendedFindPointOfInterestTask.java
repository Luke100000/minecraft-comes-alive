package net.conczin.mca.entity.ai.brain.tasks;

import com.google.common.collect.ImmutableMap;
import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.BedPoiCompatibility;
import net.conczin.mca.entity.ai.navigation.MCAGroundPathNavigation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.DebugPackets;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.pathfinder.Path;

import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class ExtendedFindPointOfInterestTask extends Behavior<VillagerEntityMCA> {
    public static final int POI_SORTING_RADIUS = 48;
    private static final int MAX_POSITIONS_PER_RUN = 5;
    private static final int POSITION_EXPIRE_INTERVAL = 200;
    private final Consumer<VillagerEntityMCA> onFinish;
    private final BiPredicate<VillagerEntityMCA, BlockPos> predicate;

    private final Predicate<Holder<PoiType>> poiType;
    private final MemoryModuleType<GlobalPos> targetMemoryModuleType;
    private final boolean onlyRunIfAdult;
    private final Optional<Byte> entityStatus;
    private final Long2ObjectMap<RetryMarker> foundPositionsToExpiry = new Long2ObjectOpenHashMap<>();
    private long positionExpireTimeLimit;

    public ExtendedFindPointOfInterestTask(Predicate<Holder<PoiType>> poiType, MemoryModuleType<GlobalPos> moduleType, boolean onlyRunIfAdult, Optional<Byte> entityStatus, Consumer<VillagerEntityMCA> onFinish) {
        this(poiType, moduleType, onlyRunIfAdult, entityStatus, onFinish, (e, p) -> true);
    }

    public ExtendedFindPointOfInterestTask(Predicate<Holder<PoiType>> poiType, MemoryModuleType<GlobalPos> moduleType, boolean onlyRunIfAdult, Optional<Byte> entityStatus, Consumer<VillagerEntityMCA> onFinish, BiPredicate<VillagerEntityMCA, BlockPos> predicate) {
        super(create(moduleType));

        this.onFinish = onFinish;
        this.predicate = predicate;
        this.poiType = poiType;
        this.targetMemoryModuleType = moduleType;
        this.onlyRunIfAdult = onlyRunIfAdult;
        this.entityStatus = entityStatus;
    }

    private static ImmutableMap<MemoryModuleType<?>, MemoryStatus> create(MemoryModuleType<GlobalPos> firstModule) {
        ImmutableMap.Builder<MemoryModuleType<?>, MemoryStatus> builder = ImmutableMap.builder();
        builder.put(firstModule, MemoryStatus.VALUE_ABSENT);
        return builder.build();
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel serverWorld, VillagerEntityMCA pathAwareEntity) {
        if (this.onlyRunIfAdult && pathAwareEntity.isBaby()) {
            return false;
        }
        if (this.positionExpireTimeLimit == 0L) {
            this.positionExpireTimeLimit = pathAwareEntity.level().getGameTime() + (long) serverWorld.random.nextInt(POSITION_EXPIRE_INTERVAL);
            return false;
        }
        return serverWorld.getGameTime() >= this.positionExpireTimeLimit;
    }


    @Override
    protected void start(ServerLevel serverWorld, VillagerEntityMCA villager, long l) {
        this.positionExpireTimeLimit = l + POSITION_EXPIRE_INTERVAL + (long) serverWorld.getRandom().nextInt(POSITION_EXPIRE_INTERVAL);
        PoiManager pointOfInterestStorage = serverWorld.getPoiManager();
        this.foundPositionsToExpiry.long2ObjectEntrySet().removeIf(entry -> !entry.getValue().isAttempting(l));
        Predicate<BlockPos> predicate = blockPos -> {
            RetryMarker retryMarker = this.foundPositionsToExpiry.get(blockPos.asLong());
            if (retryMarker != null) {
                if (!retryMarker.shouldRetry(l)) {
                    return false;
                }
                retryMarker.setAttemptTime(l);
            }
            return this.predicate.test(villager, blockPos);
        };
        Set<Pair<Holder<PoiType>, BlockPos>> set = pointOfInterestStorage
                .findAllClosestFirstWithType(this.poiType, predicate, villager.blockPosition(), POI_SORTING_RADIUS, PoiManager.Occupancy.HAS_SPACE)
                // Skip unavailable beds before spending the pathfinding budget.
                .filter(poi -> isValidPoi(serverWorld, poi.getSecond()))
                .limit(MAX_POSITIONS_PER_RUN)
                .collect(Collectors.toSet());
        Path path = probePoiCandidates(villager, set);
        if (path != null && path.canReach()) {
            BlockPos blockPos2 = path.getTarget();
            pointOfInterestStorage.getType(blockPos2).ifPresent(pointOfInterestType -> {
                Optional<BlockPos> claimedPosition = pointOfInterestStorage.take(this.poiType, (typeRegistryEntry, otherPos) -> {
                    return otherPos.equals(blockPos2);
                }, blockPos2, 1);

                finishClaim(claimedPosition, claimedPos -> {
                    villager.getBrain().setMemory(this.targetMemoryModuleType, GlobalPos.of(serverWorld.dimension(), claimedPos));
                    this.entityStatus.ifPresent(statusByte -> serverWorld.broadcastEntityEvent(villager, statusByte));
                    this.foundPositionsToExpiry.clear();
                    DebugPackets.sendPoiTicketCountPacket(serverWorld, claimedPos);
                    onFinish.accept(villager);
                });
            });
        } else {
            for (Pair<Holder<PoiType>, BlockPos> blockPos2 : set) {
                this.foundPositionsToExpiry.computeIfAbsent(blockPos2.getSecond().asLong(), m -> new RetryMarker(villager.level().random, l));
            }
        }
    }

    @Nullable
    static Path probePoiCandidates(PathfinderMob mob, Set<Pair<Holder<PoiType>, BlockPos>> candidates) {
        if (candidates.isEmpty()) return null;

        var positions = new HashSet<BlockPos>(candidates.size());
        int reachRange = 1;
        for (var candidate : candidates) {
            positions.add(candidate.getSecond());
            reachRange = Math.max(reachRange, candidate.getFirst().value().validRange());
        }
        // Discovery must not take ownership of the active command's replan destination.
        return MCAGroundPathNavigation.probePath(mob.getNavigation(), positions, reachRange);
    }

    static void finishClaim(Optional<BlockPos> claimedPosition, Consumer<BlockPos> onClaimed) {
        claimedPosition.ifPresent(onClaimed);
    }

    private boolean isValidPoi(ServerLevel level, BlockPos pos) {
        if (this.targetMemoryModuleType != MemoryModuleType.HOME) {
            return true;
        }

        // The POI index can report beds in unloaded chunks. Read only loaded terrain.
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && BedPoiCompatibility.isAvailableHomePoiState(chunk.getBlockState(pos));
    }

    static class RetryMarker {
        private static final int MIN_DELAY = 40;
        private static final int ATTEMPT_DURATION = 400;
        private final RandomSource random;
        private long previousAttemptAt;
        private long nextScheduledAttemptAt;
        private int currentDelay;

        RetryMarker(RandomSource random, long time) {
            this.random = random;
            this.setAttemptTime(time);
        }

        public void setAttemptTime(long time) {
            this.previousAttemptAt = time;
            int i = this.currentDelay + this.random.nextInt(MIN_DELAY) + MIN_DELAY;
            this.currentDelay = Math.min(i, ATTEMPT_DURATION);
            this.nextScheduledAttemptAt = time + (long) this.currentDelay;
        }

        public boolean isAttempting(long time) {
            return time - this.previousAttemptAt < ATTEMPT_DURATION;
        }

        public boolean shouldRetry(long time) {
            return time >= this.nextScheduledAttemptAt;
        }
    }
}
