package net.conczin.mca.server.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.registry.DataComponentsMCA;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.server.SpawnQueue;
import net.conczin.mca.server.world.data.*;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import java.util.*;
import java.util.stream.Stream;

import static net.minecraft.ChatFormatting.*;

public class AdminCommand {
    // Commands run on the server thread. Snapshots belong to this exact level in this session.
    private static final Map<ServerLevel, List<CompoundTag>> storedVillagers = new WeakHashMap<>();

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mca-admin")
                .then(register("help", AdminCommand::displayHelp))
                .then(register("diagnose", AdminCommand::diagnoseBuilding)
                        .then(Commands.argument("verbose", BoolArgumentType.bool())
                                .executes(AdminCommand::diagnoseBuildingVerbose)))
                .then(register("clearLoadedVillagers", AdminCommand::clearLoadedVillagers))
                .then(register("restoreClearedVillagers", AdminCommand::restoreClearedVillagers))
                .then(register("forceBuildingType").then(Commands.argument("type", StringArgumentType.string()).executes(AdminCommand::forceBuildingType)).executes(AdminCommand::clearForcedBuildingType))
                .then(register("forceFullHearts", AdminCommand::forceFullHearts))
                .then(register("forceBabyGrowth", AdminCommand::forceBabyGrowth))
                .then(register("forceChildGrowth", AdminCommand::forceChildGrowth))
                .then(register("incrementHearts", AdminCommand::incrementHearts))
                .then(register("decrementHearts", AdminCommand::decrementHearts))
                .then(register("resetPlayerData", AdminCommand::resetPlayerData))
                .then(register("resetMarriage", AdminCommand::resetMarriage))
                .then(register("listVillages", AdminCommand::listVillages))
                .then(register("assumeNameDead").then(Commands.argument("name", StringArgumentType.string()).executes(AdminCommand::assumeNameDead)))
                .then(register("assumeUuidDead").then(Commands.argument("uuid", UuidArgument.uuid()).executes(AdminCommand::assumeUuidDead)))
                .then(register("removeVillageWithId").then(Commands.argument("id", IntegerArgumentType.integer()).executes(AdminCommand::removeVillageWithId)))
                .then(register("convertVanillaVillagers").then(Commands.argument("radius", IntegerArgumentType.integer()).executes(AdminCommand::convertVanillaVillagers)))
                .then(register("removeVillage").then(Commands.argument("name", StringArgumentType.string()).executes(AdminCommand::removeVillage)))
                .then(register("buildingProcessingRate").then(Commands.argument("cooldown", IntegerArgumentType.integer(1)).executes(AdminCommand::buildingProcessingRate)))
                .then(register("overrideVillageRequirements")
                        .then(Commands.argument("target", EntityArgument.player())
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(AdminCommand::toggleOverrideVillageRequirements))))
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
        );
    }

    private static int listVillages(CommandContext<CommandSourceStack> ctx) {
        for (Village village : VillageManager.get(ctx.getSource().getLevel())) {
            final BlockPos pos = village.getBox().getCenter();
            success(String.format(Locale.ROOT, "%d: %s with %d buildings and %d/%d villager(s)",
                            village.getId(),
                            village.getName(),
                            village.getStructureCount(),
                            village.getPopulation(),
                            village.getMaxPopulation()
                    ), ctx,
                    new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip")),
                    new ClickEvent.SuggestCommand("/tp @s " + pos.getX() + " ~ " + pos.getZ()));
        }
        return 0;
    }

    private static int assumeNameDead(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        FamilyTree tree = FamilyTree.get(ctx.getSource().getLevel());
        List<FamilyTreeNode> collect = tree.getAllWithName(name).filter(n -> !n.isDeceased()).toList();
        if (collect.isEmpty()) {
            fail("Villager does not exist.", ctx);
        } else if (collect.size() == 1) {
            assumeDead(ctx, collect.getFirst());
            success("Villager has been marked as deceased", ctx);
        } else {
            fail("Villager not unique, use uuid!", ctx);
        }
        return 0;
    }

    private static int assumeUuidDead(CommandContext<CommandSourceStack> ctx) {
        UUID uuid = UuidArgument.getUuid(ctx, "uuid");
        FamilyTree tree = FamilyTree.get(ctx.getSource().getLevel());
        Optional<FamilyTreeNode> node = tree.getOrEmpty(uuid);
        if (node.isPresent()) {
            assumeDead(ctx, node.get());
            success("Villager has been marked as deceased", ctx);
        } else {
            fail("Villager does not exist.", ctx);
        }
        return 0;
    }

    private static void assumeDead(CommandContext<CommandSourceStack> ctx, FamilyTreeNode deceased) {
        deceased.setDeceased(true);
        deceased.endRelationshipOnDeath();
        for (Village village : VillageManager.get(ctx.getSource().getLevel())) {
            village.removeResident(deceased.id());
        }
    }

    private static int removeVillageWithId(CommandContext<CommandSourceStack> ctx) {
        int id = IntegerArgumentType.getInteger(ctx, "id");
        if (VillageManager.get(ctx.getSource().getLevel()).removeVillage(id)) {
            success("Village deleted.", ctx);
        } else {
            fail("Village with this ID does not exist.", ctx);
        }
        return 0;
    }

    private static int convertVanillaVillagers(CommandContext<CommandSourceStack> ctx) {
        int radius = IntegerArgumentType.getInteger(ctx, "radius");
        ServerLevel world = ctx.getSource().getLevel();
        world.getEntities(EntityType.VILLAGER, x -> true).stream().map(Villager.class::cast).forEach(v -> {
            if (radius > 0 && v.distanceToSqr(ctx.getSource().getPosition()) < (double) radius * radius) {
                SpawnQueue.getInstance().convert(v);
            }
        });
        return 0;
    }

    private static int setBuildingType(CommandContext<CommandSourceStack> ctx, String type) {
        Player player = ctx.getSource().getPlayer();
        if (player == null) return 0;

        VillageManager villages = VillageManager.get(ctx.getSource().getLevel());
        VillageManager.BuildingEditResult result = villages.forceRoomType(player.blockPosition(), type);
        if (result == VillageManager.BuildingEditResult.NO_BUILDING) {
            fail(Component.translatable("blueprint.noBuilding").getString(), ctx);
        } else if (result == VillageManager.BuildingEditResult.INVALID_TYPE) {
            fail(Component.translatable("blueprint.scan.invalid_type").getString(), ctx);
        }
        return 0;
    }

    private static int forceBuildingType(CommandContext<CommandSourceStack> ctx) {
        return setBuildingType(ctx, StringArgumentType.getString(ctx, "type"));
    }

    private static int clearForcedBuildingType(CommandContext<CommandSourceStack> ctx) {
        return setBuildingType(ctx, null);
    }

    private static int removeVillage(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        List<Village> collect = VillageManager.get(ctx.getSource().getLevel()).findVillages(v -> v.getName().equals(name)).toList();
        if (collect.isEmpty()) {
            fail("No village with this name exists.", ctx);
        } else if (collect.size() > 1) {
            fail("More than one village has that name. Run /mca-admin listVillages in this dimension to find the village ID, "
                    + "then use /mca-admin removeVillageWithId <id>.", ctx);
        } else if (VillageManager.get(ctx.getSource().getLevel()).removeVillage(collect.getFirst().getId())) {
            success("Village deleted.", ctx);
        } else {
            fail("Unknown error.", ctx);
        }
        return 0;
    }

    private static int buildingProcessingRate(CommandContext<CommandSourceStack> ctx) {
        int cooldown = IntegerArgumentType.getInteger(ctx, "cooldown");
        VillageManager.get(ctx.getSource().getLevel()).setBuildingCooldown(cooldown);
        return 0;
    }

    private static int diagnoseBuilding(CommandContext<CommandSourceStack> ctx) {
        return diagnoseBuilding(ctx, false);
    }

    private static int diagnoseBuildingVerbose(CommandContext<CommandSourceStack> ctx) {
        return diagnoseBuilding(ctx, BoolArgumentType.getBool(ctx, "verbose"));
    }

    private static int diagnoseBuilding(CommandContext<CommandSourceStack> ctx, boolean verbose) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            fail("This command must be run by a player standing at the position to diagnose.", ctx);
            return 0;
        }

        BuildingDiagnostics.Result result = BuildingDiagnostics.diagnose(
                ctx.getSource().getLevel(), player.blockPosition(), verbose);
        success("Building diagnose trace " + result.traceId() + ": " + result.position()
                + " -> " + result.uiAction() + " | " + result.verdict(), ctx);
        return 0;
    }

    private static int resetPlayerData(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        PlayerSaveData playerData = PlayerSaveData.get(player);
        playerData.reset();
        success("Player data reset.", ctx);
        return 0;
    }

    private static int resetMarriage(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        PlayerSaveData playerData = PlayerSaveData.get(player);
        playerData.endRelationShip(RelationshipState.SINGLE);
        success("Marriage reset.", ctx);
        return 0;
    }

    private static int decrementHearts(CommandContext<CommandSourceStack> ctx) {
        Player player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        getLoadedVillagers(ctx).forEach(v -> v.getVillagerBrain().getMemoriesForPlayer(player).modHearts(-10));
        return 0;
    }

    private static int incrementHearts(CommandContext<CommandSourceStack> ctx) {
        Player player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        getLoadedVillagers(ctx).forEach(v -> v.getVillagerBrain().getMemoriesForPlayer(player).modHearts(10));
        return 0;
    }

    private static int forceChildGrowth(CommandContext<CommandSourceStack> ctx) {
        getLoadedVillagers(ctx).forEach(v -> v.setAge(0));
        return 0;
    }

    private static int forceBabyGrowth(CommandContext<CommandSourceStack> ctx) {
        Player player = ctx.getSource().getPlayer();
        ItemStack heldStack;
        if (player != null) {
            heldStack = player.getMainHandItem();

            if (heldStack.getItem() instanceof BabyItem) {
                heldStack.set(DataComponentsMCA.BABY_AGE, Config.getInstance().babyItemGrowUpTime);
                success("Baby is old enough to place now.", ctx);
            } else {
                fail("Hold a baby first.", ctx);
            }
        }
        return 0;
    }

    private static int forceFullHearts(CommandContext<CommandSourceStack> ctx) {
        Player player = ctx.getSource().getPlayer();
        if (player != null) {
            getLoadedVillagers(ctx).forEach(v -> {
                v.getVillagerBrain().getMemoriesForPlayer(player).setHearts(1000);
            });
        }
        return 0;
    }

    private static int restoreClearedVillagers(CommandContext<CommandSourceStack> ctx) {
        ServerLevel level = ctx.getSource().getLevel();
        List<CompoundTag> batch = storedVillagers.get(level);
        if (batch == null || batch.isEmpty()) {
            fail("No cleared villagers to restore in this dimension.", ctx);
            return 0;
        }
        int total = batch.size();
        batch.removeIf(tag -> EntityType.create(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag), level, EntitySpawnReason.LOAD).filter(level::addFreshEntity).isPresent());
        if (batch.isEmpty()) {
            storedVillagers.remove(level);
            success("Restored " + total + " cleared villagers.", ctx);
        } else {
            fail("Restored " + (total - batch.size()) + " of " + total + "; remaining villagers are available to retry.", ctx);
        }
        return 0;
    }

    private static ArgumentBuilder<CommandSourceStack, ?> register(String name, Command<CommandSourceStack> cmd) {
        return Commands.literal(name).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(cmd);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> register(String name) {
        return Commands.literal(name).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
    }

    private static int clearLoadedVillagers(final CommandContext<CommandSourceStack> ctx) {
        ServerLevel level = ctx.getSource().getLevel();
        List<CompoundTag> batch = storedVillagers.computeIfAbsent(level, key -> new ArrayList<>());
        if (!batch.isEmpty()) {
            fail("Restore the previous batch in this dimension before clearing more villagers.", ctx);
            return 0;
        }
        getLoadedVillagers(ctx).forEach(v -> {
            TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, v.registryAccess());
            if (v.saveAsPassenger(output)) {
                batch.add(output.buildResult());
                v.discard();
            }
        });

        success("Removed loaded villagers.", ctx);
        return 0;
    }

    private static Stream<VillagerEntityMCA> getLoadedVillagers(final CommandContext<CommandSourceStack> ctx) {
        ServerLevel world = ctx.getSource().getLevel();
        return Stream.concat(world.getEntities(EntitiesMCA.FEMALE_VILLAGER, x -> true).stream(), world.getEntities(EntitiesMCA.MALE_VILLAGER, x -> true).stream());
    }

    private static void success(String message, CommandContext<CommandSourceStack> ctx, Object... events) {
        ctx.getSource().sendSuccess(() -> message(message, GREEN, events), true);
    }

    private static void fail(String message, CommandContext<CommandSourceStack> ctx, Object... events) {
        ctx.getSource().sendFailure(message(message, RED, events));
    }

    private static Component message(String message, ChatFormatting red, Object[] events) {
        MutableComponent data = Component.literal(message).withStyle(red);
        for (Object evt : events) {
            if (evt instanceof ClickEvent clickEvent) {
                data.withStyle((style -> style.withClickEvent(clickEvent)));
            }
            if (evt instanceof HoverEvent hoverEvent) {
                data.withStyle((style -> style.withHoverEvent(hoverEvent)));
            }
        }
        return data;
    }

    private static int displayHelp(CommandContext<CommandSourceStack> ctx) {
        Entity player = ctx.getSource().getEntity();
        if (player == null) {
            return 0;
        }

        sendMessage(player, DARK_RED + "--- " + GOLD + "OP COMMANDS" + DARK_RED + " ---");
        sendMessage(player, WHITE + " /mca-admin forceBuildingType id " + GOLD + " - Force a building's type. " + RED + "(Must be a valid building type)");
        sendMessage(player, WHITE + " /mca-admin forceFullHearts " + GOLD + " - Force all hearts on all villagers.");
        sendMessage(player, WHITE + " /mca-admin forceBabyGrowth " + GOLD + " - Force your baby to grow up.");
        sendMessage(player, WHITE + " /mca-admin forceChildGrowth " + GOLD + " - Force nearby children to grow.");
        sendMessage(player, WHITE + " /mca-admin clearLoadedVillagers " + GOLD + " - Clear all loaded villagers. " + RED + "(IRREVERSIBLE)");
        sendMessage(player, WHITE + " /mca-admin restoreClearedVillagers " + GOLD + " - Restores cleared villagers. ");
        sendMessage(player, WHITE + " /mca-admin diagnose " + GOLD + " - Log Structure/Floor/Room traversal diagnostics for your position.");

        sendMessage(player, WHITE + " /mca-admin listVillages " + GOLD + " - List villages and IDs in the current dimension.");
        sendMessage(player, WHITE + " /mca-admin removeVillageWithId <id> " + GOLD + " - Remove the village with this ID.");

        sendMessage(player, WHITE + " /mca-admin convertVanillaVillagers radius" + GOLD + " - Convert vanilla villagers in the given radius");

        sendMessage(player, WHITE + " /mca-admin incrementHearts " + GOLD + " - Increase hearts by 10.");
        sendMessage(player, WHITE + " /mca-admin decrementHearts " + GOLD + " - Decrease hearts by 10.");
        sendMessage(player, WHITE + " /mca-admin resetPlayerData " + GOLD + " - Resets genetics.");
        sendMessage(player, WHITE + " /mca-admin resetMarriage " + GOLD + " - Resets your marriage.");

        sendMessage(player, WHITE + " /mca-admin removeVillage <name> " + GOLD + " - Remove a village by its unique name.");
        sendMessage(player, WHITE + " /mca-admin overrideVillageRequirements <player> <true|false> " + GOLD + " - Toggles ignoring village requirements for the target player.");

        sendMessage(player, DARK_RED + "--- " + GOLD + "GLOBAL COMMANDS" + DARK_RED + " ---");
        sendMessage(player, WHITE + " /mca-admin help " + GOLD + " - Shows this list of commands.");

        return 0;
    }

    private static int toggleOverrideVillageRequirements(CommandContext<CommandSourceStack> ctx) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        boolean value = BoolArgumentType.getBool(ctx, "value");

        PlayerSaveData.get(target).setOverrideVillageRequirements(value);

        success("overrideVillageRequirements for " + target.getGameProfile().name() + " set to " + value, ctx);
        return 0;
    }

    private static void sendMessage(Entity commandSender, String message) {
        if (commandSender instanceof Player player) {
            player.sendSystemMessage(Component.literal(GOLD + "[MCA] " + RESET + message));
        }
    }
}
