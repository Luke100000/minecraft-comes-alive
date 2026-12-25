package net.conczin.mca.server.command;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class ChatAICommandGameTests {
    private ChatAICommandGameTests() {
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void chatAIIsHiddenFromPlayersWhoCannotUseIt(GameTestHelper helper) {
        var chatAI = helper.getLevel().getServer().getCommands().getDispatcher().getRoot().getChild("mca").getChild("chatAI");
        CommandSourceStack player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "guest")) {}
                .createCommandSourceStack();
        Config config = Config.getInstance();
        int contextLevel = config.villagerChatAIContextPermissionLevel;
        try {
            config.villagerChatAIContextPermissionLevel = 3;
            helper.assertTrue(!chatAI.canUse(player.withPermission(0)), "a regular player can see chatAI");
            helper.assertTrue(chatAI.canUse(player.withPermission(2)), "an operator cannot see chatAI");

            config.villagerChatAIContextPermissionLevel = 0;
            helper.assertTrue(chatAI.canUse(player.withPermission(0)), "a context editor cannot see chatAI");
            helper.assertTrue(chatAI.getChild("context").canUse(player.withPermission(0)), "a context editor cannot open the context");
            helper.assertTrue(!chatAI.getChild("disable").canUse(player.withPermission(0)), "a context editor can disable ChatAI");
        } finally {
            config.villagerChatAIContextPermissionLevel = contextLevel;
        }
        helper.succeed();
    }
}
