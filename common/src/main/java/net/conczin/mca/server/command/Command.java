package net.conczin.mca.server.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.ChatAI;
import net.conczin.mca.entity.ai.chatAI.ChatAIContext;
import net.conczin.mca.entity.ai.chatAI.OpenAIChatAI;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.s2c.ChatAIContextResponse;
import net.conczin.mca.network.s2c.OpenGuiRequest;
import net.conczin.mca.server.ServerInteractionManager;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.server.world.data.ChatAIResourceData;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

public class Command {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(MCA.MOD_ID)
                .then(register("propose").then(Commands.argument("target", EntityArgument.player()).executes(Command::propose)))
                .then(register("accept").then(Commands.argument("target", EntityArgument.player()).executes(Command::accept)))
                .then(register("proposals", Command::displayProposal))
                .then(register("procreate", Command::procreate))
                .then(register("separate", Command::separate))
                .then(register("reject").then(Commands.argument("target", EntityArgument.player()).executes(Command::reject)))
                .then(register("editor", Command::editor))
                .then(register("destiny", Command::destiny))
                .then(register("mail", Command::mail))
                .then(register("verify").then(Commands.argument("email", StringArgumentType.greedyString()).executes(Command::verify)))
                .then(register("chatAI")
                        .executes(Command::chatAIHelp)
                        .then(Commands.literal("context")
                                .requires(ChatAIContext::canEdit)
                                .executes(Command::openChatAIContext))
                        .then(Commands.literal("disable")
                                .requires(source -> MCA.platformHelper.allowsConfigCommands() && hasChatAIAdminPermission(source))
                                .executes(Command::disableChatAI))
                        .then(Commands.literal("default")
                                .requires(source -> MCA.platformHelper.allowsConfigCommands() && hasChatAIAdminPermission(source))
                                .executes(c -> Command.enableChatAI(c, "default", Config.COMMON.villagerChatAIEndpoint.getDefault(), "")))
                        .then(Commands.literal("player2")
                                .requires(source -> MCA.platformHelper.allowsConfigCommands() && hasChatAIAdminPermission(source))
                                .executes(Command::setupPlayer2))
                        .then(register("inworldAI")
                                .requires(Command::hasChatAIAdminPermission)
                                .then(register("keys")
                                        .requires(source -> MCA.platformHelper.allowsConfigCommands())
                                        .then(Commands.argument("api_key", StringArgumentType.string())
                                                .executes(Command::inworldAIKey)))
                                .then(register("addCharacter")
                                        .then(Commands.argument("villager_name", StringArgumentType.string())
                                                .then(Commands.argument("character_endpoint", StringArgumentType.string())
                                                        .executes(c -> Command.inworldAICharacter(c, c.getArgument("villager_name", String.class), c.getArgument("character_endpoint", String.class)))
                                                )
                                        )
                                )
                        )
                        .then(Commands.argument("model", StringArgumentType.string())
                                .requires(source -> MCA.platformHelper.allowsConfigCommands() && hasChatAIAdminPermission(source))
                                .executes(c -> Command.enableChatAI(c, c.getArgument("model", String.class), Config.COMMON.villagerChatAIEndpoint.getDefault(), ""))
                                .then(Commands.argument("endpoint", StringArgumentType.string())
                                        .executes(c -> Command.enableChatAI(c, c.getArgument("model", String.class), c.getArgument("endpoint", String.class), ""))
                                        .then(Commands.argument("token", StringArgumentType.string())
                                                .executes(c -> Command.enableChatAI(c, c.getArgument("model", String.class), c.getArgument("endpoint", String.class), c.getArgument("token", String.class)))))))
                .then(register("tts")
                        .requires(p -> MCA.platformHelper.allowsConfigCommands() && mayEditHostPreferences(p))
                        .then(Commands.literal("default").executes(ctx -> ttsEnable(ctx, "default")))
                        .then(Commands.literal("elevenlabs").executes(ctx -> ttsEnable(ctx, "elevenlabs")))
                        .then(Commands.literal("realtime").executes(ctx -> ttsEnable(ctx, "realtime")))
                        .then(Commands.literal("disable").executes(Command::ttsDisable))
                )
        );
    }

    private static boolean hasChatAIAdminPermission(CommandSourceStack source) {
        return ChatAIConfigRole.mayEditServer(isHost(source), source.hasPermission(2));
    }

    private static boolean mayEditHostPreferences(CommandSourceStack source) {
        return ChatAIConfigRole.mayEditHostPreferences(source.getServer().isSingleplayer(), isHost(source));
    }

    private static boolean isHost(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player != null && source.getServer().isSingleplayerOwner(player.getGameProfile());
    }

    private static int openChatAIContext(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<VillagerEntityMCA> villager = ChatAI.findClosestVillager(player);
        Optional<Village> village = villager.flatMap(Village::findNearest);
        if (village.isEmpty()) {
            village = VillageManager.get(player.serverLevel()).findNearestVillage(player);
        }
        var response = new ChatAIContextResponse(
                player.serverLevel().dimension(),
                villager.isPresent(),
                villager.map(VillagerEntityMCA::getUUID).orElse(Util.NIL_UUID),
                villager.map(v -> v.getName().getString()).orElse(""),
                villager.map(VillagerEntityMCA::getChatAIPrompt).orElse(""),
                villager.map(v -> v.getNickname(player.getUUID())).orElse(""),
                player.getName().getString(),
                PlayerSaveData.get(player).getChatAIPrompt(),
                village.isPresent(),
                village.map(Village::getId).orElse(-1),
                village.map(Village::getName).orElse(""),
                village.map(Village::getChatAIPrompt).orElse(""),
                Config.COMMON.villagerChatAISystemPrompt.get());
        Network.sendToPlayer(response.forWorldEditing(MCA.platformHelper.allowsConfigCommands(),
                Network.canSendToPlayer(player, ChatAIContextResponse.EditableWorld.TYPE)), player);
        return 1;
    }

    private static int chatAIHelp(CommandContext<CommandSourceStack> ctx) {
        if (!MCA.platformHelper.allowsConfigCommands()) {
            sendMessage(ctx, Component.literal("Edit MCA TOML configuration files and restart to apply changes.").withStyle(ChatFormatting.YELLOW));
            return 0;
        }
        if (!hasChatAIAdminPermission(ctx.getSource())) {
            sendMessage(ctx, Component.translatable("command.no_permission").withStyle(ChatFormatting.RED));
            return 0;
        }
        return enableChatAI(ctx,
                Config.SERVER.villagerChatAIModel.getDefault(),
                Config.COMMON.villagerChatAIEndpoint.getDefault(),
                Config.COMMON.villagerChatAIToken.getDefault());
    }

    private static int inworldAIKey(CommandContext<CommandSourceStack> ctx) {
        if (!Config.saveCommon(() -> Config.COMMON.inworldAIToken.setSaved(ctx.getArgument("api_key", String.class)))) {
            return serverConfigSaveFailed(ctx);
        }
        return 1;
    }

    private static int inworldAICharacter(CommandContext<CommandSourceStack> ctx, String name, String endpoint) {
        ServerPlayer player = ctx.getSource().getPlayer();
        Optional<VillagerEntityMCA> optionalVillager = ChatAI.findVillagerInArea(player, name);
        if (optionalVillager.isEmpty()) return 0;
        if (!ChatAIResourceData.get(player.serverLevel()).putResourceName(optionalVillager.get().getUUID(), endpoint)) {
            ctx.getSource().sendFailure(Component.translatable("command.chat_ai.mappings_unreadable"));
            return 0;
        }
        return 1;
    }

    private static int enableChatAI(CommandContext<CommandSourceStack> ctx, String model, String endpoint, String token) {
        if (!Config.saveProvider(ctx.getSource().getServer(), false, () -> {
            Config.COMMON.villagerChatAIEndpoint.setSaved(endpoint);
            Config.COMMON.villagerChatAIToken.setSaved(token);
            Config.SERVER.enableVillagerChatAI.setSaved(true);
            Config.SERVER.villagerChatAIModel.setSaved(model);
        })) return serverConfigSaveFailed(ctx);

        if (model.equals("default")) {
            sendMessage(ctx, Component.translatable("mca.ai_help").withStyle(s -> s
                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, "https://github.com/Luke100000/minecraft-comes-alive/wiki/GPT3-based-conversations"))
            ));
        } else {
            sendMessage(ctx, "command.chat_ai.enabled");
        }
        return 0;
    }

    private static int disableChatAI(CommandContext<CommandSourceStack> c) {
        if (!Config.saveServer(c.getSource().getServer(), () -> Config.SERVER.enableVillagerChatAI.setSaved(false))) {
            return serverConfigSaveFailed(c);
        }
        sendMessage(c, "command.chat_ai.disabled");
        return 0;
    }

    private static int setupPlayer2(CommandContext<CommandSourceStack> ctx) {
        boolean hostPreferences = mayEditHostPreferences(ctx.getSource());
        if (!Config.saveProvider(ctx.getSource().getServer(), hostPreferences, () -> {
            Config.COMMON.villagerChatAIEndpoint.setSaved("http://127.0.0.1:4315/v1/chat/completions");
            Config.COMMON.villagerChatAIToken.setSaved("");
            if (hostPreferences) {
                Config.CLIENT.enableOnlineTTS.setSaved(true);
                Config.CLIENT.onlineTTSModel.setSaved("player2");
            }
            Config.SERVER.enableVillagerChatAI.setSaved(true);
            Config.SERVER.villagerChatAIModel.setSaved("player2");
            Config.SERVER.villagerChatAIUseTools.setSaved(true);
        })) return serverConfigSaveFailed(ctx);

        sendMessage(ctx, Component.translatable("command.chat_ai.player2").withStyle(s -> s
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, "https://player2.game/"))));
        return 0;
    }

    private static int serverConfigSaveFailed(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendFailure(Component.translatableWithFallback(
                "mca.configuration.server_save_failed", "Could not save MCA server settings."));
        return 0;
    }

    private static int ttsEnable(CommandContext<CommandSourceStack> ctx, String model) {
        if (!Config.saveClient(() -> {
            Config.CLIENT.enableOnlineTTS.setSaved(true);
            Config.CLIENT.onlineTTSModel.setSaved(model);
        })) return clientConfigSaveFailed(ctx);
        sendMessage(ctx, Component.translatable("command.tts.enabled." + model));
        return 0;
    }

    private static int ttsDisable(CommandContext<CommandSourceStack> ctx) {
        if (!Config.saveClient(() -> Config.CLIENT.enableOnlineTTS.setSaved(false))) {
            return clientConfigSaveFailed(ctx);
        }
        return 0;
    }

    private static int clientConfigSaveFailed(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendFailure(Component.translatableWithFallback(
                "mca.configuration.client_save_failed", "Could not save MCA client settings."));
        return 0;
    }

    private static int editor(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            return 1;
        }
        if (ctx.getSource().hasPermission(2) || Config.SERVER.allowFullPlayerEditor.get()) {
            Network.sendToPlayer(new OpenGuiRequest(OpenGuiRequest.Type.VILLAGER_EDITOR, player), player);
            return 0;
        } else if (Config.SERVER.allowLimitedPlayerEditor.get()) {
            Network.sendToPlayer(new OpenGuiRequest(OpenGuiRequest.Type.LIMITED_VILLAGER_EDITOR, player), player);
            return 0;
        } else {
            sendMessage(ctx, Component.translatable("command.no_permission").withStyle(ChatFormatting.RED));
            return 1;
        }
    }

    private static int destiny(CommandContext<CommandSourceStack> ctx) {
        if (ctx.getSource().hasPermission(2) || Config.SERVER.allowDestinyCommandOnce.get()) {
            ServerPlayer player = ctx.getSource().getPlayer();
            if (player != null && !PlayerSaveData.get(player).isEntityDataSet() || Config.SERVER.allowDestinyCommandMoreThanOnce.get()) {
                ServerInteractionManager.launchDestiny(player);
                return 0;
            } else {
                sendMessage(ctx, Component.translatable("command.only_one_destiny").withStyle(ChatFormatting.RED));
                return 1;
            }
        } else {
            sendMessage(ctx, Component.translatable("command.no_permission").withStyle(ChatFormatting.RED));
            return 1;
        }
    }

    private static int mail(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            return 1;
        }
        PlayerSaveData data = PlayerSaveData.get(player);
        if (data.hasMail()) {
            while (data.hasMail()) {
                player.getInventory().placeItemBackInInventory(data.getMail());
            }
        } else {
            sendMessage(ctx, "command.no_mail");
        }
        return 0;
    }

    private static int verify(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            return 0;
        }

        MinecraftServer server = player.getServer();
        if (server == null) {
            return 0;
        }

        // Capture all Minecraft-owned state before leaving the server thread. The worker does
        // only blocking HTTP I/O; applying the result returns to the server executor.
        Map<String, String> params = new HashMap<>();
        params.put("email", StringArgumentType.getString(ctx, "email"));
        params.put("player", player.getName().getString());
        String encodedURL = params.keySet().stream()
                .map(key -> key + "=" + URLEncoder.encode(params.get(key), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&", Config.COMMON.villagerChatAIEndpoint.get().replace("v1/mca/chat", "v1/mca/verify") + "?", ""));

        CompletableFuture
                .supplyAsync(() -> OpenAIChatAI.verify(encodedURL), Util.ioPool())
                .thenAcceptAsync(request -> {
                    if (player.isRemoved() || MCA.getServer().orElse(null) != server) {
                        return;
                    }
                    if (request.equals("success")) {
                        player.sendSystemMessage(Component.translatable("command.verify.success").withStyle(ChatFormatting.GREEN));
                    } else if (request.equals("failed")) {
                        player.sendSystemMessage(Component.translatable("command.verify.failed").withStyle(ChatFormatting.RED));
                    } else {
                        player.sendSystemMessage(Component.translatable("command.verify.crashed").withStyle(ChatFormatting.RED));
                    }
                }, server);
        return 0;
    }

    private static int propose(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        ServerInteractionManager.getInstance().sendProposal(ctx.getSource().getPlayer(), target);

        return 0;
    }

    private static int accept(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        ServerInteractionManager.getInstance().acceptProposal(ctx.getSource().getPlayer(), target);
        return 0;
    }

    private static int displayProposal(CommandContext<CommandSourceStack> ctx) {
        ServerInteractionManager.getInstance().listProposals(ctx.getSource().getPlayer());

        return 0;
    }

    private static int procreate(CommandContext<CommandSourceStack> ctx) {
        ServerInteractionManager.getInstance().procreate(ctx.getSource().getPlayer());
        return 0;
    }

    private static int separate(CommandContext<CommandSourceStack> ctx) {
        ServerInteractionManager.getInstance().endMarriage(ctx.getSource().getPlayer());
        return 0;
    }

    private static int reject(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        ServerInteractionManager.getInstance().rejectProposal(ctx.getSource().getPlayer(), target);
        return 0;
    }


    private static ArgumentBuilder<CommandSourceStack, ?> register(String name, com.mojang.brigadier.Command<CommandSourceStack> cmd) {
        return Commands.literal(name).requires(cs -> cs.hasPermission(0)).executes(cmd);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> register(String name) {
        return Commands.literal(name).requires(cs -> cs.hasPermission(0));
    }

    private static void sendMessage(CommandContext<CommandSourceStack> ctx, String message) {
        sendMessage(ctx, Component.translatable(message));
    }

    private static void sendMessage(CommandContext<CommandSourceStack> ctx, Component message) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player != null) {
            player.sendSystemMessage(message);
        }
    }
}
