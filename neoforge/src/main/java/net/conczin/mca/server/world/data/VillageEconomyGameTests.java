package net.conczin.mca.server.world.data;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.conczin.mca.Config;
import net.conczin.mca.network.c2s.SaveVillageMessage;
import net.conczin.mca.network.s2c.CivilRegistryResponse;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.server.world.data.villageComponents.VillageTaxesManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public class VillageEconomyGameTests {
    private static Village smallTaxVillage(ServerLevel world) {
        return new Village(734, world) {
            @Override public int getPopulation() { return 30; }
            @Override public float getTaxes() { return 0.35f; }
            @Override public void pushMood(int mood) { }
        };
    }

    @GameTest(batch="mca_config_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void collectionHasABoundedPositiveItemBudget(GameTestHelper h) throws ReflectiveOperationException {
        var world = h.getLevel();
        var v = smallTaxVillage(world);
        var original = Config.SERVER.taxesMap.getSaved();
        try {
            // ~175-440 draws under the old algorithm: large enough to expose the cap, small and finite.
            Config.SERVER.taxesMap.set(List.of("minecraft:emerald=0.03"));
            var field = Village.class.getDeclaredField("villageTaxesManager");
            field.setAccessible(true);
            ((VillageTaxesManager)field.get(v)).taxes(world);
            int items = v.storageBuffer.stream().mapToInt(ItemStack::getCount).sum();
            h.assertTrue(items > 0 && items <= 128, "expected 1..128 tax awards in one collection, got " + items);
            var saved = v.save();
            h.assertTrue(saved.getDouble("pendingTaxCredit") > 0 && !v.saveForClient().contains("pendingTaxCredit"),
                    "unawarded credit must persist privately, not appear in client blueprints");
            var reloaded = new Village(saved, world);
            reloaded.tick(world, 500);
            int after = reloaded.storageBuffer.stream().mapToInt(ItemStack::getCount).sum();
            h.assertTrue(after > items && after - items <= 128, "deferred awards must resume after reload without another unbounded loop");
        } finally {
            Config.SERVER.taxesMap.set(original);
        }
        h.succeed();
    }

    @GameTest(batch="mca_config_review", templateNamespace="minecraft", template="bastion/blocks/air")
    public static void missingOptionalTaxItemDoesNotPreventHealthyCollection(GameTestHelper h) {
        var world = h.getLevel();
        var v = smallTaxVillage(world);
        var original = Config.SERVER.taxesMap.getSaved();
        try {
            Config.SERVER.taxesMap.set(List.of("absent_fixture:coin=1"));
            new VillageTaxesManager(v).taxes(world);
            h.assertTrue(v.storageBuffer.isEmpty(), "an unavailable tax item produced an item");
            Config.SERVER.taxesMap.set(List.of("absent_fixture:coin=1", "minecraft:emerald=0.25"));
            new VillageTaxesManager(v).taxes(world);
            h.assertTrue(!v.storageBuffer.isEmpty() && v.storageBuffer.stream().allMatch(s -> s.is(Items.EMERALD)),
                    "healthy tax items must still pay out");
        } finally {
            Config.SERVER.taxesMap.set(original);
        }
        h.succeed();
    }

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
        dir.toFile().deleteOnExit(); dir.resolve("mca_villages.dat").toFile().deleteOnExit();
        var first = new net.minecraft.world.level.storage.DimensionDataStorage(dir.toFile(),
                net.minecraft.util.datafix.DataFixers.getDataFixer(),world.registryAccess());
        first.set("mca_villages",manager); manager.setDirty(); first.save();
        net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
        var chestFile = dir.resolve("chest.nbt"); chestFile.toFile().deleteOnExit();
        net.minecraft.nbt.NbtIo.writeCompressed(((net.minecraft.world.level.block.entity.BlockEntity)chest)
                .saveWithFullMetadata(world.registryAccess()), chestFile);
        chest = (Container) net.minecraft.world.level.block.entity.BlockEntity.loadStatic(chestPos, world.getBlockState(chestPos),
                net.minecraft.nbt.NbtIo.readCompressed(chestFile, net.minecraft.nbt.NbtAccounter.create(1_048_576)), world.registryAccess());
        h.assertTrue(chest != null && chest.getItem(0).getCount()==64, "chest did not reload its two delivered items from disk");
        var second = new net.minecraft.world.level.storage.DimensionDataStorage(dir.toFile(),
                net.minecraft.util.datafix.DataFixers.getDataFixer(),world.registryAccess());
        var restored = VillageManager.loadSafely(world,second,dir).getOrEmpty(31).orElseThrow();
        h.assertTrue(!v.saveForClient().contains("pendingTaxes"), "tax backlog leaked into the blueprint");
        h.assertTrue(restored.storageBuffer.size()==1 && restored.storageBuffer.getFirst().getCount()==3, "undelivered three emeralds vanished on normal save and reload");
        chest.setItem(1,ItemStack.EMPTY);
        deliver(restored,chest);
        h.assertTrue(restored.storageBuffer.isEmpty() && chest.getItem(1).getCount()==3 && new Village(restored.save(),world).storageBuffer.isEmpty(),"second delivery must not repeat the first");
        h.succeed();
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
        long previous=world.getGameTime(), sun=world.getDayTime();
        int interval=Config.SERVER.bountyHunterInterval.get();
        UUID id=UUID.randomUUID();
        var p=FakePlayerFactory.get(world,new GameProfile(id,"ClockProbe"));
        int[] membership={0},bounty={0};
        var data=new PlayerSaveData(world,id){ @Override public void updateLastSeenVillage(VillageManager m,ServerPlayer s){membership[0]++;} };
        var mgr=new VillageManager(world){ @Override public boolean isWithinHorizontalBoundaries(BlockPos pos){bounty[0]++;return true;} };
        var rate=world.tickRateManager();
        boolean frozen=rate.isFrozen();
        world.getDataStorage().set("mca_player_"+id,data);
        world.players().add(p);
        try {
            Config.SERVER.bountyHunterInterval.set(48000);
            long seed=0;
            while(net.minecraft.util.RandomSource.create(seed).nextInt(10)!=0) seed++;
            world.setDayTime(321); clock.setGameTime(4800);
            world.random.setSeed(seed); mgr.tick();
            h.assertTrue(membership[0]==1 && bounty[0]==1,"due game tick missed membership or eligible bounty roll under a frozen sky: "+membership[0]+"/"+bounty[0]);
            clock.setGameTime(4801);world.setDayTime(4800);
            world.random.setSeed(seed);mgr.tick();
            h.assertTrue(membership[0]==1 && bounty[0]==1,"sky boundary incorrectly ran another scheduled pass");
            rate.setFrozen(true);rate.tick();clock.setGameTime(9600);world.random.setSeed(seed);mgr.tick();
            h.assertTrue(membership[0]==1 && bounty[0]==1,"paused simulation ran village schedules");
            rate.setFrozen(false);rate.tick();Config.SERVER.bountyHunterInterval.set(0);world.random.setSeed(seed);mgr.tick();
            h.assertTrue(membership[0]==2 && bounty[0]==1,"disabling hunters also disabled membership or still rolled bounties");
        } finally {
            world.players().remove(p);clock.setGameTime(previous);world.setDayTime(sun);rate.setFrozen(frozen);rate.tick();Config.SERVER.bountyHunterInterval.set(interval);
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
        var source = new CivilRegistryResponse.JournalId(h.getLevel().dimension().location(), 7);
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
        var journal=java.util.Optional.of(new CivilRegistryResponse.JournalId(h.getLevel().dimension().location(), 7));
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
