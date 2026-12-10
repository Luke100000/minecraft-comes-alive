package net.conczin.mca.server.world.data;

import net.conczin.mca.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.UUID;
import java.util.Optional;
import net.conczin.mca.network.c2s.CivilRegistryPageRequest;
import net.conczin.mca.network.s2c.CivilRegistryResponse;

@PrefixGameTestTemplate(false)
public final class PlayerSaveDataDimensionGameTests {
    private PlayerSaveDataDimensionGameTests() {
    }

    @GameTest(batch = "mca_player_save_data_dimension", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void sameVillageIdKeepsSeparateCivilJournals(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        int id = Math.toIntExact(1_000_000L + overworld.getGameTime() % 100_000_000L);
        CivilRegistryManager oldJournal = WorldUtils.loadData(overworld, CivilRegistryManager::new,
                CivilRegistryManager::new, "mca_civil_registry_" + id);
        oldJournal.addText(Component.literal("unattributed legacy entry"));
        CivilRegistryManager home = new Village(id, overworld).getCivilRegistry().orElseThrow();
        CivilRegistryManager away = new Village(id, nether).getCivilRegistry().orElseThrow();
        helper.assertTrue(home != away, "equal village numbers in different dimensions share a journal");
        helper.assertTrue(home != oldJournal && away != oldJournal,
                "a previously shared journal cannot safely be attributed to either dimension");
        home.addText(Component.literal("overworld resident"));
        away.addText(Component.literal("nether resident"));
        helper.assertTrue(home.getPage(0, 1).getFirst().getString().equals("overworld resident")
                        && away.getPage(0, 1).getFirst().getString().equals("nether resident")
                        && oldJournal.getPage(0, 1).getFirst().getString().equals("unattributed legacy entry"),
                "new journal writes must not change another dimension or the archived journal");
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
        data.setLastSeenVillage(FakePlayerFactory.getMinecraft(overworld), original, original);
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
        helper.assertTrue(data.save(new CompoundTag(), level.registryAccess()).getInt("lastSeenVillage") == id,
                "an unrelated save must preserve the historic village number");
        helper.succeed();
    }

    // Exercise the real names used by older saves, in this GameTest's disposable dimension data.
    private static Path journalFile(ServerLevel world, String key) {
        return world.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(key + ".dat");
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
        var fresh = new net.minecraft.world.level.storage.DimensionDataStorage(journalFile(world, key).getParent().toFile(),
                net.minecraft.util.datafix.DataFixers.getDataFixer(), world.registryAccess());
        var factory = new net.minecraft.world.level.saveddata.SavedData.Factory<>(() -> new CivilRegistryManager(world),
                CivilRegistryManager::new, null);
        world.getDataStorage().set(key, fresh.get(factory, key));
    }

    @GameTest(batch = "mca_journal_migration", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void legacyJournalImportsOnceToOverworldBehindExistingEntries(GameTestHelper h) throws IOException {
        var home = h.getLevel().getServer().overworld();
        var away = home.getServer().getLevel(Level.NETHER);
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        String oldKey = "mca_civil_registry_" + id, newKey = "mca_village_journal_" + id;
        Path legacy = journalFile(home, oldKey), modern = journalFile(home, newKey);
        Files.createFile(legacy);
        try {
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
            current.save(modern.toFile(), home.registryAccess());
            net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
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
        Files.createFile(legacy);
        try {
            writeJournal(legacy, "\"partial entry\"", "{"); // do not append a partially parseable journal
            byte[] original = Files.readAllBytes(legacy);
            var entry = new Village(id, home);
            var current = entry.getCivilRegistry().orElseThrow();
            h.assertTrue(lines(current).isEmpty(), "a partial journal was imported");
            current.addText(Component.literal("still current"));
            current.save(modern.toFile(), home.registryAccess());
            net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(legacy)), "malformed original was overwritten");
            writeJournal(legacy, "\"recovered\""); // operator repairs this fixture before the next start
            reloadJournal(home, oldKey);
            reloadJournal(home, newKey);
            h.assertTrue(lines(entry.getCivilRegistry().orElseThrow()).equals(java.util.List.of("still current", "recovered")),
                    "repairing the original did not make its old entries available");
        } finally {
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(modern);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_unopened_journal", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 200)
    public static void unopenedLegacyJournalImportsWithoutVillageLookup(GameTestHelper h) throws IOException {
        var home = h.getLevel().getServer().overworld();
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        String oldKey = "mca_civil_registry_" + id, newKey = "mca_village_journal_" + id;
        var legacy = journalFile(home, oldKey);
        Files.createFile(legacy);
        writeJournal(legacy, "\"unvisited\"");
        var prior = VillageManager.get(home);
        // A newly loaded manager must discover old files without a Village or player opening them.
        home.getDataStorage().set("mca_villages", new VillageManager(home));
        h.runAfterDelay(120, () -> {
            try {
                var factory = new net.minecraft.world.level.saveddata.SavedData.Factory<>(() -> new CivilRegistryManager(home),
                        CivilRegistryManager::new, null);
                var imported = home.getDataStorage().get(factory, newKey);
                h.assertTrue(imported != null && lines(imported).equals(java.util.List.of("unvisited")),
                        "unopened legacy file was never imported by the owning Overworld");
                h.succeed();
            } finally {
                home.getDataStorage().set("mca_villages", prior);
                try {
                    Files.deleteIfExists(legacy);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        });
    }

    @GameTest(batch = "mca_journal_migration", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unreadableDestinationIsNotOverwrittenByLegacyImport(GameTestHelper h) throws IOException {
        var world = h.getLevel().getServer().overworld();
        int id = 1_000_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 1_000_000_000);
        var legacy = journalFile(world, "mca_civil_registry_" + id);
        var modern = journalFile(world, "mca_village_journal_" + id);
        Files.createFile(legacy);
        try {
            writeJournal(legacy, "\"legacy\"");
            byte[] original = {0x1f, (byte) 0x8b, 0x08, 0x00, 0x11};
            Files.write(modern, original, StandardOpenOption.CREATE_NEW);
            byte[] archive = Files.readAllBytes(legacy);
            var current = new Village(id, world).getCivilRegistry().orElseThrow();
            current.addText(Component.literal("must not overwrite"));
            current.save(modern.toFile(), world.registryAccess());
            net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(Arrays.equals(original, Files.readAllBytes(modern)) && Arrays.equals(archive, Files.readAllBytes(legacy)),
                    "attempting migration overwrote one side of an unreadable journal");
        } finally {
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(modern);
        }
        h.succeed();
    }

    @GameTest(batch = "mca_journal_reader", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void registryCannotContinueIntoAnotherSameLengthVillage(GameTestHelper h) {
        var level = h.getLevel();
        var previous = VillageManager.get(level);
        int id = 2_000_000 + Math.floorMod(UUID.randomUUID().hashCode(), 90_000_000);
        var manager = loadVillage(level, id, id + 1, id + 2);
        level.getDataStorage().set("mca_villages", manager);
        var a = manager.getOrEmpty(id).orElseThrow();
        var b = manager.getOrEmpty(id + 1).orElseThrow();
        var player = FakePlayerFactory.get(level, new com.mojang.authlib.GameProfile(UUID.randomUUID(), "registry-reader"));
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
            var differentDimension = new CivilRegistryResponse.JournalId(Level.NETHER.location(), a.getId());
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
            level.getDataStorage().set("mca_villages", previous);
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
                    "lookup from " + level.dimension().location() + " did not find the canonical saved player record");
            helper.assertTrue("saved-offline-relative".equals(found.getChatAIPrompt()),
                    "offline player record lost its saved data");
        }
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
                    "optional lookup created a saved player record in " + level.dimension().location());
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
            loaded.save(file.toFile(), overworld.registryAccess());
            helper.assertTrue(Arrays.equals(original, Files.readAllBytes(file)),
                    "an optional lookup allowed the corrupt original save to be overwritten");
        } finally {
            Files.deleteIfExists(file);
        }
        helper.succeed();
    }
}
