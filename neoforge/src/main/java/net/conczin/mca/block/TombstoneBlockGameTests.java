package net.conczin.mca.block;

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.MapCodec;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ZombieVillagerEntityMCA;
import net.conczin.mca.network.c2s.EditTombstoneMessage;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.conczin.mca.registry.BlocksMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeViewBuilder;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.loot.IGlobalLootModifier;
import net.neoforged.neoforge.common.loot.LootModifierManager;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.resource.NeoForgeReloadListeners;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class TombstoneBlockGameTests {
    private TombstoneBlockGameTests() {
    }

    // Each arena is outside the spawn/test tickets and ten-chunk grave-search range of the others.
    private static BlockPos burialBorder(GameTestHelper helper, int arena) {
        var level = helper.getLevel();
        BlockPos origin = level.getRespawnData().pos();
        int x = (origin.getX() >> 4) + 48 + 24 * arena;
        int z = (origin.getZ() >> 4) + 48;
        level.getChunk(x, z);
        return new BlockPos(x * 16 + 15, 245, z * 16 + 8);
    }

    private static void emptyGrave(ServerLevel level, BlockPos pos) {
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        level.setBlock(pos, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static void bury(GameTestHelper helper, BlockPos death, boolean remembered, Consumer<UUID> afterBurial) {
        var level = helper.getLevel();
        var villager = VillagerFactory.newVillager(level).withPosition(Vec3.atBottomCenterOf(death)).withName("Burial test").build();
        if (remembered) {
            FamilyTree.get(level).getOrCreate(UUID.randomUUID(), "Relative", villager.getGenetics().getGender())
                    .assignParent(villager.getRelationships().getFamilyEntry());
        }
        villager.getRelationships().onDeath(level.damageSources().generic());
        // The target queues death finalization. Observe immediately behind it, before another tick
        // changes which chunks are resident. Complete on a GameTest tick so the runner notifies its listeners.
        var server = level.getServer();
        server.schedule(server.wrapRunnable(() -> {
            try {
                if (remembered) {
                    helper.assertTrue(villager.getRelationships().getFamilyEntry().isDeceased(), "queued death must have finalized");
                }
                afterBurial.accept(villager.getUUID());
            } catch (RuntimeException | AssertionError failure) {
                helper.runAfterDelay(1, () -> { throw failure; });
            }
        }));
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
        bury(helper, border, false, first -> {
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(first)
                    .filter(GlobalPos.of(level.dimension(), east)::equals).isPresent(), "nearer grave across the loaded boundary must win");
            var other = border.east(9);
            emptyGrave(level, other);
            bury(helper, border.west(2), false, second -> {
                helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(second)
                        .filter(GlobalPos.of(level.dimension(), west)::equals).isPresent(), "nearer grave in the current chunk must win");
                helper.runAfterDelay(1, helper::succeed);
            });
        });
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
        bury(helper, death, false, deceased -> {
            helper.assertTrue(!graveChunkLoaded(level, absent), "burial synchronously loaded the indexed neighbor");
            helper.assertTrue(index.getOccupiedGrave(deceased).filter(GlobalPos.of(level.dimension(), loaded)::equals).isPresent(),
                    "the available grave must receive the villager");
            helper.runAfterDelay(1, helper::succeed);
        });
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
        bury(helper, death, true, deceased -> {
            helper.assertTrue(!graveChunkLoaded(level, absent), "memorial fallback loaded the indexed neighbor");
            helper.assertTrue(index.getOccupiedGrave(deceased).filter(GlobalPos.of(level.dimension(), memorial)::equals).isPresent(),
                    "remembered villager must use the available local memorial site");
            helper.runAfterDelay(1, helper::succeed);
        });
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
        bury(helper, grave.west(), false, deceased -> {
            helper.assertTrue(!graveChunkLoaded(level, absent), "filling a loaded edge grave woke its absent neighbor");
            var index = GraveyardManager.getGlobal(level);
            helper.assertTrue(index.getOccupiedGrave(deceased).filter(GlobalPos.of(level.dimension(), alternate)::equals).isPresent(),
                    "burial must use the safe alternate in the same chunk, without filling the unsafe edge grave");
            level.getChunk(absent.getX() >> 4, absent.getZ() >> 4);
            bury(helper, grave.west(), false, afterNeighborLoads -> {
                helper.assertTrue(index.getOccupiedGrave(afterNeighborLoads).filter(GlobalPos.of(level.dimension(), grave)::equals).isPresent(),
                        "the same edge grave should become eligible when its neighbor loads");
                helper.runAfterDelay(1, helper::succeed);
            });
        });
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
        bury(helper, grave, false, deceased -> {
            helper.assertTrue(!graveChunkLoaded(level, absent), "a north-facing grave sending no signal across the east edge woke that chunk");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased)
                    .filter(GlobalPos.of(level.dimension(), grave)::equals).isPresent(), "safe grave one block inside the edge was wrongly deferred");
            helper.runAfterDelay(1, helper::succeed);
        });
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
        bury(helper, grave, false, deceased -> {
            helper.assertTrue(!graveChunkLoaded(level, absent), "vanilla comparator update looked beyond the loaded conductor");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased)
                    .filter(GlobalPos.of(level.dimension(), alternate)::equals).isPresent(), "safe alternate should be used");
            helper.runAfterDelay(1, helper::succeed);
        });
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void staleEmptyIndexNeverHidesUsableGraveOrMemorial(GameTestHelper helper) {
        var level = helper.getLevel();
        var border = burialBorder(helper, 7);
        var occupied = border.west(6);
        var available = occupied.west(4);
        var index = GraveyardManager.get(level);
        emptyGrave(level, occupied);
        bury(helper, occupied, false, original -> {
            var stone = (TombstoneBlock.Data) level.getBlockEntity(occupied);
            helper.assertTrue(stone.getEntityUuid().filter(original::equals).isPresent(), "fixture failed to fill the original grave");
            emptyGrave(level, available);
            var absent = border.east();
            index.setTombstoneState(absent, GraveyardManager.TombstoneState.EMPTY);
            index.setTombstoneState(occupied, GraveyardManager.TombstoneState.EMPTY);
            helper.assertTrue(!graveChunkLoaded(level, absent), "fixture must start with absent neighboring terrain");

            bury(helper, occupied, false, second -> {
                helper.assertTrue(stone.getEntityUuid().filter(original::equals).isPresent(), "the first burial was overwritten");
                helper.assertTrue(index.getOccupiedGrave(second).filter(GlobalPos.of(level.dimension(), available)::equals).isPresent(),
                        "stale occupied grave prevented use of the actual nearest empty grave");
                var death = occupied.north(3);
                var memorial = death.offset(-2, -2, -2);
                level.setBlock(memorial.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                bury(helper, death, true, third -> {
                    helper.assertTrue(index.getOccupiedGrave(third).filter(GlobalPos.of(level.dimension(), memorial)::equals).isPresent(),
                            "with only stale or unavailable graves, the usual memorial should still be placed");
                    helper.assertTrue(!graveChunkLoaded(level, absent), "examining occupancy loaded the absent terrain");
                    helper.runAfterDelay(1, helper::succeed);
                });
            });
        });
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void burialSelectionDoesNotUnpackDeferredTombstone(GameTestHelper helper) {
        var level = helper.getLevel();
        var packed = burialBorder(helper, 8).west(6);
        var alternate = packed.west(4);
        emptyGrave(level, packed);
        emptyGrave(level, alternate);
        var chunk = level.getChunkSource().getChunkNow(packed.getX() >> 4, packed.getZ() >> 4);
        helper.assertTrue(chunk != null, "fixture grave chunk must already be loaded");
        var live = chunk.getBlockEntities().get(packed);
        helper.assertTrue(live instanceof TombstoneBlock.Data, "fixture must start with a live tombstone block entity");
        var saved = live.saveWithFullMetadata(level.registryAccess());
        chunk.removeBlockEntity(packed);
        chunk.setBlockEntityNbt(saved);
        helper.assertTrue(!chunk.getBlockEntities().containsKey(packed) && saved.equals(chunk.getBlockEntityNbt(packed)),
                "fixture needs an existing tombstone waiting to be unpacked");
        bury(helper, packed, false, deceased -> {
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased)
                    .filter(GlobalPos.of(level.dimension(), alternate)::equals).isPresent(), "a live empty grave should win over an unverified block entity");
            helper.assertTrue(!chunk.getBlockEntities().containsKey(packed) && saved.equals(chunk.getBlockEntityNbt(packed)),
                    "examining candidate occupancy unpacked or changed its saved block entity");
            helper.runAfterDelay(1, helper::succeed);
        });
    }

    @GameTest(batch = "mca_burial_loaded", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void memorialSearchWithoutLoadedSupportDoesNotLoadNeighbor(GameTestHelper helper) {
        var level = helper.getLevel();
        var death = burialBorder(helper, 3);
        var absent = death.east();
        helper.assertTrue(!graveChunkLoaded(level, absent), "fixture needs an absent neighboring FULL chunk");
        bury(helper, death, true, deceased -> {
            helper.assertTrue(!graveChunkLoaded(level, absent), "two-block memorial search loaded an absent neighbor");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceased).isEmpty(), "no supported local spot should mean no memorial");
            helper.runAfterDelay(1, helper::succeed);
        });
    }

    @GameTest(batch = "mca_tombstone_edit", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unsolicitedTombstoneEditCannotChangeText(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow();
        data.setText("Original epitaph");
        ServerPlayer player = testPlayer(helper.getLevel());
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
        ServerPlayer editor = testPlayer(helper.getLevel());
        editor.setPos(Vec3.atBottomCenterOf(grave.east()));
        ServerPlayer other = testPlayer(helper.getLevel());
        other.setPos(Vec3.atBottomCenterOf(grave.west()));

        helper.assertTrue(openEditor(helper, grave, editor), "nearby builder must be allowed to edit");
        helper.assertTrue(!openEditor(helper, grave, other), "a second player must not take over an active editor");
        new EditTombstoneMessage(grave, Optional.of("Unauthorized edit")).handleServer(other);
        helper.assertTrue(data.getText().isEmpty(), "another player must not change the text");
        new EditTombstoneMessage(grave, Optional.empty()).handleServer(editor);
        helper.assertTrue(data.getText().isEmpty(), "closing without changes must preserve default text");
        helper.assertTrue(openEditor(helper, grave, other), "closing must release the editor");
        new EditTombstoneMessage(grave, Optional.of("  New\001 epitaph\nsecond line  ")).handleServer(other);
        new EditTombstoneMessage(grave, Optional.of("Replayed edit")).handleServer(other);
        helper.assertTrue(data.getText().equals("New epitaph\nsecond line"), "an accepted edit must consume the session");
        helper.assertTrue(openEditor(helper, grave, other), "the editor must be available after submission");
        new EditTombstoneMessage(grave, Optional.of("x".repeat(EditTombstoneMessage.MAX_TEXT_LENGTH + 1))).handleServer(other);
        helper.assertTrue(data.getText().equals("New epitaph\nsecond line"), "oversize submissions must preserve the inscription");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_edit", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void tombstoneEditRechecksPermissionAndRange(GameTestHelper helper) {
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        TombstoneBlock.Data data = TombstoneBlock.Data.of(helper.getLevel().getBlockEntity(grave)).orElseThrow();
        ServerPlayer player = testPlayer(helper.getLevel());
        player.setPos(Vec3.atBottomCenterOf(grave.east()));

        player.getAbilities().mayBuild = false;
        helper.assertTrue(!openEditor(helper, grave, player), "players without build permission must not open the editor");
        player.getAbilities().mayBuild = true;
        helper.assertTrue(openEditor(helper, grave, player), "nearby builder must be allowed to edit");
        player.getAbilities().mayBuild = false;
        new EditTombstoneMessage(grave, Optional.of("No build permission")).handleServer(player);
        helper.assertTrue(data.getText().isEmpty(), "an open session must not bypass revoked build permission");

        player.getAbilities().mayBuild = true;
        helper.assertTrue(openEditor(helper, grave, player), "a rejected submission must release its editor");
        player.setPos(Vec3.atBottomCenterOf(grave.offset(30, 0, 0)));
        new EditTombstoneMessage(grave, Optional.of("Too far away")).handleServer(player);
        helper.assertTrue(data.getText().isEmpty(), "an open session must not bypass the interaction range");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void tombstoneDropsItselfWhenMined(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        ServerPlayer player = testPlayer(level);

        placeEmptyMiningGrave(level, grave);
        List<ItemStack> normalDrops = mineTombstone(helper, grave, player, new ItemStack(Items.IRON_PICKAXE));
        helper.assertTrue(normalDrops.stream().anyMatch(stack -> stack.is(Items.COBBLESTONE)),
                "mining a cross headstone without Silk Touch must use its normal loot table");
        helper.assertTrue(normalDrops.stream().noneMatch(stack -> stack.is(Items.BONE)),
                "normal mining of an empty tombstone must not drop a bone");

        placeEmptyMiningGrave(level, grave).setText("Remembered");
        List<ItemStack> silkTouchDrops = mineTombstone(helper, grave, player, silkTouchPickaxe(level));
        ItemStack tombstone = silkTouchDrops.stream().filter(stack -> stack.is(ItemsMCA.CROSS_HEADSTONE)).findFirst().orElseThrow();
        helper.assertTrue(silkTouchDrops.stream().noneMatch(stack -> stack.is(Items.BONE)),
                "Silk Touch mining of an empty tombstone must not drop a bone");
        TombstoneBlock.Data restored = placeCarriedTombstone(helper, grave, player, tombstone);
        helper.assertTrue(restored.getText().equals("Remembered") && !restored.hasEntity(),
                "placing an inscription-only typed grave stack must restore the inscription and leave the grave empty");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void placingTombstoneValidatesTypedStack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        // This cell is above the one-layer test template, in the runner's barrier ceiling.
        level.setBlockAndUpdate(grave, Blocks.AIR.defaultBlockState());
        ServerPlayer player = testPlayer(level);
        UUID deceasedId = UUID.randomUUID();
        CompoundTag entity = new CompoundTag();
        entity.store("UUID", UUIDUtil.CODEC, deceasedId);
        entity.putString("id", "minecraft:villager");
        CompoundTag contents = new CompoundTag();
        contents.put("EntityData", entity);
        contents.putString("Text", "Inscription");

        ItemStack wrongType = new ItemStack(ItemsMCA.CROSS_HEADSTONE);
        wrongType.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(BlockEntityTypes.SIGN, contents));
        TombstoneBlock.Data data = placeCarriedTombstone(helper, grave, player, wrongType);
        helper.assertTrue(!data.hasEntity() && data.getText().isEmpty(),
                "typed data for another block entity must not be read as grave contents");
        helper.assertTrue(level.removeBlock(grave, false), "fixture must clear the first placed tombstone");

        CompoundTag malformed = contents.copy();
        malformed.getCompoundOrEmpty("EntityData").putString("id", "minecraft::villager");
        ItemStack invalidEntityType = new ItemStack(ItemsMCA.CROSS_HEADSTONE);
        invalidEntityType.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(data.getType(), malformed));
        TombstoneBlock.Data inscriptionOnly = placeCarriedTombstone(helper, grave, player, invalidEntityType);
        helper.assertTrue(!inscriptionOnly.hasEntity() && inscriptionOnly.getText().equals("Inscription"),
                "a malformed soul payload must not make a valid inscription occupy a grave");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                "placing malformed remains must not leave an occupied-grave index entry");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void minedRemainsCanBeReburiedAndResurrectedOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos reburied = helper.absolutePos(new BlockPos(3, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        graveData(level, grave).setText("Beloved villager");
        ServerPlayer player = testPlayer(level);
        List<ItemStack> normalDrops = mineTombstone(helper, grave, player, new ItemStack(Items.IRON_PICKAXE));
        helper.assertTrue(normalDrops.stream().anyMatch(stack -> stack.is(Items.COBBLESTONE)),
                "normal mining must retain its material drops");
        ItemStack remains = soleSoulCarrier(helper, normalDrops, deceasedId);
        helper.assertTrue(remains.is(Items.BONE), "normal mining must preserve the villager in a bone");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                "mining must clear the old grave location");

        TombstoneBlock.Data reburial = placeEmptyMiningGrave(level, reburied);
        useRemains(level, reburied, player, remains);
        helper.assertTrue(remains.isEmpty(), "reburying the remains must consume the bone");
        helper.assertTrue(reburial.getEntityUuid().filter(deceasedId::equals).isPresent(),
                "reburying must restore the deceased to the tombstone");
        helper.assertTrue(reburial.getText().equals("Beloved villager"),
                "reburying must copy the inscription to a grave without custom text");

        List<ItemStack> silkDrops = mineTombstone(helper, reburied, player, silkTouchPickaxe(level));
        ItemStack tombstone = soleSoulCarrier(helper, silkDrops, deceasedId);
        helper.assertTrue(tombstone.is(ItemsMCA.CROSS_HEADSTONE), "Silk Touch must preserve the villager in the tombstone");
        helper.assertTrue(silkDrops.stream().noneMatch(stack -> stack.is(Items.BONE)),
                "Silk Touch must not drop a second copy of the remains");

        TombstoneBlock.Data restored = placeCarriedTombstone(helper, grave, player, tombstone);
        helper.assertTrue(restored.getText().equals("Beloved villager"),
                "Silk Touch must carry the inscription through placement");
        helper.assertTrue(restored.getEntityUuid().filter(deceasedId::equals).isPresent(),
                "placing the carried tombstone must restore the same deceased villager");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId)
                        .filter(GlobalPos.of(level.dimension(), grave)::equals).isPresent(),
                "relocated tombstone must register the new grave");

        restored.startResurrecting(true);
        // Timing and persistence of resurrection progress have their own regressions.
        CompoundTag nearCompletion = restored.saveWithFullMetadata(level.registryAccess());
        nearCompletion.putInt("ResurrectionProgress", 500);
        restored.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), nearCompletion));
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
        ServerPlayer player = testPlayer(level);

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
    public static void reentrantLootPreviewCannotTakeHarvestedRemains(GameTestHelper helper) throws ReflectiveOperationException {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        TombstoneBlock.Data blockEntity = graveData(level, grave);
        BlockState state = level.getBlockState(grave);
        ServerPlayer player = testPlayer(level);
        ItemStack tool = silkTouchPickaxe(level);
        List<ItemStack> preview = new ArrayList<>();
        IGlobalLootModifier modifier = new IGlobalLootModifier() {
            private boolean queried;

            @Override
            public ObjectArrayList<ItemStack> apply(ObjectArrayList<ItemStack> generated, LootContext context) {
                if (!queried && context.getOptionalParameter(LootContextParams.BLOCK_ENTITY) == blockEntity
                        && context.getOptionalParameter(LootContextParams.THIS_ENTITY) == player) {
                    queried = true;
                    preview.addAll(Block.getDrops(state, level, grave, blockEntity, player, tool));
                }
                return generated;
            }

            @Override
            public MapCodec<? extends IGlobalLootModifier> codec() {
                throw new UnsupportedOperationException("Runtime-only loot preview fixture");
            }

            @Override
            public int priority() {
                return DEFAULT_PRIORITY;
            }
        };
        LootModifierManager manager = level.getServer().getServerResources().managers().getListener(NeoForgeReloadListeners.LOOT_MODIFIERS_KEY);
        // NeoForge loads modifiers from packs. Install this callback only for the synchronous mining operation.
        var sortedModifiers = LootModifierManager.class.getDeclaredField("sortedModifiers");
        sortedModifiers.setAccessible(true);
        Object previous = sortedModifiers.get(manager);
        List<IGlobalLootModifier> modifiers = new ArrayList<>();
        manager.getSortedModifiers().forEach(modifiers::add);
        modifiers.add(modifier);
        List<ItemStack> drops;
        try {
            sortedModifiers.set(manager, modifiers);
            drops = mineTombstone(helper, grave, player, tool);
        } finally {
            sortedModifiers.set(manager, previous);
        }

        helper.assertTrue(preview.stream().anyMatch(stack -> stack.is(ItemsMCA.CROSS_HEADSTONE)),
                "the nested loot callback must evaluate the same Silk Touch grave drops");
        helper.assertTrue(preview.stream().noneMatch(TombstoneBlockGameTests::hasEntityData),
                "a nested loot preview must not carry the deceased villager");
        helper.assertTrue(soleSoulCarrier(helper, drops, deceasedId).is(ItemsMCA.CROSS_HEADSTONE),
                "the actual Silk Touch result must carry exactly one copy of the deceased villager");
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void deniedHarvestPreservesRemains(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        ServerPlayer player = testPlayer(level);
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
        ServerPlayer player = testPlayer(level);
        var dropsRule = level.getGameRules();
        boolean previous = dropsRule.get(GameRules.BLOCK_DROPS);
        try {
            dropsRule.set(GameRules.BLOCK_DROPS, false, level.getServer());
            helper.assertTrue(mineTombstone(helper, grave, player, new ItemStack(Items.IRON_PICKAXE)).isEmpty(),
                    "disabled block drops must suppress the ordinary loot and the remains");
            helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                    "disabled block drops must still clear the removed grave");
        } finally {
            dropsRule.set(GameRules.BLOCK_DROPS, previous, level.getServer());
        }
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void nonPlayerRemovalPreservesRemainsAndReburialKeepsDestinationInscription(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        graveData(level, grave).setText("Previous inscription");
        List<ItemStack> drops = collectNewDrops(level, grave, () ->
                helper.assertTrue(level.destroyBlock(grave, true), "non-player destruction must remove the grave"));
        ItemStack remains = soleSoulCarrier(helper, drops, deceasedId);
        helper.assertTrue(remains.is(Items.BONE), "non-player destruction must preserve one soul in a bone");
        helper.assertTrue(GraveyardManager.getGlobal(level).getOccupiedGrave(deceasedId).isEmpty(),
                "non-player destruction must clear the original grave index");

        BlockPos destination = helper.absolutePos(new BlockPos(3, 1, 1));
        TombstoneBlock.Data data = placeEmptyMiningGrave(level, destination);
        data.setText("Destination inscription");
        ServerPlayer player = testPlayer(level);
        ItemStack skull = new ItemStack(Items.SKELETON_SKULL);
        skull.applyComponents(remains.getComponentsPatch());
        useRemains(level, destination, player, skull);
        helper.assertTrue(!data.hasEntity() && !skull.isEmpty(),
                "a skull carrying grave data must not be accepted as remains");

        useRemains(level, destination, player, remains);
        helper.assertTrue(remains.isEmpty() && data.getEntityUuid().filter(deceasedId::equals).isPresent(),
                "the bone must transfer the deceased to the destination");
        helper.assertTrue(data.getText().equals("Destination inscription"),
                "reburying must preserve the destination's custom inscription");
        data.setEntity(null);
        helper.succeed();
    }

    @GameTest(batch = "mca_tombstone_drops", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void canceledTombstoneBreakKeepsGraveAndDoesNotDropRemains(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos grave = helper.absolutePos(new BlockPos(1, 1, 1));
        UUID deceasedId = placeOccupiedMiningGrave(helper, grave);
        ServerPlayer player = testPlayer(level);
        player.setPos(Vec3.atBottomCenterOf(grave.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, silkTouchPickaxe(level));
        Consumer<BreakBlockEvent> cancel = event -> {
            if (event.getPlayer() == player && event.getPos().equals(grave)) {
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent.class, cancel);
        try {
            List<ItemStack> drops = collectNewDrops(level, grave, () ->
                    helper.assertTrue(!player.gameMode.destroyBlock(grave), "the loader must cancel the break"));
            helper.assertTrue(drops.isEmpty() && graveData(level, grave).getEntityUuid().filter(deceasedId::equals).isPresent(),
                    "a canceled break must keep the grave occupied and emit no loot");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancel);
        }
        helper.assertTrue(soleSoulCarrier(helper, mineTombstone(helper, grave, player, silkTouchPickaxe(level)), deceasedId)
                        .is(ItemsMCA.CROSS_HEADSTONE),
                "a canceled break must not affect a later confirmed harvest");
        helper.succeed();
    }

    private static boolean openEditor(GameTestHelper helper, BlockPos grave, ServerPlayer player) {
        return player.gameMode.useItemOn(player, helper.getLevel(), ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(grave), Direction.UP, grave, false)).consumesAction();
    }

    private static TombstoneBlock.Data placeCarriedTombstone(GameTestHelper helper, BlockPos grave, ServerPlayer player, ItemStack tombstone) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(level.getBlockState(grave).isAir(), "fixture must leave the tombstone placement cell empty");
        level.setBlock(grave.below(), Blocks.STONE.defaultBlockState(), 3);
        player.setPos(Vec3.atBottomCenterOf(grave.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, tombstone);
        InteractionResult placement = tombstone.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(grave.below()).add(0, 0.5, 0), Direction.UP, grave.below(), false)));
        helper.assertTrue(placement.consumesAction() && level.getBlockState(grave).is(BlocksMCA.CROSS_HEADSTONE),
                "placing the carried tombstone must succeed at the intended position");
        helper.assertTrue(player.getMainHandItem().isEmpty(), "placing the carried tombstone must consume the held stack");
        return graveData(level, grave);
    }

    private static void useRemains(ServerLevel level, BlockPos grave, ServerPlayer player, ItemStack remains) {
        player.setPos(Vec3.atBottomCenterOf(grave.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, remains);
        player.gameMode.useItemOn(player, level, remains, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(grave), Direction.UP, grave, false));
    }

    private static TombstoneBlock.Data placeEmptyMiningGrave(ServerLevel level, BlockPos grave) {
        level.setBlock(grave.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(grave, BlocksMCA.CROSS_HEADSTONE.defaultBlockState(), 3);
        return graveData(level, grave);
    }

    private static TombstoneBlock.Data graveData(ServerLevel level, BlockPos grave) {
        return TombstoneBlock.Data.of(level.getBlockEntity(grave)).orElseThrow();
    }

    private static UUID placeOccupiedMiningGrave(GameTestHelper helper, BlockPos grave) {
        ServerLevel level = helper.getLevel();
        VillagerEntityMCA deceased = spawnVillager(helper, helper.relativePos(grave), "Deceased");
        placeEmptyMiningGrave(level, grave).setEntity(deceased);
        deceased.discard();
        return deceased.getUUID();
    }

    private static ServerPlayer testPlayer(ServerLevel level) {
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
        player.setPos(Vec3.atBottomCenterOf(grave.east()));
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        return collectNewDrops(level, grave, () -> {
            helper.assertTrue(player.gameMode.destroyBlock(grave), "the player must mine the tombstone successfully");
            helper.assertTrue(level.getBlockState(grave).isAir(), "mining must remove the tombstone");
        });
    }

    private static List<ItemStack> collectNewDrops(ServerLevel level, BlockPos grave, Runnable destroy) {
        AABB bounds = new AABB(grave).inflate(1);
        Set<ItemEntity> existingDrops = Set.copyOf(level.getEntitiesOfClass(ItemEntity.class, bounds));
        destroy.run();
        return level.getEntitiesOfClass(ItemEntity.class, bounds, item -> !existingDrops.contains(item)).stream()
                .map(item -> {
                    ItemStack stack = item.getItem().copy();
                    item.discard();
                    return stack;
                }).toList();
    }

    private static ItemStack soleSoulCarrier(GameTestHelper helper, List<ItemStack> drops, UUID deceasedId) {
        List<ItemStack> carriers = drops.stream().filter(TombstoneBlockGameTests::hasEntityData).toList();
        helper.assertTrue(carriers.stream().mapToInt(ItemStack::getCount).sum() == 1,
                "there must be exactly one soul-bearing item");
        ItemStack carrier = carriers.getFirst();
        var contents = carrier.get(DataComponents.BLOCK_ENTITY_DATA);
        helper.assertTrue(contents.type() == BlockEntityTypesMCA.TOMBSTONE, "the soul must retain the tombstone block-entity type");
        CompoundTag tag = contents.copyTagWithoutId().getCompoundOrEmpty("EntityData");
        helper.assertTrue(tag.read("UUID", UUIDUtil.CODEC).filter(deceasedId::equals).isPresent(),
                "the dropped item must preserve the deceased's UUID");
        return carrier;
    }

    private static boolean hasEntityData(ItemStack stack) {
        var contents = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        return contents != null && contents.contains("EntityData");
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
        BlockPos grave = helper.absolutePos(BlockPos.ZERO.above());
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
