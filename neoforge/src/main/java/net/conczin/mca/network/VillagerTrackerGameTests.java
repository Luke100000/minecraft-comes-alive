package net.conczin.mca.network;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.network.c2s.SetTargetMessage;
import net.conczin.mca.registry.DataComponentsMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.VillagerTrackerManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class VillagerTrackerGameTests {
    private VillagerTrackerGameTests() {
    }

    @GameTest(batch = "mca_villager_tracker", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void retargetingTrackerClearsOldBearingUntilNewPositionIsKnown(GameTestHelper h) {
        var world = h.getLevel();
        var player = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "tracker-reselection"));
        var stack = new ItemStack(ItemsMCA.VILLAGER_TRACKER);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var firstPos = h.absolutePos(new BlockPos(2, 2, 2));
        var secondPos = firstPos.east(5);
        var first = VillagerFactory.newVillager(world).withPosition(Vec3.atBottomCenterOf(firstPos)).withName("First").build();
        var second = VillagerFactory.newVillager(world).withPosition(Vec3.atBottomCenterOf(secondPos)).withName("Second").build();
        var tree = FamilyTree.get(world);
        tree.getOrCreate(first);
        tree.getOrCreate(second);
        var tracker = VillagerTrackerManager.get(world);
        var config = Config.getInstance();
        int previousInterval = config.trackVillagerPositionEveryNTicks;
        try {
            config.trackVillagerPositionEveryNTicks = 1;
            tracker.set(first);
            new SetTargetMessage("First", first.getUUID()).handleServer(player);
            ItemsMCA.VILLAGER_TRACKER.inventoryTick(stack, world, player, EquipmentSlot.MAINHAND);
            h.assertTrue(GlobalPos.of(world.dimension(), firstPos).equals(stack.get(DataComponentsMCA.TRACKER_POS)),
                    "fixture: inventory refresh did not resolve the first tracked person");
            h.assertTrue(tracker.get(second.getUUID()) == null, "fixture: the other known person already has a position");

            new SetTargetMessage("Second", second.getUUID()).handleServer(player);
            h.assertTrue(second.getUUID().equals(stack.get(DataComponentsMCA.TRACKER_UUID))
                            && stack.get(DataComponentsMCA.TRACKER_POS) == null,
                    "the tracker labeled Second still carries First's bearing");

            tracker.set(second);
            new SetTargetMessage("Second", second.getUUID()).handleServer(player);
            h.assertTrue(GlobalPos.of(world.dimension(), secondPos).equals(stack.get(DataComponentsMCA.TRACKER_POS)),
                    "retargeting a now-tracked villager did not publish their own position");
        } finally {
            config.trackVillagerPositionEveryNTicks = previousInterval;
            tracker.remove(first.getUUID());
            tracker.remove(second.getUUID());
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        h.succeed();
    }
}
