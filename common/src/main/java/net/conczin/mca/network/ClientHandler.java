package net.conczin.mca.network;

import net.conczin.mca.network.s2c.*;

public interface ClientHandler {
    void handleGuiRequest(OpenGuiRequest message);

    void handleTombstoneEditor(OpenTombstoneEditorMessage message);

    void handleChatAIContextResponse(ChatAIContextResponse message);

    void handleFamilyTreeResponse(GetFamilyTreeResponse message);

    void handleInteractDataResponse(GetInteractDataResponse message);

    void handleVillageDataResponse(GetVillageResponse message);

    void handleVillageDataFailedResponse(GetVillageFailedResponse message);

    void handleFamilyDataResponse(GetFamilyResponse message);

    void handleVillagerDataResponse(GetVillagerResponse message);

    void handleDialogueOptionsResponse(InteractionDialogueOptionsResponse message);

    void handleDialogueNodeResponse(InteractionDialogueNodeResponse message);

    void handleDialoguePendingResponse(InteractionDialoguePendingResponse message);

    void handleSkinListResponse(AnalysisResults message);

    void handleBabyNameResponse(BabyNameResponse message);

    void handleVillagerNameResponse(VillagerNameResponse message);

    void handleToastMessage(ShowToastRequest message);

    void handleFamilyTreeUUIDResponse(FamilyTreeUUIDResponse response);

    void handlePlayerDataMessage(PlayerDataMessage response);

    void handleAppearanceCatalogSync(AppearanceCatalogSync response);

    void handleAppearanceClothingUpdate(AppearanceClothingUpdate response);

    void handleAppearanceHairUpdate(AppearanceHairUpdate response);

    void handleDestinyGuiRequest(OpenDestinyGuiRequest request);

    void handleConfigResponse(ConfigResponse response);

    void handleVillagerMessage(VillagerMessage message);

    void handleCivilRegistryResponse(CivilRegistryResponse response);

    void handleBuildingPolymorph(BuildingPolymorphMessage message);
}
