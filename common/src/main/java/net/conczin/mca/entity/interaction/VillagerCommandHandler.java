package net.conczin.mca.entity.interaction;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.registry.CriterionMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.util.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Saddleable;
import net.minecraft.world.entity.ai.util.RandomPos;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public class VillagerCommandHandler extends EntityCommandHandler<VillagerEntityMCA> {
    public VillagerCommandHandler(VillagerEntityMCA entity) {
        super(entity);
    }

    static String[] splitCommand(String command) {
        return command.startsWith("profession.") || command.startsWith("location.")
                ? command.split("\\.", 2) : new String[]{command};
    }

    static Optional<ResourceLocation> resolveAllowedRumorStructure(String arg, List<String> allowedPool, RandomSource random) {
        if (allowedPool.isEmpty()) {
            return Optional.empty();
        }
        String selected = arg;
        if (selected.isEmpty()) {
            selected = allowedPool.get(random.nextInt(allowedPool.size()));
        } else if (!allowedPool.contains(selected)) {
            return Optional.empty();
        }
        return Optional.ofNullable(ResourceLocation.tryParse(selected));
    }

    /**
     * Called on the server to respond to button events.
     */
    @Override
    public boolean handle(ServerPlayer player, String command) {
        return executeBuiltin(player, command).closeScreen();
    }

    /** Executes an already-authorized builtin command with an explicit gameplay outcome. */
    public DialogueCommandResult executeBuiltin(ServerPlayer player, String command) {
        Memories memory = entity.getVillagerBrain().getMemoriesForPlayer(player);

        Optional<MoveState> moveState = MoveState.byCommand(command);
        if (moveState.isPresent()) {
            entity.getVillagerBrain().setMoveState(moveState.orElseThrow(), player);
            return DialogueCommandResult.accepted(true);
        }

        Optional<Chore> job = Chore.byCommand(command);
        if (job.isPresent()) {
            Chore chore = job.orElseThrow();
            if (chore == Chore.FISH
                    && !chore.matchesTool(entity.getItemInHand(entity.getDominantHand()))
                    && !InventoryUtils.contains(entity.getInventory(), chore::matchesTool)) {
                entity.sendChatMessage(player, "chore.fishing.norod");
                return DialogueCommandResult.rejected(true);
            }
            entity.getVillagerBrain().assignJob(chore, player);
            CriterionMCA.GENERIC_EVENT.trigger(player, "chores");
            entity.sendChatMessage(Component.translatable("chore.success"), player);
            return DialogueCommandResult.accepted(true);
        }

        // Only these legacy commands have dot-separated arguments; namespaced addon IDs do not.
        String arg = "";
        String[] split = splitCommand(command);
        if (split.length > 1) {
            command = split[0];
            arg = split[1];
        }

        switch (command) {
            case "pick_up" -> {
                if (player.getPassengers().size() >= 3) {
                    player.getPassengers().getFirst().stopRiding();
                }
                if (entity.isPassenger()) {
                    entity.stopRiding();
                } else {
                    entity.startRiding(player, true);
                }
                player.connection.send(new ClientboundSetPassengersPacket(player));
                return DialogueCommandResult.accepted(false);
            }
            case "ridehorse" -> {
                if (entity.isPassenger()) {
                    entity.stopRiding();
                } else {
                    Entity playerVehicle = player.getVehicle();
                    if (playerVehicle != null
                            && playerVehicle.getPassengers().size() < ((playerVehicle instanceof Camel || playerVehicle instanceof Boat) ? 2 : 1)
                            && entity.startRiding(playerVehicle, false)) {
                        entity.sendChatMessage(player, "interaction.ridehorse.success");
                    } else {
                        entity.level().getEntities(player, player.getBoundingBox().inflate(10), e ->
                                        (e instanceof Saddleable saddleable && saddleable.isSaddled()) || e instanceof Boat)
                                .stream()
                                .filter(mount -> mount.getPassengers().size() < ((mount instanceof Camel || mount instanceof Boat) ? 2 : 1))
                                .min(Comparator.comparingDouble(a -> a.distanceToSqr(entity)))
                                .filter(mount -> entity.startRiding(mount, false))
                                .ifPresentOrElse(
                                        mount -> entity.sendChatMessage(player, "interaction.ridehorse.success"),
                                        () -> entity.sendChatMessage(player, "interaction.ridehorse.fail.notnearby")
                                );
                    }
                }
                return DialogueCommandResult.accepted(true);
            }
            case "sethome" -> {
                entity.getResidency().setHome(player);
                return DialogueCommandResult.accepted(true);
            }
            case "gohome" -> {
                entity.getResidency().goHome(player);
                return DialogueCommandResult.accepted(true);
            }
            case "setworkplace" -> {
                entity.getResidency().setWorkplace(player);
                return DialogueCommandResult.accepted(true);
            }
            case "trade" -> {
                entity.getInteractions().stopInteracting(player, entity.getInteractions().interactionId());
                this.entity.startTrading(player);
                return DialogueCommandResult.accepted(false);
            }
            case "inventory" -> {
                // The inventory replaces the entire Interact menu. Release its
                // owner BEFORE opening the container, so we do not close it.
                entity.getInteractions().stopInteracting(player, entity.getInteractions().interactionId());
                player.openMenu(entity);
                return DialogueCommandResult.accepted(false);
            }
            case "gift" -> {
                entity.getRelationships().giveGift(player, memory);
                return DialogueCommandResult.accepted(true);
            }
            case "adopt" -> {
                if (entity.getAgeState() == AgeState.ADULT
                        || !FamilyTree.get((ServerLevel) player.level()).isOrphan(entity.getRelationships().getFamilyEntry())) {
                    return DialogueCommandResult.rejected(false);
                }
                entity.sendChatMessage(player, "interaction.adopt.success");
                FamilyTreeNode parentNode = FamilyTree.get((ServerLevel) player.level()).getOrCreate(player);
                Optional<FamilyTreeNode> parentSpouse = FamilyTree.get((ServerLevel) player.level()).getOrEmpty(parentNode.partner());
                entity.getRelationships().getFamilyEntry().replaceParents(parentNode, parentSpouse);
                return DialogueCommandResult.accepted(false);
            }
            case "procreate" -> {
                return handleProcreate(player, memory);
            }
            case "divorcePapers" -> {
                Inventory inventory = player.getInventory();
                int before = inventory.countItem(ItemsMCA.DIVORCE_PAPERS);
                inventory.add(new ItemStack(ItemsMCA.DIVORCE_PAPERS));
                boolean delivered = inventory.countItem(ItemsMCA.DIVORCE_PAPERS) > before;
                return new DialogueCommandResult(delivered, delivered);
            }
            case "divorceConfirm" -> {
                if (!entity.getRelationships().isMarriedTo(player.getUUID())) {
                    return DialogueCommandResult.rejected(false);
                }
                ItemStack papers = ItemsMCA.DIVORCE_PAPERS.getDefaultInstance();
                Memories memories = entity.getVillagerBrain().getMemoriesForPlayer(player);
                if (player.getInventory().contains(papers)) {
                    entity.sendChatMessage(player, "divorcePaper");
                    player.getInventory().removeItem(papers);
                    memories.modHearts(-20);
                } else {
                    entity.sendChatMessage(player, "divorce");
                    memories.modHearts(-200);
                }
                entity.getVillagerBrain().modifyMoodValue(-5);
                entity.getRelationships().endRelationShip(RelationshipState.SINGLE);
                PlayerSaveData playerData = PlayerSaveData.get(player);
                playerData.endRelationShip(RelationshipState.SINGLE);
                return DialogueCommandResult.accepted(true);
            }
            case "execute" -> {
                entity.setProfession(ProfessionsMCA.OUTLAW);
                return DialogueCommandResult.accepted(true);
            }
            case "pardon" -> {
                entity.setProfession(VillagerProfession.NONE);
                return DialogueCommandResult.accepted(true);
            }
            case "stay_in_village" -> {
                if (entity.getProfession() != ProfessionsMCA.ADVENTURER) {
                    return DialogueCommandResult.rejected(true);
                }
                entity.setProfession(VillagerProfession.NONE);
                entity.setDespawnDelay(0);
                return DialogueCommandResult.accepted(true);
            }
            case "hire_short" -> {
                return handleHire(player, 5, 3);
            }
            case "hire_long" -> {
                return handleHire(player, 10, 7);
            }
            case "infected" -> {
                entity.setInfected(!entity.isInfected());
                return DialogueCommandResult.accepted(true);
            }
            case "stopworking" -> {
                entity.getVillagerBrain().abandonJob();
                return DialogueCommandResult.accepted(true);
            }
            case "armor" -> {
                entity.getVillagerBrain().setArmorWear(!entity.getVillagerBrain().getArmorWear());
                if (entity.getVillagerBrain().getArmorWear()) {
                    entity.sendChatMessage(player, "armor.enabled");
                } else {
                    entity.sendChatMessage(player, "armor.disabled");
                }
                return DialogueCommandResult.accepted(true);
            }
            case "profession" -> {
                switch (arg) {
                    case "none" -> {
                        entity.setProfession(VillagerProfession.NONE);
                        entity.sendChatMessage(player, "profession.set.none");
                    }
                    case "guard" -> {

                        entity.setProfession(ProfessionsMCA.GUARD);
                        entity.sendChatMessage(player, "profession.set.guard");
                    }
                    case "archer" -> {
                        entity.setProfession(ProfessionsMCA.ARCHER);
                        entity.sendChatMessage(player, "profession.set.archer");
                    }
                }
                return DialogueCommandResult.accepted(true);
            }
            case "apologize" -> {
                Vec3 pos = entity.position();
                entity.level().getEntitiesOfClass(VillagerEntityMCA.class, new AABB(pos, pos).inflate(32)).forEach(v -> {
                    if (entity.distanceToSqr(v) <= (v.getTarget() == null ? 1024 : 64)) {
                        v.pardonPlayers(99);
                    }
                });
                return DialogueCommandResult.accepted(false);
            }
            case "location" -> {
                // A generic rumor request with an empty configured pool still completes the dialogue.
                // Explicit requests remain subject to the source allowlist below.
                if (arg.isEmpty() && Config.getInstance().structuresInRumors.isEmpty()) {
                    entity.sendChatMessage(player, "dialogue.location.forgot");
                    return DialogueCommandResult.accepted(false);
                }
                Optional<ResourceLocation> resolvedIdentifier = resolveAllowedRumorStructure(
                        arg,
                        Config.getInstance().structuresInRumors,
                        entity.getRandom()
                );
                if (resolvedIdentifier.isEmpty()) {
                    entity.sendChatMessage(player, "dialogue.location.forgot");
                    break;
                }
                ResourceLocation identifier = resolvedIdentifier.get();
                // Capture entity/registry state here; the locator returns on this server thread.
                ServerLevel world = (ServerLevel) entity.level();
                var structure = world.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolder(identifier);
                if (structure.isEmpty()) {
                    entity.sendChatMessage(player, "dialogue.location.forgot");
                    break;
                }
                BlockPos pos = RandomPos.generateRandomDirection(entity.getRandom(), 1024, 0).offset(entity.blockPosition());
                MCA.getStructureLocator().locateRumor(entity.getUUID(), player.getUUID(), world, pos,
                        HolderSet.direct(structure.orElseThrow()), 64).thenAccept(position -> {
                    if (!entity.isAlive() || player.isRemoved() || entity.level() != world || player.level() != world) {
                        return;
                    }
                    position.ifPresentOrElse(found -> {
                        String posString = found.getX() + "," + found.getY() + "," + found.getZ();
                        entity.sendChatMessage(player, "dialogue.location." + identifier.getPath(), posString);
                    }, () -> entity.sendChatMessage(player, "dialogue.location.forgot"));
                });
                return DialogueCommandResult.accepted(false);
            }
        }

        return DialogueCommandResult.rejected(false);
    }

    /** Swing an empty hand when possible and apply villager-attributed damage. */
    public void slap(ServerPlayer player, float amount) {
        InteractionHand hand = entity.getMainHandItem().isEmpty() ? InteractionHand.MAIN_HAND
                : InteractionHand.OFF_HAND;
        // A fresh slap must animate even during the first half of an earlier swing.
        entity.swinging = false;
        entity.swing(hand);
        player.hurt(entity.damageSources().mobAttack(entity), amount);
    }

    private DialogueCommandResult handleProcreate(ServerPlayer player, Memories memory) {
        if (!entity.getRelationships().isMarriedTo(player.getUUID())) {
            return DialogueCommandResult.rejected(true);
        }
        if (memory.getHearts() < 100) {
            entity.sendChatMessage(player, "interaction.procreate.fail.lowhearts");
            return DialogueCommandResult.rejected(true);
        }
        if (entity.getTraits().hasTrait(Traits.INFERTILE)) {
            entity.sendChatMessage(player, "interaction.procreate.fail.infertile");
            return DialogueCommandResult.rejected(true);
        }
        if (!entity.getRelationships().mayProcreateAgain(player.level().getGameTime())) {
            entity.sendChatMessage(player, "interaction.procreate.fail.toosoon");
            return DialogueCommandResult.rejected(true);
        }
        if (!entity.getRelationships().startProcreating(player, player.level().getGameTime())) {
            player.sendSystemMessage(Component.translatable("interaction.procreate.fail.inventoryfull"));
            return DialogueCommandResult.rejected(true);
        }
        return DialogueCommandResult.accepted(true);
    }

    private DialogueCommandResult handleHire(ServerPlayer player, int emeralds, int days) {
        if (entity.getProfession() != ProfessionsMCA.ADVENTURER) {
            return DialogueCommandResult.rejected(true);
        }
        if (player.getInventory().countItem(Items.EMERALD) < emeralds) {
            return DialogueCommandResult.rejected(true);
        }
        payEmeralds(player, emeralds);
        entity.makeMercenary();
        entity.setDespawnDelay(24000 * days);
        return DialogueCommandResult.accepted(true);
    }

    public record DialogueCommandResult(boolean accepted, boolean closeScreen) {
        public static DialogueCommandResult accepted(boolean closeScreen) {
            return new DialogueCommandResult(true, closeScreen);
        }

        public static DialogueCommandResult rejected(boolean closeScreen) {
            return new DialogueCommandResult(false, closeScreen);
        }
    }

    private void payEmeralds(ServerPlayer player, int emeralds) {
        Inventory inventory = player.getInventory();
        for (int j = 0; j < inventory.getContainerSize(); ++j) {
            ItemStack itemStack = inventory.getItem(j);
            if (itemStack.getItem().equals(Items.EMERALD)) {
                int c = Math.min(itemStack.getCount(), emeralds);
                itemStack.shrink(c);
                emeralds -= c;
                if (emeralds <= 0) {
                    return;
                }
            }
        }
    }
}
