package net.conczin.mca.block;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeViewBuilder;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class TombstoneBlockGameTests {
    private TombstoneBlockGameTests() {
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void tombstoneDropsItselfWhenMined(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockState state = BlocksMCA.CROSS_HEADSTONE.defaultBlockState();
        helper.getLevel().setBlock(grave, state, 3);
        BlockEntity blockEntity = helper.getLevel().getBlockEntity(grave);

        ItemStack normalPickaxe = new ItemStack(Items.IRON_PICKAXE);
        List<ItemStack> normalDrops = Block.getDrops(state, helper.getLevel(), grave, blockEntity, null, normalPickaxe);
        helper.assertTrue(normalDrops.stream().anyMatch(stack -> stack.is(Items.COBBLESTONE)),
                "mining a cross headstone without Silk Touch must use its normal loot table");

        ItemStack silkTouchPickaxe = new ItemStack(Items.IRON_PICKAXE);
        silkTouchPickaxe.enchant(
                helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH),
                1
        );
        List<ItemStack> silkTouchDrops = Block.getDrops(state, helper.getLevel(), grave, blockEntity, null, silkTouchPickaxe);
        helper.assertTrue(silkTouchDrops.stream().anyMatch(stack -> stack.is(ItemsMCA.CROSS_HEADSTONE)),
                "mining a cross headstone with Silk Touch must drop the cross headstone item");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void occupiedTombstoneRegistersExactGraveLocation(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(5, 1, 1), "Indexed Deceased");
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);

        TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow().setEntity(deceased);

        GlobalPos expected = GlobalPos.of(helper.getLevel().dimension(), grave);
        helper.assertTrue(GraveyardManager.get(helper.getLevel()).getOccupiedGrave(deceased.getUUID())
                        .filter(expected::equals).isPresent(),
                "occupied tombstone must register its deceased UUID at the exact global position");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void removingOccupiedTombstoneClearsExactGraveLocation(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(5, 1, 1), "Removed Deceased");
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow().setEntity(deceased);

        helper.getLevel().setBlock(grave, Blocks.AIR.defaultBlockState(), 3);

        helper.assertTrue(GraveyardManager.get(helper.getLevel()).getOccupiedGrave(deceased.getUUID()).isEmpty(),
                "removing an occupied tombstone must clear its exact grave mapping");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void replacingOccupiedTombstoneMovesExactGraveLocation(GameTestHelper helper) {
        BlockPos oldGrave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos newGrave = helper.absolutePos(new BlockPos(3, 1, 1));
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Moved Deceased");
        helper.getLevel().setBlock(oldGrave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data oldData = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(oldGrave)).orElseThrow();
        oldData.setEntity(deceased);
        ItemStack preserved = new ItemStack(ItemsMCA.CROSS_HEADSTONE);
        oldData.writeToStack(preserved);

        helper.getLevel().setBlock(oldGrave, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(newGrave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(newGrave)).orElseThrow().readFromStack(preserved);

        GlobalPos expected = GlobalPos.of(helper.getLevel().dimension(), newGrave);
        helper.assertTrue(GraveyardManager.get(helper.getLevel()).getOccupiedGrave(deceased.getUUID())
                        .filter(expected::equals).isPresent(),
                "replacing the preserved occupied tombstone must move the exact grave mapping");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void loadingLegacyOccupiedTombstoneRestoresMissingGraveIndex(GameTestHelper helper) {
        BlockPos gravePos = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlock(gravePos, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(5, 1, 1), "Legacy Grave");
        TombstoneBlock.Data original = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(gravePos)).orElseThrow();
        original.setEntity(deceased);
        GlobalPos grave = GlobalPos.of(helper.getLevel().dimension(), gravePos);
        GraveyardManager manager = GraveyardManager.getGlobal(helper.getLevel());
        CompoundTag persistedBlockEntity = original.saveWithFullMetadata(helper.getLevel().registryAccess());
        manager.clearOccupiedGrave(deceased.getUUID(), grave);
        helper.assertTrue(manager.getOccupiedGrave(deceased.getUUID()).isEmpty(),
                "fixture requires a missing legacy occupied-grave entry");

        BlockEntity loaded = BlockEntity.loadStatic(gravePos, helper.getLevel().getBlockState(gravePos),
                persistedBlockEntity, helper.getLevel().registryAccess());
        helper.assertTrue(loaded instanceof TombstoneBlock.Data, "fixture did not load the persisted tombstone");
        helper.getLevel().setBlockEntity(loaded);

        helper.assertTrue(manager.getOccupiedGrave(deceased.getUUID()).filter(grave::equals).isPresent(),
                "loading a legacy occupied tombstone must restore its missing index entry");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_recovery", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void loadingLegacyTombstoneDoesNotReplaceNewerGrave(GameTestHelper helper) {
        BlockPos gravePos = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos replacementPos = helper.absolutePos(new BlockPos(4, 1, 1));
        helper.getLevel().setBlock(gravePos, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Moved Legacy Grave");
        TombstoneBlock.Data original = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(gravePos)).orElseThrow();
        original.setEntity(deceased);
        CompoundTag persistedBlockEntity = original.saveWithFullMetadata(helper.getLevel().registryAccess());
        GlobalPos replacement = GlobalPos.of(helper.getLevel().dimension(), replacementPos);
        GraveyardManager manager = GraveyardManager.getGlobal(helper.getLevel());
        manager.setOccupiedGrave(deceased.getUUID(), replacement);

        BlockEntity loaded = BlockEntity.loadStatic(gravePos, helper.getLevel().getBlockState(gravePos),
                persistedBlockEntity, helper.getLevel().registryAccess());
        helper.assertTrue(loaded instanceof TombstoneBlock.Data, "fixture did not load the persisted tombstone");
        helper.getLevel().setBlockEntity(loaded);

        helper.assertTrue(manager.getOccupiedGrave(deceased.getUUID()).filter(replacement::equals).isPresent(),
                "reloading stale legacy tombstone overwrote the newer grave location");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void staleOldLocationCleanupPreservesReplacementLocation(GameTestHelper helper) {
        BlockPos oldGrave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos newGrave = helper.absolutePos(new BlockPos(3, 1, 1));
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Duplicated Deceased");
        helper.getLevel().setBlock(oldGrave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data oldData = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(oldGrave)).orElseThrow();
        oldData.setEntity(deceased);
        ItemStack preserved = new ItemStack(ItemsMCA.CROSS_HEADSTONE);
        oldData.writeToStack(preserved);
        helper.getLevel().setBlock(newGrave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(newGrave)).orElseThrow().readFromStack(preserved);

        helper.getLevel().setBlock(oldGrave, Blocks.AIR.defaultBlockState(), 3);

        GlobalPos expected = GlobalPos.of(helper.getLevel().dimension(), newGrave);
        helper.assertTrue(GraveyardManager.get(helper.getLevel()).getOccupiedGrave(deceased.getUUID())
                        .filter(expected::equals).isPresent(),
                "stale old tombstone removal must not erase a newer replacement mapping");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air", timeoutTicks = 650)
    public static void resurrectionClearsExactGraveLocation(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Resurrected Deceased");
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow();
        data.setEntity(deceased);
        UUID deceasedId = deceased.getUUID();
        GlobalPos expected = GlobalPos.of(helper.getLevel().dimension(), grave);
        helper.assertTrue(GraveyardManager.get(helper.getLevel()).getOccupiedGrave(deceasedId)
                        .filter(expected::equals).isPresent(),
                "fixture must register the deceased at the exact grave before resurrection");
        // Resurrection recreates the stored UUID; its original living entity must be gone.
        deceased.discard();
        data.startResurrecting(false);

        helper.runAfterDelay(520, () -> {
            helper.assertTrue(helper.getLevel().getEntity(deceasedId) instanceof VillagerEntityMCA,
                    "resurrection must recreate the deceased villager");
            helper.assertTrue(GraveyardManager.get(helper.getLevel()).getOccupiedGrave(deceasedId).isEmpty(),
                    "resurrection must clear the exact grave mapping");
            helper.succeed();
        });
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void resurrectionProgressDoesNotPublishEveryTick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockState state = BlocksMCA.CROSS_HEADSTONE.defaultBlockState();
        level.setBlock(grave, state, 3);
        CountingTombstone data = new CountingTombstone(grave, state);
        level.setBlockEntity(data);
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Progress Deceased");
        try {
            data.setEntity(deceased);
            data.publications = 0;
            data.startResurrecting(false);
            helper.assertTrue(data.publications == 1, "resurrection start must publish the active state");
            var chunk = level.getChunkAt(grave);
            chunk.tryMarkSaved();
            try {
                data.tick();
                helper.assertTrue(chunk.isUnsaved(), "progress increment must dirty the chunk for persistence");
                helper.assertTrue(data.getUpdateTag(level.registryAccess()).getIntOr("ResurrectionProgress", -1) == 2,
                        "late tracking must receive the current resurrection progress");
                helper.assertTrue(data.publications == 1, "progress-only tick must not publish another block update");
            } finally {
                chunk.markUnsaved();
            }
        } finally {
            data.setEntity(null);
            deceased.discard();
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void resurrectionReloadRetainsExactCompletionBoundary(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockState state = BlocksMCA.CROSS_HEADSTONE.defaultBlockState();
        level.setBlock(grave, state, 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(level.getBlockEntity(grave)).orElseThrow();
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Reload Deceased");
        UUID deceasedId = deceased.getUUID();
        data.setEntity(deceased);
        deceased.discard();
        CompoundTag nearCompletion = data.saveWithFullMetadata(level.registryAccess());
        nearCompletion.putInt("ResurrectionProgress", 498);
        TombstoneBlock.Data loaded = (TombstoneBlock.Data) BlockEntity.loadStatic(grave, state, nearCompletion, level.registryAccess());
        level.setBlockEntity(loaded);
        loaded.tick();
        CompoundTag saved = loaded.saveWithFullMetadata(level.registryAccess());
        helper.assertTrue(saved.getIntOr("ResurrectionProgress", -1) == 499, "loaded tick must persist its progress increment");
        TombstoneBlock.Data reloaded = (TombstoneBlock.Data) BlockEntity.loadStatic(grave, state, saved, level.registryAccess());
        level.setBlockEntity(reloaded);
        try {
            reloaded.tick();
            helper.assertTrue(reloaded.hasEntity() && reloaded.isResurrecting(), "progress 500 must remain active and occupied");
            helper.assertTrue(level.getEntity(deceasedId) == null, "resurrection completed before progress exceeded 500");
            reloaded.tick();
            helper.assertTrue(!reloaded.hasEntity() && !reloaded.isResurrecting(), "progress 501 must finish and clear the grave");
            helper.assertTrue(level.getEntity(deceasedId) instanceof VillagerEntityMCA, "completion must recreate the stored villager");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                    "successful resurrection must clear its exact grave index");
        } finally {
            if (level.getEntity(deceasedId) instanceof VillagerEntityMCA resurrected) {
                resurrected.discard();
            }
            if (reloaded.hasEntity()) {
                reloaded.setEntity(null);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void rejectedResurrectionStopsAndPreservesOccupiedGrave(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        level.setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(level.getBlockEntity(grave)).orElseThrow();
        VillagerEntityMCA deceased = spawnVillager(helper, new BlockPos(6, 1, 1), "Rejected Deceased");
        UUID deceasedId = deceased.getUUID();
        data.setEntity(deceased);
        deceased.discard();
        CompoundTag nearCompletion = data.saveWithFullMetadata(level.registryAccess());
        nearCompletion.putInt("ResurrectionProgress", 500);
        data.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), nearCompletion));
        int[] rejected = {0};
        Consumer<EntityJoinLevelEvent> cancellation = event -> {
            if (event.getLevel() == level && event.getEntity().getUUID().equals(deceasedId)) {
                rejected[0]++;
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, cancellation);
        try {
            data.tick();
            helper.assertTrue(rejected[0] == 1, "fixture must reject the resurrection spawn");
            helper.assertTrue(!data.isResurrecting() && data.hasEntity(), "rejected spawn must stop without emptying the grave");
            helper.assertTrue(data.getUpdateTag(level.registryAccess()).getIntOr("ResurrectionProgress", -1) == 0,
                    "late tracking must see the stopped resurrection");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId)
                            .filter(GlobalPos.of(level.dimension(), grave)::equals).isPresent(),
                    "rejected spawn must preserve the deceased's exact grave index");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancellation);
            data.setEntity(null);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void curedResurrectionClearsGraveAndRestoresLivingVillager(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        level.setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(level.getBlockEntity(grave)).orElseThrow();
        ZombieVillagerEntityMCA deceased = EntitiesMCA.MALE_ZOMBIE_VILLAGER.create(level, EntitySpawnReason.STRUCTURE);
        deceased.setCustomName(Component.literal("Cured Deceased"));
        UUID deceasedId = deceased.getUUID();
        data.setEntity(deceased);
        deceased.discard();
        CompoundTag nearCompletion = data.saveWithFullMetadata(level.registryAccess());
        nearCompletion.putInt("ResurrectionProgress", 500);
        nearCompletion.putBoolean("Cure", true);
        data.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), nearCompletion));
        try {
            data.tick();
            helper.assertTrue(level.getEntity(deceasedId) instanceof VillagerEntityMCA villager
                            && villager.getInfectionProgress() == 0.0F,
                    "cured resurrection must restore a living, uninfected villager with the deceased UUID");
            helper.assertTrue(!data.hasEntity() && !data.isResurrecting(), "cured resurrection must empty and stop the grave");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                    "cured resurrection must clear its exact grave index");
        } finally {
            if (level.getEntity(deceasedId) instanceof VillagerEntityMCA resurrected) {
                resurrected.discard();
            }
            if (data.hasEntity()) {
                data.setEntity(null);
            }
        }
        helper.succeed();
    }

    private static final class CountingTombstone extends TombstoneBlock.Data {
        private int publications;

        private CountingTombstone(BlockPos pos, BlockState state) {
            super(pos, state);
        }

        @Override
        protected void sync() {
            publications++;
            super.sync();
        }
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void occupiedGraveIndexDoesNotLoadDistantChunk(GameTestHelper helper) {
        BlockPos distant = helper.absolutePos(new BlockPos(4_096, 1, 4_096));
        helper.assertTrue(!helper.getLevel().isLoaded(distant),
                "fixture requires the distant grave chunk to start unloaded");
        UUID deceasedId = UUID.randomUUID();
        GlobalPos grave = GlobalPos.of(helper.getLevel().dimension(), distant);
        GraveyardManager manager = GraveyardManager.get(helper.getLevel());

        manager.setOccupiedGrave(deceasedId, grave);
        helper.assertTrue(manager.getOccupiedGrave(deceasedId).filter(grave::equals).isPresent(),
                "exact grave lookup must return the indexed distant location");
        manager.clearOccupiedGrave(deceasedId, grave);

        helper.assertTrue(!helper.getLevel().isLoaded(distant),
                "grave index registration, lookup, and removal must not force-load distant chunks");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void occupiedGraveIndexIsSharedAcrossDimensions(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel().getServer().overworld();
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        helper.assertTrue(nether != null, "fixture requires the Nether level");
        BlockPos gravePos = new BlockPos(12, 64, -31);
        VillagerEntityMCA deceased = VillagerFactory.newVillager(nether)
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(gravePos.offset(3, 0, 0)))
                .withName("Cross-Dimension Deceased")
                .spawn(EntitySpawnReason.STRUCTURE);
        nether.setBlock(gravePos, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);

        TombstoneBlock.Data.of(nether.getBlockEntity(gravePos)).orElseThrow().setEntity(deceased);

        GlobalPos grave = GlobalPos.of(Level.NETHER, gravePos);
        helper.assertTrue(GraveyardManager.getGlobal(overworld).getOccupiedGrave(deceased.getUUID())
                        .filter(grave::equals).isPresent(),
                "exact grave ownership must be shared across dimensions");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_grave_index", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void spouseDeathRemainsReachableFromFamilyTreeWithExactGrave(GameTestHelper helper) {
        BlockPos deceasedPos = helper.absolutePos(new BlockPos(5, 2, 5));
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                helper.getLevel().setBlock(deceasedPos.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        VillagerEntityMCA deceased = VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(deceasedPos))
                .withName("Deceased Spouse")
                .spawn(EntitySpawnReason.STRUCTURE);
        VillagerEntityMCA spouse = spawnVillager(helper, new BlockPos(8, 2, 5), "Surviving Spouse");
        deceased.getRelationships().marry(spouse);
        spouse.getRelationships().marry(deceased);

        deceased.getRelationships().onDeath(helper.getLevel().damageSources().generic());
        // 26.1.2 deliberately defers relationship death finalization to the server queue.
        // Assert after that target-native lifecycle step rather than requiring 1.21.1's same-stack timing.
        helper.runAfterDelay(1, () -> {
            GraveyardManager graves = GraveyardManager.getGlobal(helper.getLevel());
            GlobalPos grave = graves.getOccupiedGrave(deceased.getUUID()).orElseThrow();
            var view = FamilyTreeViewBuilder.build(
                    FamilyTree.get(helper.getLevel()),
                    spouse.getUUID(),
                    0,
                    0,
                    graves::getOccupiedGrave
            ).orElseThrow();

            helper.assertTrue(view.nodes().containsKey(deceased.getUUID()),
                    "widowed spouse must retain the deceased partner in the family tree");
            helper.assertTrue(view.graves().get(deceased.getUUID()).equals(grave),
                    "deceased spouse in the family tree must expose the exact grave created by death handling");
            helper.succeed();
        });
    }

    private static VillagerEntityMCA spawnVillager(GameTestHelper helper, BlockPos relativePos, String name) {
        BlockPos pos = helper.absolutePos(relativePos);
        return VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(pos))
                .withName(name)
                .spawn(EntitySpawnReason.STRUCTURE);
    }
}
