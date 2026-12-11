package net.conczin.mca.network;

import net.conczin.mca.Config;
import net.conczin.mca.MCAClient;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.client.book.Book;
import net.conczin.mca.client.book.CivilRegistryBook;
import net.conczin.mca.client.gui.*;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.layer.FaceLayer;
import net.conczin.mca.client.resources.ClientAppearanceCatalog;
import net.conczin.mca.client.tts.SpeechManager;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.item.BabyItem;
import net.conczin.mca.item.ExtendedWrittenBookItem;
import net.conczin.mca.network.s2c.*;
import net.conczin.mca.registry.EntitiesMCA;
import net.conczin.mca.resources.BuildingTypes;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;

public class ClientHandlerImpl implements ClientHandler {
    private final Minecraft client = Minecraft.getInstance();

    @Override
    public void handleGuiRequest(OpenGuiRequest message) {
        Entity entity;
        assert client.level != null;
        assert Minecraft.getInstance().player != null;
        switch (message.getGui()) {
            case WHISTLE:
                client.gui.setScreen(new WhistleScreen());
                break;
            case BOOK:
                if (client.player != null) {
                    ItemStack item = client.player.getItemInHand(InteractionHand.MAIN_HAND);
                    if (item.getItem() instanceof ExtendedWrittenBookItem bookItem) {
                        Book book = bookItem.getBook(item);
                        client.gui.setScreen(new ExtendedBookScreen(book));
                    }
                }
                break;
            case BLUEPRINT:
                client.gui.setScreen(new BlueprintScreen());
                break;
            case INTERACT:
                if (client.player != null) {
                    ItemStack item = client.player.getItemInHand(InteractionHand.MAIN_HAND);
                    boolean isOnBlacklist = Config.getInstance().villagerInteractionItemBlacklist.contains(BuiltInRegistries.ITEM.getKey(item.getItem()).toString());
                    if (!isOnBlacklist) {
                        VillagerLike<?> villager = (VillagerLike<?>) client.level.getEntity(message.villager());
                        client.gui.setScreen(new InteractScreen(villager));
                    }
                }
                break;
            case VILLAGER_EDITOR:
                entity = client.level.getEntity(message.villager());
                assert entity != null;
                client.gui.setScreen(new VillagerEditorScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                break;
            case LIMITED_VILLAGER_EDITOR:
                entity = client.level.getEntity(message.villager());
                assert entity != null;
                client.gui.setScreen(new LimitedVillagerEditorScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                break;
            case NEEDLE_AND_THREAD:
                entity = client.level.getEntity(message.villager());
                if (entity == null) {
                    client.gui.setScreen(new NeedleScreen(Minecraft.getInstance().player.getUUID()));
                } else {
                    client.gui.setScreen(new NeedleScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                }
                break;
            case COMB:
                entity = client.level.getEntity(message.villager());
                if (entity == null) {
                    client.gui.setScreen(new CombScreen(Minecraft.getInstance().player.getUUID()));
                } else {
                    client.gui.setScreen(new CombScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                }
                break;
            case BABY_NAME:
                if (client.player != null) {
                    ItemStack item = client.player.getItemInHand(InteractionHand.MAIN_HAND);
                    if (item.getItem() instanceof BabyItem) {
                        client.gui.setScreen(new NameBabyScreen(client.player, item));
                    }
                }
                break;
            case FAMILY_TREE:
                if (client.player != null) {
                    client.gui.setScreen(new FamilyTreeScreen(client.player.getUUID()));
                }
                break;
            case VILLAGER_TRACKER:
                client.gui.setScreen(new VillagerTrackerSearchScreen());
                break;
            default:
        }
    }

    @Override
    public void handleTombstoneEditor(OpenTombstoneEditorMessage message) {
        if (client.level != null && client.level.getBlockEntity(message.pos()) instanceof TombstoneBlock.Data data
                && data.getBlockState().getBlock() instanceof TombstoneBlock block) {
            client.gui.setScreen(new TombstoneEditScreen(message.pos(), block, data));
        }
    }

    @Override
    public void handleChatAIContextResponse(ChatAIContextResponse message) {
        client.gui.setScreen(new ChatAIContextScreen(message));
    }

    @Override
    public void handleFamilyTreeResponse(GetFamilyTreeResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof FamilyTreeScreen gui) {
            gui.acceptFamilyData(message);
        }
    }

    @Override
    public void handleInteractDataResponse(GetInteractDataResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof InteractScreen gui) {
            gui.setConstraints(message.constraints());
            gui.setParents(message.father().orElse(null), message.mother().orElse(null));
            gui.setSpouse(message.marriageState(), message.spouse().orElse(null));
        }
    }

    @Override
    public void handleVillageDataResponse(GetVillageResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof BlueprintScreen gui) {
            BuildingTypes.getInstance().setBuildingTypes(message.buildingTypes());

            Village village = new Village(message.getData(), null);
            gui.setVillage(village);
            gui.setVillageData(message.rank(), message.reputation(), message.isVillage(), message.ids(), message.tasks());
        }
    }

    @Override
    public void handleVillageDataFailedResponse(GetVillageFailedResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof BlueprintScreen gui) {
            gui.setVillage(null);
        }
    }

    @Override
    public void handleFamilyDataResponse(GetFamilyResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof WhistleScreen gui) {
            gui.setVillagerData(message.getData());
        }
    }

    @Override
    public void handleVillagerDataResponse(GetVillagerResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof VillagerEditorScreen gui) {
            gui.setVillagerData(message.getData());
        }
    }

    @Override
    public void handleDialogueResponse(InteractionDialogueResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof InteractScreen gui) {
            gui.setDialogue(message.question(), message.answers());
        }
    }

    @Override
    public void handleDialogueQuestionResponse(InteractionDialogueQuestionResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof InteractScreen gui) {
            gui.setLastPhrase(message.questionText(), message.silent());
        }
    }

    @Override
    public void handleSkinListResponse(AnalysisResults message) {
        InteractScreen.setAnalysis(message.analysis());
    }

    @Override
    public void handleBabyNameResponse(BabyNameResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof NameBabyScreen gui) {
            gui.setBabyName(message.name());
        }
    }

    @Override
    public void handleVillagerNameResponse(VillagerNameResponse message) {
        Screen screen = client.gui.screen();
        if (screen instanceof VillagerEditorScreen gui) {
            gui.setVillagerName(message.name());
        }
    }

    @Override
    public void handleToastMessage(ShowToastRequest message) {
        SystemToast.add(client.gui.toastManager(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION, message.getTitle(), message.getMessage());
    }

    @Override
    public void handleFamilyTreeUUIDResponse(FamilyTreeUUIDResponse response) {
        Screen screen = client.gui.screen();
        if (screen instanceof FamilyTreeScreen gui) {
            gui.setSearchResults(response.requestId(), response.search(), response.list());
        } else if (screen instanceof FamilyTreeSearchScreen gui) {
            gui.setList(response.requestId(), response.search(), response.list());
        }
    }

    @Override
    public void handlePlayerDataMessage(PlayerDataMessage response) {
        assert client.level != null;
        VillagerEntityMCA villager = EntitiesMCA.MALE_VILLAGER.create(client.level, EntitySpawnReason.LOAD);
        assert villager != null;
        villager.load(TagValueInput.create(ProblemReporter.DISCARDING, villager.registryAccess(), response.nbt()));
        MCAClient.addPlayerData(response.uuid(), villager);
    }

    @Override
    public void handleAppearanceCatalogSync(AppearanceCatalogSync message) {
        ClientAppearanceCatalog.installServerSnapshot(
                message.clothing(),
                message.bodySkins(),
                message.layeredHair(),
                message.hairStyles(),
                message.hair(),
                message.eyes()
        );
        appearanceCatalogReplaced();
    }

    @Override
    public void handleAppearanceCatalogUnavailable() {
        ClientAppearanceCatalog.serverUnavailable();
        appearanceCatalogReplaced();
    }

    private void appearanceCatalogReplaced() {
        FaceLayer.clearGeneratedEyeTextureCache();
        DynamicSkinCache.clear();
        if (client.gui.screen() instanceof AppearanceCatalogUpdateListener gui) {
            gui.appearanceCatalogUpdated();
        }
    }

    @Override
    public void handleAppearanceClothingUpdate(AppearanceClothingUpdate message) {
        if (ClientAppearanceCatalog.applyClothingUpdate(message.identifier(), message.effectiveClothing())) {
            appearanceEntryUpdated(message.identifier());
        }
    }

    @Override
    public void handleAppearanceHairUpdate(AppearanceHairUpdate message) {
        if (ClientAppearanceCatalog.applyHairUpdate(message.identifier(), message.customHair(), message.effectiveStyle())) {
            appearanceEntryUpdated(message.identifier());
        }
    }

    private void appearanceEntryUpdated(String identifier) {
        DynamicSkinCache.invalidateSourceTexture(Identifier.tryParse(identifier));
        if (client.gui.screen() instanceof AppearanceCatalogUpdateListener listener) {
            listener.appearanceCatalogUpdated();
        }
    }

    @Override
    public void handleDestinyGuiRequest(OpenDestinyGuiRequest message) {
        MCAClient.getDestinyManager().requestOpen(message.allowTeleportation(), message.destinations());
    }

    @Override
    public void handleConfigResponse(ConfigResponse message) {
        Config.setServerConfig(message.getConfig());
        MCAClient.refreshPlayerDataDependentDimensions();
    }

    @Override
    public void handleVillagerMessage(VillagerMessage message) {
        MutableComponent full = message.prefix().copy().append(message.message());
        client.gui.chatListener().handleSystemMessage(full, false);
        SpeechManager.INSTANCE.onChatMessage(message.message(), message.uuid());
    }

    @Override
    public void handleCivilRegistryResponse(CivilRegistryResponse response) {
        Screen screen = client.gui.screen();
        if (screen instanceof ExtendedBookScreen extendedBookScreen && (extendedBookScreen.getBook() instanceof CivilRegistryBook civilRegistryBook)) {
            civilRegistryBook.receive(response);
            extendedBookScreen.refreshPageCount();
        }
    }

    @Override
    public void handleBuildingPolymorph(BuildingPolymorphMessage message) {
        client.gui.setScreen(new BuildingPolymorphScreen(
                message.matchingTypes(), message.scanPos(), message.action(),
                message.expectedTargetId(), client.gui.screen()));
    }
}
