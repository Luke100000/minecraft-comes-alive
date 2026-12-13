package net.conczin.mca.entity;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.gametest.GameTestEntity;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.conczin.mca.neoforge.gametest.GameTestHolder;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.core.Direction;
import net.conczin.mca.neoforge.gametest.AfterBatch;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.common.util.FakePlayer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class VillagerCarryPositionGameTests {
    private static final double EPSILON = 1.0E-6D;

    private static final Set<ChunkPos> GROUND_FIXTURE_TICKETS = new HashSet<>();
    private static final List<Entity> GROUND_FIXTURE_ENTITIES = new ArrayList<>();

    @AfterBatch(batch = "mca_baseline_crib")
    public static void releaseGroundFixtures(ServerLevel level) {
        GROUND_FIXTURE_ENTITIES.forEach(Entity::discard);
        GROUND_FIXTURE_ENTITIES.clear();
        GROUND_FIXTURE_TICKETS.forEach(pos -> level.setChunkForced(pos.x(), pos.z(), false));
        GROUND_FIXTURE_TICKETS.clear();
    }

    private VillagerCarryPositionGameTests() {
    }

    @GameTest(batch = "mca_villager_carry_position", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void carriedBabiesUseBothShouldersAndHeadPosition(GameTestHelper helper) {
        Player player = createPlayer(helper);
        VillagerEntityMCA left = createBaby(helper, player);
        VillagerEntityMCA right = createBaby(helper, player);
        VillagerEntityMCA head = createBaby(helper, player);

        assertCarryOffset(helper, player, left, new Vec3(0.4D, 0.05D, 0.0D), "left shoulder");
        assertCarryOffset(helper, player, right, new Vec3(-0.4D, 0.05D, 0.0D), "right shoulder");
        assertCarryOffset(helper, player, head, new Vec3(0.0D, 0.55D, 0.0D), "head");

        helper.succeed();
    }

    @GameTest(batch = "mca_villager_carry_position", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void carryingUsesSleepingDimensionsAndDismountRestoresBabyDimensions(GameTestHelper helper) {
        Player player = createPlayer(helper);
        VillagerEntityMCA baby = createBabyEntity(helper, player);
        float normalWidth = baby.getBbWidth();
        float normalHeight = baby.getBbHeight();

        helper.assertTrue(baby.startRiding(player, true, true), "baby could not ride mock player");
        helper.assertTrue(Math.abs(baby.getBbWidth() - 0.2F) < EPSILON, "carried baby width was not sleeping width");
        helper.assertTrue(Math.abs(baby.getBbHeight() - 0.2F) < EPSILON, "carried baby height was not sleeping height");

        baby.stopRiding();

        helper.assertTrue(Math.abs(baby.getBbWidth() - normalWidth) < EPSILON, "dismount did not restore baby width");
        helper.assertTrue(Math.abs(baby.getBbHeight() - normalHeight) < EPSILON, "dismount did not restore baby height");
        helper.succeed();
    }

    private static Player createPlayer(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        BlockPos playerPos = helper.absolutePos(new BlockPos(2, 1, 2));
        player.snapTo(playerPos.getX() + 0.5D, playerPos.getY(), playerPos.getZ() + 0.5D);
        player.yBodyRot = 0.0F;
        return player;
    }

    private static VillagerEntityMCA createBaby(GameTestHelper helper, Player player) {
        VillagerEntityMCA baby = createBabyEntity(helper, player);
        helper.assertTrue(baby.startRiding(player, true, true), "baby could not ride mock player");
        return baby;
    }

    private static VillagerEntityMCA createBabyEntity(GameTestHelper helper, Player player) {
        VillagerEntityMCA baby = Objects.requireNonNull(EntitiesMCA.MALE_VILLAGER.create(helper.getLevel(), EntitySpawnReason.STRUCTURE));
        baby.setAge(-AgeState.getMaxAge());
        baby.setPos(player.getX(), player.getY(), player.getZ());
        helper.getLevel().addFreshEntity(baby);
        return baby;
    }

    private static void assertCarryOffset(
            GameTestHelper helper,
            Player player,
            VillagerEntityMCA baby,
            Vec3 expectedOffset,
            String position
    ) {
        player.positionRider(baby);
        Vec3 vanillaPassengerPosition = baby.position();

        baby.rideTick();

        Vec3 carryOffset = baby.position().subtract(vanillaPassengerPosition);
        double hitboxYOffset = baby.getBoundingBox().minY - baby.getY();
        MCA.LOGGER.info(
                "[MCA Carry A/B] position={} vanillaPassenger={} carried={} carryOffset={} hitboxMinY={} hitboxYOffset={} dimensions={}x{}",
                position,
                vanillaPassengerPosition,
                baby.position(),
                carryOffset,
                baby.getBoundingBox().minY,
                hitboxYOffset,
                baby.getBbWidth(),
                baby.getBbHeight()
        );

        helper.assertTrue(carryOffset.distanceTo(expectedOffset) < EPSILON, position + " carry offset was " + carryOffset);
        helper.assertTrue(Math.abs(hitboxYOffset) < EPSILON, position + " hitbox minY did not follow entity Y");
        helper.assertTrue(Math.abs(baby.getBbWidth() - 0.2F) < EPSILON, position + " carried width was not sleeping width");
        helper.assertTrue(Math.abs(baby.getBbHeight() - 0.2F) < EPSILON, position + " carried height was not sleeping height");
    }

    @GameTest(batch = "mca_baseline_crib", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cribReturnsBabyWhenSpaceAvailable(GameTestHelper helper) {
        checkCribTransfer(helper, false);
    }

    @GameTest(batch = "mca_baseline_crib", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cribRetainsBabyWhenInventoryFull(GameTestHelper helper) {
        checkCribTransfer(helper, true);
    }

    @GameTest(batch = "mca_baseline_crib", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void dismountingLiveBabyLeavesCribEmptyAndDoesNotPersistProtection(GameTestHelper helper) {
        withGroundedOccupiedCrib(helper, (crib, player) -> {
            var baby = (VillagerEntityMCA) crib.getFirstPassenger();
            var source = helper.getLevel().damageSources().generic();
            helper.assertTrue(baby.isInvulnerableTo(helper.getLevel(), source), "a baby in the crib lost its normal protection");
            baby.stopRiding();
            helper.assertTrue(!baby.isInvulnerableTo(helper.getLevel(), source) && !baby.isPermanentlyInvulnerable(),
                    "ordinary dismount left the baby permanently invulnerable");
            crib.hurt(helper.getLevel().damageSources().playerAttack(player), 1.0f);
            helper.assertTrue(crib.isRemoved(), "the now empty crib still acted occupied after a vanilla dismount");
        });
    }

    @GameTest(batch = "mca_baseline_crib", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void reloadedLiveCribIsProtectedBeforeAnyoneInteracts(GameTestHelper helper) {
        withGroundedOccupiedCrib(helper, (crib, player) -> {
            var saved = new CompoundTag();
            helper.assertTrue(GameTestEntity.save(crib, saved), "fixture: the occupied crib could not be saved");
            var loaded = (CribEntity) EntityType.loadEntityRecursive(saved, helper.getLevel(), new EntitySpawnRequest(EntitySpawnReason.LOAD, false), entity -> entity);
            helper.assertTrue(loaded != null && loaded.getFirstPassenger() instanceof VillagerEntityMCA,
                    "fixture: vanilla did not restore the passenger");
            var baby = (VillagerEntityMCA) loaded.getFirstPassenger();
            try {
                var source = helper.getLevel().damageSources().playerAttack(player);
                loaded.hurt(source, 1.0f);
                helper.assertTrue(!loaded.isRemoved() && baby.getVehicle() == loaded && baby.isInvulnerableTo(helper.getLevel(), source),
                        "normal damage destroyed the reloaded occupied crib or lost its passenger protection");
                baby.stopRiding();
                helper.assertTrue(!baby.isInvulnerableTo(helper.getLevel(), source),
                        "crib protection was serialized as permanent villager invulnerability");
            } finally {
                baby.discard();
                loaded.discard();
            }
        });
    }

    @GameTest(batch = "mca_baseline_crib", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void liveCribPickupKeepsIndependentInvulnerability(GameTestHelper helper) {
        withGroundedOccupiedCrib(helper, (crib, player) -> {
            var baby = (VillagerEntityMCA) crib.getFirstPassenger();
            // E.g. an independently configured command or a separate mod gave this actor protection.
            baby.setPermanentlyInvulnerable(true);
            crib.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
            helper.assertTrue(baby.getVehicle() == player && baby.isPermanentlyInvulnerable(),
                    "picking a baby up erased protection the crib did not own");
        });
    }

    private static void withGroundedOccupiedCrib(GameTestHelper helper, BiConsumer<CribEntity, Player> assertCrib) {
        var level = helper.getLevel();
        var crib = Objects.requireNonNull(EntitiesMCA.CRIB.create(level, EntitySpawnReason.STRUCTURE));
        var floor = helper.absolutePos(new BlockPos(1, 0, 1)).above(12);
        var chunk = ChunkPos.containing(floor);
        if (level.setChunkForced(chunk.x(), chunk.z(), true)) GROUND_FIXTURE_TICKETS.add(chunk);
        level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        crib.setPos(Vec3.atBottomCenterOf(floor.above()).add(0, 0.2, 0));
        helper.assertTrue(level.addFreshEntity(crib), "fixture: could not add crib to world");
        GROUND_FIXTURE_ENTITIES.add(crib);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(crib.onGround(), "fixture: crib has not reached the floor"))
                .thenExecute(() -> {
                    var player = createPlayer(helper);
                    player.setPos(Vec3.atBottomCenterOf(floor.above().east(2)));
                    var baby = createBaby(helper, player);
                    GROUND_FIXTURE_ENTITIES.add(baby);
                    try {
                        crib.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
                        helper.assertTrue(baby.getVehicle() == crib, "fixture: clicking the crib did not put the carried baby inside");
                        assertCrib.accept(crib, player);
                    } finally {
                        baby.discard();
                        crib.discard();
                    }
                }).thenSucceed();
    }

    @GameTest(batch = "mca_baseline_crib", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void cribPlacementChargesOnlyAnAdmittedCrib(GameTestHelper helper) {
        var level = helper.getLevel();
        var place = helper.absolutePos(new BlockPos(1, 1, 1)).above(12);
        for (BlockPos cell : BlockPos.betweenClosed(place.offset(-1, 0, -1), place.offset(1, 2, 1))) {
            level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(place.below(), Blocks.STONE.defaultBlockState());
        var player = createPlayer(helper);
        player.setPos(Vec3.atBottomCenterOf(place.east(3)));
        var regions = new AABB(place).inflate(1);
        var stack = new ItemStack(ItemsMCA.CRIBS.getFirst());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(place), Direction.UP, place.below(), false);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);

        int[] rejections = {0};
        Consumer<EntityJoinLevelEvent> restrictPlacement = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof CribEntity crib && regions.contains(crib.position())) {
                rejections[0]++;
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, restrictPlacement);
        InteractionResult denied;
        try {
            denied = stack.getItem().useOn(context);
        } finally {
            NeoForge.EVENT_BUS.unregister(restrictPlacement);
        }
        helper.assertTrue(rejections[0] == 1 && level.getEntitiesOfClass(CribEntity.class, regions).isEmpty(),
                "fixture: the normal loader admission hook did not reject the placement; vetoes="
                        + rejections[0] + ", returned=" + denied);
        helper.assertTrue(denied == InteractionResult.FAIL && stack.getCount() == 1,
                "server rejected the crib but the placement still consumed it or reported success");

        var accepted = stack.getItem().useOn(context);
        var placed = level.getEntitiesOfClass(CribEntity.class, regions);
        try {
            helper.assertTrue(accepted.consumesAction() && stack.isEmpty() && placed.size() == 1,
                    "allowed placement should admit exactly one crib and consume exactly one item");
        } finally {
            placed.forEach(CribEntity::discard);
        }
        helper.succeed();
    }

    private static void checkCribTransfer(GameTestHelper helper, boolean full) {
        var player = new CribTestPlayer(helper);
        var crib = Objects.requireNonNull(EntitiesMCA.CRIB.create(helper.getLevel(), EntitySpawnReason.STRUCTURE));
        var inventory = player.getInventory();
        var baby = new net.minecraft.world.item.ItemStack(net.conczin.mca.registry.ItemsMCA.BABY_GIRL);
        baby.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Test child"));
        var expected = baby.copy();
        var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
        player.setItemInHand(hand, baby);
        crib.interact(player, hand, Vec3.ZERO);
        helper.assertTrue(player.getItemInHand(hand).isEmpty()
                        && net.minecraft.world.item.ItemStack.matches(expected, crib.getBabyItem()),
                "fixture: baby did not enter crib intact");
        if (full) {
            for (int i = 0; i < inventory.getNonEquipmentItems().size(); i++) {
                inventory.setItem(i, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE, 64));
            }
            helper.assertTrue(inventory.getFreeSlot() == -1 && !player.hasInfiniteMaterials(), "fixture: expected full survival inventory");
        }
        crib.interact(player, hand, Vec3.ZERO);
        boolean carried = inventory.contains(expected);
        boolean retained = net.minecraft.world.item.ItemStack.matches(expected, crib.getBabyItem());
        helper.assertTrue(full ? retained && !carried : carried && crib.getBabyItem().isEmpty(),
                "Baby after pickup: full=" + full + ", in inventory=" + carried + ", in crib=" + retained);
        helper.assertTrue(player.fullMessages == (full ? 1 : 0),
                "Only a failed pickup should show the inventory-full action bar");
        if (full) {
            inventory.setItem(0, net.minecraft.world.item.ItemStack.EMPTY);
            crib.interact(player, hand, Vec3.ZERO);
            helper.assertTrue(net.minecraft.world.item.ItemStack.matches(expected, inventory.getItem(0))
                            && crib.getBabyItem().isEmpty(),
                    "Pickup retry should transfer the original baby and empty the crib");
            helper.assertTrue(player.fullMessages == 1, "Successful retry repeated the inventory-full message");
        }
        helper.succeed();
    }

    private static final class CribTestPlayer extends FakePlayer {
        private int fullMessages;

        private CribTestPlayer(GameTestHelper helper) {
            super(helper.getLevel(), new GameProfile(UUID.randomUUID(), "McaCribTest"));
        }

        @Override
        public void sendOverlayMessage(Component message) {
            if (message.getContents() instanceof TranslatableContents text
                    && text.getKey().equals("interaction.crib.inventory_full")) {
                fullMessages++;
            }
        }
    }
}
