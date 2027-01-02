package net.conczin.mca.server;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.resources.Dialogues;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class PlayerMarriageGameTests {
    private PlayerMarriageGameTests() {}

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void staleProposalCannotReplaceProposersNewMarriage(GameTestHelper helper) {
        checkConflictingMarriages(helper, true);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void staleProposalCannotReplaceRecipientsNewMarriage(GameTestHelper helper) {
        checkConflictingMarriages(helper, false);
    }

    private static void checkConflictingMarriages(GameTestHelper helper, boolean sharedProposer) {
        boolean allowed = Config.getInstance().allowPlayerMarriage;
        var manager = ServerInteractionManager.getInstance();
        var proposer = player(helper, "proposer");
        var recipient = player(helper, "recipient");
        var third = player(helper, "third");
        ServerPlayer otherProposer = sharedProposer ? proposer : third;
        ServerPlayer otherRecipient = sharedProposer ? third : recipient;
        try {
            Config.getInstance().allowPlayerMarriage = true;
            manager.sendProposal(proposer, recipient);
            manager.sendProposal(otherProposer, otherRecipient);
            manager.acceptProposal(recipient, proposer);
            helper.assertTrue(partnerIs(proposer, recipient) && partnerIs(recipient, proposer),
                    "a valid proposal must marry both players");
            manager.acceptProposal(otherRecipient, otherProposer);
            helper.assertTrue(partnerIs(proposer, recipient) && partnerIs(recipient, proposer)
                            && !PlayerSaveData.get(third).isMarried(),
                    "accepting a stale proposal must not dissolve or replace either player's existing marriage");
        } finally {
            Config.getInstance().allowPlayerMarriage = allowed;
            manager.rejectProposal(otherRecipient, otherProposer);
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void spousesAndChildrenDoNotTreatThePlayerAsAStranger(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = player(helper, "parent");
        var tree = FamilyTree.get(level);
        var stranger = villager(helper, 0);
        var spouse = villager(helper, 0);
        spouse.getRelationships().marry(player);
        var child = villager(helper, -AgeState.getStageDuration() * 3 / 2);
        tree.getOrCreate(child).setFather(tree.getOrCreate(player));
        try {
            helper.assertTrue(introducesItself(stranger, player), "an unknown villager must still introduce itself");
            helper.assertTrue(!introducesItself(spouse, player), "a spouse greeted the player like a stranger");
            helper.assertTrue(!introducesItself(child, player), "a child greeted its parent like a stranger");
        } finally {
            stranger.discard();
            spouse.discard();
            child.discard();
        }
        helper.succeed();
    }

    private static VillagerEntityMCA villager(GameTestHelper helper, int age) {
        return VillagerFactory.newVillager(helper.getLevel()).withAge(age)
                .withPosition(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 2, 1)))).spawn(EntitySpawnReason.STRUCTURE);
    }

    /** Only the first meeting leaves the "seen" memory behind. */
    private static boolean introducesItself(VillagerEntityMCA villager, ServerPlayer player) {
        for (int i = 0; i < 100; i++) {
            Dialogues.getInstance().selectAnswer(villager, player, "root", Dialogues.getInstance().getQuestion("root").getRandomAnswer().getName());
        }
        return villager.getLongTermMemory().hasMemory("seen." + player.getUUID());
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void disablingPlayerMarriageInvalidatesPendingAcceptance(GameTestHelper helper) {
        boolean allowed = Config.getInstance().allowPlayerMarriage;
        var manager = ServerInteractionManager.getInstance();
        var first = player(helper, "proposer");
        var second = player(helper, "recipient");
        try {
            Config.getInstance().allowPlayerMarriage = true;
            manager.sendProposal(first, second);
            Config.getInstance().allowPlayerMarriage = false;
            manager.acceptProposal(second, first);
            helper.assertTrue(!PlayerSaveData.get(first).isMarried() && !PlayerSaveData.get(second).isMarried(),
                    "disabled player marriage must not accept an outstanding proposal");
        } finally {
            Config.getInstance().allowPlayerMarriage = allowed;
            manager.rejectProposal(second, first);
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fullSurvivalRequesterGetsNoFalseBabySuccess(GameTestHelper helper) {
        checkFullInventory(helper, false);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void fullCreativeRequesterGetsNoFalseBabySuccess(GameTestHelper helper) {
        checkFullInventory(helper, true);
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void oldProcreationRequestDoesNotTransferToANewMarriage(GameTestHelper helper) {
        var requester = player(helper, "requester");
        var first = player(helper, "first");
        var second = player(helper, "second");
        var level = helper.getLevel();
        var manager = ServerInteractionManager.getInstance();
        try {
            for (var player : List.of(requester, first, second)) level.addNewPlayer(player);
            PlayerSaveData.get(requester).marry(first);
            PlayerSaveData.get(first).marry(requester);
            manager.procreate(requester);
            manager.endMarriage(requester);
            PlayerSaveData.get(requester).marry(second);
            PlayerSaveData.get(second).marry(requester);
            manager.procreate(second);
            helper.assertTrue(requester.getInventory().isEmpty() && second.getInventory().isEmpty(),
                    "old pending request delivered a baby in a different marriage");
            manager.procreate(requester);
            helper.assertTrue(second.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> stack.getItem() instanceof BabyItem),
                    "a fresh request and reciprocal acceptance in the new marriage must still work");
        } finally {
            for (var player : List.of(requester, first, second)) level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void eachProcreationRequestDeliversOnlyOneBaby(GameTestHelper helper) {
        var requester = player(helper, "one-request");
        var accepter = player(helper, "one-acceptance");
        var level = helper.getLevel();
        var manager = ServerInteractionManager.getInstance();
        level.addNewPlayer(requester);
        level.addNewPlayer(accepter);
        try {
            PlayerSaveData.get(requester).marry(accepter);
            PlayerSaveData.get(accepter).marry(requester);
            manager.procreate(requester);
            manager.procreate(accepter);
            helper.assertTrue(countBabies(requester) == 1, "the first consent must deliver a baby");
            manager.procreate(accepter);
            helper.assertTrue(countBabies(requester) == 1 && countBabies(accepter) == 0,
                    "a repeat acceptance must not reuse the original request");
            manager.procreate(requester);
            helper.assertTrue(countBabies(requester) == 1 && countBabies(accepter) == 1,
                    "both players opting in again should still deliver to the new requester");
        } finally {
            level.removePlayerImmediately(requester, Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(accepter, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    private static int countBabies(ServerPlayer player) {
        return player.getInventory().getNonEquipmentItems().stream()
                .filter(stack -> stack.getItem() instanceof BabyItem)
                .mapToInt(ItemStack::getCount).sum();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void divorceClearsOfflineReciprocalPartner(GameTestHelper helper) {
        var first = player(helper, "divorce-online");
        var absent = player(helper, "divorce-offline");
        var firstData = PlayerSaveData.get(first);
        var absentData = PlayerSaveData.get(absent);
        firstData.marry(absent);
        absentData.marry(first);
        helper.assertTrue(firstData.getPartner().isEmpty() && partnerIs(absent, first),
                "offline partner must be known to the family tree, not the live entity lookup");
        ServerInteractionManager.getInstance().endMarriage(first);
        helper.assertTrue(firstData.getPartnerUUID().isEmpty() && absentData.getPartnerUUID().isEmpty()
                        && !firstData.isMarried() && !absentData.isMarried(),
                "both offline and online records must end a reciprocal divorce");
        helper.succeed();
    }

    private static void checkFullInventory(GameTestHelper helper, boolean creative) {
        var requester = new RecordingPlayer(helper, "requester");
        var accepter = new RecordingPlayer(helper, "accepter");
        var level = helper.getLevel();
        var manager = ServerInteractionManager.getInstance();
        level.addNewPlayer(requester);
        level.addNewPlayer(accepter);
        try {
            PlayerSaveData.get(requester).marry(accepter);
            PlayerSaveData.get(accepter).marry(requester);
            requester.getAbilities().instabuild = creative;
            for (int i = 0; i < requester.getInventory().getNonEquipmentItems().size(); i++) {
                requester.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE));
            }
            manager.procreate(requester);
            requester.messages.clear();
            accepter.messages.clear();
            manager.procreate(accepter);
            helper.assertTrue(!requester.messages.contains("server.procreationSuccessful")
                            && !accepter.messages.contains("server.procreationSuccessful"),
                    "full requester received no baby but one or both spouses were told it succeeded");
            helper.assertTrue(!requester.messages.isEmpty() && !accepter.messages.isEmpty(),
                    "both players should be told delivery failed");
            requester.getInventory().setItem(0, ItemStack.EMPTY);
            manager.procreate(accepter);
            helper.assertTrue(requester.getInventory().getItem(0).getItem() instanceof BabyItem
                            && requester.messages.contains("server.procreationSuccessful")
                            && accepter.messages.contains("server.procreationSuccessful"),
                    "making room before the original request expires must deliver the baby and notify both");
        } finally {
            level.removePlayerImmediately(requester, Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(accepter, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    private static final class RecordingPlayer extends FakePlayer {
        private final List<String> messages = new ArrayList<>();

        RecordingPlayer(GameTestHelper helper, String name) {
            super(helper.getLevel(), new GameProfile(UUID.randomUUID(), name));
        }

        @Override
        public void sendSystemMessage(Component component) {
            if (component.getContents() instanceof TranslatableContents text) messages.add(text.getKey());
        }
    }

    private static boolean partnerIs(ServerPlayer player, ServerPlayer spouse) {
        return PlayerSaveData.get(player).getPartnerUUID().filter(spouse.getUUID()::equals).isPresent();
    }

    private static ServerPlayer player(GameTestHelper helper, String name) {
        return new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), name)) {};
    }
}
