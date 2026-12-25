package net.conczin.mca.server.world.data;

import com.google.gson.JsonObject;
import net.conczin.mca.Config;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.DataComponentsMCA;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

@PrefixGameTestTemplate(false)
public final class SavedDataDiskRecoveryGameTests {
    private SavedDataDiskRecoveryGameTests() {
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void existingPlayerDataReloadsFromFreshStorage(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        UUID uuid = UUID.randomUUID();
        Path folder = temporaryData("mca-player-reload-", "mca_player_" + uuid + ".dat");
        DimensionDataStorage first = storage(world, folder);
        PlayerSaveData initial = PlayerSaveData.loadSafely(world, uuid, first, folder);
        initial.setChatAIPrompt("persisted-value");
        save(first);

        DimensionDataStorage second = storage(world, folder);
        PlayerSaveData reloaded = PlayerSaveData.loadSafely(world, uuid, second, folder);
        helper.assertTrue("persisted-value".equals(reloaded.getChatAIPrompt()),
                "MCA player data was not loaded from disk with the current loader");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unreadablePlayerDataIsNeverOverwritten(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        UUID uuid = UUID.randomUUID();
        String filename = "mca_player_" + uuid + ".dat";
        Path folder = temporaryData("mca-player-corrupt-", filename);
        Path file = folder.resolve(filename);
        byte[] original = {0x1f, (byte) 0x8b, 0x08, 0x00, 0x11};
        Files.write(file, original);
        DimensionDataStorage storage = storage(world, folder);
        PlayerSaveData player = PlayerSaveData.loadSafely(world, uuid, storage, folder);
        player.setChatAIPrompt("do-not-replace-existing-save");
        save(storage);
        helper.assertTrue(Arrays.equals(original, Files.readAllBytes(file)),
                "Unreadable MCA player data must retain its original bytes");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void offlineLookupFirstPreservesMalformedPlayerSave(GameTestHelper helper) throws IOException {
        checkPlayerEnvelope(helper, new CompoundTag(), true, false);
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void loginFirstPreservesMalformedPlayerSave(GameTestHelper helper) throws IOException {
        var root = new CompoundTag();
        root.putString("data", "damaged");
        checkPlayerEnvelope(helper, root, false, false);
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void emptyPlayerDataRemainsWritableInEitherLookupOrder(GameTestHelper helper) throws IOException {
        var root = new CompoundTag();
        var data = new CompoundTag();
        root.put("data", data);
        checkPlayerEnvelope(helper, root, true, true);
        checkPlayerEnvelope(helper, root, false, true);
        data.put("entityData", new CompoundTag());
        data.put("inbox", new ListTag());
        checkPlayerEnvelope(helper, root, true, true);
        checkPlayerEnvelope(helper, root, false, true);
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedPlayerAppearanceIsNeverReplaced(GameTestHelper helper) throws IOException {
        checkMalformedPlayerField(helper, "entityData", StringTag.valueOf("damaged"));
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedInboxIsNeverReplaced(GameTestHelper helper) throws IOException {
        checkMalformedPlayerField(helper, "inbox", new CompoundTag());
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedInboxEntriesAreNeverDropped(GameTestHelper helper) throws IOException {
        var letters = new ListTag();
        letters.add(StringTag.valueOf("not a letter compound"));
        checkMalformedPlayerField(helper, "inbox", letters);
        helper.succeed();
    }

    private static void checkMalformedPlayerField(GameTestHelper helper, String key, Tag value) throws IOException {
        var root = new CompoundTag();
        var data = new CompoundTag();
        data.put(key, value);
        root.put("data", data);
        checkPlayerEnvelope(helper, root, true, false);
        checkPlayerEnvelope(helper, root, false, false);
    }

    private static void checkPlayerEnvelope(GameTestHelper helper, CompoundTag root, boolean offlineFirst,
                                            boolean writable) throws IOException {
        var server = helper.getLevel().getServer();
        var world = server.overworld();
        var nether = server.getLevel(Level.NETHER);
        helper.assertTrue(nether != null, "fixture requires the Nether");
        UUID id = UUID.randomUUID();
        Path file = server.getWorldPath(LevelResource.ROOT).resolve(PlayerSaveData.getRelativeSavePath(id));
        Files.createDirectories(file.getParent());
        Files.createFile(file);
        try {
            NbtUtils.addCurrentDataVersion(root);
            NbtIo.writeCompressed(root, file);
            byte[] original = Files.readAllBytes(file);
            var first = offlineFirst ? PlayerSaveData.getIfPresent(nether, id).orElse(null) : null;
            var player = PlayerSaveData.get(world, id);
            var offline = PlayerSaveData.getIfPresent(nether, id).orElse(null);
            player.setChatAIPrompt("after login");
            player.save(file.toFile(), world.registryAccess());
            IOUtilities.waitUntilIOWorkerComplete();
            var reopened = PlayerSaveData.loadSafely(world, id, storage(world, file.getParent()), file.getParent());
            if (writable) {
                helper.assertTrue(offline == player && (!offlineFirst || first == player), "optional record was lost");
                helper.assertTrue("after login".equals(reopened.getChatAIPrompt()), "valid empty save became read-only");
            } else {
                helper.assertTrue(Arrays.equals(original, Files.readAllBytes(file)), "malformed player save was overwritten");
                helper.assertTrue(first == null && offline == null, "offline lookup exposed a substitute record");
                helper.assertTrue(player.hasUnreadableSavedData() && reopened.hasUnreadableSavedData(),
                        "player save lost its unreadable guard");
            }
        } finally {
            // A queued read still lists this folder; deleting under it poisons the shared IO worker.
            IOUtilities.waitUntilIOWorkerComplete();
            Files.deleteIfExists(file);
        }
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void existingVillageDataReloadsFromFreshStorage(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        Path folder = temporaryData("mca-village-reload-", "mca_villages.dat");
        Path savedFile = folder.resolve("mca_villages.dat");
        DimensionDataStorage first = storage(world, folder);
        CompoundTag initialData = new CompoundTag();
        initialData.putInt("lastVillageId", 37);
        initialData.putInt("lastBuildingId", 42);
        initialData.put("villages", new ListTag());
        VillageManager initial = new VillageManager(world, initialData);
        first.set("mca_villages", initial);
        initial.setDirty();
        save(first);
        helper.assertTrue(Files.isRegularFile(savedFile), "MCA village data was not written to disk");

        DimensionDataStorage second = storage(world, folder);
        VillageManager reloaded = VillageManager.loadSafely(world, second, folder);
        helper.assertTrue(!reloaded.hasUnreadableSavedData(),
                "Saved MCA village data was unreadable with the current loader");
        CompoundTag loadedData = reloaded.save(new CompoundTag(), world.registryAccess());
        helper.assertTrue(loadedData.getInt("lastVillageId") == 37 && loadedData.getInt("lastBuildingId") == 42,
                "MCA village state did not round-trip through a fresh disk-backed storage");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void villageSaveLocationShownToOperatorsIsWorldRelative(GameTestHelper helper) {
        String path = VillageManager.getRelativeSavePath(helper.getLevel().getServer().overworld());
        helper.assertTrue("data/mca_villages.dat".equals(path),
                "The village recovery message must use a world-relative path, not an absolute server path");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void existingCustomClothingReloadsFromFreshStorage(GameTestHelper helper) throws IOException {
        assertCustomSkinReloads(helper, "immersive_library_clothing",
                new Clothing("mca:test_clothing", null, 0, false, Gender.NEUTRAL), Clothing::new);
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void existingCustomHairReloadsFromFreshStorage(GameTestHelper helper) throws IOException {
        assertCustomSkinReloads(helper, "immersive_library_hair", new Hair("mca:test_hair"), Hair::new);
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void claimedMailStaysCollectedAfterReopening(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel();
        UUID uuid = UUID.randomUUID();
        Path folder = temporaryData("mca-mail-reload-", "mca_player_" + uuid + ".dat");
        var originalStorage = storage(world, folder);
        var original = PlayerSaveData.loadSafely(world, uuid, originalStorage, folder);
        Component page = Component.literal("Collected once");
        boolean mailingWasEnabled = Config.getInstance().enableVillagerMailingPlayers;
        try {
            Config.getInstance().enableVillagerMailingPlayers = true;
            original.sendMail(new PlayerSaveData.Letter("Mail", List.of(page)));
        } finally {
            Config.getInstance().enableVillagerMailingPlayers = mailingWasEnabled;
        }
        save(originalStorage);

        var collectionStorage = storage(world, folder);
        var mailbox = PlayerSaveData.loadSafely(world, uuid, collectionStorage, folder);
        helper.assertTrue(mailbox.hasMail() && !mailbox.isDirty(),
                "fixture: expected a previously persisted letter and no unrelated dirty flag");
        var letter = mailbox.getMail();
        helper.assertTrue(letter != null && List.of(page).equals(letter.get(DataComponentsMCA.BOOK_PAGES)) && !mailbox.hasMail(),
                "a player must receive the saved letter exactly once before restarting");
        save(collectionStorage);

        var reopened = PlayerSaveData.loadSafely(world, uuid, storage(world, folder), folder);
        helper.assertTrue(!reopened.hasMail(), "the previously collected letter reappeared after reopening");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void activeReaperRitualSurvivesVillageReload(GameTestHelper helper) throws IOException {
        var world = helper.getLevel();
        var folder = temporaryData("mca-ritual-reload-", "mca_villages.dat");
        var originalStorage = storage(world, folder);
        var original = new VillageManager(world, villageSnapshot(world));
        originalStorage.set("mca_villages", original);

        var anchor = helper.absolutePos(new BlockPos(1, 1, 1));
        var altar = new ChunkPos(anchor).getMiddleBlockPosition(anchor.getY() + 20);
        var changed = new LinkedHashMap<BlockPos, BlockState>();
        var flames = new ArrayList<BlockPos>();
        boolean reaperWasAllowed = Config.getInstance().allowGrimReaper;
        int oldPillarHeight = Config.getInstance().minPillarHeight;
        long oldTime = world.getDayTime();
        try {
            Config.getInstance().allowGrimReaper = true;
            Config.getInstance().minPillarHeight = 2;
            world.setDayTime(18_000);
            place(world, changed, altar, Blocks.EMERALD_BLOCK.defaultBlockState());
            place(world, changed, altar.above(), Blocks.AIR.defaultBlockState());
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                var bottom = altar.relative(direction, 3);
                place(world, changed, bottom, Blocks.OBSIDIAN.defaultBlockState());
                place(world, changed, bottom.above(), Blocks.OBSIDIAN.defaultBlockState());
                var flame = bottom.above(2);
                place(world, changed, flame, Blocks.FIRE.defaultBlockState());
                flames.add(flame);
            }

            original.getReaperSpawner().trySpawnReaper(world, altar);
            helper.assertTrue(world.getBlockState(altar.above()).is(BlocksMCA.INFERNAL_FLAME)
                            && flames.stream().allMatch(pos -> world.getBlockState(pos).is(BlocksMCA.INFERNAL_FLAME)),
                    "fixture: the actual Reaper altar did not start");
            original.getReaperSpawner().tick(world);
            save(originalStorage);

            var reloaded = VillageManager.loadSafely(world, storage(world, folder), folder);
            helper.assertTrue(!reloaded.hasUnreadableSavedData() && reloaded.getOrEmpty(37).isPresent(),
                    "a normal, active Reaper ritual made unrelated village data unavailable after restart");
            helper.assertTrue(original.getReaperSpawner().writeNbt().equals(reloaded.getReaperSpawner().writeNbt()),
                    "the active ritual's saved positions or remaining time changed on restart");
            world.setBlockAndUpdate(altar.above(), Blocks.AIR.defaultBlockState());
            reloaded.getReaperSpawner().tick(world);
            helper.assertTrue(flames.stream().allMatch(pos -> world.getBlockState(pos).is(Blocks.FIRE))
                            && reloaded.getReaperSpawner().writeNbt().getList("summons", Tag.TAG_COMPOUND).isEmpty(),
                    "the reloaded ritual did not restore its actual totem fires on cancel");
        } finally {
            Config.getInstance().allowGrimReaper = reaperWasAllowed;
            Config.getInstance().minPillarHeight = oldPillarHeight;
            world.setDayTime(oldTime);
            world.getEntitiesOfClass(LightningBolt.class, new AABB(altar).inflate(1.0)).forEach(LightningBolt::discard);
            changed.forEach((pos, state) -> world.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedReaperRitualDoesNotHideOtherVillages(GameTestHelper helper) throws IOException {
        var world = helper.getLevel();
        var folder = temporaryData("mca-ritual-malformed-", "mca_villages.dat");
        var file = folder.resolve("mca_villages.dat");
        var snapshot = villageSnapshot(world);
        var damagedPosition = new CompoundTag();
        damagedPosition.put("fire", NbtUtils.writeBlockPos(helper.absolutePos(BlockPos.ZERO)));
        damagedPosition.put("spawnPosition", NbtUtils.writeBlockPos(helper.absolutePos(BlockPos.ZERO).above(10)));
        damagedPosition.put("totems", new CompoundTag());
        var damagedSummon = new CompoundTag();
        damagedSummon.putInt("ticks", 71);
        damagedSummon.put("position", damagedPosition);
        var summons = new ListTag();
        summons.add(damagedSummon);
        var reapers = new CompoundTag();
        reapers.put("summons", summons);
        snapshot.put("reapers", reapers);

        var diskRoot = new CompoundTag();
        diskRoot.put("data", snapshot);
        diskRoot.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        NbtIo.writeCompressed(diskRoot, file);
        var reopened = storage(world, folder);
        var villageData = VillageManager.loadSafely(world, reopened, folder);
        var village = villageData.getOrEmpty(37).orElse(null);
        helper.assertTrue(village != null && !villageData.hasUnreadableSavedData(),
                "one malformed Reaper ritual prevented a healthy village from loading");
        village.setName("Still writable");
        villageData.setDirty();
        save(reopened);
        var persisted = NbtIo.readCompressed(file, NbtAccounter.create(1_048_576)).getCompound("data");
        helper.assertTrue(damagedSummon.equals(persisted.getCompound("reapers").getList("quarantinedSummons", Tag.TAG_COMPOUND).getCompound(0)),
                "normal village saving discarded the original malformed ritual entry");
        var restored = VillageManager.loadSafely(world, storage(world, folder), folder);
        helper.assertTrue(restored.getOrEmpty(37).filter(v -> v.getName().equals("Still writable")).isPresent(),
                "an unrelated healthy village update failed to survive a later reload");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unreadableVillageDataRetainsOriginalBytes(GameTestHelper helper) throws IOException {
        var world = helper.getLevel();
        var folder = temporaryData("mca-village-unreadable-", "mca_villages.dat");
        var file = folder.resolve("mca_villages.dat");
        byte[] original = {0x1f, (byte) 0x8b, 0x08, 0x00, 0x11};
        Files.write(file, original);
        var reopened = storage(world, folder);
        var loaded = VillageManager.loadSafely(world, reopened, folder);
        helper.assertTrue(loaded.hasUnreadableSavedData(), "truncated village file was not identified as unreadable");
        loaded.setDirty();
        save(reopened);
        helper.assertTrue(Arrays.equals(original, Files.readAllBytes(file)),
                "a save attempt overwrote the original unreadable village file");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void restoredReaperRitualWaitsWithoutWakingItsChunk(GameTestHelper helper) {
        var world = helper.getLevel();
        var fire = helper.absolutePos(new BlockPos(4096, 4, 4096));
        var chunk = new ChunkPos(fire);
        helper.assertTrue(world.getChunkSource().getChunkNow(chunk.x, chunk.z) == null,
                "fixture: the saved altar chunk must start unloaded");

        var ritualPosition = new CompoundTag();
        ritualPosition.put("fire", NbtUtils.writeBlockPos(fire));
        ritualPosition.put("spawnPosition", NbtUtils.writeBlockPos(fire.above(10)));
        var totems = new ListTag();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            totems.add(NbtUtils.writeBlockPos(fire.relative(direction, 3).above()));
        }
        ritualPosition.put("totems", totems);
        var ritual = new CompoundTag();
        ritual.putInt("ticks", 47);
        ritual.put("position", ritualPosition);
        var summons = new ListTag();
        summons.add(ritual);
        var reapers = new CompoundTag();
        reapers.put("summons", summons);
        var snapshot = villageSnapshot(world);
        snapshot.put("reapers", reapers);
        var restored = new VillageManager(world, snapshot);
        var before = restored.getReaperSpawner().writeNbt();
        helper.assertTrue(before.getList("summons", Tag.TAG_COMPOUND).getCompound(0).getInt("ticks") == 47,
                "fixture: the persisted ritual did not load");
        restored.getReaperSpawner().tick(world);
        helper.assertTrue(world.getChunkSource().getChunkNow(chunk.x, chunk.z) == null,
                "ticking the restored ritual woke its saved altar chunk");
        helper.assertTrue(before.equals(restored.getReaperSpawner().writeNbt()),
                "the ritual advanced or was canceled while its altar was unavailable");
        helper.succeed();
    }

    private static void place(ServerLevel world, Map<BlockPos, BlockState> changed, BlockPos pos, BlockState state) {
        changed.put(pos, world.getBlockState(pos));
        world.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static CompoundTag villageSnapshot(ServerLevel world) {
        var village = new Village(37, world);
        var site = new ExternalBuilding(new BlockPos(10, 70, 10));
        site.setId(1);
        site.setType("graveyard");
        village.registerExternalBuilding(site);
        village.setName("Saved Village");
        var villages = new ListTag();
        villages.add(village.save());
        var snapshot = new CompoundTag();
        snapshot.putInt("lastVillageId", 38);
        snapshot.put("villages", villages);
        return snapshot;
    }

    private static Path temporaryData(String prefix, String dataFile) throws IOException {
        Path folder = Files.createTempDirectory(prefix);
        folder.toFile().deleteOnExit();
        folder.resolve(dataFile).toFile().deleteOnExit();
        return folder;
    }

    private static DimensionDataStorage storage(ServerLevel world, Path folder) {
        return new DimensionDataStorage(folder.toFile(), DataFixers.getDataFixer(), world.registryAccess());
    }

    private static void save(DimensionDataStorage storage) {
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
    }

    private static <T extends SkinListEntry> void assertCustomSkinReloads(GameTestHelper helper,
            String dataId, T entry, BiFunction<String, JsonObject, T> parser) throws IOException {
        Path folder = temporaryData("mca-skin-reload-", dataId + ".dat");
        DimensionDataStorage first = storage(helper.getLevel(), folder);
        CustomClothingManager.Storage<T> original = CustomClothingManager.loadSafely(first, folder, dataId, parser);
        original.addEntry(entry.getIdentifier(), entry);
        save(first);

        DimensionDataStorage second = storage(helper.getLevel(), folder);
        CustomClothingManager.Storage<T> reloaded = CustomClothingManager.loadSafely(second, folder, dataId, parser);
        helper.assertTrue(reloaded.getEntries().containsKey(entry.getIdentifier()),
                "MCA custom skin data " + dataId + " was not loaded from disk");
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void familySaveWithMissingDataRetainsOriginalBytes(GameTestHelper helper) throws IOException {
        assertInvalidFamilyEnvelopePreserved(helper, null);
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void familySaveWithMistypedDataRetainsOriginalBytes(GameTestHelper helper) throws IOException {
        assertInvalidFamilyEnvelopePreserved(helper, StringTag.valueOf("previous save data"));
    }

    private static void assertInvalidFamilyEnvelopePreserved(GameTestHelper helper,
            @org.jetbrains.annotations.Nullable Tag data) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        Path folder = temporaryData("mca-family-envelope-", "MCA-FamilyTree.dat");
        Path file = folder.resolve("MCA-FamilyTree.dat");
        var root = new CompoundTag();
        NbtUtils.addCurrentDataVersion(root);
        if (data != null) root.put("data", data);
        NbtIo.writeCompressed(root, file);
        byte[] original = Files.readAllBytes(file);

        var opened = storage(world, folder);
        FamilyTree.loadSafely(world, opened, folder).getOrCreate(UUID.randomUUID(), "Session resident", Gender.FEMALE);
        save(opened);
        helper.assertTrue(Arrays.equals(original, Files.readAllBytes(file)),
                "normal family updates overwrote a file whose data section is invalid");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void newAndGenuinelyEmptyFamilyTreesRemainWritable(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        for (boolean existing : List.of(false, true)) {
            Path folder = temporaryData("mca-family-empty-", "MCA-FamilyTree.dat");
            if (existing) {
                var root = new CompoundTag();
                root.put("data", new CompoundTag());
                NbtUtils.addCurrentDataVersion(root);
                NbtIo.writeCompressed(root, folder.resolve("MCA-FamilyTree.dat"));
            }
            UUID id = UUID.randomUUID();
            var opened = storage(world, folder);
            FamilyTree.loadSafely(world, opened, folder).getOrCreate(id, "First resident", Gender.FEMALE);
            save(opened);
            var reloaded = FamilyTree.loadSafely(world, storage(world, folder), folder);
            helper.assertTrue(reloaded.getOrEmpty(id).filter(node -> "First resident".equals(node.getName())).isPresent(),
                    "a new or valid empty family tree did not save its first resident");
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedReaperCollectionDoesNotPreventVillageSaving(GameTestHelper helper) throws IOException {
        var world = helper.getLevel();
        var folder = temporaryData("mca-ritual-collection-", "mca_villages.dat");
        var file = folder.resolve("mca_villages.dat");
        var snapshot = villageSnapshot(world);
        var damagedRituals = new CompoundTag();
        damagedRituals.putString("summons", "unrecognized ritual list");
        damagedRituals.put("quarantinedSummons", new ListTag());
        snapshot.put("reapers", damagedRituals);
        var root = new CompoundTag();
        root.put("data", snapshot);
        NbtUtils.addCurrentDataVersion(root);
        NbtIo.writeCompressed(root, file);

        var reopened = storage(world, folder);
        var manager = VillageManager.loadSafely(world, reopened, folder);
        var village = manager.getOrEmpty(37).orElseThrow();
        helper.assertTrue(!manager.hasUnreadableSavedData(),
                "a malformed Reaper list disabled updates for a healthy village");
        village.setName("Surviving settlement");
        manager.setDirty();
        save(reopened);
        var saved = NbtIo.readCompressed(file, NbtAccounter.create(1_048_576)).getCompound("data");
        helper.assertTrue(damagedRituals.equals(saved.get("reapers")),
                "saving a village dropped or rewrote its malformed Reaper data");

        var again = VillageManager.loadSafely(world, storage(world, folder), folder);
        helper.assertTrue(again.getOrEmpty(37).filter(v -> "Surviving settlement".equals(v.getName())).isPresent(),
                "the healthy village update did not survive reopening");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void malformedPendingBirthsCannotReplaceFamilyTree(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        Path folder = temporaryData("mca-family-pending-", "MCA-FamilyTree.dat");
        Path file = folder.resolve("MCA-FamilyTree.dat");
        UUID parent = UUID.randomUUID();
        UUID expecting = UUID.randomUUID();
        var original = storage(world, folder);
        FamilyTree.loadSafely(world, original, folder).getOrCreate(parent, "Original", Gender.MALE)
                .setPendingBirth(expecting, true);
        save(original);

        // A valid first entry must not make a truncated second UUID safe to drop.
        var root = NbtIo.readCompressed(file, NbtAccounter.create(1_048_576));
        var births = root.getCompound("data").getCompound(parent.toString()).getList("pendingBirths", Tag.TAG_INT_ARRAY);
        helper.assertTrue(births.size() == 1 && NbtUtils.loadUUID(births.get(0)).equals(expecting),
                "fixture did not persist the original pending birth");
        births.add(new IntArrayTag(new int[]{1, 2, 3}));
        NbtIo.writeCompressed(root, file);
        byte[] damaged = Files.readAllBytes(file);

        var reopened = storage(world, folder);
        var tree = FamilyTree.loadSafely(world, reopened, folder);
        tree.getOrCreate(UUID.randomUUID(), "Session resident", Gender.FEMALE);
        save(reopened);
        helper.assertTrue(Arrays.equals(damaged, Files.readAllBytes(file)),
                "a partial pending birth list let a session save replace the original family tree");
        helper.assertTrue(tree.hasUnreadableSavedData(), "malformed pending births must quarantine the family tree");
        helper.succeed();
    }

    @GameTest(batch = "mca_saved_data_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void failedFamilyReadCannotReplaceOriginal(GameTestHelper helper) throws IOException {
        ServerLevel world = helper.getLevel().getServer().overworld();
        Path folder = temporaryData("mca-family-tree-recovery-", "MCA-FamilyTree.dat");
        Path file = folder.resolve("MCA-FamilyTree.dat");
        byte[] unreadable = {0x1f, (byte) 0x8b, 0x08, 0x00, 0x11};

        // Create a genuine family save, then use a fresh storage to simulate a failed read.
        UUID originalId = UUID.randomUUID();
        var originalStorage = storage(world, folder);
        FamilyTree.loadSafely(world, originalStorage, folder).getOrCreate(originalId, "Original", Gender.FEMALE);
        save(originalStorage);
        byte[] healthy = Files.readAllBytes(file);
        Files.write(file, unreadable);

        var failedStorage = storage(world, folder);
        FamilyTree failed = FamilyTree.loadSafely(world, failedStorage, folder);
        UUID temporaryId = UUID.randomUUID();
        failed.getOrCreate(temporaryId, "Session only", Gender.FEMALE);
        save(failedStorage);
        helper.assertTrue(Arrays.equals(unreadable, Files.readAllBytes(file)),
                "FamilyTree replaced the unreadable file after a normal family update and save");

        Files.write(file, healthy);
        var recoveredStorage = storage(world, folder);
        FamilyTree recovered = FamilyTree.loadSafely(world, recoveredStorage, folder);
        helper.assertTrue(recovered.getOrEmpty(originalId).filter(node -> "Original".equals(node.getName())).isPresent()
                        && recovered.getOrEmpty(temporaryId).isEmpty(),
                "The repaired family tree should reload on a fresh storage without temporary entries");
        helper.succeed();
    }
}
