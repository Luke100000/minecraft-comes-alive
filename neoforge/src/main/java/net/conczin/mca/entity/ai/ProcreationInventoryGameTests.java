package net.conczin.mca.entity.ai;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.UpdatableInventory;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.registry.DataComponentsMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = MCA.MOD_ID)
public final class ProcreationInventoryGameTests {
    private static final ResourceKey<Item> CALLBACK_ITEM = ResourceKey.create(Registries.ITEM, MCA.locate("gametest_inventory_callback"));
    private static InventoryCallbackItem inventoryCallbackItem;

    private ProcreationInventoryGameTests() {
    }

    @SubscribeEvent
    public static void registerInventoryCallbackItem(RegisterEvent event) {
        if (event.getRegistryKey() != Registries.ITEM || !Boolean.getBoolean("mca.gametest.enabled")) return;
        event.register(Registries.ITEM, CALLBACK_ITEM.identifier(), () -> {
            inventoryCallbackItem = new InventoryCallbackItem();
            return inventoryCallbackItem;
        });
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fullCreativeInventoryDeliversToVillager(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, true);
        fillPlayerInventory(player);

        boolean succeeded = villager.getRelationships().getPregnancy().procreate(player);

        helper.assertTrue(succeeded, "Baby delivery failed even though villager has room");
        helper.assertTrue(countBabies(player) == 0, "Full Creative inventory unexpectedly received baby");
        helper.assertTrue(countBabies(villager) >= 1, "Creative inventory consumed baby instead of villager receiving it");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fullSurvivalInventoryDeliversToVillager(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, false);
        fillPlayerInventory(player);

        boolean succeeded = villager.getRelationships().getPregnancy().procreate(player);

        helper.assertTrue(succeeded, "Baby delivery failed even though villager has room");
        helper.assertTrue(countBabies(villager) >= 1, "Full Survival inventory did not fall back to villager");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void freePlayerSlotReceivesBabyFirst(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, true);

        boolean succeeded = villager.getRelationships().getPregnancy().procreate(player);

        helper.assertTrue(succeeded, "Baby delivery failed despite available player slot");
        helper.assertTrue(countBabies(player) >= 1, "Player with room did not receive baby");
        helper.assertTrue(countBabies(villager) == 0, "Baby delivered to villager instead of player");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void bothInventoriesFullRejectsWithoutBaby(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, true);
        fillPlayerInventory(player);
        fillVillagerInventory(villager);

        boolean succeeded = villager.getRelationships().getPregnancy().procreate(player);

        helper.assertTrue(!succeeded, "Both inventories full must reject procreation");
        helper.assertTrue(countBabies(player) == 0 && countBabies(villager) == 0,
                "Rejected procreation created a baby in an inventory");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void singleFreeSlotCannotHoldTwins(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, true);
        fillPlayerInventory(player);
        fillVillagerInventory(villager);
        villager.getInventory().setItem(0, ItemStack.EMPTY);

        helper.assertTrue(villager.getRelationships().getPregnancy().hasRoomForBabies(player, 1),
                "One free villager slot must accommodate one baby");
        helper.assertTrue(!villager.getRelationships().getPregnancy().procreate(player, 2),
                "One free slot must reject delivery of twins");
        helper.assertTrue(countBabies(player) == 0 && countBabies(villager) == 0,
                "Insufficient capacity must not result in partial baby delivery");
        helper.assertTrue(!villager.getRelationships().getPregnancy().hasRoomForBabies(player, 2),
                "One free slot must not be considered sufficient for twins");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fullInventoriesPreventAnimationAndCooldown(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, true);
        fillPlayerInventory(player);
        fillVillagerInventory(villager);

        BreedableRelationship relationship = villager.getRelationships();
        boolean started = relationship.startProcreating(player, helper.getLevel().getGameTime());

        helper.assertTrue(!started, "Full inventories must reject procreation before the animation");
        helper.assertTrue(!relationship.isProcreating(), "Rejected procreation started the animation");
        helper.assertTrue(relationship.mayProcreateAgain(helper.getLevel().getGameTime()),
                "Rejected procreation incorrectly consumed the cooldown");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void insufficientTwinCapacityPreventsAnimation(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, false);
        fillPlayerInventory(player);
        fillVillagerInventory(villager);
        villager.getInventory().setItem(0, ItemStack.EMPTY);

        float previousChance = Config.getInstance().twinBabyChance;
        boolean started;
        try {
            Config.getInstance().twinBabyChance = 1.0f;
            started = villager.getRelationships().startProcreating(player, helper.getLevel().getGameTime());
        } finally {
            Config.getInstance().twinBabyChance = previousChance;
        }

        helper.assertTrue(!started, "Insufficient capacity for multiple babies must prevent the animation");
        helper.assertTrue(!villager.getRelationships().isProcreating(), "Twins triggered an animation despite insufficient capacity");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void deliveryRejectionAfterAnimationLeavesCooldownAvailable(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        VillagerEntityMCA spouse = marryVillager(helper, villager);
        BreedableRelationship relationship = villager.getRelationships();
        helper.assertTrue(relationship.startProcreating(spouse, helper.getLevel().getGameTime()),
                "Procreation with available slots failed to start");
        fillVillagerInventory(villager); // Slots may become occupied after the animation starts.
        for (int i = 0; i <= 60; i++) {
            relationship.tick(1);
        }

        helper.assertTrue(!relationship.isProcreating(), "Rejected delivery left the procreation animation stuck");
        helper.assertTrue(relationship.mayProcreateAgain(helper.getLevel().getGameTime()),
                "Rejected delivery incorrectly consumed the procreation cooldown");
        helper.assertTrue(countBabies(villager) == 0, "Rejected delivery unexpectedly created a baby");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void saveReloadCancelsPendingAttemptAndLeavesCooldownAvailable(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, false);
        BreedableRelationship relationship = villager.getRelationships();
        helper.assertTrue(relationship.startProcreating(player, helper.getLevel().getGameTime()),
                "could not begin procreation before save");
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        villager.saveWithoutId(output);
        CompoundTag saved = output.buildResult();
        villager.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), saved));
        helper.assertTrue(!relationship.isProcreating(), "reload preserved an animation without its rolled baby count");
        helper.assertTrue(relationship.mayProcreateAgain(helper.getLevel().getGameTime()),
                "interrupted procreation kept the cooldown");
        relationship.tick(1);
        helper.assertTrue(countBabies(player) == 0 && countBabies(villager) == 0,
                "reload created babies after the attempt was cancelled");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void activeAnimationRejectsAnotherAttempt(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        Player player = createPlayer(helper, false);
        BreedableRelationship relationship = villager.getRelationships();
        long time = helper.getLevel().getGameTime();

        helper.assertTrue(relationship.startProcreating(player, time), "could not start first attempt");
        helper.assertTrue(!relationship.mayProcreateAgain(time), "active attempt was eligible to start again");
        helper.assertTrue(!relationship.startProcreating(player, time), "second attempt replaced the active one");
        helper.assertTrue(relationship.isProcreating(), "second request interrupted the active attempt");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void successfulDeliveryStartsPersistentCooldown(GameTestHelper helper) {
        VillagerEntityMCA villager = spawnVillager(helper);
        VillagerEntityMCA spouse = marryVillager(helper, villager);
        BreedableRelationship relationship = villager.getRelationships();
        long time = helper.getLevel().getGameTime();

        helper.assertTrue(relationship.startProcreating(spouse, time), "could not start attempt");
        TagValueOutput pendingOutput = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        villager.saveWithoutId(pendingOutput);
        helper.assertTrue(pendingOutput.buildResult()
                        .getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow()
                        .getInt("LastProcreation").orElseThrow() == 0,
                "pending animation wrote a cooldown before delivery");

        for (int i = 0; i <= 60; i++) {
            relationship.tick(1);
        }

        helper.assertTrue(countBabies(villager) > 0, "completed attempt did not deliver a baby item");
        helper.assertTrue(!relationship.isProcreating(), "completed attempt left the animation active");
        helper.assertTrue(!relationship.mayProcreateAgain(time), "successful delivery did not start a cooldown");
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        villager.saveWithoutId(output);
        villager.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult()));
        helper.assertTrue(!relationship.mayProcreateAgain(time), "reload lost the successful cooldown");
        helper.succeed();
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 130)
    public static void inventoryVisitsEachSlotOnceAndTicksLiveStacks(GameTestHelper helper) {
        VillagerEntityMCA owner = VillagerFactory.newVillager(helper.getLevel()).withAge(0).build();
        CountingInventory inventory = new CountingInventory();
        List<Integer> ascendingSlots = IntStream.range(0, 27).boxed().toList();
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(helper.getLevel().getGameTime() % 100 == 0,
                "waiting for the baby item growth boundary")).thenExecute(() -> {
            try {
                inventory.update(owner);
                helper.assertTrue(inventory.visits.equals(ascendingSlots), "empty inventory must visit each slot exactly once in order");

                ItemStack baby = new ItemStack(ItemsMCA.BABY_BOY);
                ItemStack compass = new ItemStack(Items.COMPASS);
                BlockPos missingLodestone = helper.absolutePos(new BlockPos(1, 1, 1));
                compass.set(DataComponents.LODESTONE_TRACKER,
                        new LodestoneTracker(Optional.of(GlobalPos.of(helper.getLevel().dimension(), missingLodestone)), true));
                // Addon code may mutate the backing list directly, bypassing inventory listeners.
                inventory.getItems().set(0, baby);
                inventory.getItems().set(26, compass);
                inventory.visits.clear();
                inventory.update(owner);
                helper.assertTrue(baby.getOrDefault(DataComponentsMCA.BABY_AGE, 0) == 100,
                        "baby item must receive its normal growth callback");
                helper.assertTrue(compass.get(DataComponents.LODESTONE_TRACKER).target().isEmpty(),
                        "vanilla compass callback must invalidate a missing lodestone");
                helper.assertTrue(inventory.visits.equals(ascendingSlots), "sparse inventory must visit each slot exactly once in order");

                for (int slot = 0; slot < 27; slot++) {
                    inventory.getItems().set(slot, new ItemStack(Items.COBBLESTONE));
                }
                inventory.visits.clear();
                inventory.update(owner);
                helper.assertTrue(inventory.visits.equals(ascendingSlots), "full inventory must visit each slot exactly once in order");
            } finally {
                owner.discard();
            }
        }).thenSucceed();
    }

    private static final class CountingInventory extends UpdatableInventory {
        private final List<Integer> visits = new ArrayList<>();

        private CountingInventory() {
            super(27);
        }

        @Override
        public ItemStack getItem(int slot) {
            visits.add(slot);
            return super.getItem(slot);
        }
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void inventoryCallbacksObserveLaterSlotMutations(GameTestHelper helper) {
        helper.assertTrue(inventoryCallbackItem != null, "dev-only inventory callback item was not registered");
        VillagerEntityMCA owner = VillagerFactory.newVillager(helper.getLevel()).withAge(0).build();
        UpdatableInventory inventory = (UpdatableInventory) owner.getInventory();
        ItemStack first = new ItemStack(inventoryCallbackItem);
        ItemStack mutator = new ItemStack(inventoryCallbackItem);
        ItemStack removed = new ItemStack(inventoryCallbackItem);
        ItemStack last = new ItemStack(inventoryCallbackItem);
        inventoryCallbackItem.visits.clear();
        try {
            inventory.clearContent();
            inventory.getItems().set(0, first);
            inventory.getItems().set(2, mutator);
            inventory.getItems().set(9, removed);
            inventory.getItems().set(26, last);

            inventory.update(owner);
            helper.assertTrue(inventory.getItem(9).isEmpty(), "earlier callback must remove the later stack");
            ItemStack inserted = inventory.getItem(17);
            helper.assertTrue(inserted.is(inventoryCallbackItem), "earlier callback must insert a new later stack");
            List<InventoryVisit> expected = List.of(
                    new InventoryVisit(first, helper.getLevel(), owner, null),
                    new InventoryVisit(mutator, helper.getLevel(), owner, null),
                    new InventoryVisit(inserted, helper.getLevel(), owner, null),
                    new InventoryVisit(last, helper.getLevel(), owner, null));
            helper.assertTrue(inventoryCallbackItem.visits.equals(expected),
                    "callbacks must skip the removed stack and tick the inserted stack in ascending order with live arguments");

            inventoryCallbackItem.visits.clear();
            inventory.update(owner);
            helper.assertTrue(inventoryCallbackItem.visits.equals(expected),
                    "every occupied slot must receive the same callback on the next update");
        } finally {
            inventory.clearContent();
            inventoryCallbackItem.visits.clear();
            owner.discard();
        }
        helper.succeed();
    }

    private record InventoryVisit(ItemStack stack, ServerLevel level, Entity owner, EquipmentSlot slot) {
    }

    private static final class InventoryCallbackItem extends Item {
        private final List<InventoryVisit> visits = new ArrayList<>();

        private InventoryCallbackItem() {
            super(new Item.Properties().setId(CALLBACK_ITEM));
        }

        @Override
        public void inventoryTick(ItemStack stack, ServerLevel level, Entity entity, EquipmentSlot slot) {
            visits.add(new InventoryVisit(stack, level, entity, slot));
            if (entity instanceof VillagerEntityMCA villager && stack == villager.getInventory().getItem(2)) {
                // Addon callbacks may mutate the backing list while inventory.update is traversing it.
                var items = villager.getInventory().getItems();
                items.set(9, ItemStack.EMPTY);
                if (items.get(17).isEmpty()) {
                    items.set(17, new ItemStack(this));
                }
            }
        }
    }

    @GameTest(batch = "mca_procreation_inventory", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void inventoryCallbacksSurviveReloadAndZombieConversion(GameTestHelper helper) {
        VillagerEntityMCA source = spawnVillager(helper);
        ZombieVillagerEntityMCA zombie = null;
        VillagerEntityMCA cured = null;
        try {
            source.getInventory().clearContent();
            ItemStack compass = new ItemStack(Items.COMPASS);
            BlockPos missingLodestone = helper.absolutePos(new BlockPos(1, 1, 1));
            LodestoneTracker missing = new LodestoneTracker(Optional.of(GlobalPos.of(helper.getLevel().dimension(), missingLodestone)), true);
            compass.set(DataComponents.LODESTONE_TRACKER, missing);
            source.getInventory().setItem(26, compass);
            TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
            source.saveWithoutId(output);
            source.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult()));
            // SimpleContainer serializes nonempty stacks and repacks them on load.
            ItemStack reloaded = source.getInventory().getItem(0);
            helper.assertTrue(reloaded.is(Items.COMPASS) && missing.equals(reloaded.get(DataComponents.LODESTONE_TRACKER)),
                    "reload must retain the tracked compass and its target");
            ((UpdatableInventory) source.getInventory()).update(source);
            helper.assertTrue(reloaded.get(DataComponents.LODESTONE_TRACKER).target().isEmpty(),
                    "reloaded inventory must continue ticking its compass");

            reloaded.set(DataComponents.LODESTONE_TRACKER, missing);
            zombie = (ZombieVillagerEntityMCA) source.convertTo(EntityTypes.ZOMBIE_VILLAGER, ConversionParams.single(source, false, false), mob -> {});
            helper.assertTrue(zombie != null && helper.getLevel().getEntity(source.getUUID()) == zombie,
                    "fixture must successfully replace the source with its zombie");
            cured = (VillagerEntityMCA) zombie.convertTo(EntityTypes.VILLAGER, ConversionParams.single(zombie, true, false), mob -> {});
            helper.assertTrue(cured != null && helper.getLevel().getEntity(source.getUUID()) == cured,
                    "fixture must successfully restore its villager");
            ItemStack restored = cured.getInventory().getItem(0);
            helper.assertTrue(restored.is(Items.COMPASS) && missing.equals(restored.get(DataComponents.LODESTONE_TRACKER)),
                    "conversion must preserve the tracked compass and its target");
            ((UpdatableInventory) cured.getInventory()).update(cured);
            helper.assertTrue(restored.get(DataComponents.LODESTONE_TRACKER).target().isEmpty(),
                    "cured inventory must resume ticking its compass");
        } finally {
            if (cured != null) cured.discard();
            if (zombie != null) zombie.discard();
            source.discard();
        }
        helper.succeed();
    }

    private static VillagerEntityMCA marryVillager(GameTestHelper helper, VillagerEntityMCA villager) {
        VillagerEntityMCA spouse = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withGender(Gender.MALE)
                .withPosition(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(7, 2, 4))))
                .spawn(EntitySpawnReason.STRUCTURE);
        villager.getRelationships().marry(spouse);
        spouse.getRelationships().marry(villager);
        return spouse;
    }

    private static VillagerEntityMCA spawnVillager(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(4, 2, 4));
        return VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withGender(Gender.FEMALE)
                .withPosition(Vec3.atBottomCenterOf(pos))
                .spawn(EntitySpawnReason.STRUCTURE);
    }

    private static Player createPlayer(GameTestHelper helper, boolean creative) {
        ServerPlayer player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "ProcreationTest"));
        player.getAbilities().instabuild = creative;
        return player;
    }

    private static void fillPlayerInventory(Player player) {
        for (int slot = 0; slot < player.getInventory().getNonEquipmentItems().size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE));
        }
    }

    private static void fillVillagerInventory(VillagerEntityMCA villager) {
        for (int slot = 0; slot < villager.getInventory().getContainerSize(); slot++) {
            villager.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE));
        }
    }

    private static long countBabies(Player player) {
        long count = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            if (player.getInventory().getItem(slot).getItem() instanceof BabyItem) count++;
        }
        return count;
    }

    private static long countBabies(VillagerEntityMCA villager) {
        long count = 0;
        for (int slot = 0; slot < villager.getInventory().getContainerSize(); slot++) {
            if (villager.getInventory().getItem(slot).getItem() instanceof BabyItem) {
                count++;
            }
        }
        return count;
    }
}
