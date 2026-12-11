package net.conczin.mca.server;

import com.google.gson.Gson;
import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.embedded.EmbeddedChannel;
import net.conczin.mca.CommonConfig;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.destiny.DestinyDestination;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.conczin.mca.network.c2s.DestinyMessage;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdPieces;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class DestinyLocationResolverGameTests {
    private static final Gson GSON = new Gson();

    private DestinyLocationResolverGameTests() {
    }

    @GameTest(batch = "mca_destiny_dimensions", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void plainsVillagePlacementIsDimensionSpecific(GameTestHelper helper) {
        Registry<Structure> structures = helper.getLevel().registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Holder.Reference<Structure> plainsVillage = structures.get(Identifier.parse("minecraft:village_plains"))
                .orElseThrow();
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);

        boolean overworldHasVillages = !overworld.getChunkSource().getGeneratorState()
                .getPlacementsForStructure(plainsVillage).isEmpty();
        // 26.3's GameTest world uses FLAT_ALL_DIMENSIONS. Its Overworld does
        // not necessarily generate village structures, even though the village
        // is present in the registry. The resolver must follow the *actual*
        // generator, rather than invent an unreachable destination.
        helper.assertTrue(overworldHasVillages
                        || overworld.getChunkSource().getGenerator() instanceof FlatLevelSource,
                "a non-flat Overworld unexpectedly has no plains village placements");
        helper.assertTrue(
                nether != null && nether.getChunkSource().getGeneratorState().getPlacementsForStructure(plainsVillage).isEmpty(),
                "plains village should not have Nether placements"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_dimensions", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void resolverUsesGeneratorPlacementsForDestinationDimensions(GameTestHelper helper) {
        CommonConfig config = new CommonConfig();
        config.destinySpawnLocations = List.of("somewhere", "minecraft:village_plains");
        config.autoDiscoverDestinyLocations = false;

        List<DestinyDestination> destinations = DestinyLocationResolver.resolve(helper.getLevel().getServer(), config);

        helper.assertTrue(
                destinations.contains(new DestinyDestination("somewhere", Optional.empty())),
                "somewhere should stay dimensionless"
        );
        helper.assertTrue(
                destinations.contains(new DestinyDestination("minecraft:village_plains", Optional.of(Level.OVERWORLD)))
                        == hasPlainsVillagePlacement(helper.getLevel().getServer().overworld()),
                "plains village availability must match the Overworld generator"
        );
        helper.assertTrue(
                !destinations.contains(new DestinyDestination("minecraft:village_plains", Optional.of(Level.NETHER))),
                "plains village must not resolve to Nether"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_dimensions", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void structureTagUsesMemberPlacementsForDestinationDimensions(GameTestHelper helper) {
        CommonConfig config = new CommonConfig();
        config.destinySpawnLocations = List.of("#minecraft:village");
        config.autoDiscoverDestinyLocations = false;

        List<DestinyDestination> destinations = DestinyLocationResolver.resolve(helper.getLevel().getServer(), config);

        helper.assertTrue(
                destinations.contains(new DestinyDestination("#minecraft:village", Optional.of(Level.OVERWORLD))),
                "village tag should resolve to Overworld"
        );
        helper.assertTrue(
                !destinations.contains(new DestinyDestination("#minecraft:village", Optional.of(Level.NETHER))),
                "village tag must not resolve to Nether"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_dimensions", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void dimensionBlacklistRemovesValidDestinationDimension(GameTestHelper helper) {
        CommonConfig config = GSON.fromJson("""
                {
                  "destinySpawnLocations": ["minecraft:bastion_remnant"],
                  "autoDiscoverDestinyLocations": false,
                  "destinyDimensionBlacklist": ["minecraft:the_nether"]
                }
                """, CommonConfig.class);

        List<DestinyDestination> destinations = DestinyLocationResolver.resolve(helper.getLevel().getServer(), config);

        helper.assertTrue(
                !destinations.contains(new DestinyDestination("minecraft:bastion_remnant", Optional.of(Level.NETHER))),
                "dimension blacklist should remove valid Nether destinations"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_dimensions", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void overworldOnlyKeepsDimensionlessAndOverworldDestinations(GameTestHelper helper) {
        CommonConfig config = GSON.fromJson("""
                {
                  "destinySpawnLocations": ["somewhere", "minecraft:village_plains", "minecraft:bastion_remnant"],
                  "autoDiscoverDestinyLocations": false,
                  "destinyOverworldOnly": true
                }
                """, CommonConfig.class);

        List<DestinyDestination> destinations = DestinyLocationResolver.resolve(helper.getLevel().getServer(), config);

        helper.assertTrue(
                destinations.contains(new DestinyDestination("somewhere", Optional.empty())),
                "Overworld-only mode should keep dimensionless choices"
        );
        helper.assertTrue(
                destinations.contains(new DestinyDestination("minecraft:village_plains", Optional.of(Level.OVERWORLD)))
                        == hasPlainsVillagePlacement(helper.getLevel().getServer().overworld()),
                "Overworld-only mode must respect actual Overworld structure placements"
        );
        helper.assertTrue(
                !destinations.contains(new DestinyDestination("minecraft:bastion_remnant", Optional.of(Level.NETHER))),
                "Overworld-only mode should remove non-Overworld destinations"
        );
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_dimensions", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cachedDestinationsStayStableUntilExplicitRefresh(GameTestHelper helper) {
        CommonConfig config = new CommonConfig();
        config.destinySpawnLocations = List.of("somewhere");
        config.autoDiscoverDestinyLocations = false;

        var server = helper.getLevel().getServer();
        try {
            DestinyLocationResolver.refreshCachedDestinations(server, config);
            List<DestinyDestination> cached = DestinyLocationResolver.getCachedDestinations(server);

            config.destinySpawnLocations = List.of("minecraft:village_plains");

            helper.assertTrue(
                    cached.equals(DestinyLocationResolver.getCachedDestinations(server)),
                    "cached Destiny destinations should not be recomputed when config changes"
            );
            helper.assertTrue(
                    cached.equals(List.of(new DestinyDestination("somewhere", Optional.empty()))),
                    "cached Destiny destinations should preserve the startup snapshot"
            );
        } finally {
            DestinyLocationResolver.refreshCachedDestinations(server, Config.getInstance());
        }
        helper.succeed();
    }

    private static boolean hasPlainsVillagePlacement(ServerLevel level) {
        Registry<Structure> structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Holder.Reference<Structure> village = structures.get(Identifier.parse("minecraft:village_plains"))
                .orElseThrow();
        return !level.getChunkSource().getGeneratorState().getPlacementsForStructure(village).isEmpty();
    }

    @GameTest(batch = "mca_destiny_concurrency", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void differentPlayersKeepIndependentRumorRequestsForSameVillager(GameTestHelper helper) {
        ServerLevel world = helper.getLevel().getServer().overworld();
        var structures = world.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var desertVillage = structures.get(Identifier.parse("minecraft:village_desert")).orElseThrow();
        helper.assertTrue(!world.getChunkSource().getGeneratorState().getPlacementsForStructure(desertVillage).isEmpty(),
                "the desert GameTest Overworld must have an eligible village placement");
        var village = HolderSet.direct(desertVillage);
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        UUID villager = UUID.randomUUID();
        UUID firstPlayer = UUID.randomUUID();
        UUID secondPlayer = UUID.randomUUID();
        try (var locator = new AsyncStructureLocator(world.getServer())) {
            var destiny = locator.locate(firstPlayer, world, origin, village, 0);
            var first = locator.locateRumor(villager, firstPlayer, world, origin, village, 0);
            var second = locator.locateRumor(villager, secondPlayer, world, origin, village, 0);
            helper.assertTrue(!first.isDone() && !second.isDone() && !destiny.isDone(),
                    "all requests should remain pending until server-thread delivery");

            var repeatedFirst = locator.locateRumor(villager, firstPlayer, world, origin, village, 0);
            helper.assertTrue(first.isCancelled(), "repeating a rumour for the same pair should replace it");
            helper.assertTrue(!second.isDone() && !repeatedFirst.isDone() && !destiny.isDone(),
                    "replacing a rumour must leave other players and Destiny alone");

            locator.cancel(firstPlayer);
            helper.assertTrue(destiny.isCancelled() && !repeatedFirst.isDone(),
                    "cancelling Destiny must leave the player's rumour pending");
            helper.succeed();
        }
    }

    @GameTest(batch = "mca_destiny_concurrency", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 1200)
    public static void concurrentStructureSearchesDoNotHeadOfLineBlock(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ServerLevel overworld = server.overworld();
        Registry<Structure> structures = overworld.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Holder.Reference<Structure> stronghold = structures.get(Identifier.parse("minecraft:stronghold"))
                .orElseThrow();
        Holder.Reference<Structure> desertVillage = structures.get(Identifier.parse("minecraft:village_desert"))
                .orElseThrow();
        ChunkGeneratorStructureState state = overworld.getChunkSource().getGeneratorState();
        helper.assertTrue(!state.getPlacementsForStructure(desertVillage).isEmpty(),
                "the fast search must have an eligible village placement");
        ConcentricRingsStructurePlacement ringsPlacement = state.getPlacementsForStructure(stronghold).stream()
                .filter(ConcentricRingsStructurePlacement.class::isInstance)
                .map(ConcentricRingsStructurePlacement.class::cast)
                .findFirst()
                .orElseThrow();

        CompletableFuture<List<ChunkPos>> previousRings = state.ringPositions.get(ringsPlacement);
        CompletableFuture<List<ChunkPos>> stalledGate = new CompletableFuture<>();
        state.ringPositions.put(ringsPlacement, stalledGate);

        AsyncStructureLocator locator = new AsyncStructureLocator(server);
        AtomicBoolean cleanedUp = new AtomicBoolean(false);
        Runnable cleanup = () -> {
            if (cleanedUp.compareAndSet(false, true)) {
                if (previousRings != null) {
                    state.ringPositions.put(ringsPlacement, previousRings);
                } else {
                    state.ringPositions.remove(ringsPlacement);
                }
                locator.close();
            }
        };

        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        UUID owner1 = UUID.randomUUID();
        UUID owner2 = UUID.randomUUID();
        UUID owner3 = UUID.randomUUID();
        UUID owner4 = UUID.randomUUID();
        UUID fastOwner = UUID.randomUUID();
        UUID postCancelOwner = UUID.randomUUID();

        CompletableFuture<Optional<BlockPos>> stalled1 = locator.locate(owner1, overworld, origin, HolderSet.direct(stronghold), 1);
        CompletableFuture<Optional<BlockPos>> stalled2 = locator.locate(owner2, overworld, origin, HolderSet.direct(stronghold), 1);
        CompletableFuture<Optional<BlockPos>> stalled3 = locator.locate(owner3, overworld, origin, HolderSet.direct(stronghold), 1);

        @SuppressWarnings("unchecked")
        CompletableFuture<Optional<BlockPos>>[] dynamicFutures = new CompletableFuture[3];
        int[] stage = {0};
        int[] ticks = {0};

        helper.onEachTick(() -> {
            if (cleanedUp.get()) {
                return;
            }
            try {
                int elapsed = ++ticks[0];
                if (elapsed > 800) {
                    cleanup.run();
                    helper.fail("AsyncStructureLocator head-of-line blocked or leaked permits at stage " + stage[0]);
                    return;
                }
                if (stage[0] == 0) {
                    dynamicFutures[0] = locator.locate(fastOwner, overworld, origin, HolderSet.direct(desertVillage), 0);
                    stage[0] = 1;
                } else if (stage[0] == 1 && dynamicFutures[0].isDone()) {
                    helper.assertTrue(!dynamicFutures[0].isCancelled() && !dynamicFutures[0].isCompletedExceptionally(),
                            "concurrent fast search failed or was cancelled");
                    helper.assertTrue(!stalled1.isDone(),
                            "stalled ring search should still be waiting when concurrent search completes");

                    dynamicFutures[1] = locator.locate(owner4, overworld, origin, HolderSet.direct(stronghold), 1);
                    stage[0] = 2;
                } else if (stage[0] == 2) {
                    locator.cancel(owner1);
                    locator.cancel(owner2);
                    locator.cancel(owner3);
                    locator.cancel(owner4);
                    helper.assertTrue(stalled1.isCancelled() && stalled2.isCancelled()
                                    && stalled3.isCancelled() && dynamicFutures[1].isCancelled(),
                            "cancelling owners must cancel their result futures");

                    dynamicFutures[2] = locator.locate(postCancelOwner, overworld, origin, HolderSet.direct(desertVillage), 0);
                    stage[0] = 3;
                } else if (stage[0] == 3 && dynamicFutures[2].isDone()) {
                    helper.assertTrue(!dynamicFutures[2].isCancelled() && !dynamicFutures[2].isCompletedExceptionally(),
                            "cancelled searches must release concurrency permits for subsequent searches");
                    cleanup.run();
                    helper.succeed();
                }
            } catch (Throwable t) {
                cleanup.run();
                throw t;
            }
        });
    }

    @GameTest(batch = "mca_destiny_auth", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unauthenticatedDestinyMessageIsRejected(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ServerLevel overworld = server.overworld();
        Registry<Structure> structures = overworld.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Holder.Reference<Structure> stronghold = structures.get(Identifier.parse("minecraft:stronghold"))
                .orElseThrow();
        ChunkGeneratorStructureState state = overworld.getChunkSource().getGeneratorState();
        ConcentricRingsStructurePlacement ringsPlacement = state.getPlacementsForStructure(stronghold).stream()
                .filter(ConcentricRingsStructurePlacement.class::isInstance)
                .map(ConcentricRingsStructurePlacement.class::cast)
                .findFirst()
                .orElseThrow();

        CompletableFuture<List<ChunkPos>> previousRings = state.ringPositions.get(ringsPlacement);
        CompletableFuture<List<ChunkPos>> stalledGate = new CompletableFuture<>();
        state.ringPositions.put(ringsPlacement, stalledGate);

        Vec3 startPos = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 2, 2)));
        ServerPlayer player = new FakePlayer(overworld, new GameProfile(UUID.randomUUID(), "destiny-unauth")) {
            @Override
            public PermissionSet permissions() {
                return PermissionSet.NO_PERMISSIONS;
            }

            @Override
            public boolean teleportTo(ServerLevel level, double x, double y, double z, Set<Relative> relativeMovements, float yRot, float xRot, boolean resetCamera) {
                boolean result = super.teleportTo(level, x, y, z, relativeMovements, yRot, xRot, resetCamera);
                this.snapTo(x, y, z, yRot, xRot);
                return result;
            }
        };
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(startPos);

        CommonConfig testConfig = new CommonConfig();
        testConfig.destinySpawnLocations = List.of("somewhere", "minecraft:village_plains");
        testConfig.autoDiscoverDestinyLocations = false;

        try {
            DestinyLocationResolver.refreshCachedDestinations(server, testConfig);
            ServerInteractionManager.getInstance().clearDestinySession(player.getUUID());
            PlayerSaveData.get(player).setEntityDataSet(true);

            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 600));
            player.addEffect(new MobEffectInstance(MobEffects.HEALTH_BOOST, 600));

            ServerPlayer.RespawnConfig initialRespawn = player.getRespawnConfig();
            var initialRespawnDim = initialRespawn == null ? Level.OVERWORLD : initialRespawn.respawnData().dimension();

            CompletableFuture<Optional<BlockPos>> sentinelSearch = MCA.getStructureLocator().locate(
                    player.getUUID(), overworld, helper.absolutePos(BlockPos.ZERO), HolderSet.direct(stronghold), 1
            );

            DestinyDestination villageDestination = new DestinyDestination("minecraft:village_plains", Optional.of(Level.OVERWORLD));
            DestinyMessage.select(villageDestination).handle(player);
            DestinyMessage.close().handle(player);

            helper.assertTrue(!sentinelSearch.isCancelled() && !sentinelSearch.isDone(),
                    "unauthenticated DestinyMessage.select must not cancel or start structure searches");
            helper.assertTrue(player.position().equals(startPos),
                    "unauthenticated DestinyMessage must not teleport player");
            ServerPlayer.RespawnConfig finalRespawn = player.getRespawnConfig();
            var finalRespawnDim = finalRespawn == null ? Level.OVERWORLD : finalRespawn.respawnData().dimension();
            helper.assertTrue(Objects.equals(finalRespawn, initialRespawn)
                            && Objects.equals(finalRespawnDim, initialRespawnDim),
                    "unauthenticated DestinyMessage must not modify respawn position");
            helper.assertTrue(player.hasEffect(MobEffects.INVISIBILITY) && player.hasEffect(MobEffects.HEALTH_BOOST),
                    "unauthenticated DestinyMessage.close must not clear player effects");
        } finally {
            MCA.getStructureLocator().cancel(player.getUUID());
            ServerInteractionManager.getInstance().clearDestinySession(player.getUUID());
            if (previousRings != null) {
                state.ringPositions.put(ringsPlacement, previousRings);
            } else {
                state.ringPositions.remove(ringsPlacement);
            }
            DestinyLocationResolver.refreshCachedDestinations(server, Config.getInstance());
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_negative_y", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void destinyTeleportSupportsNegativeYAndRejectsVoid(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        BlockPos columnOrigin = helper.absolutePos(new BlockPos(1, 0, 1));
        int x = columnOrigin.getX();
        int z = columnOrigin.getZ();
        overworld.getChunk(x >> 4, z >> 4);

        Map<Integer, BlockState> savedColumn = new HashMap<>();
        int minY = overworld.getMinY();
        int maxY = overworld.getMaxY();
        for (int y = minY; y <= maxY; y++) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockState state = overworld.getBlockState(pos);
            if (!state.isAir()) {
                savedColumn.put(y, state);
                overworld.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }

        try {
            BlockPos deepFloor = new BlockPos(x, -52, z);
            overworld.setBlock(deepFloor, Blocks.DEEPSLATE_BRICKS.defaultBlockState(), 2);

            Optional<BlockPos> ancientCityLanding = DestinyMessage.resolveSafeTeleportPos(
                    overworld, "minecraft:ancient_city", new BlockPos(x, 64, z)
            );
            helper.assertTrue(
                    ancientCityLanding.equals(Optional.of(new BlockPos(x, -51, z))),
                    "ancient_city teleport should land on negative-Y floor at Y=-51, got " + ancientCityLanding
            );

            overworld.setBlock(deepFloor, Blocks.AIR.defaultBlockState(), 2);

            Optional<BlockPos> voidAncientCity = DestinyMessage.resolveSafeTeleportPos(
                    overworld, "minecraft:ancient_city", new BlockPos(x, 64, z)
            );
            Optional<BlockPos> voidSurface = DestinyMessage.resolveSafeTeleportPos(
                    overworld, "minecraft:village_plains", new BlockPos(x, 64, z)
            );
            helper.assertTrue(voidAncientCity.isEmpty(),
                    "ancient_city teleport over all-air void column must return empty, got " + voidAncientCity);
            helper.assertTrue(voidSurface.isEmpty(),
                    "surface teleport over all-air void column must return empty, got " + voidSurface);
        } finally {
            overworld.setBlock(new BlockPos(x, -52, z), Blocks.AIR.defaultBlockState(), 2);
            for (Map.Entry<Integer, BlockState> entry : savedColumn.entrySet()) {
                overworld.setBlock(new BlockPos(x, entry.getKey(), z), entry.getValue(), 2);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_destiny_async_failure", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void failedAsyncDestinationSelectionSettlesPendingSession(GameTestHelper helper) {
        runGatedDestinyFailures(helper, GatedFailure.LOOKUP);
    }

    @GameTest(batch = "mca_destiny_async_departure", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 200)
    public static void departedPlayerCannotReceiveLateDestinyTeleport(GameTestHelper helper) {
        runGatedDestinyFailures(helper, GatedFailure.DEPARTURE);
    }

    @GameTest(batch = "mca_destiny_async_disabled", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 200)
    public static void disablingDestinyWhilePendingPreventsTeleport(GameTestHelper helper) {
        runGatedDestinyFailures(helper, GatedFailure.DISABLED);
    }

    @GameTest(batch = "mca_destiny_async_travel", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 200)
    public static void destinyCompletesOnlyForPlayerWhoReachedTargetLevel(GameTestHelper helper) {
        runGatedDestinyFailures(helper, GatedFailure.TRAVEL);
    }

    private enum GatedFailure {
        LOOKUP, DEPARTURE, DISABLED, TRAVEL
    }

    private static void runGatedDestinyFailures(GameTestHelper helper, GatedFailure scenario) {
        var server = helper.getLevel().getServer();
        ServerLevel overworld = server.overworld();
        DestinyDestination destination = new DestinyDestination("minecraft:stronghold", Optional.of(Level.OVERWORLD));
        Holder.Reference<Structure> stronghold = overworld.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                .get(Identifier.parse(destination.location())).orElseThrow();
        ChunkGeneratorStructureState state = overworld.getChunkSource().getGeneratorState();
        ConcentricRingsStructurePlacement ringsPlacement = state.getPlacementsForStructure(stronghold).stream()
                .filter(ConcentricRingsStructurePlacement.class::isInstance)
                .map(ConcentricRingsStructurePlacement.class::cast)
                .findFirst().orElseThrow();

        CompletableFuture<List<ChunkPos>> ringGate = new CompletableFuture<>();
        CompletableFuture<List<ChunkPos>> previousRings = state.ringPositions.get(ringsPlacement);
        boolean originalAllowTeleport = Config.getInstance().allowDestinyTeleportation;
        CommonConfig testConfig = new CommonConfig();
        testConfig.destinySpawnLocations = List.of(destination.location());
        testConfig.autoDiscoverDestinyLocations = false;
        ServerInteractionManager interactionManager = ServerInteractionManager.getInstance();
        DestinyTestPlayer first = new DestinyTestPlayer(overworld, "destiny-first");
        ServerLevel secondLevel = scenario == GatedFailure.TRAVEL
                ? Objects.requireNonNull(server.getLevel(Level.NETHER)) : overworld;
        DestinyTestPlayer second = new DestinyTestPlayer(secondLevel, "destiny-second");
        second.declineDimensionChange = scenario == GatedFailure.TRAVEL;
        Vec3 startPos = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 2, 2)));
        first.setPos(startPos);
        second.setPos(startPos);

        GatedStronghold strongholdTarget;
        try {
            strongholdTarget = scenario == GatedFailure.LOOKUP
                    ? null : prepareGatedStronghold(overworld, stronghold, ringsPlacement);
        } catch (Throwable error) {
            try {
                first.channel.finishAndReleaseAll();
            } finally {
                second.channel.finishAndReleaseAll();
            }
            throw error;
        }
        Runnable cleanup = () -> {
            try {
                interactionManager.clearDestinySession(first.getUUID());
                interactionManager.clearDestinySession(second.getUUID());
                first.channel.finishAndReleaseAll();
                second.channel.finishAndReleaseAll();
            } finally {
                try {
                    if (strongholdTarget != null) {
                        strongholdTarget.restore().run();
                    }
                } finally {
                    if (previousRings != null) {
                        state.ringPositions.put(ringsPlacement, previousRings);
                    } else {
                        state.ringPositions.remove(ringsPlacement);
                    }
                    Config.getInstance().allowDestinyTeleportation = originalAllowTeleport;
                    DestinyLocationResolver.refreshCachedDestinations(server, Config.getInstance());
                }
            }
        };

        try {
            state.ringPositions.put(ringsPlacement, ringGate);
            DestinyLocationResolver.refreshCachedDestinations(server, testConfig);
            Config.getInstance().allowDestinyTeleportation = true;
            for (DestinyTestPlayer player : List.of(first, second)) {
                helper.assertTrue(player.connection.isAcceptingMessages(), "Destiny selection requires a live play connection");
                PlayerSaveData.get(player).setEntityDataSet(false);
                player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 600));
                player.addEffect(new MobEffectInstance(MobEffects.HEALTH_BOOST, 600));
                ServerInteractionManager.launchDestiny(player);
                DestinyMessage.select(destination).handle(player);
                helper.assertTrue(interactionManager.hasPendingDestinyTeleport(player),
                        "authorized stronghold selection must await the gated search");
            }
            switch (scenario) {
                case LOOKUP -> {
                    // The locator's cancel path completes the actual packet's future exceptionally.
                    MCA.getStructureLocator().cancel(first.getUUID());
                    assertFailedDestinySelection(helper, first, startPos);
                }
                case DEPARTURE -> {
                    first.channel.close().syncUninterruptibly();
                    helper.assertTrue(!first.connection.isAcceptingMessages() && !first.hasDisconnected() && !first.isRemoved(),
                            "closed channel must precede vanilla's player logout and entity removal");
                    second.setServerLevel(Objects.requireNonNull(server.getLevel(Level.NETHER)));
                }
                case DISABLED -> Config.getInstance().allowDestinyTeleportation = false;
                case TRAVEL -> { }
            }
            ringGate.complete(strongholdTarget == null ? List.of() : List.of(strongholdTarget.chunk()));

            BooleanSupplier searchesFinished = () -> !interactionManager.hasPendingDestinyTeleport(first)
                    && !interactionManager.hasPendingDestinyTeleport(second);
            // The GameTest server runs unpaced ticks while the structure lookup uses real worker time.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            server.managedBlock(() -> searchesFinished.getAsBoolean() || System.nanoTime() >= deadline);
            helper.assertTrue(searchesFinished.getAsBoolean(),
                    "Destiny searches did not release pending selections for " + scenario);

            if (scenario == GatedFailure.DEPARTURE) {
                helper.assertTrue(first.failureMessages == 0 && first.teleports == 0
                                && !PlayerSaveData.get(first).isEntityDataSet(),
                        "closed play connection must receive no late Destiny teleport, feedback or onboarding mutations");
                helper.assertTrue(second.level() == server.getLevel(Level.NETHER),
                        "late Destiny selection must preserve the player's new world");
            } else if (scenario == GatedFailure.DISABLED) {
                assertFailedDestinySelection(helper, first, startPos);
            }
            if (scenario == GatedFailure.TRAVEL) {
                helper.assertTrue(first.teleports == 1 && strongholdTarget.landing().equals(first.blockPosition())
                                && first.getRespawnConfig() != null
                                && strongholdTarget.landing().equals(first.getRespawnConfig().respawnData().pos())
                                && PlayerSaveData.get(first).isEntityDataSet()
                                && !first.hasEffect(MobEffects.INVISIBILITY) && !first.hasEffect(MobEffects.HEALTH_BOOST)
                                && !interactionManager.hasActiveDestinySession(first),
                        "arriving at the selected destination must finish onboarding and update respawn");
                helper.assertTrue(second.teleports == 1 && second.level() == secondLevel
                                && second.getRespawnConfig() == null,
                        "declined dimension travel must not update respawn, even when teleportTo reports true");
            }
            assertFailedDestinySelection(helper, second, startPos);
            helper.assertTrue(interactionManager.hasActiveDestinySession(second),
                    "failed selection must allow retry or explicit close without another server launch");
            DestinyMessage.close().handle(second);
            helper.assertTrue(PlayerSaveData.get(second).isEntityDataSet()
                            && !second.hasEffect(MobEffects.INVISIBILITY) && !second.hasEffect(MobEffects.HEALTH_BOOST)
                            && !interactionManager.hasActiveDestinySession(second),
                    "explicit close after failure must still finish onboarding");
        } finally {
            cleanup.run();
        }
        helper.succeed();
    }

    private static void assertFailedDestinySelection(GameTestHelper helper, DestinyTestPlayer player, Vec3 startPos) {
        helper.assertTrue(!ServerInteractionManager.getInstance().hasPendingDestinyTeleport(player),
                "failed selection must release its pending request");
        helper.assertTrue(player.failureMessages == 1, "eligible player must receive exactly one Destiny failure message"
                + " (player=" + player.getUUID() + ", actual=" + player.failureMessages + ")");
        helper.assertTrue(!PlayerSaveData.get(player).isEntityDataSet(),
                "failed selection must not complete onboarding without an explicit close");
        helper.assertTrue(player.hasEffect(MobEffects.INVISIBILITY) && player.hasEffect(MobEffects.HEALTH_BOOST),
                "failed selection must preserve onboarding effects until success or explicit close");
        helper.assertTrue(player.position().equals(startPos) && player.teleports == (player.declineDimensionChange ? 1 : 0),
                "failed selection must leave the player at the original position");
    }

    private static final class DestinyTestPlayer extends FakePlayer {
        private final EmbeddedChannel channel;
        private int failureMessages;
        private int teleports;
        private boolean declineDimensionChange;

        private DestinyTestPlayer(ServerLevel level, String name) {
            super(level, new GameProfile(UUID.randomUUID(), name));
            net.minecraft.network.Connection connection = new net.minecraft.network.Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(connection);
            new ServerGamePacketListenerImpl(level.getServer(), connection, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override
                public void send(Packet<?> packet, ChannelFutureListener listener) {
                    // This GameTest exercises play connection liveness without negotiating payload codecs.
                }
            };
        }

        @Override
        public PermissionSet permissions() {
            return PermissionSet.NO_PERMISSIONS;
        }

        @Override
        public void sendSystemMessage(Component message) {
            if (message.getContents() instanceof TranslatableContents translation
                    && translation.getKey().equals("destiny.teleport.failed")) {
                failureMessages++;
            }
        }

        @Override
        public boolean teleportTo(ServerLevel level, double x, double y, double z, Set<Relative> relativeMovements,
                                  float yRot, float xRot, boolean resetCamera) {
            teleports++;
            if (declineDimensionChange && level() != level) {
                // 26.1.2 vanilla reports false on rejection. Deliberately overreport here to
                // verify Destiny still observes the player's level before completing onboarding.
                return true;
            }
            boolean result = super.teleportTo(level, x, y, z, relativeMovements, yRot, xRot, resetCamera);
            if (level() == level) {
                snapTo(x, y, z, yRot, xRot);
            }
            return result;
        }
    }

    @GameTest(batch = "mca_destiny_story_close", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 200)
    public static void destinyCloseDuringPendingSearchPreservesTeleportAndRejectsSecondSelect(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ServerLevel overworld = server.overworld();
        Registry<Structure> structures = overworld.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Holder.Reference<Structure> stronghold = structures.get(Identifier.parse("minecraft:stronghold"))
                .orElseThrow();
        ChunkGeneratorStructureState state = overworld.getChunkSource().getGeneratorState();
        ConcentricRingsStructurePlacement ringsPlacement = state.getPlacementsForStructure(stronghold).stream()
                .filter(ConcentricRingsStructurePlacement.class::isInstance)
                .map(ConcentricRingsStructurePlacement.class::cast)
                .findFirst()
                .orElseThrow();

        CompletableFuture<List<ChunkPos>> previousRings = state.ringPositions.get(ringsPlacement);
        CompletableFuture<List<ChunkPos>> stalledGate = new CompletableFuture<>();

        boolean originalAllowTeleport = Config.getInstance().allowDestinyTeleportation;
        CommonConfig testConfig = new CommonConfig();
        testConfig.destinySpawnLocations = List.of("minecraft:stronghold", "minecraft:village_plains");
        testConfig.autoDiscoverDestinyLocations = false;

        Vec3 startPos = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 2, 2)));
        DestinyTestPlayer player = new DestinyTestPlayer(overworld, "destiny-story-close");
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(startPos);

        GatedStronghold strongholdTarget;
        try {
            strongholdTarget = prepareGatedStronghold(overworld, stronghold, ringsPlacement);
        } catch (Throwable error) {
            player.channel.finishAndReleaseAll();
            throw error;
        }
        BlockPos expectedLanding = strongholdTarget.landing();
        AtomicBoolean cleanedUp = new AtomicBoolean(false);
        Runnable cleanup = () -> {
            if (cleanedUp.compareAndSet(false, true)) {
                try {
                    ServerInteractionManager.getInstance().clearDestinySession(player.getUUID());
                    player.channel.finishAndReleaseAll();
                } finally {
                    try {
                        strongholdTarget.restore().run();
                    } finally {
                        if (previousRings != null) {
                            state.ringPositions.put(ringsPlacement, previousRings);
                        } else {
                            state.ringPositions.remove(ringsPlacement);
                        }
                        Config.getInstance().allowDestinyTeleportation = originalAllowTeleport;
                        DestinyLocationResolver.refreshCachedDestinations(server, Config.getInstance());
                    }
                }
            }
        };

        try {
            state.ringPositions.put(ringsPlacement, stalledGate);
            DestinyLocationResolver.refreshCachedDestinations(server, testConfig);
            Config.getInstance().allowDestinyTeleportation = true;
            PlayerSaveData.get(player).setEntityDataSet(false);
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 600));
            player.addEffect(new MobEffectInstance(MobEffects.HEALTH_BOOST, 600));
            ServerInteractionManager.launchDestiny(player);

            DestinyMessage.select(new DestinyDestination("minecraft:stronghold", Optional.of(Level.OVERWORLD))).handle(player);
            helper.assertTrue(!ServerInteractionManager.getInstance().hasActiveDestinySession(player),
                    "first DestinyMessage.select must consume active UI session");
            helper.assertTrue(ServerInteractionManager.getInstance().hasPendingDestinyTeleport(player),
                    "first DestinyMessage.select must register pending Destiny teleport");

            // A second select while pending must be rejected without cancelling the first search.
            DestinyMessage.select(new DestinyDestination("minecraft:village_plains", Optional.of(Level.OVERWORLD))).handle(player);
            helper.assertTrue(ServerInteractionManager.getInstance().hasPendingDestinyTeleport(player),
                    "second DestinyMessage.select must be rejected while first teleport is pending");

            // Story completion sends close() before gated search finishes: effects clear & entityDataSet=true, teleport preserved.
            DestinyMessage.close().handle(player);
            helper.assertTrue(!player.hasEffect(MobEffects.INVISIBILITY) && !player.hasEffect(MobEffects.HEALTH_BOOST),
                    "DestinyMessage.close during pending teleport must still clear onboarding effects");
            helper.assertTrue(PlayerSaveData.get(player).isEntityDataSet(),
                    "DestinyMessage.close must mark entityDataSet=true even without VillagerEditorSyncRequest");
            helper.assertTrue(ServerInteractionManager.getInstance().hasPendingDestinyTeleport(player),
                    "DestinyMessage.close must not cancel pending Destiny teleport");
            helper.assertTrue(player.position().equals(startPos),
                    "player should not teleport before gated ringPositions future completes");

            stalledGate.complete(List.of(strongholdTarget.chunk()));

            int[] ticks = {0};
            helper.onEachTick(() -> {
                if (cleanedUp.get()) {
                    return;
                }
                try {
                    if (++ticks[0] > 160) {
                        cleanup.run();
                        helper.fail("pending Destiny teleport did not complete after stalledGate resolved");
                        return;
                    }
                    if (!ServerInteractionManager.getInstance().hasPendingDestinyTeleport(player)) {
                        helper.assertTrue(expectedLanding.equals(player.blockPosition()),
                                "pending Destiny teleport should move player to " + expectedLanding + ", got " + player.blockPosition());
                        helper.assertTrue(player.getRespawnConfig() != null && expectedLanding.equals(player.getRespawnConfig().respawnData().pos()),
                                "pending Destiny teleport should update respawn position to " + expectedLanding);
                        cleanup.run();
                        helper.succeed();
                    }
                } catch (Throwable t) {
                    cleanup.run();
                    throw t;
                }
            });
        } catch (Throwable t) {
            cleanup.run();
            throw t;
        }
    }

    private record GatedStronghold(ChunkPos chunk, BlockPos landing, Runnable restore) {}

    private static GatedStronghold prepareGatedStronghold(ServerLevel overworld, Holder.Reference<Structure> stronghold,
                                                        ConcentricRingsStructurePlacement ringsPlacement) {
        int freshChunkX = 2400 + Math.floorMod(UUID.randomUUID().hashCode(), 400);
        int freshChunkZ = 2400 + Math.floorMod(UUID.randomUUID().hashCode(), 400);
        ChunkPos chunk = new ChunkPos(freshChunkX, freshChunkZ);
        // This fixture exercises completion of a gated selection, not unloaded-chunk generation.
        // Own a distinct, loading-only ticket so the prepared chunk stays FULL until restoration.
        var ticketStorage = overworld.getChunkSource().ticketStorage;
        Ticket fixtureTicket = new Ticket(new TicketType(TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING),
                ChunkLevel.byStatus(ChunkStatus.FULL));
        try {
            ticketStorage.addTicket(fixtureTicket, chunk);
            LevelChunk loadedChunk = overworld.getChunk(chunk.x(), chunk.z());
            StructureStart originalStart = loadedChunk.getStartForStructure(stronghold.value());
            StructureStart syntheticStart = new StructureStart(
                    stronghold.value(),
                    chunk,
                    0,
                    new PiecesContainer(List.of(new StrongholdPieces.StartPiece(
                            RandomSource.create(0L),
                            chunk.getBlockX(2),
                            chunk.getBlockZ(2)
                    )))
            );

            BlockPos rawLocatePos = ringsPlacement.getLocatePos(chunk);
            BlockPos floor = rawLocatePos.atY(overworld.getMinY());
            BlockState originalFloor = overworld.getBlockState(floor);
            boolean needsFloor = DestinyMessage.resolveSafeTeleportPos(overworld, "minecraft:stronghold", rawLocatePos).isEmpty();
            Runnable restoreChanges = () -> {
                try {
                    loadedChunk.setStartForStructure(stronghold.value(),
                            originalStart == null ? StructureStart.INVALID_START : originalStart);
                } finally {
                    if (needsFloor) {
                        overworld.setBlock(floor, originalFloor, 2);
                    }
                }
            };
            try {
                loadedChunk.setStartForStructure(stronghold.value(), syntheticStart);
                if (needsFloor) {
                    overworld.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
                }
                BlockPos landing = DestinyMessage.resolveSafeTeleportPos(overworld, "minecraft:stronghold", rawLocatePos)
                        .orElseThrow();
                return new GatedStronghold(chunk, landing, () -> {
                    try {
                        restoreChanges.run();
                    } finally {
                        ticketStorage.removeTicket(fixtureTicket, chunk);
                    }
                });
            } catch (Throwable error) {
                restoreChanges.run();
                throw error;
            }
        } catch (Throwable error) {
            ticketStorage.removeTicket(fixtureTicket, chunk);
            throw error;
        }
    }
}
