package net.conczin.mca.block;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.network.c2s.EditTombstoneMessage;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeViewBuilder;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
@PrefixGameTestTemplate(false)
public final class TombstoneBlockGameTests {
    private TombstoneBlockGameTests() {
    }

    // Each arena is outside the spawn/test tickets and ten-chunk grave-search range of the others.
    private static BlockPos burialBorder(GameTestHelper helper, int arena) {
        var level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        int x = (origin.getX() >> 4) + 48 + 24 * arena;
        int z = (origin.getZ() >> 4) + 48;
        level.getChunk(x, z);
        return new BlockPos(x * 16 + 15, 245, z * 16 + 8);
    }

    private static void emptyGrave(ServerLevel level, BlockPos pos) {
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        level.setBlock(pos, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static UUID bury(ServerLevel level, BlockPos death, boolean remembered) {
        var villager = VillagerFactory.newVillager(level).withPosition(Vec3.atBottomCenterOf(death)).withName("Burial test").build();
        if (remembered) {
            FamilyTree.get(level).getOrCreate(UUID.randomUUID(), "Relative", villager.getGenetics().getGender())
                    .assignParent(villager.getRelationships().getFamilyEntry());
        }
        villager.getRelationships().onDeath(level.damageSources().generic());
        return villager.getUUID();
    }

    private static boolean graveChunkLoaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void bothLoadedGravesChooseClosestOnEitherSide(GameTestHelper helper) {
        var level = helper.getLevel();
        var border = burialBorder(helper, 0);
        var west = border.west(5);
        var east = border.east(3);
        emptyGrave(level, west);
        emptyGrave(level, east);
        var first = bury(level, border, false);
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(first)
                .filter(GlobalPos.of(level.dimension(), east)::equals).isPresent(), "nearer grave across the loaded boundary must win");
        var other = border.east(9);
        emptyGrave(level, other);
        var second = bury(level, border.west(2), false);
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(second)
                .filter(GlobalPos.of(level.dimension(), west)::equals).isPresent(), "nearer grave in the current chunk must win");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void indexedUnloadedGraveDoesNotDisplaceLoadedGrave(GameTestHelper helper) {
        var level = helper.getLevel();
        var death = burialBorder(helper, 1);
        var loaded = death.west(6);
        var absent = death.east(1);
        emptyGrave(level, loaded);
        // A saved index may know the neighbor even when its terrain is not resident.
        var index = GraveyardManager.get(level);
        index.setTombstoneState(absent, GraveyardManager.TombstoneState.EMPTY);
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture needs an absent neighboring FULL chunk");
        var deceased = bury(level, death, false);
        helper.assertTrue(!graveChunkLoaded(level, absent), "burial synchronously loaded the indexed neighbor");
        helper.assertTrue(index.getOccupiedGrave(deceased).filter(GlobalPos.of(level.dimension(), loaded)::equals).isPresent(),
                "the available grave must receive the villager");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void rememberedBurialUsesLoadedMemorialSite(GameTestHelper helper) {
        var level = helper.getLevel();
        var death = burialBorder(helper, 2).west();
        var absent = death.east(2);
        var memorial = death.offset(-2, -2, -2);
        var index = GraveyardManager.get(level);
        index.setTombstoneState(absent, GraveyardManager.TombstoneState.EMPTY);
        level.setBlock(memorial.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture needs an absent neighboring FULL chunk");
        var deceased = bury(level, death, true);
        helper.assertTrue(!graveChunkLoaded(level, absent), "memorial fallback loaded the indexed neighbor");
        helper.assertTrue(index.getOccupiedGrave(deceased).filter(GlobalPos.of(level.dimension(), memorial)::equals).isPresent(),
                "remembered villager must use the available local memorial site");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fillingLoadedEdgeGraveDoesNotNotifyAbsentChunk(GameTestHelper helper) {
        var level = helper.getLevel();
        var grave = burialBorder(helper, 4);
        emptyGrave(level, grave);
        var absent = grave.east();
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture setup unexpectedly loaded neighbor of edge grave");
        var alternate = grave.west(6);
        emptyGrave(level, alternate);
        var deceased = bury(level, grave.west(), false);
        helper.assertTrue(!graveChunkLoaded(level, absent), "filling a loaded edge grave woke its absent neighbor");
        var index = GraveyardManager.getGlobal(level);
        helper.assertTrue(index.getOccupiedGrave(deceased).filter(GlobalPos.of(level.dimension(), alternate)::equals).isPresent(),
                "burial must use the safe alternate in the same chunk, without filling the unsafe edge grave");
        level.getChunk(absent.getX() >> 4, absent.getZ() >> 4);
        var afterNeighborLoads = bury(level, grave.west(), false);
        helper.assertTrue(index.getOccupiedGrave(afterNeighborLoads).filter(GlobalPos.of(level.dimension(), grave)::equals).isPresent(),
                "the same edge grave should become eligible when its neighbor loads");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void nearBorderWithoutOutwardSignalCanStillBury(GameTestHelper helper) {
        var level = helper.getLevel();
        var grave = burialBorder(helper, 5).west();
        var absent = grave.east(2);
        emptyGrave(level, grave);
        level.setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH),
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture needs the neighbor to be absent");
        var deceased = bury(level, grave, false);
        helper.assertTrue(!graveChunkLoaded(level, absent), "a north-facing grave sending no signal across the east edge woke that chunk");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased)
                .filter(GlobalPos.of(level.dimension(), grave)::equals).isPresent(), "safe grave one block inside the edge was wrongly deferred");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void edgeConductorDoesNotWakeChunkTwoBlocksFromGrave(GameTestHelper helper) {
        var level = helper.getLevel();
        var grave = burialBorder(helper, 6).west();
        var absent = grave.east(2);
        var alternate = grave.west(5);
        emptyGrave(level, grave);
        emptyGrave(level, alternate);
        level.setBlock(grave.east(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture needs the chunk beyond the conductor to be absent");
        var deceased = bury(level, grave, false);
        helper.assertTrue(!graveChunkLoaded(level, absent), "vanilla comparator update looked beyond the loaded conductor");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased)
                .filter(GlobalPos.of(level.dimension(), alternate)::equals).isPresent(), "safe alternate should be used");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void staleEmptyIndexNeverHidesUsableGraveOrMemorial(GameTestHelper helper) {
        var level = helper.getLevel();
        var border = burialBorder(helper, 7);
        var occupied = border.west(6);
        var available = occupied.west(4);
        var index = GraveyardManager.get(level);
        emptyGrave(level, occupied);
        var original = bury(level, occupied, false);
        var stone = (TombstoneBlock.Data) level.getBlockEntity(occupied);
        helper.assertTrue(stone.getEntityUuid().filter(original::equals).isPresent(), "fixture failed to fill the original grave");
        emptyGrave(level, available);
        var absent = border.east();
        index.setTombstoneState(absent, GraveyardManager.TombstoneState.EMPTY);
        index.setTombstoneState(occupied, GraveyardManager.TombstoneState.EMPTY);
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture must start with absent neighboring terrain");

        var second = bury(level, occupied, false);
        helper.assertTrue(stone.getEntityUuid().filter(original::equals).isPresent(), "the first burial was overwritten");
        helper.assertTrue(index.getOccupiedGrave(second).filter(GlobalPos.of(level.dimension(), available)::equals).isPresent(),
                "stale occupied grave prevented use of the actual nearest empty grave");
        var death = occupied.north(3);
        var memorial = death.offset(-2, -2, -2);
        level.setBlock(memorial.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        var third = bury(level, death, true);
        helper.assertTrue(index.getOccupiedGrave(third).filter(GlobalPos.of(level.dimension(), memorial)::equals).isPresent(),
                "with only stale or unavailable graves, the usual memorial should still be placed");
        helper.assertTrue(!graveChunkLoaded(level, absent), "examining occupancy loaded the absent terrain");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void burialSelectionDoesNotUnpackDeferredTombstone(GameTestHelper helper) {
        var level = helper.getLevel();
        var packed = burialBorder(helper, 8).west(6);
        var alternate = packed.west(4);
        emptyGrave(level, packed);
        emptyGrave(level, alternate);
        var chunk = level.getChunkSource().getChunkNow(packed.getX() >> 4, packed.getZ() >> 4);
        var live = chunk.getBlockEntities().get(packed);
        var saved = live.saveWithFullMetadata(level.registryAccess());
        chunk.removeBlockEntity(packed);
        chunk.setBlockEntityNbt(saved);
        helper.assertTrue(!chunk.getBlockEntities().containsKey(packed) && saved.equals(chunk.getBlockEntityNbt(packed)),
                "fixture needs an existing tombstone waiting to be unpacked");
        var deceased = bury(level, packed, false);
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased)
                .filter(GlobalPos.of(level.dimension(), alternate)::equals).isPresent(), "a live empty grave should win over an unverified block entity");
        helper.assertTrue(!chunk.getBlockEntities().containsKey(packed) && saved.equals(chunk.getBlockEntityNbt(packed)),
                "examining candidate occupancy unpacked or changed its saved block entity");
        helper.succeed();
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void memorialSearchWithoutLoadedSupportDoesNotLoadNeighbor(GameTestHelper helper) {
        var level = helper.getLevel();
        var death = burialBorder(helper, 3);
        var absent = death.east();
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture needs an absent neighboring FULL chunk");
        var deceased = bury(level, death, true);
        helper.assertTrue(!graveChunkLoaded(level, absent), "two-block memorial search loaded an absent neighbor");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased).isEmpty(), "no supported local spot should mean no memorial");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_edit", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unsolicitedTombstoneEditCannotChangeText(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow();
        data.setText("Original epitaph");
        ServerPlayer player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "grave-editor"));
        player.setPos(Vec3.atBottomCenterOf(grave.east()));

        new EditTombstoneMessage(grave, Optional.of("Unsolicited edit")).handleServer(player);

        helper.assertTrue(data.getText().equals("Original epitaph"), "an unopened editor must not change a tombstone");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_edit", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void tombstoneEditSessionIsExclusiveAndConsumedOnClose(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow();
        ServerPlayer editor = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "grave-editor"));
        editor.setPos(Vec3.atBottomCenterOf(grave.east()));
        ServerPlayer other = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "other-editor"));
        other.setPos(Vec3.atBottomCenterOf(grave.west()));

        helper.assertTrue(data.beginEditing(editor), "nearby builder must be allowed to edit");
        helper.assertTrue(!data.beginEditing(other), "a second player must not take over an active editor");
        new EditTombstoneMessage(grave, Optional.of("Unauthorized edit")).handleServer(other);
        helper.assertTrue(data.getText().isEmpty(), "another player must not change the text");
        new EditTombstoneMessage(grave, Optional.empty()).handleServer(editor);
        helper.assertTrue(data.getText().isEmpty(), "closing without changes must preserve default text");
        helper.assertTrue(data.beginEditing(other), "closing must release the editor");
        new EditTombstoneMessage(grave, Optional.of("New epitaph")).handleServer(other);
        new EditTombstoneMessage(grave, Optional.of("Replayed edit")).handleServer(other);
        helper.assertTrue(data.getText().equals("New epitaph"), "an accepted edit must consume the session");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_edit", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void tombstoneEditRechecksPermissionAndRange(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow();
        ServerPlayer player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "grave-editor"));
        player.setPos(Vec3.atBottomCenterOf(grave.east()));

        player.getAbilities().mayBuild = false;
        helper.assertTrue(!data.beginEditing(player), "players without build permission must not open the editor");
        player.getAbilities().mayBuild = true;
        helper.assertTrue(data.beginEditing(player), "nearby builder must be allowed to edit");
        player.getAbilities().mayBuild = false;
        new EditTombstoneMessage(grave, Optional.of("No build permission")).handleServer(player);
        helper.assertTrue(data.getText().isEmpty(), "an open session must not bypass revoked build permission");

        player.getAbilities().mayBuild = true;
        player.setPos(Vec3.atBottomCenterOf(grave.offset(30, 0, 0)));
        new EditTombstoneMessage(grave, Optional.of("Too far away")).handleServer(player);
        helper.assertTrue(data.getText().isEmpty(), "an open session must not bypass the interaction range");
        helper.succeed();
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

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void minedRemainsCanBeReburiedAndResurrectedOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos reburied = helper.absolutePos(new BlockPos(3, 1, 1));
        BlockPos relocated = grave;
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        ServerPlayer player = miningPlayer(level);
        List<ItemStack> normalDrops = mineTombstone(helper, grave, player, new ItemStack(Items.IRON_PICKAXE));
        helper.assertTrue(normalDrops.stream().anyMatch(stack -> stack.is(Items.COBBLESTONE)),
                "normal mining must retain its material drops");
        ItemStack remains = soleSoulCarrier(helper, normalDrops, deceasedId);
        helper.assertTrue(remains.is(Items.BONE), "normal mining must preserve the villager in a bone");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                "mining must clear the old grave location");

        level.setBlock(reburied.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(reburied, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        player.setPos(Vec3.atBottomCenterOf(reburied.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, remains);
        level.getBlockState(reburied).useItemOn(remains, level, player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(reburied), Direction.UP, reburied, false));
        helper.assertTrue(remains.isEmpty(), "reburying the remains must consume the bone");
        helper.assertTrue(TombstoneBlock.Data.of(level.getBlockEntity(reburied)).orElseThrow()
                        .getEntityUuid().filter(deceasedId::equals).isPresent(),
                "reburying must restore the deceased to the tombstone");

        List<ItemStack> silkDrops = mineTombstone(helper, reburied, player, silkTouchPickaxe(level));
        ItemStack tombstone = soleSoulCarrier(helper, silkDrops, deceasedId);
        helper.assertTrue(tombstone.is(ItemsMCA.CROSS_HEADSTONE), "Silk Touch must preserve the villager in the tombstone");
        helper.assertTrue(silkDrops.stream().noneMatch(stack -> stack.is(Items.BONE)),
                "Silk Touch must not drop a second copy of the remains");

        level.setBlock(relocated.below(), Blocks.STONE.defaultBlockState(), 3);
        player.setPos(Vec3.atBottomCenterOf(relocated.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, tombstone);
        tombstone.getItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(relocated.below()).add(0, 0.5, 0), Direction.UP, relocated.below(), false)));
        helper.assertTrue(tombstone.isEmpty(), "placing the carried tombstone must consume it");
        TombstoneBlock.Data restored = TombstoneBlock.Data.of(level.getBlockEntity(relocated)).orElseThrow();
        helper.assertTrue(restored.getEntityUuid().filter(deceasedId::equals).isPresent(),
                "placing the carried tombstone must restore the same deceased villager");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId)
                        .filter(GlobalPos.of(level.dimension(), relocated)::equals).isPresent(),
                "relocated tombstone must register the new grave");

        restored.startResurrecting(true);
        // Timing and persistence of resurrection progress have their own regressions.
        CompoundTag nearCompletion = restored.saveWithFullMetadata(level.registryAccess());
        nearCompletion.putInt("ResurrectionProgress", 500);
        restored.loadAdditional(nearCompletion, level.registryAccess());
        try {
            restored.tick();
            var resurrected = level.getEntity(deceasedId);
            helper.assertTrue(resurrected instanceof VillagerEntityMCA,
                    "the relocated villager must resurrect");
            helper.assertTrue(!restored.hasEntity() && !restored.isResurrecting(),
                    "successful resurrection must consume the only remaining soul");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                    "successful resurrection must clear the relocated grave index");
            restored.tick();
            helper.assertTrue(level.getEntity(deceasedId) == resurrected,
                    "an emptied tombstone must not resurrect the villager again");
        } finally {
            if (level.getEntity(deceasedId) instanceof VillagerEntityMCA resurrected) {
                resurrected.discard();
            }
            if (restored.hasEntity()) {
                restored.setEntity(null);
            }
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void silkTouchWithReplacementLootTableFallsBackToRemains(GameTestHelper helper) throws ReflectiveOperationException {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        Block block = BlocksMCA.CROSS_HEADSTONE;
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        ServerPlayer player = miningPlayer(level);

        // Substitute the loot table for this synchronous break only; restore it before any other test ticks.
        var lootTable = BlockBehaviour.class.getDeclaredField("drops");
        lootTable.setAccessible(true);
        var originalTable = block.getLootTable();
        try {
            lootTable.set(block, Blocks.STONE.getLootTable());
            List<ItemStack> drops = mineTombstone(helper, grave, player, silkTouchPickaxe(level));
            helper.assertTrue(drops.stream().anyMatch(stack -> stack.is(Items.STONE)),
                    "Silk Touch must still honor the replacement loot table");
            helper.assertTrue(soleSoulCarrier(helper, drops, deceasedId).is(Items.BONE),
                    "if the loot table does not drop a tombstone, the soul must fall back to a bone");
        } finally {
            lootTable.set(block, originalTable);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void deniedHarvestPreservesRemains(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        ServerPlayer player = miningPlayer(level);
        Consumer<PlayerEvent.HarvestCheck> deny = event -> {
            if (event.getEntity() == player && event.getPos().equals(grave)) {
                event.setCanHarvest(false);
            }
        };
        NeoForge.EVENT_BUS.addListener(PlayerEvent.HarvestCheck.class, deny);
        try {
            List<ItemStack> drops = mineTombstone(helper, grave, player, silkTouchPickaxe(level));
            helper.assertTrue(drops.size() == 1 && soleSoulCarrier(helper, drops, deceasedId).is(Items.BONE),
                    "denying normal harvest must preserve the remains without normal loot");
        } finally {
            NeoForge.EVENT_BUS.unregister(deny);
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void occupiedTombstoneHonorsDisabledBlockDrops(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        ServerPlayer player = miningPlayer(level);
        var dropsRule = level.getGameRules().getRule(GameRules.RULE_DOBLOCKDROPS);
        boolean previous = dropsRule.get();
        try {
            dropsRule.set(false, level.getServer());
            helper.assertTrue(mineTombstone(helper, grave, player, new ItemStack(Items.IRON_PICKAXE)).isEmpty(),
                    "disabled block drops must suppress the ordinary loot and the remains");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                    "disabled block drops must still clear the removed grave");
        } finally {
            dropsRule.set(previous, level.getServer());
        }
        helper.succeed();
    }

    private static UUID placeOccupiedMiningGrave(GameTestHelper helper, BlockPos grave) {
        ServerLevel level = helper.getLevel();
        VillagerEntityMCA deceased = spawnVillager(helper, helper.relativePos(grave), "Deceased");
        level.setBlock(grave.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data.of(level.getBlockEntity(grave)).orElseThrow().setEntity(deceased);
        deceased.discard();
        return deceased.getUUID();
    }

    private static ServerPlayer miningPlayer(ServerLevel level) {
        ServerPlayer player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "grave-miner"));
        player.setGameMode(GameType.SURVIVAL);
        return player;
    }

    private static ItemStack silkTouchPickaxe(ServerLevel level) {
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        pickaxe.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        return pickaxe;
    }

    private static List<ItemStack> mineTombstone(GameTestHelper helper, BlockPos grave, ServerPlayer player, ItemStack tool) {
        ServerLevel level = helper.getLevel();
        AABB bounds = new AABB(grave).inflate(1);
        Set<ItemEntity> existingDrops = Set.copyOf(level.getEntitiesOfClass(ItemEntity.class, bounds));
        player.setPos(Vec3.atBottomCenterOf(grave.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        helper.assertTrue(player.gameMode.destroyBlock(grave), "the player must mine the tombstone successfully");
        helper.assertTrue(level.getBlockState(grave).isAir(), "mining must remove the tombstone");
        return level.getEntitiesOfClass(ItemEntity.class, bounds, item -> !existingDrops.contains(item)).stream()
                .map(item -> {
                    ItemStack stack = item.getItem().copy();
                    item.discard();
                    return stack;
                }).toList();
    }

    private static ItemStack soleSoulCarrier(GameTestHelper helper, List<ItemStack> drops, UUID deceasedId) {
        List<ItemStack> carriers = drops.stream()
                .filter(stack -> TombstoneBlock.Data.readEntityData(stack).isPresent())
                .toList();
        helper.assertTrue(carriers.stream().mapToInt(ItemStack::getCount).sum() == 1,
                "there must be exactly one soul-bearing item");
        ItemStack carrier = carriers.getFirst();
        CompoundTag tag = carrier.getOrDefault(DataComponents.BLOCK_ENTITY_DATA,
                CustomData.EMPTY).copyTag().getCompound("EntityData");
        helper.assertTrue(tag.hasUUID("UUID") && tag.getUUID("UUID").equals(deceasedId),
                "the dropped item must preserve the deceased's UUID");
        return carrier;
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
            chunk.setUnsaved(false);
            try {
                data.tick();
                helper.assertTrue(chunk.isUnsaved(), "progress increment must dirty the chunk for persistence");
                helper.assertTrue(data.getUpdateTag(level.registryAccess()).getInt("ResurrectionProgress") == 2,
                        "late tracking must receive the current resurrection progress");
                helper.assertTrue(data.publications == 1, "progress-only tick must not publish another block update");
            } finally {
                chunk.setUnsaved(true);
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
        // The one-block template guarantees entity tracking here for the same-tick UUID lookup.
        BlockPos grave = helper.absolutePos(BlockPos.ZERO.above());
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
        helper.assertTrue(saved.getInt("ResurrectionProgress") == 499, "loaded tick must persist its progress increment");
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
        data.loadAdditional(nearCompletion, level.registryAccess());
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
            helper.assertTrue(data.getUpdateTag(level.registryAccess()).getInt("ResurrectionProgress") == 0,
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
        BlockPos grave = helper.absolutePos(BlockPos.ZERO.above());
        level.setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(level.getBlockEntity(grave)).orElseThrow();
        ZombieVillagerEntityMCA deceased = EntitiesMCA.MALE_ZOMBIE_VILLAGER.create(level);
        deceased.setCustomName(Component.literal("Cured Deceased"));
        UUID deceasedId = deceased.getUUID();
        data.setEntity(deceased);
        deceased.discard();
        CompoundTag nearCompletion = data.saveWithFullMetadata(level.registryAccess());
        nearCompletion.putInt("ResurrectionProgress", 500);
        nearCompletion.putBoolean("Cure", true);
        data.loadAdditional(nearCompletion, level.registryAccess());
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
                .spawn(MobSpawnType.STRUCTURE);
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
                .spawn(MobSpawnType.STRUCTURE);
        VillagerEntityMCA spouse = spawnVillager(helper, new BlockPos(8, 2, 5), "Surviving Spouse");
        deceased.getRelationships().marry(spouse);
        spouse.getRelationships().marry(deceased);

        deceased.getRelationships().onDeath(helper.getLevel().damageSources().generic());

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
    }

    private static VillagerEntityMCA spawnVillager(GameTestHelper helper, BlockPos relativePos, String name) {
        BlockPos pos = helper.absolutePos(relativePos);
        return VillagerFactory.newVillager(helper.getLevel())
                .withAge(0)
                .withPosition(Vec3.atBottomCenterOf(pos))
                .withName(name)
                .spawn(MobSpawnType.STRUCTURE);
    }
}
