package net.conczin.mca.server.command;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.Config;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.conczin.mca.neoforge.gametest.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.conczin.mca.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class ChatAICommandGameTests {
    private ChatAICommandGameTests() {
    }

    @GameTest(templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void chatAIIsHiddenFromPlayersWhoCannotUseIt(GameTestHelper helper) {
        var chatAI = helper.getLevel().getServer().getCommands().getDispatcher().getRoot().getChild("mca").getChild("chatAI");
        CommandSourceStack player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "guest")) {
            @Override
            public PermissionSet permissions() {
                return LevelBasedPermissionSet.ALL;
            }
        }
                .createCommandSourceStack();
        Config config = Config.getInstance();
        int contextLevel = config.villagerChatAIContextPermissionLevel;
        try {
            config.villagerChatAIContextPermissionLevel = 3;
            helper.assertTrue(!chatAI.canUse(player.withPermission(LevelBasedPermissionSet.ALL)), "a regular player can see chatAI");
            helper.assertTrue(chatAI.canUse(player.withPermission(LevelBasedPermissionSet.GAMEMASTER)), "an operator cannot see chatAI");

            config.villagerChatAIContextPermissionLevel = 0;
            helper.assertTrue(chatAI.canUse(player.withPermission(LevelBasedPermissionSet.ALL)), "a context editor cannot see chatAI");
            helper.assertTrue(chatAI.getChild("context").canUse(player.withPermission(LevelBasedPermissionSet.ALL)), "a context editor cannot open the context");
            helper.assertTrue(!chatAI.getChild("disable").canUse(player.withPermission(LevelBasedPermissionSet.ALL)), "a context editor can disable ChatAI");
        } finally {
            config.villagerChatAIContextPermissionLevel = contextLevel;
        }
        helper.succeed();
    }
}
