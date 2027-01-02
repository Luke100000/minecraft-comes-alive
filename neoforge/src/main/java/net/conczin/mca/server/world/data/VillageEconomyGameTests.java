package net.conczin.mca.server.world.data;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.network.c2s.SaveVillageMessage;
import net.conczin.mca.network.s2c.CivilRegistryResponse;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.server.world.data.villageComponents.VillageInnManager;
import net.conczin.mca.server.world.data.villageComponents.VillageTaxesManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import java.nio.file.Path;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import java.util.stream.Stream;
@PrefixGameTestTemplate(false)
public class VillageEconomyGameTests {
    private static void deliver(Village v, Container inventory) throws ReflectiveOperationException {
        // Exercise the actual storage-chest transfer without involving room discovery.
        var transfer = VillageTaxesManager.class.getDeclaredMethod("putIntoInventory", Container.class);
        transfer.setAccessible(true);
        transfer.invoke(new VillageTaxesManager(v), inventory);
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void partialTaxDeliverySurvivesVillageSaveAndReload(GameTestHelper h) throws Exception {
        var world = h.getLevel();
        var v = new Village(31, world);
        var chestPos = h.absolutePos(new BlockPos(1,1,1));
        world.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        var chest = (Container)world.getBlockEntity(chestPos);
        for(int i=0;i<chest.getContainerSize();i++) chest.setItem(i,new ItemStack(Items.STONE,64));
        chest.setItem(0,new ItemStack(Items.EMERALD,62));
        v.storageBuffer.add(new ItemStack(Items.EMERALD,5));
        deliver(v,chest);
        h.assertTrue(chest.getItem(0).getCount()==64 && v.storageBuffer.getFirst().getCount()==3, "fixture did not transfer exactly two items");
        var site = new ExternalBuilding(chestPos);
        site.setId(1); site.setType("graveyard"); v.registerExternalBuilding(site); // known open-air registration, independent of the real chest
        var listed = new net.minecraft.nbt.ListTag(); listed.add(v.save());
        var snapshot = new net.minecraft.nbt.CompoundTag(); snapshot.put("villages",listed);
        var manager = new VillageManager(world,snapshot);
        var dir = java.nio.file.Files.createTempDirectory("mca-tax-reload-");
        dir.toFile().deleteOnExit();
        var managerType = new SavedDataType<>(MCA.locate("mca_villages"), () -> new VillageManager(world),
                CompoundTag.CODEC.xmap(tag -> new VillageManager(world, tag),
                        data -> data.save(new CompoundTag(), world.registryAccess())), null);
        Path managerFile = managerType.id().withSuffix(".dat").resolveAgainst(dir);
        managerFile.getParent().toFile().deleteOnExit();
        managerFile.toFile().deleteOnExit();
        try (var first = new SavedDataStorage(dir, DataFixers.getDataFixer(), world.registryAccess())) {
            first.set(managerType, manager);
        }
        var chestFile = dir.resolve("chest.nbt"); chestFile.toFile().deleteOnExit();
        net.minecraft.nbt.NbtIo.writeCompressed(((net.minecraft.world.level.block.entity.BlockEntity)chest)
                .saveWithFullMetadata(world.registryAccess()), chestFile);
        chest = (Container) net.minecraft.world.level.block.entity.BlockEntity.loadStatic(chestPos, world.getBlockState(chestPos),
                net.minecraft.nbt.NbtIo.readCompressed(chestFile, net.minecraft.nbt.NbtAccounter.create(1_048_576)), world.registryAccess());
        h.assertTrue(chest != null && chest.getItem(0).getCount()==64, "chest did not reload its two delivered items from disk");
        Village restored;
        try (var second = new SavedDataStorage(dir, DataFixers.getDataFixer(), world.registryAccess())) {
            restored = VillageManager.loadSafely(world, second, dir).getOrEmpty(31).orElseThrow();
        }
        h.assertTrue(!v.saveForClient().contains("pendingTaxes"), "tax backlog leaked into the blueprint");
        h.assertTrue(restored.storageBuffer.size()==1 && restored.storageBuffer.getFirst().getCount()==3, "undelivered three emeralds vanished on normal save and reload");
        chest.setItem(1,ItemStack.EMPTY);
        deliver(restored,chest);
        h.assertTrue(restored.storageBuffer.isEmpty() && chest.getItem(1).getCount()==3 && new Village(restored.save(),world).storageBuffer.isEmpty(),"second delivery must not repeat the first");
        h.succeed();
    }

    @GameTest(batch = "mca_inn_unavailable", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 180)
    public static void innCanSpawnOnLoadedFloorDespiteUnavailableCandidates(GameTestHelper helper) {
        var world = helper.getLevel();
        var anchor = helper.absolutePos(new BlockPos(1, 1, 1));
        var active = ChunkPos.containing(anchor);
        var floor = active.getMiddleBlockPosition(anchor.getY() + 12);
        boolean forced = world.setChunkForced(active.x(), active.z(), true);
        helper.startSequence().thenWaitUntil(() ->
                helper.assertTrue(world.isPositionEntityTicking(floor.above()), "fixture waiting on inn ticking chunk"))
                .thenExecute(() -> {
                    try {
                        checkInnCandidates(helper, floor);
                    } finally {
                        if (forced) world.setChunkForced(active.x(), active.z(), false);
                    }
                }).thenSucceed();
    }

    private static void checkInnCandidates(GameTestHelper helper, BlockPos floor) {
        var world = helper.getLevel();
        world.setBlockAndUpdate(floor, Blocks.JUKEBOX.defaultBlockState());
        world.setBlockAndUpdate(floor.above(), Blocks.AIR.defaultBlockState());
        world.setBlockAndUpdate(floor.above(2), Blocks.AIR.defaultBlockState());
        var remote = ChunkPos.containing(floor.offset(160, 0, 160));
        helper.assertTrue(world.isPositionEntityTicking(floor.above())
                        && world.getChunkSource().getChunkNow(remote.x(), remote.z()) == null,
                "fixture needs a ticking floor and genuinely unavailable terrain within the default inn radius");

        var config = Config.getInstance();
        float previousChance = config.adventurerAtInnChancePerMinute;
        boolean adventurers = config.innSpawnsAdventurers;
        boolean traders = config.innSpawnsWanderingTraders;
        boolean cultists = config.innSpawnsCultists;
        boolean notifications = config.innArrivalNotification;
        var nearby = new AABB(floor).inflate(3);
        var available = new Building(floor);
        available.addBlock(Blocks.JUKEBOX, floor);
        var unavailable = new Building(floor);
        for (int offset = 1; offset <= 8; offset++) {
            unavailable.addBlock(Blocks.SMOKER,
                    new BlockPos(remote.getMinBlockX() + offset, floor.getY(), remote.getMinBlockZ() + 1));
        }
        var mixed = new Building(floor);
        unavailable.getBlockPosStream().forEach(pos -> mixed.addBlock(Blocks.SMOKER, pos));
        mixed.addBlock(Blocks.JUKEBOX, floor);
        try {
            config.adventurerAtInnChancePerMinute = 1.0F;
            config.innSpawnsAdventurers = true;
            config.innSpawnsWanderingTraders = false;
            config.innSpawnsCultists = false;
            config.innArrivalNotification = false;

            helper.assertTrue(runInn(world, nearby, available) == 1, "fixture: available floor could not spawn one adventurer");
            helper.assertTrue(runInn(world, nearby, unavailable) == 0, "an inn with no available floor should not spawn");
            // Production shuffles the candidate list. Every permutation has one usable floor;
            // eight attempts make the RED sensitive without changing the RNG or adding test-only hooks.
            for (int attempt = 0; attempt < 8; attempt++) {
                helper.assertTrue(runInn(world, nearby, mixed) == 1,
                        "an unavailable candidate stopped the search before reaching the usable floor");
                helper.assertTrue(world.getChunkSource().getChunkNow(remote.x(), remote.z()) == null,
                        "inn visitor search woke unavailable terrain");
            }
        } finally {
            config.adventurerAtInnChancePerMinute = previousChance;
            config.innSpawnsAdventurers = adventurers;
            config.innSpawnsWanderingTraders = traders;
            config.innSpawnsCultists = cultists;
            config.innArrivalNotification = notifications;
        }
    }

    @GameTest(batch = "mca_inn_low_ceiling", templateNamespace = "mca", template = "gametest/isolated_ai_arena", timeoutTicks = 120)
    public static void innWithLowCeilingStillReceivesVisitors(GameTestHelper helper) {
        var world = helper.getLevel();
        var min = helper.absolutePos(new BlockPos(40, 8, 40));
        // A cellar with a slab ceiling: villagers fit, but nothing has two free blocks above it.
        for (int x = -1; x <= 5; x++) {
            for (int z = -1; z <= 5; z++) {
                boolean wall = x == -1 || z == -1 || x == 5 || z == 5;
                for (int y = -1; y <= 3; y++) {
                    var state = wall || y == -1 || y == 3 ? Blocks.STONE.defaultBlockState()
                            : y == 2 ? Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
                            : Blocks.AIR.defaultBlockState();
                    world.setBlockAndUpdate(min.offset(x, y, z), state);
                }
            }
        }
        for (int x = 0; x < 4; x++) {
            world.setBlock(min.offset(x, 0, 4), Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState().setValue(BedBlock.PART, BedPart.HEAD).setValue(BedBlock.FACING, Direction.SOUTH), Block.UPDATE_CLIENTS);
            world.setBlock(min.offset(x, 0, 3), Blocks.BED.pick(net.minecraft.world.item.DyeColor.WHITE).defaultBlockState().setValue(BedBlock.PART, BedPart.FOOT).setValue(BedBlock.FACING, Direction.SOUTH), Block.UPDATE_CLIENTS);
        }
        world.setBlockAndUpdate(min.offset(0, 0, 0), Blocks.JUKEBOX.defaultBlockState());
        world.setBlockAndUpdate(min.offset(4, 0, 0), Blocks.SMOKER.defaultBlockState());

        var manager = VillageManager.get(world);
        var workflow = new RoomWorkflow(manager, world);
        var addition = workflow.analyzeBuildingAddition(min.offset(2, 0, 1));
        helper.assertTrue(addition.result() == Building.validationResult.SUCCESS, "cellar did not scan: " + addition.result());
        helper.assertTrue(workflow.commitAddition(addition, addition.isAmbiguous() ? "inn" : null).status() == RoomWorkflow.Status.COMMITTED,
                "cellar did not register");
        var village = manager.findNearestVillage(min, 0).orElseThrow();
        var config = Config.getInstance();
        float previousChance = config.adventurerAtInnChancePerMinute;
        try {
            helper.assertTrue(village.getBuildingsOfType("inn").count() == 1, "cellar was not recognized as an inn");
            config.adventurerAtInnChancePerMinute = 1.0F;
            var bounds = AABB.encapsulatingFullBlocks(min, min.offset(4, 2, 4));
            for (int attempt = 0; attempt < 8; attempt++) {
                new VillageInnManager(village).updateInn(world);
                var visitors = world.getEntitiesOfClass(Mob.class, bounds);
                helper.assertTrue(visitors.size() == 1, "expected one visitor, found " + visitors.size());
                helper.assertTrue(!visitors.getFirst().isInWall(), "visitor spawned inside a block at " + visitors.getFirst().position());
                visitors.forEach(Mob::discard);
            }
        } finally {
            config.adventurerAtInnChancePerMinute = previousChance;
            manager.removeVillage(village.getId());
            BlockPos.betweenClosed(min.offset(-1, -1, -1), min.offset(5, 3, 5))
                    .forEach(p -> world.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
        }
        helper.succeed();
    }

    private static int runInn(ServerLevel world, AABB nearby, Building room) {
        // Isolate room recognition: use the same indexed furnishing positions an already-scanned inn exposes.
        var village = new Village(34, world) {
            @Override
            public Stream<Building> getBuildingsOfType(String type) {
                return type.equals("inn") ? Stream.of(room) : Stream.empty();
            }
        };
        new VillageInnManager(village).updateInn(world);
        var visitors = world.getEntitiesOfClass(VillagerEntityMCA.class, nearby,
                villager -> villager.getProfession() == ProfessionsMCA.ADVENTURER);
        visitors.forEach(VillagerEntityMCA::discard);
        return visitors.size();
    }

    @GameTest(batch = "mca_economy_review", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void packedTaxChestAcceptsLaterMatchingStackWithoutLosingBlockedItems(GameTestHelper helper) throws Exception {
        var world = helper.getLevel();
        var village = new Village(33, world);
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        world.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
        var chest = (ChestBlockEntity) world.getBlockEntity(pos);
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            chest.setItem(slot, new ItemStack(Items.STONE, 64));
        }
        chest.setItem(0, new ItemStack(Items.EMERALD, 63));
        village.storageBuffer.add(new ItemStack(Items.POTATO, 4));
        village.storageBuffer.add(new ItemStack(Items.EMERALD, 2));

        deliver(village, chest);
        helper.assertTrue(chest.getItem(0).is(Items.EMERALD) && chest.getItem(0).getCount() == 64,
                "one unmatched pending potato stack blocked the emerald that could fit");
        helper.assertTrue(village.storageBuffer.size() == 2 && village.storageBuffer.getFirst().is(Items.POTATO)
                        && village.storageBuffer.getFirst().getCount() == 4
                        && village.storageBuffer.getLast().is(Items.EMERALD) && village.storageBuffer.getLast().getCount() == 1,
                "the blocked items or the partial emerald remainder did not survive delivery");

        var villageAfterReload = new Village(village.save(), world);
        var chestAfterReload = (ChestBlockEntity) BlockEntity.loadStatic(pos, world.getBlockState(pos),
                chest.saveWithFullMetadata(world.registryAccess()), world.registryAccess());
        helper.assertTrue(chestAfterReload != null && chestAfterReload.getItem(0).getCount() == 64,
                "the delivered emerald did not survive chest save and reopen");
        chestAfterReload.setItem(1, ItemStack.EMPTY);
        deliver(villageAfterReload, chestAfterReload);
        helper.assertTrue(chestAfterReload.getItem(1).is(Items.POTATO) && chestAfterReload.getItem(1).getCount() == 4
                        && villageAfterReload.storageBuffer.size() == 1
                        && villageAfterReload.storageBuffer.getFirst().is(Items.EMERALD)
                        && villageAfterReload.storageBuffer.getFirst().getCount() == 1,
                "reopening lost, duplicated or unfairly skipped the oldest item when space became available");
        helper.succeed();
    }

    @GameTest(batch = "mca_economy_review", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unavailableTaxItemDoesNotBreakCollection(GameTestHelper helper) {
        var world = helper.getLevel();
        var village = new Village(32, world) {
            @Override
            public int getPopulation() {
                return 10;
            }
        };
        village.setTaxes(0.5F);
        var config = Config.getInstance();
        var previousPrices = config.taxesMap;
        var previousFactor = config.taxesFactor;
        try {
            config.taxesFactor = 1.0F;
            // A normal datapack configuration can refer to an item from a mod no longer installed.
            config.taxesMap = Map.of("missing_mod:old_item", 1.0F);
            new VillageTaxesManager(village).taxes(world);
            helper.assertTrue(village.storageBuffer.isEmpty(), "Unknown tax item reached the buffer");

            config.taxesMap = Map.of("minecraft:emerald", 1.0F, "minecraft:dirt", 0.0F);
            new VillageTaxesManager(village).taxes(world);
            helper.assertTrue(village.storageBuffer.size() == 1 && village.storageBuffer.getFirst().is(Items.EMERALD),
                    "A valid tax entry should still accrue a real item");
            helper.succeed();
        } finally {
            config.taxesMap = previousPrices;
            config.taxesFactor = previousFactor;
        }
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void namedChestStackAndLimitedSlotKeepCorrectTaxCounts(GameTestHelper h) throws ReflectiveOperationException {
        var v = new Village(32,h.getLevel());
        var chest = new SimpleContainer(2) { @Override public int getMaxStackSize(){return 4;} };
        var named = new ItemStack(Items.EMERALD,2);
        named.set(DataComponents.CUSTOM_NAME,Component.literal("keepsake"));
        chest.setItem(0,named);
        v.storageBuffer.add(new ItemStack(Items.EMERALD,7));
        deliver(v,chest);
        h.assertTrue(chest.getItem(0).getCount()==2 && chest.getItem(0).has(DataComponents.CUSTOM_NAME),"ordinary tax items changed a named stack");
        h.assertTrue(chest.getItem(1).getCount()==4 && v.storageBuffer.size()==1 && v.storageBuffer.getFirst().getCount()==3,"storage lost or over-inserted the remainder");
        h.succeed();
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void membershipAndBountyFollowSimulationNotFrozenSun(GameTestHelper h) {
        var world=h.getLevel().getServer().overworld();
        var clock=world.getServer().getWorldData().overworldData();
        var sunClock = world.dimensionType().defaultClock().orElseThrow();
        long previous = world.getGameTime();
        long sun = world.clockManager().getTotalTicks(sunClock);
        int interval=Config.getInstance().bountyHunterInterval;
        UUID id=UUID.randomUUID();
        var p = new FakePlayer(world, new GameProfile(id, "ClockProbe"));
        int[] membership={0},bounty={0};
        var data=new PlayerSaveData(world,id){ @Override public void updateLastSeenVillage(VillageManager m,ServerPlayer s){membership[0]++;} };
        var mgr=new VillageManager(world){ @Override public boolean isWithinHorizontalBoundaries(BlockPos pos){bounty[0]++;return true;} };
        var rate=world.tickRateManager();
        boolean frozen=rate.isFrozen();
        var playerType = new SavedDataType<>(MCA.locate("mca_player_" + id), () -> new PlayerSaveData(world, id),
                CompoundTag.CODEC.xmap(tag -> new PlayerSaveData(world, id, tag),
                        record -> record.save(new CompoundTag(), world.registryAccess())), null);
        world.getDataStorage().set(playerType, data);
        world.players().add(p);
        try {
            Config.getInstance().bountyHunterInterval=48000;
            long seed=0;
            while(net.minecraft.util.RandomSource.create(seed).nextInt(10)!=0) seed++;
            world.clockManager().setTotalTicks(sunClock, 321); clock.setGameTime(4800);
            world.getRandom().setSeed(seed); mgr.tick();
            h.assertTrue(membership[0]==1 && bounty[0]==1,"due game tick missed membership or eligible bounty roll under a frozen sky: "+membership[0]+"/"+bounty[0]);
            clock.setGameTime(4801);world.clockManager().setTotalTicks(sunClock, 4800);
            world.getRandom().setSeed(seed);mgr.tick();
            h.assertTrue(membership[0]==1 && bounty[0]==1,"sky boundary incorrectly ran another scheduled pass");
            rate.setFrozen(true);rate.tick();clock.setGameTime(9600);world.getRandom().setSeed(seed);mgr.tick();
            h.assertTrue(membership[0]==1 && bounty[0]==1,"paused simulation ran village schedules");
            rate.setFrozen(false);rate.tick();Config.getInstance().bountyHunterInterval=0;world.getRandom().setSeed(seed);mgr.tick();
            h.assertTrue(membership[0]==2 && bounty[0]==1,"disabling hunters also disabled membership or still rolled bounties");
        } finally {
            world.players().remove(p);clock.setGameTime(previous);world.clockManager().setTotalTicks(sunClock, sun);rate.setFrozen(frozen);rate.tick();Config.getInstance().bountyHunterInterval=interval;
        }
        h.succeed();
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void twoBlueprintEditorsKeepIndependentChanges(GameTestHelper h) {
        var server=new Village(41,h.getLevel()); var a=new Village(server.save(),null);var b=new Village(server.save(),null);
        var taxes = SaveVillageMessage.change(a, SaveVillageMessage.Field.TAXES, 0.25f);
        var marriage = SaveVillageMessage.change(b, SaveVillageMessage.Field.MARRIAGE, 0.9f);
        taxes.applyTo(server,Rank.MAYOR); marriage.applyTo(server,Rank.MAYOR);
        h.assertTrue(server.getTaxes()==0.25f && server.getMarriageThreshold()==0.9f,"second editor silently reset an unrelated tax edit");
        h.succeed();
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void journalReturnsOneServerSizedPage(GameTestHelper h) {
        var j=new CivilRegistryManager(h.getLevel());
        for(int i=0;i<20;i++)j.addText(Component.literal("entry "+i));
        var page=j.getPage(0,20);
        h.assertTrue(page.size()==14 && page.getFirst().getString().equals("entry 19"),"expected one 14-entry server page, got "+page.size());
        var source = new CivilRegistryResponse.JournalId(h.getLevel().dimension().identifier(), 7);
        var first = new net.conczin.mca.network.c2s.CivilRegistryPageRequest(1,0,-1,java.util.Optional.empty()).read(source, j);
        j.addText(Component.literal("new since opening"));
        var next = new net.conczin.mca.network.c2s.CivilRegistryPageRequest(2,first.lines().size(),first.snapshotSize(),first.journal()).read(source, j);
        h.assertTrue(next.lines().size()==6 && next.lines().getFirst().getString().equals("entry 5")
                && next.lines().getLast().getString().equals("entry 0"), "prepended entry duplicated or skipped an existing journal event");
        h.succeed();
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void accruedTaxesMarkTheirOwnSaveAndBadDataIsQuarantined(GameTestHelper h) {
        var world = h.getLevel();
        int[] writes = {0};
        var v = new Village(33,world) {
            @Override public void pushMood(int mood) { } // only the tax owner's dirty notification is observed
            @Override public int getPopulation() { return 30; }
            @Override public float getTaxes() { return 0.35f; }
            @Override public void markDirty() { writes[0]++; }
        };
        new VillageTaxesManager(v).taxes(world);
        h.assertTrue(v.hasStoredResource() && writes[0]>0, "accrual with no delivery never marked village data dirty");
        var bad = v.save(); bad.putString("pendingTaxes","unknown future format");
        var list = new net.minecraft.nbt.ListTag(); list.add(bad);
        var saved = new net.minecraft.nbt.CompoundTag(); saved.put("villages",list);
        h.assertTrue(new VillageManager(world,saved).hasUnreadableSavedData(), "malformed backlog could be resaved as an empty balance");
        h.succeed();
    }

    @GameTest(batch="mca_economy_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void journalCodecKeepsTranslationAndNestedStyle(GameTestHelper h) {
        var message=Component.translatable("civil_registry.test",Component.literal("Name").withStyle(ChatFormatting.GOLD)).withStyle(ChatFormatting.ITALIC)
                .append(Component.literal("!").withStyle(ChatFormatting.RED));
        var journal=java.util.Optional.of(new CivilRegistryResponse.JournalId(h.getLevel().dimension().identifier(), 7));
        var packet=new CivilRegistryResponse(9,1,journal,List.of(message));
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess());
        try {
            CivilRegistryResponse.STREAM_CODEC.encode(buf,packet);
            var result=CivilRegistryResponse.STREAM_CODEC.decode(buf);
            h.assertTrue(result.equals(packet),"journal codec flattened the translation or styled children");
        } finally {buf.release();}
        h.succeed();
    }
}
