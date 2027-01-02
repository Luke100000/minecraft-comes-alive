package net.conczin.mca.network;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerFactory;
import net.conczin.mca.network.c2s.InteractionDialogueMessage;
import net.conczin.mca.resources.Dialogues;
import net.conczin.mca.resources.data.dialogue.Actions;
import net.minecraft.core.BlockPos;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class DialogueAnswerGameTests {
    private DialogueAnswerGameTests() {
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void onlyAskedQuestionsCanBeAnsweredOnce(GameTestHelper helper) {
        var player = player(helper);
        var villager = villager(helper);
        try {
            answer(villager, player, "greet", "short");
            helper.assertTrue(hearts(villager, player) == 0, "answered a question the villager never asked");

            villager.getInteractions().askQuestion(player, Dialogues.getInstance().getQuestion("greet"));
            answer(villager, player(helper), "greet", "short");
            helper.assertTrue(villager.getInteractions().isQuestionPending(player, "greet"), "another player answered the question");

            answer(villager, player, "greet", "short");
            int hearts = hearts(villager, player);
            helper.assertTrue(hearts != 0, "the asked question could not be answered");
            helper.assertTrue(villager.getInteractions().isQuestionPending(player, "main"), "the follow-up question was not asked");

            answer(villager, player, "greet", "short");
            helper.assertTrue(hearts(villager, player) == hearts, "the same question was answered twice");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void unavailableAnswerKeepsTheQuestionOpen(GameTestHelper helper) {
        var player = player(helper);
        var villager = villager(helper);
        try {
            villager.getInteractions().askQuestion(player, Dialogues.getInstance().getQuestion("main"));
            answer(villager, player, "main", "divorceInitiate");
            helper.assertTrue(villager.getInteractions().isQuestionPending(player, "main"), "an unavailable answer ended the conversation");
            answer(villager, player, "main", "chat");
            helper.assertTrue(!villager.getInteractions().isQuestionPending(player, "main"), "an available answer was rejected");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void dialogueActionRunsCommandAsVillager(GameTestHelper helper) {
        var villager = villager(helper);
        try {
            Actions.fromJson(JsonParser.parseString("{\"command_entry\": \"/tag @s add mca_dialogue_command\"}").getAsJsonObject())
                    .trigger(villager, player(helper));
            helper.assertTrue(villager.entityTags().contains("mca_dialogue_command"), "the command did not run as the villager");
        } finally {
            villager.discard();
        }
        helper.succeed();
    }

    private static void answer(VillagerEntityMCA villager, ServerPlayer player, String question, String answer) {
        new InteractionDialogueMessage(villager.getUUID(), question, answer).handleServer(player);
    }

    private static int hearts(VillagerEntityMCA villager, ServerPlayer player) {
        return villager.getVillagerBrain().getMemoriesForPlayer(player).getHearts();
    }

    private static ServerPlayer player(GameTestHelper helper) {
        return new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "talker")) {};
    }

    private static VillagerEntityMCA villager(GameTestHelper helper) {
        return VillagerFactory.newVillager(helper.getLevel()).withAge(0)
                .withPosition(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 2, 1)))).spawn(EntitySpawnReason.STRUCTURE);
    }
}
