package net.conczin.mca.server.world.data;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.gametest.GameTestEntity;
import net.conczin.mca.gametest.GameTestPoi;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.conczin.mca.MCA;
import net.conczin.mca.network.c2s.CivilRegistryPageRequest;
import net.conczin.mca.network.s2c.CivilRegistryResponse;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.brain.VillagerTasksMCA;
import net.conczin.mca.entity.ai.navigation.BedApproachTarget;
import net.conczin.mca.gametest.GameTestTerrain;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class PlayerSaveDataDimensionGameTests {
    private PlayerSaveDataDimensionGameTests() {
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void optionalOfflinePlayerLookupUsesOverworldRecordInAllDimensions(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        helper.assertTrue(nether != null && end != null, "fixture requires Nether and End levels");

        UUID offlinePlayerId = UUID.randomUUID();
        PlayerSaveData canonical = PlayerSaveData.get(overworld, offlinePlayerId);
        canonical.setChatAIPrompt("saved-offline-relative");

        for (ServerLevel level : new ServerLevel[]{overworld, nether, end}) {
            PlayerSaveData found = PlayerSaveData.getIfPresent(level, offlinePlayerId).orElse(null);
            helper.assertTrue(found == canonical,
                    "lookup from " + level.dimension().identifier() + " did not find the canonical saved player record");
            helper.assertTrue("saved-offline-relative".equals(found.getChatAIPrompt()),
                    "offline player record lost its saved data");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void netherPlayerLookupKeepsCanonicalOverworldBinding(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        helper.assertTrue(nether != null, "fixture requires the Nether level");

        UUID playerId = UUID.randomUUID();
        PlayerSaveData canonical = PlayerSaveData.get(overworld, playerId);
        ServerPlayer player = new FakePlayer(nether, new GameProfile(playerId, "dimension-test"));
        helper.assertTrue(PlayerSaveData.get(player) == canonical,
                "Nether player lookup must reuse the canonical overworld record");

        PlayerSaveData found = PlayerSaveData.getIfPresent(overworld, playerId).orElse(null);
        helper.assertTrue(found == canonical, "optional lookup must return the same saved player record");
        helper.assertTrue(found.getWorld() == overworld,
                "Nether player lookup must not change the canonical record's overworld binding");
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void missingOfflinePlayerRemainsAbsentFromEachDimension(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        helper.assertTrue(nether != null && end != null, "fixture requires Nether and End levels");

        UUID absentPlayerId = UUID.randomUUID();
        for (ServerLevel level : new ServerLevel[]{overworld, nether, end}) {
            helper.assertTrue(PlayerSaveData.getIfPresent(level, absentPlayerId).isEmpty(),
                    "optional lookup created a saved player record in " + level.dimension().identifier());
        }

        PlayerSaveData created = PlayerSaveData.get(overworld, absentPlayerId);
        created.setChatAIPrompt("newly-created-relative");
        for (ServerLevel level : new ServerLevel[]{overworld, nether, end}) {
            helper.assertTrue(PlayerSaveData.getIfPresent(level, absentPlayerId).orElse(null) == created,
                    "an earlier missing lookup hid the newly created player record");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void optionalCorruptLookupPreservesOriginalSave(GameTestHelper helper) throws IOException {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        UUID playerId = UUID.randomUUID();
        Path file = overworld.getServer().getWorldPath(LevelResource.ROOT)
                .resolve(PlayerSaveData.getRelativeSavePath(playerId));
        byte[] original = {0x1f, (byte) 0x8b, 0x08, 0x00, 0x11};
        Files.createDirectories(file.getParent());
        Files.write(file, original, StandardOpenOption.CREATE_NEW);
        try {
            helper.assertTrue(PlayerSaveData.getIfPresent(overworld, playerId).isEmpty(),
                    "a corrupt save must not become an optional player record");
            PlayerSaveData loaded = PlayerSaveData.get(overworld, playerId);
            helper.assertTrue(loaded.hasUnreadableSavedData(),
                    "the required lookup lost the unreadable-save guard after the optional lookup");
            loaded.setChatAIPrompt("do-not-replace-existing-save");
            overworld.getDataStorage().saveAndJoin();
            helper.assertTrue(Arrays.equals(original, Files.readAllBytes(file)),
                    "an optional lookup allowed the corrupt original save to be overwritten");
        } finally {
            Files.deleteIfExists(file);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void sameVillageIdKeepsSeparateCivilJournals(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        helper.assertTrue(nether != null, "fixture requires the Nether level");
        int id = UUID.randomUUID().hashCode() & Integer.MAX_VALUE;
        var home = CivilRegistryManager.get(overworld, new Village(id, overworld));
        var away = CivilRegistryManager.get(nether, new Village(id, nether));
        var homeEntry = net.minecraft.network.chat.Component.literal("overworld resident");
        var awayEntry = net.minecraft.network.chat.Component.literal("nether resident");
        home.addText(homeEntry);
        away.addText(awayEntry);
        helper.assertTrue(home.getPage(0, 14).equals(java.util.List.of(homeEntry))
                        && away.getPage(0, 14).equals(java.util.List.of(awayEntry)),
                "same-number villages in separate dimensions shared civil history");
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void lastSeenVillageSurvivesRoundTripWithoutCrossDimensionLookup(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        int id = 19;
        VillageManager home = loadVillage(overworld, id);
        VillageManager away = loadVillage(nether, id);
        var original = home.getOrEmpty(id).orElseThrow();
        helper.assertTrue(away.getOrEmpty(id).isPresent(), "fixture needs a different same-ID village");
        UUID playerId = UUID.randomUUID();
        var data = new PlayerSaveData(overworld, playerId);
        data.setLastSeenVillage(new FakePlayer(overworld, new GameProfile(playerId, "dimension-probe")), original, original);
        var saved = data.save(new CompoundTag(), overworld.registryAccess());
        var restored = new PlayerSaveData(overworld, playerId, saved);
        helper.assertTrue(restored.getLastSeenVillage(home).orElse(null) == original,
                "dimension-qualified membership was lost during save/load");
        helper.assertTrue(restored.getLastSeenVillage(away).isEmpty(),
                "last-seen village was reinterpreted in a different dimension");
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void legacyVillageNumberIsPreservedWithoutGuessingItsDimension(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int id = 23;
        VillageManager manager = loadVillage(level, id);
        UUID playerId = UUID.randomUUID();
        CompoundTag legacy = new PlayerSaveData(level, playerId).save(new CompoundTag(), level.registryAccess());
        legacy.putInt("lastSeenVillage", id);
        var data = new PlayerSaveData(level, playerId, legacy);
        helper.assertTrue(data.getLastSeenVillage(manager).isEmpty(),
                "a legacy number alone does not establish a village's dimension");
        helper.assertTrue(data.save(new CompoundTag(), level.registryAccess()).getInt("lastSeenVillage").orElse(-1) == id,
                "an unrelated save must preserve the historic village number");
        helper.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void newClaimMovesOneResidentBetweenTwoLocalVillages(GameTestHelper h) {
        var level = h.getLevel();
        var original = h.absolutePos(new BlockPos(2, 2, 2));
        var target = original.east(90);
        VillageIndexGameTestFixture.withIndex(level, twoVillageMergeSnapshot(level, original, 401, 402), index -> {
            var first = index.getOrEmpty(401).orElseThrow();
            var second = index.getOrEmpty(402).orElseThrow();
            var resident = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(level, EntitySpawnReason.STRUCTURE));
            resident.setAge(0);
            resident.setPos(Vec3.atBottomCenterOf(original));
            h.assertTrue(level.addFreshEntity(resident), "fixture could not load resident");
            try {
                var id = resident.getUUID();
                completeHomeClaim(h, resident, level, original);
                h.assertTrue(first.ownsResidentHome(id, original), "fixture failed to record the first bed");
                resident.releasePoi(MemoryModuleType.HOME);
                completeHomeClaim(h, resident, level, target);
                h.assertTrue(!first.getResidentNames().containsKey(id) && !first.ownsResidentHome(id, original)
                                && second.getResidentNames().containsKey(id) && second.ownsResidentHome(id, target)
                                && resident.getResidency().getHomeVillage().orElse(null) == second,
                        "local reassignment must move both membership and the bed index, not duplicate either");
            } finally {
                resident.discard();
                level.getPoiManager().remove(original);
                level.getPoiManager().remove(target);
            }
        });
        h.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void villagerVisitsSameIdVillageAndMovesOnlyAfterNewHomeClaim(GameTestHelper h) {
        var home = h.getLevel();
        var away = java.util.Objects.requireNonNull(home.getServer().getLevel(Level.NETHER));
        var originalBed = h.absolutePos(new BlockPos(1, 1, 1));
        var newBed = new BlockPos(7, 80, 7);
        VillageIndexGameTestFixture.withIndex(home, residentVillageSnapshot(home, originalBed), homeIndex ->
                VillageIndexGameTestFixture.withIndex(away, residentVillageSnapshot(away, newBed), awayIndex -> {
                    var homeVillage = homeIndex.getOrEmpty(0).orElseThrow();
                    var awayVillage = awayIndex.getOrEmpty(0).orElseThrow();
                    var resident = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(home, EntitySpawnReason.STRUCTURE));
                    resident.setPos(Vec3.atBottomCenterOf(originalBed));
                    resident.setAge(0);
                    h.assertTrue(home.addFreshEntity(resident), "fixture: failed to load resident");
                    VillagerEntityMCA visitor = null;
                    VillagerEntityMCA returned = null;
                    VillagerEntityMCA moving = null;
                    try {
                        completeHomeClaim(h, resident, home, originalBed);
                        var uuid = resident.getUUID();
                        h.assertTrue(resident.getResidency().getHomeVillage().orElse(null) == homeVillage
                                        && homeVillage.ownsResidentHome(uuid, originalBed),
                                "fixture: resident did not join the origin village");
                        visitor = transferResident(h, resident, away, newBed);
                        h.assertTrue(visitor.getResidency().getHomeVillage().isEmpty(),
                                "on arrival a Nether village with the same numeric ID was mistaken for home");
                        visitor.getResidency().reconcileVillageMembership();
                        h.assertTrue(homeVillage.ownsResidentHome(uuid, originalBed)
                                        && !awayVillage.getResidentNames().containsKey(uuid),
                                "an ordinary portal visit moved or duplicated actual membership");

                        returned = transferResident(h, visitor, home, originalBed);
                        h.assertTrue(returned.getResidency().getHomeVillage().orElse(null) == homeVillage
                                        && homeVillage.ownsResidentHome(uuid, originalBed),
                                "the original home was lost after returning through the portal");
                        var snapshot = new CompoundTag();
                        h.assertTrue(GameTestEntity.save(returned, snapshot), "fixture: returned resident was not saved");
                        var reloaded = (VillagerEntityMCA) EntityType.loadEntityRecursive(snapshot, home, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                        h.assertTrue(reloaded != null && reloaded.getResidency().getHomeVillage().orElse(null) == homeVillage,
                                "ordinary entity reload lost the original membership");
                        reloaded.discard();

                        moving = transferResident(h, returned, away, newBed);
                        completeHomeClaim(h, moving, away, newBed);
                        h.assertTrue(moving.getResidency().getHomeVillage().orElse(null) == awayVillage
                                        && awayVillage.ownsResidentHome(uuid, newBed)
                                        && !homeVillage.getResidentNames().containsKey(uuid)
                                        && !homeVillage.ownsResidentHome(uuid, originalBed),
                                "a completed local bed claim after transfer did not move the single membership");
                    } finally {
                        resident.discard();
                        if (visitor != null) visitor.discard();
                        if (returned != null) returned.discard();
                        if (moving != null) moving.discard();
                        home.getPoiManager().remove(originalBed);
                        away.getPoiManager().remove(newBed);
                    }
                }));
        h.succeed();
    }

    @GameTest(batch = "mca_remote_home_rest", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void remoteRestKeepsAutomaticHomeTicket(GameTestHelper h) {
        var home = h.getLevel();
        var away = java.util.Objects.requireNonNull(home.getServer().getLevel(Level.NETHER));
        var foot = h.absolutePos(new BlockPos(5, 1, 5));
        home.setBlock(foot.below(), Blocks.STONE.defaultBlockState(), 3);
        home.setBlock(foot.east().below(), Blocks.STONE.defaultBlockState(), 3);
        var bed = GameTestTerrain.placeBed(home, foot, Direction.EAST, Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState());
        var remotePosition = new BlockPos(7, 80, 7);
        VillageIndexGameTestFixture.withIndex(home, residentVillageSnapshot(home, bed), index -> {
            var villager = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(home, EntitySpawnReason.STRUCTURE));
            villager.setAge(0);
            villager.setPos(Vec3.atBottomCenterOf(foot.west()));
            h.assertTrue(home.addFreshEntity(villager), "fixture: could not add resident");
            VillagerEntityMCA visitor = null;
            try {
                completeHomeClaim(h, villager, home, bed);
                var id = villager.getUUID();
                var village = index.getOrEmpty(0).orElseThrow();
                h.assertTrue(village.ownsResidentHome(id, bed), "fixture: missing indexed reservation");
                h.assertTrue(GameTestPoi.getFreeTickets(home.getPoiManager(), bed) == 0, "fixture: missing HOME ticket");
                visitor = transferResident(h, villager, away, remotePosition);
                var remembered = GlobalPos.of(home.dimension(), bed);
                h.assertTrue(visitor.getResidency().getHome().filter(remembered::equals).isPresent(),
                        "fixture: transfer itself erased HOME");
                h.assertTrue(visitor.getBrain().getMemoryInternal(MemoryModuleType.WALK_TARGET).isEmpty(),
                        "fixture: another walk would mask the REST producer");
                // Run the real scheduled REST entries owning bed contention, travel and validation.
                // Keep this synchronous: the isolated index is restored when this callback returns.
                for (var entry : VillagerTasksMCA.getRestPackage(0.5F)) {
                    if (entry.getFirst() <= 3) {
                        entry.getSecond().tryStart(away, visitor, away.getGameTime());
                    }
                }
                h.assertTrue(visitor.getResidency().getHome().filter(remembered::equals).isPresent(),
                        "REST abandoned the automatic HOME during a dimension visit");
                h.assertTrue(GameTestPoi.getFreeTickets(home.getPoiManager(), bed) == 0,
                        "REST released a bed ticket in the resident's original dimension");
                h.assertTrue(village.ownsResidentHome(id, bed) && village.getResidentNames().containsKey(id)
                                && visitor.getResidency().getHomeVillage().isEmpty(),
                        "REST moved or retired the visitor's permanent membership");
            } finally {
                if (visitor != null) visitor.discard();
                villager.discard();
                home.getPoiManager().remove(bed);
            }
        });
        h.succeed();
    }

    @GameTest(batch = "mca_standalone_home", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void crossDimensionStandaloneHomeRetiresSourceMembership(GameTestHelper h) {
        verifyStandaloneHomeTransfer(h, PreviousVillage.LIVE);
    }

    @GameTest(batch = "mca_standalone_home", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unresolvedLegacyMembershipDoesNotChangeHome(GameTestHelper h) {
        verifyStandaloneHomeTransfer(h, PreviousVillage.UNREADABLE_THEN_LIVE);
    }

    @GameTest(batch = "mca_standalone_home", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void deletedLegacyVillageDoesNotBlockSetHome(GameTestHelper h) {
        verifyStandaloneHomeTransfer(h, PreviousVillage.DELETED);
    }

    @GameTest(batch = "mca_standalone_home", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void ambiguousLegacyVillagePreservesOldBedAndRoster(GameTestHelper h) {
        verifyStandaloneHomeTransfer(h, PreviousVillage.CONFLICTING_ROSTER);
    }

    private enum PreviousVillage { LIVE, UNREADABLE_THEN_LIVE, DELETED, CONFLICTING_ROSTER }

    private static void verifyStandaloneHomeTransfer(GameTestHelper h, PreviousVillage previousVillage) {
        boolean deleted = previousVillage == PreviousVillage.DELETED
                || previousVillage == PreviousVillage.CONFLICTING_ROSTER;
        var destination = h.getLevel();
        var source = java.util.Objects.requireNonNull(destination.getServer().getLevel(Level.NETHER));
        var oldBed = new BlockPos(7, 80, 7);
        var foot = h.absolutePos(new BlockPos(5, 1, 5));
        for (var pos : BlockPos.betweenClosed(foot.west(3).north(), foot.east(2).south())) {
            destination.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
            destination.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            destination.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), 3);
        }
        var newBed = GameTestTerrain.placeBed(destination, foot, Direction.EAST, Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState());
        CompoundTag destinationSnapshot = previousVillage == PreviousVillage.CONFLICTING_ROSTER
                ? residentVillageSnapshot(destination, foot.offset(256, 0, 256)) : new CompoundTag();
        if (previousVillage != PreviousVillage.CONFLICTING_ROSTER) {
            destinationSnapshot.put("villages", new ListTag());
        }
        VillageIndexGameTestFixture.withIndex(source, residentVillageSnapshot(source, oldBed), previous ->
                VillageIndexGameTestFixture.withIndex(destination, destinationSnapshot, standalone -> {
                    var original = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(source, EntitySpawnReason.STRUCTURE));
                    var homeVillage = previous.getOrEmpty(0).orElseThrow();
                    original.setAge(0);
                    original.setPos(Vec3.atBottomCenterOf(oldBed));
                    try {
                        completeHomeClaim(h, original, source, oldBed);
                        var id = original.getUUID();
                        var snapshot = new CompoundTag();
                        h.assertTrue(GameTestEntity.save(original, snapshot) && homeVillage.ownsResidentHome(id, oldBed),
                                "fixture: source membership was not established");
                        var savedResidency = snapshot.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow();
                        h.assertTrue(savedResidency.getIntOr("HomeVillage", -1) == 0,
                                "fixture: source village number was not saved");
                        if (previousVillage != PreviousVillage.LIVE) {
                            savedResidency.remove("HomeVillageDimension");
                        }
                        if (deleted) {
                            h.assertTrue(previous.removeVillage(0) && !previous.hasUnreadableSavedData()
                                            && !previous.iterator().hasNext(),
                                    "fixture: the old village was not deleted from a complete readable index");
                        }
                        var visitor = (VillagerEntityMCA) EntityType.loadEntityRecursive(snapshot, destination, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                        h.assertTrue(visitor != null, "fixture: cannot load the travelling resident");
                        visitor.setPos(Vec3.atBottomCenterOf(foot.west()));
                        visitor.setOnGround(true);
                        h.assertTrue(destination.addFreshEntity(visitor), "fixture: cannot add the travelling resident");
                        var player = new FakePlayer(destination, new GameProfile(UUID.randomUUID(), "standalone-home"));
                        player.setPos(visitor.position());
                        try {
                            var originHome = GlobalPos.of(source.dimension(), oldBed);
                            h.assertTrue(visitor.getResidency().getHome().filter(originHome::equals).isPresent()
                                            && GameTestPoi.getFreeTickets(destination.getPoiManager(), newBed) == 1,
                                    "fixture: prior HOME or free standalone candidate is missing");
                            if (deleted) {
                                var approach = BedApproachTarget.create(destination, newBed).orElseThrow();
                                var route = visitor.getNavigation().createPath(approach.getPathTargets(visitor), 0);
                                h.assertTrue(route != null && route.canReach(), "fixture: the new bed is not reachable");
                            }
                            if (previousVillage == PreviousVillage.CONFLICTING_ROSTER) {
                                var other = standalone.getOrEmpty(0).orElseThrow();
                                h.assertTrue(!standalone.hasUnreadableSavedData() && other.updateResident(visitor)
                                                && other.getResidentNames().containsKey(id),
                                        "fixture: a readable competing roster must preserve the legacy villager");
                                h.assertTrue(visitor.getInteractions().handle(player, "sethome"),
                                        "fixture: Set Home command was not handled");
                                h.assertTrue(visitor.getResidency().getHome().filter(originHome::equals).isPresent()
                                                && GameTestPoi.getFreeTickets(source.getPoiManager(), oldBed) == 0
                                                && GameTestPoi.getFreeTickets(destination.getPoiManager(), newBed) == 1
                                                && other.getResidentNames().containsKey(id),
                                        "ambiguous history must preserve the current bed, its ticket and the surviving roster");
                                return;
                            }
                            if (previousVillage == PreviousVillage.UNREADABLE_THEN_LIVE) {
                                // The intact source is restored after the attempt, as when its index becomes readable again.
                                VillageIndexGameTestFixture.withIndex(source, new CompoundTag(), protectedIndex -> {
                                    h.assertTrue(protectedIndex.hasUnreadableSavedData(), "fixture: source should be protected");
                                    h.assertTrue(visitor.getInteractions().handle(player, "sethome"),
                                            "fixture: Set Home command was not handled");
                                    h.assertTrue(visitor.getResidency().getHome().filter(originHome::equals).isPresent()
                                                    && !visitor.getBrain().isMemoryValue(MemoryModuleTypeMCA.FORCED_HOME, true)
                                                    && GameTestPoi.getFreeTickets(source.getPoiManager(), oldBed) == 0
                                                    && GameTestPoi.getFreeTickets(destination.getPoiManager(), newBed) == 1,
                                            "Set Home changed a reservation before the prior village could be resolved");
                                });
                                h.assertTrue(homeVillage.ownsResidentHome(id, oldBed), "rejected move lost the source assignment");
                            }
                            h.assertTrue(visitor.getInteractions().handle(player, "sethome"),
                                    "fixture: Set Home command was not handled");
                            visitor.getResidency().reconcileVillageMembership();
                            visitor.getResidency().reconcileVillageMembership();
                            h.assertTrue(visitor.getResidency().getHome().filter(
                                            GlobalPos.of(destination.dimension(), newBed)::equals).isPresent()
                                            && visitor.getBrain().isMemoryValue(MemoryModuleTypeMCA.FORCED_HOME, true),
                                    deleted ? "Set Home refused a reachable new bed after a confirmed legacy village deletion"
                                            : "a reachable standalone bed did not become the new pinned HOME");
                            h.assertTrue(GameTestPoi.getFreeTickets(source.getPoiManager(), oldBed) == 1
                                            && GameTestPoi.getFreeTickets(destination.getPoiManager(), newBed) == 0,
                                    "the relocation did not move the single HOME ticket");
                            var newSave = new CompoundTag();
                            h.assertTrue(GameTestEntity.save(visitor, newSave), "fixture: visitor could not be saved");
                            var newResidency = newSave.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow();
                            h.assertTrue(newResidency.getIntOr("HomeVillage", -2) == -1
                                            && newResidency.getStringOr("HomeVillageDimension", "").isEmpty()
                                            && visitor.getResidency().getHomeVillage().isEmpty() && !standalone.iterator().hasNext()
                                            && (deleted ? previous.getOrEmpty(0).isEmpty()
                                                    : !homeVillage.ownsResidentHome(id, oldBed)
                                                            && !homeVillage.getResidentNames().containsKey(id)),
                                    "the standalone home kept old membership or created a destination village");

                            if (previousVillage == PreviousVillage.LIVE) {
                                var visitingOldVillage = transferResident(h, visitor, source, oldBed);
                                try {
                                    visitingOldVillage.getResidency().reconcileVillageMembership();
                                    h.assertTrue(!homeVillage.getResidentNames().containsKey(id)
                                                    && visitingOldVillage.getResidency().getHome().filter(
                                                            GlobalPos.of(destination.dimension(), newBed)::equals).isPresent()
                                                    && visitingOldVillage.getBrain().isMemoryValue(MemoryModuleTypeMCA.FORCED_HOME, true),
                                            "returning to the old village reattached residency or lost the standalone pin");
                                    var returned = transferResident(h, visitingOldVillage, destination, foot.west());
                                    try {
                                        var bell = foot.north(2);
                                        destination.setBlock(bell.below(), Blocks.STONE.defaultBlockState(), 3);
                                        destination.setBlock(bell, Blocks.BELL.defaultBlockState(), 3);
                                        h.assertTrue(standalone.processBuilding(bell) == Building.validationResult.SUCCESS,
                                                "fixture: could not register the village now covering the standalone bed");
                                        var adopted = standalone.findNearestVillage(newBed, Village.BORDER_MARGIN).orElseThrow();
                                        returned.getResidency().reconcileVillageMembership();
                                        returned.getResidency().reconcileVillageMembership();
                                        h.assertTrue(returned.getResidency().getHomeVillage().orElse(null) == adopted
                                                        && adopted.getPopulation() == 1 && adopted.ownsResidentHome(id, newBed)
                                                        && GameTestPoi.getFreeTickets(destination.getPoiManager(), newBed) == 0
                                                        && returned.getBrain().isMemoryValue(MemoryModuleTypeMCA.FORCED_HOME, true),
                                                "later village registration did not adopt the existing pinned reservation exactly once");
                                    } finally {
                                        returned.discard();
                                    }
                                } finally {
                                    visitingOldVillage.discard();
                                }
                            }
                        } finally {
                            visitor.discard();
                        }
                    } finally {
                        original.discard();
                        source.getPoiManager().remove(oldBed);
                        destination.getPoiManager().remove(newBed);
                    }
                }));
        h.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void setHomeMovesLegacyResidentBeforeFirstTick(GameTestHelper h) {
        var level = h.getLevel();
        var origin = java.util.Objects.requireNonNull(level.getServer().getLevel(Level.NETHER));
        var oldBed = new BlockPos(7, 80, 7);
        var foot = h.absolutePos(new BlockPos(5, 1, 5));
        for (var pos : BlockPos.betweenClosed(foot.west(3).north(), foot.east(2).south())) {
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), 3);
        }
        var bed = GameTestTerrain.placeBed(level, foot, Direction.EAST, Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState());
        VillageIndexGameTestFixture.withIndex(origin, residentVillageSnapshot(origin, oldBed), previous ->
                VillageIndexGameTestFixture.withIndex(level, residentVillageSnapshot(level, bed), current -> {
                    var original = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(origin, EntitySpawnReason.STRUCTURE));
                    original.setAge(0);
                    original.setPos(Vec3.atBottomCenterOf(oldBed));
                    var id = original.getUUID();
                    var oldVillage = previous.getOrEmpty(0).orElseThrow();
                    var newVillage = current.getOrEmpty(0).orElseThrow();
                    try {
                        completeHomeClaim(h, original, origin, oldBed);
                        var tag = new CompoundTag();
                        h.assertTrue(GameTestEntity.save(original, tag) && oldVillage.ownsResidentHome(id, oldBed), "fixture: missing old claim");
                        tag.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow().remove("HomeVillageDimension");
                        var visitor = (VillagerEntityMCA) EntityType.loadEntityRecursive(tag, level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                        h.assertTrue(visitor != null, "fixture: failed to load legacy visitor");
                        visitor.setPos(Vec3.atBottomCenterOf(foot.west()));
                        visitor.setOnGround(true);
                        h.assertTrue(level.addFreshEntity(visitor), "fixture: failed to admit visitor");
                        var player = new FakePlayer(level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "home-move"));
                        player.setPos(visitor.position());
                        try {
                            visitor.getResidency().setHome(player);
                            h.assertTrue(visitor.getResidency().getHome().equals(Optional.of(GlobalPos.of(level.dimension(), bed)))
                                            && newVillage.ownsResidentHome(id, bed) && newVillage.getResidentNames().containsKey(id),
                                    "Set Home did not move the resident and bed claim to the new village");
                            h.assertTrue(!oldVillage.getResidentNames().containsKey(id) && !oldVillage.ownsResidentHome(id, oldBed),
                                    "Set Home left the legacy resident on the old roster or bed index");
                        } finally {
                            visitor.discard();
                        }
                    } finally {
                        original.discard();
                        origin.getPoiManager().remove(oldBed);
                        level.getPoiManager().remove(bed);
                    }
                }));
        h.succeed();
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void legacyResidentHomeNeedsOwnershipInSavedBedDimension(GameTestHelper h) {
        var home = h.getLevel();
        var away = java.util.Objects.requireNonNull(home.getServer().getLevel(Level.NETHER));
        var originalBed = h.absolutePos(new BlockPos(1, 1, 1));
        VillageIndexGameTestFixture.withIndex(home, residentVillageSnapshot(home, originalBed), homeIndex ->
                VillageIndexGameTestFixture.withIndex(away, residentVillageSnapshot(away, originalBed), awayIndex -> {
                    // Use the real entity and village serializers, then remove dimension metadata to model an old save.
                    var resident = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(home, EntitySpawnReason.STRUCTURE));
                    resident.setPos(Vec3.atBottomCenterOf(originalBed));
                    resident.setAge(0);
                    var originVillage = homeIndex.getOrEmpty(0).orElseThrow();
                    var uuid = resident.getUUID();
                    try {
                        completeHomeClaim(h, resident, home, originalBed);
                        var snapshot = new CompoundTag();
                        h.assertTrue(GameTestEntity.save(resident, snapshot), "fixture: legacy resident was not saved");
                        snapshot.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow().remove("HomeVillageDimension");
                        var sameDimension = (VillagerEntityMCA) EntityType.loadEntityRecursive(snapshot.copy(), home, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                        var differentDimension = (VillagerEntityMCA) EntityType.loadEntityRecursive(snapshot.copy(), away, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                        h.assertTrue(sameDimension != null && differentDimension != null,
                                "fixture: vanilla failed to reload legacy resident");
                        try {
                            h.assertTrue(sameDimension.getResidency().getHomeVillage().orElse(null) == originVillage,
                                    "an older resident with corroborating bed ownership should keep its home");
                            h.assertTrue(differentDimension.getResidency().getHomeVillage().isEmpty()
                                            && originVillage.ownsResidentHome(uuid, originalBed)
                                            && !awayIndex.getOrEmpty(0).orElseThrow().getResidentNames().containsKey(uuid),
                                    "a legacy village number must not become a different dimension's home");
                            // The oldest village format could remember a resident without the later bed index.
                            resident.getBrain().eraseMemory(MemoryModuleType.HOME);
                            originVillage.updateResident(resident);
                            var unindexed = (VillagerEntityMCA) EntityType.loadEntityRecursive(snapshot.copy(), home, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                            h.assertTrue(unindexed != null && unindexed.getResidency().getHomeVillage().orElse(null) == originVillage,
                                    "a saved bed in the dimension of this villager's existing resident record should keep its home");
                            unindexed.discard();

                            // A bedless legacy resident needs exactly one corroborating roster, not just a matching number.
                            var bedlessSave = new CompoundTag();
                            h.assertTrue(GameTestEntity.save(resident, bedlessSave), "fixture: bedless resident was not saved");
                            bedlessSave.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow().remove("HomeVillageDimension");
                            var other = awayIndex.getOrEmpty(0).orElseThrow();
                            other.updateResident(resident);
                            var bedless = (VillagerEntityMCA) EntityType.loadEntityRecursive(bedlessSave, home, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                            try {
                                h.assertTrue(bedless.getResidency().getHome().isEmpty() && bedless.getResidency().getHomeVillage().isEmpty(),
                                        "duplicate rosters must not silently choose the current dimension");
                                other.removeResident(uuid);
                                VillageIndexGameTestFixture.withIndex(away, new CompoundTag(), unreadable ->
                                        h.assertTrue(bedless.getResidency().getHomeVillage().isEmpty(),
                                                "an unreadable dimension cannot rule out a competing roster"));
                                h.assertTrue(bedless.getResidency().getHomeVillage().orElse(null) == originVillage,
                                        "an unambiguous bedless resident did not recover its village before ticking");
                                var repaired = new CompoundTag();
                                h.assertTrue(GameTestEntity.save(bedless, repaired)
                                                && home.dimension().identifier().toString().equals(repaired
                                                        .getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow()
                                                        .getString("HomeVillageDimension").orElse("")),
                                        "a confirmed legacy membership was not persisted");
                            } finally {
                                bedless.discard();
                            }

                            originVillage.removeResident(uuid);
                            var unresolved = (VillagerEntityMCA) EntityType.loadEntityRecursive(snapshot.copy(), home, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
                            h.assertTrue(unresolved != null && unresolved.getResidency().getHomeVillage().isEmpty(),
                                    "a historic bed and number without a corroborating claim assigned an unrelated village");
                            unresolved.discard();
                        } finally {
                            sameDimension.discard();
                            differentDimension.discard();
                        }
                    } finally {
                        resident.discard();
                        home.getPoiManager().remove(originalBed);
                    }
                }));
        h.succeed();
    }

    @GameTest(batch = "mca_absorbed_village", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void travellingResidentLeavesAbsorbedVillageAfterReload(GameTestHelper h) {
        checkAbsorbedResidentCleanup(h, false);
    }

    @GameTest(batch = "mca_absorbed_village", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void travellingResidentDeathRepairsPreFixMergeAfterReload(GameTestHelper h) {
        checkAbsorbedResidentCleanup(h, true);
    }

    private static void checkAbsorbedResidentCleanup(GameTestHelper h, boolean legacyDeath) {
        var origin = h.getLevel();
        var away = java.util.Objects.requireNonNull(origin.getServer().getLevel(Level.NETHER));
        var anchor = h.absolutePos(new BlockPos(2, 2, 2));
        var originalBed = anchor.east(90);
        var bridge = anchor.east(30);
        var newBed = new BlockPos(7, 80, 7);
        int survivorId = 401, absorbedId = 402;
        VillageIndexGameTestFixture.withIndex(origin, twoVillageMergeSnapshot(origin, anchor, survivorId, absorbedId), index ->
                VillageIndexGameTestFixture.withIndex(away, residentVillageSnapshot(away, newBed), destination -> {
                    var resident = java.util.Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(origin, EntitySpawnReason.STRUCTURE));
                    resident.setPos(Vec3.atBottomCenterOf(originalBed));
                    resident.setAge(0);
                    h.assertTrue(origin.addFreshEntity(resident), "fixture could not admit the resident");
                    VillagerEntityMCA traveler = null;
                    try {
                        var id = resident.getUUID();
                        completeHomeClaim(h, resident, origin, originalBed);
                        h.assertTrue(index.getOrEmpty(absorbedId).orElseThrow().ownsResidentHome(id, originalBed),
                                "fixture: resident did not claim the bed in the old village");
                        traveler = transferResident(h, resident, away, newBed);
                        mergeViaTownBell(h, index, bridge, survivorId, absorbedId);
                        var savedIndex = index.save(new CompoundTag(), origin.registryAccess());
                        if (legacyDeath) {
                            // Older worlds had already dropped the village ID without recording the merge.
                            savedIndex.getListOrEmpty("villages").getCompoundOrEmpty(0).remove("absorbedVillageIds");
                        }
                        VillagerEntityMCA visiting = traveler;
                        VillageIndexGameTestFixture.withIndex(origin, savedIndex, reopened -> {
                            var survivor = reopened.getOrEmpty(survivorId).orElseThrow();
                            h.assertTrue(survivor.ownsResidentHome(id, originalBed)
                                            && visiting.getResidency().getHomeVillage().isEmpty(),
                                    "fixture: after reopen a visit must retain actual origin membership");
                            if (legacyDeath) {
                                visiting.kill(away);
                                h.assertTrue(visiting.isDeadOrDying(), "fixture: the visit must end in an actual death");
                                h.assertTrue(!destination.getOrEmpty(0).orElseThrow().getResidentNames().containsKey(id),
                                        "a cross-dimension death must not create local residency");
                            } else {
                                completeHomeClaim(h, visiting, away, newBed);
                                h.assertTrue(destination.getOrEmpty(0).orElseThrow().ownsResidentHome(id, newBed),
                                        "fixture: the new village did not confirm the real POI claim");
                            }
                            h.assertTrue(!survivor.getResidentNames().containsKey(id)
                                            && !survivor.ownsResidentHome(id, originalBed),
                                    "leaving the old village left a ghost resident and bed after the merge");
                        });
                    } finally {
                        resident.discard();
                        if (traveler != null) traveler.discard();
                        origin.getPoiManager().remove(originalBed);
                        away.getPoiManager().remove(newBed);
                        origin.setBlock(bridge, Blocks.AIR.defaultBlockState(), 3);
                        origin.setBlock(bridge.below(), Blocks.AIR.defaultBlockState(), 3);
                    }
                }));
        h.succeed();
    }

    private static CompoundTag twoVillageMergeSnapshot(ServerLevel world, BlockPos anchor, int survivorId, int absorbedId) {
        var existing = new ListTag();
        for (int id : new int[]{survivorId, absorbedId}) {
            var village = new Village(id, world);
            var site = new ExternalBuilding(id == survivorId ? anchor : anchor.east(90));
            site.setId(id);
            site.setType("graveyard");
            village.registerExternalBuilding(site);
            village.calculateDimensions();
            CompoundTag record = village.save();
            if (id == survivorId) {
                // Older saved roster, whose other members are away or in unloaded entities.
                var residents = record.getCompoundOrEmpty("residentNames");
                residents.putString(UUID.randomUUID().toString(), "Established Resident 1");
                residents.putString(UUID.randomUUID().toString(), "Established Resident 2");
            }
            existing.add(record);
        }
        var snapshot = new CompoundTag();
        snapshot.putInt("lastVillageId", Math.max(survivorId, absorbedId) + 1);
        snapshot.putInt("lastBuildingId", Math.max(survivorId, absorbedId) + 1);
        snapshot.put("villages", existing);
        return snapshot;
    }

    private static void mergeViaTownBell(GameTestHelper h, VillageManager index, BlockPos bridge, int survivor, int absorbed) {
        var level = h.getLevel();
        h.assertTrue(!index.getOrEmpty(survivor).orElseThrow().getBox().inflatedBy(Village.MERGE_MARGIN)
                        .intersects(index.getOrEmpty(absorbed).orElseThrow().getBox()),
                "fixture: the old villages already overlap before the new building");
        level.setBlock(bridge.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(bridge, Blocks.BELL.defaultBlockState(), 3);
        h.assertTrue(index.processGroupedBuilding(bridge, "town_center") == Building.validationResult.SUCCESS
                        && index.getOrEmpty(survivor).isPresent() && index.getOrEmpty(absorbed).isEmpty(),
                "fixture: normal registration of the new town center did not merge the two villages");
    }

    private static CompoundTag residentVillageSnapshot(ServerLevel world, BlockPos villageCenter) {
        var village = new Village(0, world);
        var site = new ExternalBuilding(villageCenter);
        site.setId(0);
        site.setType("graveyard");
        village.registerExternalBuilding(site);
        village.setName("Fixture in " + world.dimension().identifier());
        village.calculateDimensions();
        var list = new ListTag();
        list.add(village.save());
        var snapshot = new CompoundTag();
        snapshot.putInt("lastVillageId", 1);
        snapshot.putInt("lastBuildingId", 1);
        snapshot.put("villages", list);
        return snapshot;
    }

    private static void completeHomeClaim(GameTestHelper h, VillagerEntityMCA villager, ServerLevel level, BlockPos pos) {
        var poi = level.getPoiManager();
        var homeType = level.registryAccess().lookupOrThrow(Registries.POINT_OF_INTEREST_TYPE).getOrThrow(PoiTypes.HOME);
        poi.add(pos, homeType);
        h.assertTrue(poi.take(type -> type.is(PoiTypes.HOME), (type, candidate) -> candidate.equals(pos), pos, 1).isPresent(),
                "fixture: could not acquire the bed POI");
        villager.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), pos));
        villager.getResidency().onHomeClaimed();
    }

    private static VillagerEntityMCA transferResident(GameTestHelper h, VillagerEntityMCA villager, ServerLevel target, BlockPos pos) {
        var copy = villager.teleport(new TeleportTransition(target, Vec3.atBottomCenterOf(pos), Vec3.ZERO,
                0.0f, 0.0f, TeleportTransition.DO_NOTHING));
        h.assertTrue(copy instanceof VillagerEntityMCA && copy != villager && copy.level() == target
                        && copy.getUUID().equals(villager.getUUID()),
                "fixture: vanilla dimension transition failed to move the villager");
        return (VillagerEntityMCA) copy;
    }

    // Exercise the real names used by older saves, in this GameTest's disposable dimension data.
    private static Path journalFile(ServerLevel world, String key) {
        if (key.startsWith("mca_civil_registry_")) {
            return world.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(key + ".dat");
        }
        return MCA.locate(key).withSuffix(".dat").resolveAgainst(WorldUtils.getSavedDataFolder(world.getDataStorage()));
    }

    private static void writeJournal(Path file, String... encodedEntries) throws IOException {
        var entries = new ListTag();
        for (String encoded : encodedEntries) entries.add(net.minecraft.nbt.StringTag.valueOf(encoded));
        var data = new CompoundTag();
        data.put("entries", entries);
        var root = new CompoundTag();
        root.put("data", data);
        net.minecraft.nbt.NbtUtils.addCurrentDataVersion(root);
        net.minecraft.nbt.NbtIo.writeCompressed(root, file);
    }

    private static java.util.List<String> lines(CivilRegistryManager journal) {
        return journal.getPage(0, Integer.MAX_VALUE).stream().map(Component::getString).toList();
    }

    private static void reloadJournal(ServerLevel world, String key) {
        var live = world.getDataStorage();
        Path dir = WorldUtils.getSavedDataFolder(live);
        try (var fresh = new SavedDataStorage(dir, DataFixers.getDataFixer(), world.registryAccess())) {
            CivilRegistryManager reloaded = WorldUtils.loadDataSafely(world, fresh, dir, key,
                    CivilRegistryManager::new, CivilRegistryManager::new, (failed, path) -> {
                        throw new AssertionError("fixture journal could not be loaded: " + path);
                    });
            live.set(journalType(world, key), java.util.Objects.requireNonNull(reloaded));
            reloaded.setDirty(false);
        }
    }

    private static SavedDataType<CivilRegistryManager> journalType(ServerLevel world, String key) {
        return new SavedDataType<>(MCA.locate(key), () -> new CivilRegistryManager(world),
                CompoundTag.CODEC.xmap(nbt -> new CivilRegistryManager(nbt, world.registryAccess()),
                        data -> data.save(new CompoundTag(), world.registryAccess())), null);
    }

    private static SavedDataType<VillageManager> villageType(ServerLevel world) {
        return new SavedDataType<>(MCA.locate("mca_villages"), () -> new VillageManager(world),
                CompoundTag.CODEC.xmap(nbt -> new VillageManager(world, nbt),
                        manager -> manager.save(new CompoundTag(), world.registryAccess())), null);
    }

    @GameTest(batch = "mca_journal_migration", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void legacyJournalImportsOnceToOverworldBehindExistingEntries(GameTestHelper h) throws IOException {
        var home = h.getLevel().getServer().overworld();
        var away = home.getServer().getLevel(Level.NETHER);
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        String oldKey = "mca_civil_registry_" + id, newKey = "mca_village_journal_" + id;
        Path legacy = journalFile(home, oldKey), modern = journalFile(home, newKey);
        Files.createDirectories(legacy.getParent());
        Files.createFile(legacy);
        try {
            Files.createDirectories(modern.getParent());
            Files.createFile(modern);
            writeJournal(legacy, "\"older\"", "\"older\""); // identical text can be two distinct events
            writeJournal(modern, "\"current\"");
            byte[] original = Files.readAllBytes(legacy);
            var nether = new Village(id, away).getCivilRegistry().orElseThrow();
            nether.addText(Component.literal("nether only"));
            var entry = new Village(id, home);
            var current = entry.getCivilRegistry().orElseThrow();
            var expected = java.util.List.of("current", "older", "older");
            h.assertTrue(lines(current).equals(expected), "older entries went missing or moved ahead of newer history: " + lines(current));
            h.assertTrue(lines(entry.getCivilRegistry().orElseThrow()).equals(expected), "opening the same journal twice duplicated history");
            h.assertTrue(lines(nether).equals(java.util.List.of("nether only")), "same village ID leaked history into the Nether");
            home.getDataStorage().saveAndJoin();
            reloadJournal(home, newKey);
            var restored = entry.getCivilRegistry().orElseThrow();
            h.assertTrue(restored != current && lines(restored).equals(expected), "fresh disk load lost or reimported old entries");
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(legacy)), "migration changed the original legacy file");
        } finally {
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(modern);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_journal_migration", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedLegacyJournalStaysUntouchedAndCanBeRecovered(GameTestHelper h) throws IOException {
        var home = h.getLevel().getServer().overworld();
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        String oldKey = "mca_civil_registry_" + id, newKey = "mca_village_journal_" + id;
        Path legacy = journalFile(home, oldKey), modern = journalFile(home, newKey);
        Files.createDirectories(legacy.getParent());
        Files.createFile(legacy);
        try {
            writeJournal(legacy, "\"partial entry\"", "{"); // do not append a partially parseable journal
            byte[] original = Files.readAllBytes(legacy);
            var entry = new Village(id, home);
            var current = entry.getCivilRegistry().orElseThrow();
            h.assertTrue(lines(current).isEmpty(), "a partial journal was imported");
            current.addText(Component.literal("still current"));
            home.getDataStorage().saveAndJoin();
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(legacy)), "malformed original was overwritten");
            writeJournal(legacy, "\"recovered\""); // operator repairs this fixture before the next start
            reloadJournal(home, newKey);
            h.assertTrue(lines(entry.getCivilRegistry().orElseThrow()).equals(java.util.List.of("still current", "recovered")),
                    "repairing the original did not make its old entries available");
        } finally {
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(modern);
        }
        h.succeed();
    }

    // This batch is exclusive: it temporarily replaces the live Overworld index across ticks.
    private static final String UNOPENED_JOURNAL = "mca_unopened_journal";
    private static JournalFixture unopenedJournal;

    private record JournalFixture(VillageManager previous, boolean dirty, Path legacy, Path modern) {
    }

    @AfterBatch(batch = UNOPENED_JOURNAL)
    public static void restoreJournalIndex(ServerLevel level) throws IOException {
        JournalFixture fixture = unopenedJournal;
        if (fixture == null) return;
        unopenedJournal = null;
        var home = level.getServer().overworld();
        home.getDataStorage().set(villageType(home), fixture.previous());
        fixture.previous().setDirty(fixture.dirty());
        try {
            Files.deleteIfExists(fixture.legacy());
        } finally {
            Files.deleteIfExists(fixture.modern());
        }
    }

    @GameTest(batch = UNOPENED_JOURNAL, templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 200)
    public static void legacyJournalWaitsForFirstAccess(GameTestHelper h) throws IOException {
        var home = h.getLevel().getServer().overworld();
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        String oldKey = "mca_civil_registry_" + id, newKey = "mca_village_journal_" + id;
        var legacy = journalFile(home, oldKey);
        var modern = journalFile(home, newKey);
        h.assertTrue(unopenedJournal == null && !Files.exists(modern), "journal fixture already in use");
        var prior = VillageManager.get(home);
        Files.createDirectories(legacy.getParent());
        Files.createFile(legacy);
        unopenedJournal = new JournalFixture(prior, prior.isDirty(), legacy, modern);
        writeJournal(legacy, "\"unvisited\"");
        // Simulate startup with an existing legacy file and no access to this village.
        home.getDataStorage().set(villageType(home), new VillageManager(home));
        h.runAfterDelay(120, () -> {
            h.assertTrue(home.getDataStorage().get(journalType(home, newKey)) == null,
                    "ticking the Overworld imported an unused journal");
            var journal = new Village(id, home).getCivilRegistry().orElseThrow();
            journal.addText(Component.literal("new event"));
            home.getDataStorage().saveAndJoin();
            reloadJournal(home, newKey);
            var reopened = new Village(id, home).getCivilRegistry().orElseThrow();
            h.assertTrue(lines(reopened).equals(java.util.List.of("new event", "unvisited")),
                    "first write did not preserve the legacy history");
            h.succeed();
        });
    }

    @GameTest(batch = "mca_journal_migration", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unreadableDestinationIsNotOverwrittenByLegacyImport(GameTestHelper h) throws IOException {
        var world = h.getLevel().getServer().overworld();
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        var legacy = journalFile(world, "mca_civil_registry_" + id);
        var modern = journalFile(world, "mca_village_journal_" + id);
        Files.createDirectories(legacy.getParent());
        Files.createFile(legacy);
        try {
            writeJournal(legacy, "\"legacy\"");
            byte[] original = {0x1f, (byte) 0x8b, 0x08, 0x00, 0x11};
            Files.createDirectories(modern.getParent());
            Files.write(modern, original, StandardOpenOption.CREATE_NEW);
            byte[] archive = Files.readAllBytes(legacy);
            var current = new Village(id, world).getCivilRegistry().orElseThrow();
            current.addText(Component.literal("must not overwrite"));
            world.getDataStorage().saveAndJoin();
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(modern)) && Arrays.equals(archive, Files.readAllBytes(legacy)),
                    "attempting migration overwrote one side of an unreadable journal");
        } finally {
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(modern);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_journal_migration", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unreadableNetherJournalSurvivesNewEntriesAndSave(GameTestHelper h) throws IOException {
        var world = h.getLevel().getServer().getLevel(Level.NETHER);
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        String key = "mca_village_journal_" + id;
        Path file = journalFile(world, key);
        Files.createDirectories(file.getParent());
        Files.createFile(file);
        try {
            writeJournal(file, "\"recoverable entry\"", "{");
            byte[] original = Files.readAllBytes(file);
            var village = new Village(id, world);
            var journal = village.getCivilRegistry().orElseThrow();
            journal.addText(Component.literal("must not overwrite"));
            world.getDataStorage().saveAndJoin();
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(file)),
                    "a new entry overwrote an unreadable journal in the Nether");

            writeJournal(file, "\"recovered history\"");
            reloadJournal(world, key);
            h.assertTrue(lines(village.getCivilRegistry().orElseThrow()).equals(java.util.List.of("recovered history")),
                    "repairing the original journal did not make its history available on reload");
        } finally {
            world.getDataStorage().set(journalType(world, key), new CivilRegistryManager(world));
            world.getDataStorage().saveAndJoin();
            Files.deleteIfExists(file);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_journal_reader", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void registryCannotContinueIntoAnotherSameLengthVillage(GameTestHelper h) {
        var level = h.getLevel();
        var previous = VillageManager.get(level);
        int id = 2_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 90_000_000);
        var manager = loadVillage(level, id, id + 1, id + 2);
        level.getDataStorage().set(villageType(level), manager);
        var a = manager.getOrEmpty(id).orElseThrow();
        var b = manager.getOrEmpty(id + 1).orElseThrow();
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "registry-reader"));
        var data = PlayerSaveData.get(player);
        var result = new java.util.concurrent.atomic.AtomicReference<CivilRegistryResponse>();
        try {
            for (int i = 0; i < 15; i++) {
                a.getCivilRegistry().orElseThrow().addText(Component.literal("A " + i));
                b.getCivilRegistry().orElseThrow().addText(Component.literal("B " + i));
            }
            net.conczin.mca.network.Network.registerSender((target, payload) -> {
                if (target == player && payload instanceof CivilRegistryResponse page) result.set(page);
            });
            data.setLastSeenVillage(player, a, a);
            var opening = new CivilRegistryPageRequest(1, 0, -1, Optional.empty());
            opening.handleServer(player);
            var first = result.getAndSet(null);
            h.assertTrue(first != null && first.lines().size() == 14 && first.lines().getFirst().getString().equals("A 14"),
                    "fixture did not open village A");
            var continuation = new CivilRegistryPageRequest(2, 14, first.snapshotSize(), first.journal());
            data.setLastSeenVillage(player, b, b);
            continuation.handleServer(player);
            var second = result.getAndSet(null);
            h.assertTrue(second != null && second.journal().isEmpty() && second.lines().isEmpty(),
                    "old book appended an entry from village B after the server moved the association");
            opening.handleServer(player);
            var reopened = result.getAndSet(null);
            h.assertTrue(reopened.journal().orElseThrow().village() == b.getId()
                    && reopened.lines().getFirst().getString().equals("B 14"), "a fresh book must open the current village");
            data.setLastSeenVillage(player, a, a);
            continuation.handleServer(player);
            h.assertTrue(result.getAndSet(null).lines().getFirst().getString().equals("A 0"), "unchanged association should finish A");
            // The numeric ID alone is not an identity: a continuation from another dimension must stop.
            var differentDimension = new CivilRegistryResponse.JournalId(Level.NETHER.identifier(), a.getId());
            new CivilRegistryPageRequest(3, 14, first.snapshotSize(), Optional.of(differentDimension)).handleServer(player);
            var foreign = result.getAndSet(null);
            h.assertTrue(foreign.journal().isEmpty() && foreign.lines().isEmpty(), "a different dimension matched a numeric ID");
            // An actual journal may be empty; an absent authoritative association is a different status.
            var empty = manager.getOrEmpty(id + 2).orElseThrow();
            data.setLastSeenVillage(player, empty, empty);
            opening.handleServer(player);
            var emptyPage = result.getAndSet(null);
            h.assertTrue(emptyPage.journal().orElseThrow().village() == empty.getId() && emptyPage.lines().isEmpty(),
                    "a valid empty journal must carry its identity and no fake event");
            data.setLastSeenVillage(player, null, null);
            opening.handleServer(player);
            var noVillage = result.getAndSet(null);
            h.assertTrue(noVillage.journal().isEmpty() && noVillage.lines().isEmpty(), "no village must not be encoded as an event");
        } finally {
            net.conczin.mca.network.Network.registerSender(net.neoforged.neoforge.network.PacketDistributor::sendToPlayer);
            level.getDataStorage().set(villageType(level), previous);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_absorbed_journal", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void mergedVillageBookReopensOriginalArchiveWithoutRewritingIt(GameTestHelper h) throws IOException {
        var world = h.getLevel();
        var anchor = h.absolutePos(new BlockPos(2, 2, 2));
        var bridge = anchor.east(30);
        int survivorId = 100_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 90_000_000);
        int absorbedId = survivorId + 1;
        String oldKey = "mca_village_journal_" + absorbedId;
        String survivorKey = "mca_village_journal_" + survivorId;
        Path oldFile = journalFile(world, oldKey);
        var opening = new CivilRegistryPageRequest(1, 0, -1, Optional.empty());
        var player = new FakePlayer(world, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "merge-reader"));
        var otherReader = new FakePlayer(world, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "other-merge-reader"));
        var data = PlayerSaveData.get(player);
        var otherData = PlayerSaveData.get(otherReader);
        int unrelatedId = survivorId + 2;
        String unrelatedKey = "mca_village_journal_" + unrelatedId;
        var response = new java.util.concurrent.atomic.AtomicReference<CivilRegistryResponse>();
        try {
            Files.createDirectories(oldFile.getParent());
            writeJournal(oldFile, "\"old settlement entry\"", "\"older settlement entry\"");
            byte[] original = Files.readAllBytes(oldFile);
            net.conczin.mca.network.Network.registerSender((target, payload) -> {
                if ((target == player || target == otherReader) && payload instanceof CivilRegistryResponse page) response.set(page);
            });
            var indexSnapshot = twoVillageMergeSnapshot(world, anchor, survivorId, absorbedId);
            var unmerged = new Village(unrelatedId, world);
            var otherSite = new ExternalBuilding(anchor.east(300));
            otherSite.setId(unrelatedId);
            otherSite.setType("graveyard");
            unmerged.registerExternalBuilding(otherSite);
            unmerged.calculateDimensions();
            indexSnapshot.getListOrEmpty("villages").add(unmerged.save());
            indexSnapshot.putInt("lastVillageId", unrelatedId + 1);
            indexSnapshot.putInt("lastBuildingId", unrelatedId + 1);
            VillageIndexGameTestFixture.withIndex(world, indexSnapshot, index -> {
                var survivor = index.getOrEmpty(survivorId).orElseThrow();
                var independent = index.getOrEmpty(unrelatedId).orElseThrow();
                for (int i = 0; i < 15; i++) {
                    survivor.getCivilRegistry().orElseThrow().addText(Component.literal("Current " + i));
                }
                data.setLastSeenVillage(player, null, survivor);
                otherData.setLastSeenVillage(otherReader, null, independent);
                for (int i = 0; i < 15; i++) {
                    independent.getCivilRegistry().orElseThrow().addText(Component.literal("Independent " + i));
                }
                opening.handleServer(otherReader);
                var otherOpening = response.getAndSet(null);
                h.assertTrue(otherOpening != null && otherOpening.snapshotSize() == 15,
                        "fixture: unrelated player must have their own open journal");
                opening.handleServer(player);
                var beforeMerge = response.getAndSet(null);
                h.assertTrue(beforeMerge != null && beforeMerge.snapshotSize() == 15
                                && beforeMerge.lines().size() == 14,
                        "fixture: open book did not capture the original 15-entry journal");
                mergeViaTownBell(h, index, bridge, survivorId, absorbedId);
                var saved = index.save(new CompoundTag(), world.registryAccess());
                VillageIndexGameTestFixture.withIndex(world, saved, reopened -> {
                    var current = reopened.getOrEmpty(survivorId).orElseThrow();
                    data.setLastSeenVillage(player, null, current);
                    new CivilRegistryPageRequest(2, 14, beforeMerge.snapshotSize(), beforeMerge.journal()).handleServer(player);
                    var stale = response.getAndSet(null);
                    // Reopen only after requesting the next page of the original book.
                    opening.handleServer(player);
                    var first = response.getAndSet(null);
                    h.assertTrue(first != null && first.snapshotSize() == 17 && first.lines().size() == 14,
                            "the in-game book lost the absorbed archive after village save/reopen");
                    h.assertTrue(stale != null && stale.journal().isEmpty() && stale.lines().isEmpty(),
                            "an open pre-merge journal must not silently shift its paging boundary");
                    new CivilRegistryPageRequest(4, 14, otherOpening.snapshotSize(), otherOpening.journal())
                            .handleServer(otherReader);
                    var otherTail = response.getAndSet(null);
                    h.assertTrue(otherTail != null && otherTail.lines().stream().map(Component::getString).toList().equals(
                                    java.util.List.of("Independent 0")),
                            "the merge invalidated an unrelated player's open journal");
                    current.getCivilRegistry().orElseThrow().addText(Component.literal("New after reopening"));
                    new CivilRegistryPageRequest(3, 14, first.snapshotSize(), first.journal()).handleServer(player);
                    var tail = response.getAndSet(null);
                    h.assertTrue(tail != null && tail.lines().stream().map(Component::getString).toList().equals(
                                    java.util.List.of("Current 0", "old settlement entry", "older settlement entry")),
                            "the village book removed, reordered, or duplicated the archived entries");
                });
            });
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(oldFile)),
                    "reopening the surviving journal changed the archived bytes");
        } finally {
            net.conczin.mca.network.Network.registerSender(net.neoforged.neoforge.network.PacketDistributor::sendToPlayer);
            world.getDataStorage().set(journalType(world, oldKey), new CivilRegistryManager(world));
            world.getDataStorage().set(journalType(world, survivorKey), new CivilRegistryManager(world));
            world.getDataStorage().set(journalType(world, unrelatedKey), new CivilRegistryManager(world));
            world.getDataStorage().saveAndJoin();
            Files.deleteIfExists(oldFile);
            world.setBlock(bridge, Blocks.AIR.defaultBlockState(), 3);
            world.setBlock(bridge.below(), Blocks.AIR.defaultBlockState(), 3);
        }
        h.succeed();
    }

    private static VillageManager loadVillage(ServerLevel level, int... ids) {
        var villages = new ListTag();
        for (int id : ids) {
            Village village = new Village(id, level);
            var site = new ExternalBuilding(new BlockPos(4, 70, 4));
            site.setId(1);
            site.setType("graveyard");
            village.registerExternalBuilding(site);
            villages.add(village.save());
        }
        var tag = new CompoundTag();
        tag.put("villages", villages);
        return new VillageManager(level, tag);
    }

}
