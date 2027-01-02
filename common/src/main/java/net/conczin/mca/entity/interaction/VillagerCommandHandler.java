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
import net.conczin.mca.network.Network;
import net.conczin.mca.network.s2c.InteractionDialogueResponse;
import net.conczin.mca.registry.CriterionMCA;
import net.conczin.mca.registry.ItemsMCA;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.resources.data.dialogue.Question;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.util.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.util.RandomPos;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class VillagerCommandHandler extends EntityCommandHandler<VillagerEntityMCA> {
    enum ProcreateDecision {
        LOW_HEARTS,
        INFERTILE,
        TOO_SOON,
        START
    }

    /**
     * The dialogue question each player has to answer.
     */
    private final Map<UUID, String> pendingQuestions = new HashMap<>();

    public VillagerCommandHandler(VillagerEntityMCA entity) {
        super(entity);
    }

    static ProcreateDecision decideProcreation(int hearts, boolean infertile, boolean cooldownReady) {
        if (hearts < 100) {
            return ProcreateDecision.LOW_HEARTS;
        }
        if (infertile) {
            return ProcreateDecision.INFERTILE;
        }
        return cooldownReady ? ProcreateDecision.START : ProcreateDecision.TOO_SOON;
    }

    private static boolean canRideMount(Entity mount) {
        return mount.getPassengers().size() < (mount instanceof Camel || mount instanceof AbstractBoat ? 2 : 1);
    }

    @Override
    public void stopInteracting() {
        if (interactingPlayer instanceof ServerPlayer player) {
            clearPendingQuestion(player);
        }
        super.stopInteracting();
    }

    public void stopInteracting(ServerPlayer player) {
        if (interactingPlayer == player) {
            stopInteracting();
        } else {
            clearPendingQuestion(player);
        }
    }

    public void askQuestion(ServerPlayer player, Question question) {
        pendingQuestions.put(player.getUUID(), question.getName());
        Network.sendToPlayer(new InteractionDialogueResponse(question, player, entity), player);
    }

    public boolean isQuestionPending(ServerPlayer player, String question) {
        return question.equals(pendingQuestions.get(player.getUUID()));
    }

    public void clearPendingQuestion(ServerPlayer player) {
        pendingQuestions.remove(player.getUUID());
    }

    static String[] splitCommand(String command) {
        return command.split("\\.", 2);
    }

    static Optional<Identifier> resolveAllowedRumorStructure(String arg, List<String> allowedPool, RandomSource random) {
        if (allowedPool.isEmpty()) {
            return Optional.empty();
        }
        String selected = arg;
        if (selected.isEmpty()) {
            selected = allowedPool.get(random.nextInt(allowedPool.size()));
        } else if (!allowedPool.contains(selected)) {
            return Optional.empty();
        }
        return Optional.ofNullable(Identifier.tryParse(selected));
    }

    /**
     * Called on the server to respond to button events.
     */
    @Override
    @SuppressWarnings("deprecation")
    public boolean handle(ServerPlayer player, String command) {
        Memories memory = entity.getVillagerBrain().getMemoriesForPlayer(player);

        if (MoveState.byCommand(command).filter(state -> {
            entity.getVillagerBrain().setMoveState(state, player);
            return true;
        }).isPresent()) {
            return true;
        }

        if (Chore.byCommand(command).filter(chore -> {
            if (chore == Chore.FISH
                    && !chore.matchesTool(entity.getItemInHand(entity.getDominantHand()))
                    && !InventoryUtils.contains(entity.getInventory(), chore::matchesTool)) {
                entity.sendChatMessage(player, "chore.fishing.norod");
                return true;
            }
            entity.getVillagerBrain().assignJob(chore, player);
            CriterionMCA.GENERIC_EVENT.trigger(player, "chores");
            entity.sendChatMessage(Component.translatable("chore.success"), player);
            return true;
        }).isPresent()) {
            return true;
        }

        //an optional argument is stored separated using a dot
        String arg = "";
        String[] split = splitCommand(command);
        if (split.length > 1) {
            command = split[0];
            arg = split[1];
        }

        switch (command) {
            case "pick_up" -> {
                return handlePickUp(player);
            }
            case "ridehorse" -> {
                if (entity.isPassenger()) {
                    entity.stopRiding();
                } else {
                    Entity playerVehicle = player.getVehicle();
                    if (playerVehicle != null
                            && canRideMount(playerVehicle)
                            && entity.startRiding(playerVehicle, false, true)) {
                        entity.sendChatMessage(player, "interaction.ridehorse.success");
                    } else {
                        entity.level().getEntities(player, player.getBoundingBox().inflate(10), e ->
                                        e instanceof AbstractHorse horse && horse.isSaddled() || e instanceof AbstractBoat)
                                .stream()
                                .filter(VillagerCommandHandler::canRideMount)
                                .min(Comparator.comparingDouble(a -> a.distanceToSqr(entity)))
                                .filter(mount -> entity.startRiding(mount, false, true))
                                .ifPresentOrElse(
                                        mount -> entity.sendChatMessage(player, "interaction.ridehorse.success"),
                                        () -> entity.sendChatMessage(player, "interaction.ridehorse.fail.notnearby")
                                );
                    }
                }
                return true;
            }
            case "sethome" -> {
                entity.getResidency().setHome(player);
                return true;
            }
            case "gohome" -> {
                entity.getResidency().goHome(player);
                stopInteracting();
                return false;
            }
            case "setworkplace" -> {
                entity.getResidency().setWorkplace(player);
                return true;
            }
            case "trade" -> {
                entity.getInteractions().stopInteracting();
                entity.startTrading(player);
                return false;
            }
            case "inventory" -> {
                player.openMenu(entity);
                return false;
            }
            case "gift" -> {
                entity.getRelationships().giveGift(player, memory);
                return true;
            }
            case "adopt" -> {
                entity.sendChatMessage(player, "interaction.adopt.success");
                FamilyTreeNode parentNode = FamilyTree.get((ServerLevel) player.level()).getOrCreate(player);
                Optional<FamilyTreeNode> parentSpouse = FamilyTree.get((ServerLevel) player.level()).getOrEmpty(parentNode.partner());
                entity.getRelationships().getFamilyEntry().replaceParents(parentNode, parentSpouse);
            }
            case "procreate" -> {
                long gameTime = player.level().getGameTime();
                ProcreateDecision decision = decideProcreation(
                        memory.getHearts(),
                        entity.getTraits().hasTrait(Traits.INFERTILE),
                        entity.getRelationships().mayProcreateAgain(gameTime)
                );
                switch (decision) {
                    case LOW_HEARTS -> entity.sendChatMessage(player, "interaction.procreate.fail.lowhearts");
                    case INFERTILE -> entity.sendChatMessage(player, "interaction.procreate.fail.infertile");
                    case TOO_SOON -> entity.sendChatMessage(player, "interaction.procreate.fail.toosoon");
                    case START -> {
                        if (!entity.getRelationships().startProcreating(player, gameTime)) {
                            player.sendSystemMessage(Component.translatable("interaction.procreate.fail.inventoryfull"));
                        }
                    }
                }
                return true;
            }
            case "divorcePapers" -> {
                player.getInventory().add(new ItemStack(ItemsMCA.DIVORCE_PAPERS));
                return true;
            }
            case "divorceConfirm" -> {
                var relationships = entity.getRelationships();
                PlayerSaveData playerData = PlayerSaveData.get(player);
                if (relationships.getPartnerUUID().filter(player.getUUID()::equals).isEmpty()
                        || playerData.getPartnerUUID().filter(entity.getUUID()::equals).isEmpty()) {
                    return false;
                }

                var inventory = player.getInventory();
                int papersUsed = ContainerHelper.clearOrCountMatchingItems(inventory,
                        stack -> stack.is(ItemsMCA.DIVORCE_PAPERS), 1, false);
                if (papersUsed == 1) {
                    inventory.setChanged();
                    entity.sendChatMessage(player, "divorcePaper");
                    memory.modHearts(-20);
                } else {
                    entity.sendChatMessage(player, "divorce");
                    memory.modHearts(-200);
                }
                entity.getVillagerBrain().modifyMoodValue(-5);
                relationships.endRelationShip(RelationshipState.SINGLE);
                return true;
            }
            case "execute" -> {
                entity.setProfession(ProfessionsMCA.OUTLAW);
                return true;
            }
            case "pardon" -> {
                entity.setProfession(BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
                return true;
            }
            case "stay_in_village" -> {
                entity.setProfession(BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
                entity.setDespawnDelay(0);
                return true;
            }
            case "hire_short" -> {
                payEmeralds(player, 5);
                entity.makeMercenary();
                entity.setDespawnDelay(24000 * 3);
                return true;
            }
            case "hire_long" -> {
                payEmeralds(player, 10);
                entity.makeMercenary();
                entity.setDespawnDelay(24000 * 7);
                return true;
            }
            case "infected" -> {
                entity.setInfected(!entity.isInfected());
                return true;
            }
            case "stopworking" -> {
                entity.getVillagerBrain().abandonJob();
                return true;
            }
            case "armor" -> {
                entity.getVillagerBrain().setArmorWear(!entity.getVillagerBrain().getArmorWear());
                if (entity.getVillagerBrain().getArmorWear()) {
                    entity.sendChatMessage(player, "armor.enabled");
                } else {
                    entity.sendChatMessage(player, "armor.disabled");
                }
                return true;
            }
            case "profession" -> {
                switch (arg) {
                    case "none" -> {
                        entity.setProfession(BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE).value());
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
                return true;
            }
            case "apologize" -> {
                Vec3 pos = entity.position();
                entity.level().getEntitiesOfClass(VillagerEntityMCA.class, new AABB(pos, pos).inflate(32)).forEach(v -> {
                    if (entity.distanceToSqr(v) <= (v.getTarget() == null ? 1024 : 64)) {
                        v.pardonPlayers(99);
                    }
                });
            }
            case "location" -> {
                Optional<Identifier> resolvedIdentifier = resolveAllowedRumorStructure(
                        arg,
                        Config.getInstance().structuresInRumors,
                        entity.getRandom()
                );
                if (resolvedIdentifier.isEmpty()) {
                    entity.sendChatMessage(player, "dialogue.location.forgot");
                    break;
                }
                Identifier identifier = resolvedIdentifier.get();
                // Capture entity/registry state here; the locator returns on this server thread.
                ServerLevel world = (ServerLevel) entity.level();
                var structure = world.registryAccess().lookupOrThrow(Registries.STRUCTURE).get(identifier);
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
            }
            case "slap" -> player.hurt(player.level().damageSources().cramming(), 1.0f);
        }

        return super.handle(player, command);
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

    private boolean handlePickUp(ServerPlayer player) {
        if (!canPickUp()) {
            return true;
        }

        if (player.getPassengers().size() >= 3) {
            player.getPassengers().getFirst().stopRiding();
        }

        if (entity.isPassenger()) {
            entity.stopRiding();
        } else {
            entity.startRiding(player, true, true);
        }

        player.connection.send(new ClientboundSetPassengersPacket(player));
        return false;
    }

    private boolean canPickUp() {
        AgeState ageState = entity.getAgeState();
        return ageState == AgeState.BABY || ageState == AgeState.TODDLER || ageState == AgeState.CHILD;
    }
}
