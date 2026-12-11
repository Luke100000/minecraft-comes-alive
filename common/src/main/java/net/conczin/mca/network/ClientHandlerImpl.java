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
import net.conczin.mca.dialogue.DialogueEngine;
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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.resources.ResourceLocation;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.UnaryOperator;

public class ClientHandlerImpl implements ClientHandler {
    private final Minecraft client = Minecraft.getInstance();
    private final DialoguePresentation dialoguePresentation = new DialoguePresentation();

    public DialoguePresentation dialoguePresentation() {
        return dialoguePresentation;
    }

    @Override
    public void handleGuiRequest(OpenGuiRequest message) {
        Entity entity;
        assert client.level != null;
        assert Minecraft.getInstance().player != null;
        switch (message.getGui()) {
            case WHISTLE:
                client.setScreen(new WhistleScreen());
                break;
            case BOOK:
                if (client.player != null) {
                    ItemStack item = client.player.getItemInHand(InteractionHand.MAIN_HAND);
                    if (item.getItem() instanceof ExtendedWrittenBookItem bookItem) {
                        Book book = bookItem.getBook(item);
                        client.setScreen(new ExtendedBookScreen(book));
                    }
                }
                break;
            case BLUEPRINT:
                client.setScreen(new BlueprintScreen());
                break;
            case INTERACT:
                if (client.player != null) {
                    ItemStack item = client.player.getItemInHand(InteractionHand.MAIN_HAND);
                    boolean isOnBlacklist = Config.getInstance().villagerInteractionItemBlacklist.contains(BuiltInRegistries.ITEM.getKey(item.getItem()).toString());
                    if (!isOnBlacklist) {
                        VillagerLike<?> villager = (VillagerLike<?>) client.level.getEntity(message.villager());
                        client.setScreen(new InteractScreen(villager, message.interactionId()));
                    }
                }
                break;
            case CLOSE:
                if (client.screen instanceof InteractScreen gui
                        && gui.matchesInteraction(message.villager(), message.interactionId())) {
                    gui.closeFromServer();
                } else if (client.screen instanceof FamilyTreeScreen tree
                        && tree.discardInteractionParent(message.villager(), message.interactionId())) {
                    dialoguePresentation.pause();
                }
                break;
            case VILLAGER_EDITOR:
                entity = client.level.getEntity(message.villager());
                assert entity != null;
                client.setScreen(new VillagerEditorScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                break;
            case LIMITED_VILLAGER_EDITOR:
                entity = client.level.getEntity(message.villager());
                assert entity != null;
                client.setScreen(new LimitedVillagerEditorScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                break;
            case NEEDLE_AND_THREAD:
                entity = client.level.getEntity(message.villager());
                if (entity == null) {
                    client.setScreen(new NeedleScreen(Minecraft.getInstance().player.getUUID()));
                } else {
                    client.setScreen(new NeedleScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                }
                break;
            case COMB:
                entity = client.level.getEntity(message.villager());
                if (entity == null) {
                    client.setScreen(new CombScreen(Minecraft.getInstance().player.getUUID()));
                } else {
                    client.setScreen(new CombScreen(entity.getUUID(), Minecraft.getInstance().player.getUUID()));
                }
                break;
            case BABY_NAME:
                if (client.player != null) {
                    ItemStack item = client.player.getItemInHand(InteractionHand.MAIN_HAND);
                    if (item.getItem() instanceof BabyItem) {
                        client.setScreen(new NameBabyScreen(client.player, item));
                    }
                }
                break;
            case FAMILY_TREE:
                if (client.player != null) {
                    client.setScreen(new FamilyTreeScreen(client.player.getUUID()));
                }
                break;
            case VILLAGER_TRACKER:
                client.setScreen(new VillagerTrackerSearchScreen());
                break;
            default:
        }
    }

    @Override
    public void handleTombstoneEditor(OpenTombstoneEditorMessage message) {
        if (client.level != null && client.level.getBlockEntity(message.pos()) instanceof TombstoneBlock.Data data
                && data.getBlockState().getBlock() instanceof TombstoneBlock block) {
            client.setScreen(new TombstoneEditScreen(message.pos(), block, data));
        }
    }

    @Override
    public void handleChatAIContextResponse(ChatAIContextResponse message) {
        client.setScreen(new ChatAIContextScreen(message));
    }

    @Override
    public void handleFamilyTreeResponse(GetFamilyTreeResponse message) {
        Screen screen = client.screen;
        if (screen instanceof FamilyTreeScreen gui) {
            gui.acceptFamilyData(message);
        }
    }

    @Override
    public void handleInteractDataResponse(GetInteractDataResponse message) {
        Screen screen = client.screen;
        if (screen instanceof InteractScreen gui
                && gui.matchesInteraction(message.villagerEntityId(), message.interactionId())) {
            gui.setConstraints(message.constraints());
            gui.setParents(message.father().orElse(null), message.mother().orElse(null));
            gui.setSpouse(message.marriageState(), message.spouse().orElse(null));
        }
    }

    @Override
    public void handleVillageDataResponse(GetVillageResponse message) {
        Screen screen = client.screen;
        if (screen instanceof BlueprintScreen gui) {
            BuildingTypes.getInstance().setBuildingTypes(message.buildingTypes());

            Village village = new Village(message.getData(), null);
            gui.setVillage(village);
            gui.setVillageData(message.rank(), message.reputation(), message.isVillage(), message.ids(), message.tasks());
        }
    }

    @Override
    public void handleVillageDataFailedResponse(GetVillageFailedResponse message) {
        Screen screen = client.screen;
        if (screen instanceof BlueprintScreen gui) {
            gui.setVillage(null);
        }
    }

    @Override
    public void handleFamilyDataResponse(GetFamilyResponse message) {
        Screen screen = client.screen;
        if (screen instanceof WhistleScreen gui) {
            gui.setVillagerData(message.getData());
        }
    }

    @Override
    public void handleVillagerDataResponse(GetVillagerResponse message) {
        Screen screen = client.screen;
        if (screen instanceof VillagerEditorScreen gui) {
            gui.setVillagerData(message.getData());
        }
    }

    @Override
    public void handleDialogueOptionsResponse(InteractionDialogueOptionsResponse message) {
        if (client.screen instanceof InteractScreen gui && gui.isDialogueMode()) {
            Locale locale = Locale.forLanguageTag(client.options.languageCode.replace('_', '-'));
            boolean silent = message.preview().map(InteractionDialogueNodeResponse.Node::silent).orElse(true);
            dialoguePresentation.acceptOptions(message, System.nanoTime() / 1_000_000L,
                    locale, line -> gui.resolveDialogueLine(line, silent));
        }
    }

    public void handleDialogueSelectionRejectedResponse(InteractionDialogueSelectionRejectedResponse message) {
        if (client.screen instanceof InteractScreen gui
                && gui.isDialogueMode()
                && dialoguePresentation.acceptSelectionRejection(message.offerToken())) {
            gui.requestDialogueTopics();
        }
    }

    @Override
    public void handleDialogueNodeResponse(InteractionDialogueNodeResponse message) {
        Locale locale = Locale.forLanguageTag(client.options.languageCode.replace('_', '-'));
        InteractScreen gui = client.screen instanceof InteractScreen interactScreen ? interactScreen : null;
        boolean visibleInteraction = gui != null && gui.isDialogueMode();
        if (!visibleInteraction && message.state() == InteractionDialogueNodeResponse.State.ACTIVE) {
            return;
        }
        UnaryOperator<Component> resolver = UnaryOperator.identity();
        if (visibleInteraction && message.state() == InteractionDialogueNodeResponse.State.ACTIVE) {
            boolean silent = message.node().orElseThrow().silent();
            resolver = line -> gui.resolveDialogueLine(line, silent);
        }

        boolean accepted = dialoguePresentation.acceptNode(message, System.nanoTime() / 1_000_000L, locale, resolver);
        if (!accepted) {
            return;
        }
        if (message.state() == InteractionDialogueNodeResponse.State.ENDED) {
            if (visibleInteraction) {
                gui.requestDialogueTopics();
            }
        } else if (message.state() == InteractionDialogueNodeResponse.State.PAUSED) {
            if (visibleInteraction) {
                gui.leaveDialogueMode(false);
            }
        }
    }

    @Override
    public void handleDialoguePendingResponse(InteractionDialoguePendingResponse message) {
        if (client.screen instanceof InteractScreen gui && gui.isDialogueMode()) {
            dialoguePresentation.acceptPending(message, line -> gui.resolveDialogueLine(line, true));
        }
    }

    @Override
    public void handleSkinListResponse(AnalysisResults message) {
        InteractScreen.setAnalysis(message.analysis());
    }

    @Override
    public void handleBabyNameResponse(BabyNameResponse message) {
        Screen screen = client.screen;
        if (screen instanceof NameBabyScreen gui) {
            gui.setBabyName(message.name());
        }
    }

    @Override
    public void handleVillagerNameResponse(VillagerNameResponse message) {
        Screen screen = client.screen;
        if (screen instanceof VillagerEditorScreen gui) {
            gui.setVillagerName(message.name());
        }
    }

    @Override
    public void handleToastMessage(ShowToastRequest message) {
        SystemToast.add(client.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION, message.getTitle(), message.getMessage());
    }

    @Override
    public void handleFamilyTreeUUIDResponse(FamilyTreeUUIDResponse response) {
        Screen screen = client.screen;
        if (screen instanceof FamilyTreeScreen gui) {
            gui.setSearchResults(response.requestId(), response.search(), response.list());
        } else if (screen instanceof FamilyTreeSearchScreen gui) {
            gui.setList(response.requestId(), response.search(), response.list());
        }
    }

    @Override
    public void handlePlayerDataMessage(PlayerDataMessage response) {
        assert client.level != null;
        VillagerEntityMCA villager = EntitiesMCA.MALE_VILLAGER.create(client.level);
        assert villager != null;
        villager.readAdditionalSaveData(response.nbt());
        MCAClient.addPlayerData(response.uuid(), villager);
    }

    @Override
    public void handleAppearanceCatalogSync(AppearanceCatalogSync message) {
        Screen screen = client.screen;
        ClientAppearanceCatalog.installServerSnapshot(
                message.clothing(),
                message.bodySkins(),
                message.layeredHair(),
                message.hairStyles(),
                message.hair(),
                message.eyes()
        );
        FaceLayer.clearGeneratedEyeTextureCache();
        DynamicSkinCache.clear();
        if (screen instanceof AppearanceCatalogUpdateListener gui) {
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
        DynamicSkinCache.invalidateSourceTexture(ResourceLocation.tryParse(identifier));
        if (client.screen instanceof AppearanceCatalogUpdateListener listener) {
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
        client.getChatListener().handleSystemMessage(full, false);
        SpeechManager.INSTANCE.onChatMessage(message.message(), message.uuid());
    }

    @Override
    public void handleCivilRegistryResponse(CivilRegistryResponse response) {
        Screen screen = client.screen;
        if (screen instanceof ExtendedBookScreen extendedBookScreen && (extendedBookScreen.getBook() instanceof CivilRegistryBook civilRegistryBook)) {
            civilRegistryBook.receive(response.getIndex(), response.getLines());
        }
    }

    @Override
    public void handleBuildingPolymorph(BuildingPolymorphMessage message) {
        client.setScreen(new BuildingPolymorphScreen(
                message.matchingTypes(), message.scanPos(), message.action(),
                message.expectedTargetId(), client.screen));
    }

    /**
     * Bounded client-only presentation state for the server-authoritative dialogue run.
     * It deliberately retains only one menu, one session snapshot and one resolved line.
     */
    public static final class DialoguePresentation {
        public static final long CHARACTER_REVEAL_MILLIS = 40L;
        private static final int MAX_REVEAL_CATCH_UP = 4;
        private static final int MAX_REVIEW_LINES = 64;
        private static final Component EMPTY_LINE = Component.empty();
        private static final Component PAPER_PLACEHOLDER = Component.literal("...");

        private InteractionDialogueOptionsResponse options;
        private UUID sessionId;
        private UUID terminatedSessionId;
        private long offerToken;
        private long latestToken;
        private boolean hasLatestToken;
        private InteractionDialogueNodeResponse.Node node;
        private Component resolvedLine = Component.empty();
        private final List<HistoryEntry> speechHistory = new ArrayList<>();
        private int reviewIndex = -1;
        private List<Integer> revealCuts = List.of();
        private int revealedCharacters;
        private long nextRevealAt;
        private Component previewLine = Component.empty();
        private List<Integer> previewCuts = List.of();
        private int previewRevealed;
        private long previewNextRevealAt;
        private boolean nodeVisible;
        private boolean menuMode;
        private DialogueEngine.DialogueSelection pendingSelection;
        private ReplyRequest pendingReply;
        private boolean pendingAsync;
        private Component pendingLine = Component.empty();
        private Component prefixSource;
        private int prefixLength;
        private Component prefix;

        public boolean acceptOptions(InteractionDialogueOptionsResponse response) {
            return acceptOptions(response, 0L, Locale.ENGLISH, UnaryOperator.identity());
        }

        public boolean acceptOptions(
                InteractionDialogueOptionsResponse response, long nowMillis,
                Locale locale, UnaryOperator<Component> lineResolver
        ) {
            Objects.requireNonNull(response, "response");
            Objects.requireNonNull(locale, "locale");
            Objects.requireNonNull(lineResolver, "lineResolver");
            if ((!menuMode && pendingSelection == null)
                    || nodeVisible || !acceptsNewToken(response.offerToken())) {
                return false;
            }
            options = response;
            response.preview().ifPresent(preview -> {
                // Preserve the paused session's own line/reveal snapshot separately.
                ResolvedLine resolved = resolveOnce(lineResolver.apply(preview.line()));
                previewLine = resolved.component();
                previewCuts = revealCuts(resolved.text(), locale);
                previewRevealed = 0;
                previewNextRevealAt = saturatingAdd(nowMillis, CHARACTER_REVEAL_MILLIS);
            });
            if (response.preview().isEmpty()) {
                previewLine = Component.empty();
                previewCuts = List.of();
                previewRevealed = 0;
            }
            menuMode = true;
            pendingSelection = null;
            pendingReply = null;
            rememberToken(response.offerToken());
            return true;
        }

        public boolean acceptSelectionRejection(long rejectedToken) {
            boolean accepted = (nodeVisible && offerToken == rejectedToken)
                    || (pendingSelection != null
                    && options != null
                    && !nodeVisible
                    && options.offerToken() == rejectedToken);
            if (accepted) {
                pendingReply = null;
            }
            return accepted;
        }

        public boolean acceptNode(InteractionDialogueNodeResponse response, long nowMillis, Locale locale) {
            return acceptNode(response, nowMillis, locale, UnaryOperator.identity());
        }

        public boolean acceptPending(InteractionDialoguePendingResponse response) {
            return acceptPending(response, UnaryOperator.identity());
        }

        public boolean acceptPending(
                InteractionDialoguePendingResponse response, UnaryOperator<Component> lineResolver
        ) {
            Objects.requireNonNull(response, "response");
            Objects.requireNonNull(lineResolver, "lineResolver");
            if (terminatedSessionId != null && terminatedSessionId.equals(response.sessionId())) {
                return false;
            }
            boolean sameSession = sessionId != null && sessionId.equals(response.sessionId());
            if ((!sameSession && pendingSelection == null)
                    || (sameSession && pendingAsync && offerToken == response.offerToken())
                    || !acceptsNewToken(response.offerToken())) {
                return false;
            }
            if (!sameSession) {
                beginSpeechHistory();
            }
            acknowledgeChoice(response.sessionId(), response.offerToken());
            pendingReply = null;
            sessionId = response.sessionId();
            offerToken = response.offerToken();
            node = null;
            nodeVisible = false;
            menuMode = false;
            options = null;
            pendingSelection = null;
            pendingAsync = true;
            pendingLine = resolveOnce(lineResolver.apply(response.pendingLine())).component();
            rememberToken(response.offerToken());
            return true;
        }

        public boolean acceptNode(
                InteractionDialogueNodeResponse response,
                long nowMillis,
                Locale locale,
                UnaryOperator<Component> lineResolver
        ) {
            Objects.requireNonNull(response, "response");
            Objects.requireNonNull(locale, "locale");
            Objects.requireNonNull(lineResolver, "lineResolver");

            if (response.state() != InteractionDialogueNodeResponse.State.ACTIVE) {
                return acceptTerminal(response);
            }
            if (menuMode && pendingSelection == null) {
                return false;
            }
            if (terminatedSessionId != null && terminatedSessionId.equals(response.sessionId())) {
                return false;
            }

            boolean sameSession = sessionId != null && sessionId.equals(response.sessionId());
            boolean sameOffer = sameSession && offerToken == response.offerToken();
            boolean replacingSession = sessionId != null && !sameSession;
            if (replacingSession
                    && (pendingSelection == null || pendingSelection == DialogueEngine.DialogueSelection.RESUME)) {
                return false;
            }
            if (!sameOffer && !acceptsNewToken(response.offerToken())) {
                return false;
            }
            if (sameOffer && !pendingAsync && !nodeVisible) {
                return false;
            }

            InteractionDialogueNodeResponse.Node incoming = response.node().orElseThrow();
            boolean preserveResume = sameSession
                    && pendingSelection == DialogueEngine.DialogueSelection.RESUME
                    && node != null;
            boolean preserveCurrentLine = sameOffer && node != null;

            if (!sameSession) {
                beginSpeechHistory();
            }

            acknowledgeChoice(response.sessionId(), response.offerToken());
            pendingReply = null;

            sessionId = response.sessionId();
            offerToken = response.offerToken();
            node = incoming;
            options = null;
            nodeVisible = true;
            menuMode = false;
            clearPending();
            rememberToken(response.offerToken());

            if (preserveResume) {
                nextRevealAt = saturatingAdd(nowMillis, CHARACTER_REVEAL_MILLIS);
            } else if (!preserveCurrentLine) {
                ResolvedLine resolved = resolveOnce(lineResolver.apply(incoming.line()));
                resolvedLine = resolved.component();
                revealCuts = revealCuts(resolved.text(), locale);
                revealedCharacters = 0;
                nextRevealAt = saturatingAdd(nowMillis, CHARACTER_REVEAL_MILLIS);
                rememberSpeech(resolvedLine, incoming.choices(), incoming.advanceKind());
            }
            if ((preserveResume || preserveCurrentLine) && !speechHistory.isEmpty()
                    && !resolvedLine.getString().isEmpty()) {
                // Resume and same-offer refreshes can change choices without adding a speech line.
                int index = speechHistory.size() - 1;
                HistoryEntry previous = speechHistory.get(index);
                speechHistory.set(index, new HistoryEntry(previous.line(), incoming.choices(),
                        incoming.advanceKind(), previous.selectedChoiceId()));
            }

            pendingSelection = null;
            return true;
        }

        private boolean acceptTerminal(InteractionDialogueNodeResponse response) {
            if (sessionId == null
                    || !sessionId.equals(response.sessionId())
                    || offerToken != response.offerToken()) {
                return false;
            }

            // A paused story can expire while a different villager's menu is on screen.
            // Only refresh a menu that actually offered to resume this story.
            if ((menuMode && (options == null || options.continuation().isEmpty()))
                    || (pendingSelection != null && pendingSelection != DialogueEngine.DialogueSelection.RESUME)) {
                if (response.state() == InteractionDialogueNodeResponse.State.ENDED) {
                    terminatedSessionId = sessionId;
                    dropSnapshot();
                }
                return false;
            }

            options = null;
            nodeVisible = false;
            pendingSelection = null;
            pendingReply = null;
            clearPending();
            if (response.state() == InteractionDialogueNodeResponse.State.ENDED) {
                terminatedSessionId = sessionId;
                dropSnapshot();
            }
            return true;
        }

        public void tick(long nowMillis) {
            if ((!nodeVisible && !hasPreview()) || (nodeVisible ? isFullyRevealed()
                    : previewRevealed >= previewCuts.size())) {
                return;
            }
            if (!nodeVisible) {
                if (nowMillis >= previewNextRevealAt) {
                    int step = revealStep(nowMillis, previewNextRevealAt);
                    previewRevealed = Math.min(previewCuts.size(), previewRevealed + step);
                    previewNextRevealAt = nextRevealDeadline(nowMillis, previewNextRevealAt, step);
                }
                return;
            }
            if (nowMillis >= nextRevealAt) {
                int step = revealStep(nowMillis, nextRevealAt);
                revealedCharacters = Math.min(revealCuts.size(), revealedCharacters + step);
                nextRevealAt = nextRevealDeadline(nowMillis, nextRevealAt, step);
            }
        }

        private static int revealStep(long now, long deadline) {
            long late = now - deadline;
            // Keep normal slow frames on schedule, but never dump a line after a long stall.
            return late < 0 || late >= MAX_REVEAL_CATCH_UP * CHARACTER_REVEAL_MILLIS
                    ? 1 : 1 + (int) (late / CHARACTER_REVEAL_MILLIS);
        }

        private static long nextRevealDeadline(long now, long deadline, int step) {
            long scheduled = saturatingAdd(deadline, step * CHARACTER_REVEAL_MILLIS);
            return now >= scheduled ? saturatingAdd(now, CHARACTER_REVEAL_MILLIS) : scheduled;
        }

        public void pause() {
            options = null;
            nodeVisible = false;
            menuMode = false;
            pendingSelection = null;
            pendingReply = null;
            clearPending();
        }

        public void beginRequest() {
            options = null;
            nodeVisible = false;
            menuMode = true;
            pendingSelection = null;
            pendingReply = null;
            clearPending();
        }

        public void dismissOptions() {
            options = null;
            menuMode = false;
            pendingSelection = null;
            pendingReply = null;
        }

        public void markSelectionRequested(DialogueEngine.DialogueSelection selection) {
            pendingSelection = Objects.requireNonNull(selection, "selection");
            pendingReply = null;
            menuMode = false;
        }

        /** Remember the offered answer until the server accepts a newer state for this session. */
        public void markChoiceRequested(long requestedToken, String choiceId) {
            Objects.requireNonNull(choiceId, "choiceId");
            if (pendingSelection == DialogueEngine.DialogueSelection.AMBIENT && hasPreview()
                    && requestedToken == options.offerToken()) {
                if (options.preview().orElseThrow().choices().stream().anyMatch(choice -> choice.id().equals(choiceId))) {
                    // The server assigns the session ID only after accepting the opening reply.
                    pendingReply = new ReplyRequest(null, requestedToken, Optional.of(choiceId), -1);
                }
                return;
            }
            if (!canRequestReply(requestedToken)
                    || node.choices().stream().noneMatch(choice -> choice.id().equals(choiceId))) {
                return;
            }
            int historyIndex = resolvedLine.getString().isEmpty() ? -1 : speechHistory.size() - 1;
            pendingReply = new ReplyRequest(sessionId, requestedToken, Optional.of(choiceId), historyIndex);
        }

        public void markAdvanceRequested(long requestedToken) {
            if (canRequestReply(requestedToken) && node.advanceKind() != DialogueEngine.AdvanceKind.NONE) {
                pendingReply = new ReplyRequest(sessionId, requestedToken, Optional.empty(), -1);
            }
        }

        private boolean canRequestReply(long requestedToken) {
            return nodeVisible && !reviewingHistory() && node != null && sessionId != null
                    && offerToken == requestedToken && !awaitingReply();
        }

        public Optional<InteractionDialogueOptionsResponse> options() {
            return Optional.ofNullable(options);
        }

        public Optional<UUID> sessionId() {
            // A Talk menu has no active session, even if a resumable snapshot is retained.
            // Only an explicit Resume selection promotes that snapshot back to the active view.
            // Only Resume reuses the retained story. A fresh selection closes by its menu token
            // until the server supplies a new session ID.
            if (menuMode || pendingSelection != null && pendingSelection != DialogueEngine.DialogueSelection.RESUME) {
                return Optional.empty();
            }
            return Optional.ofNullable(sessionId);
        }

        public OptionalLong offerToken() {
            if (menuMode && options == null) {
                return OptionalLong.empty();
            }
            return sessionId != null || options != null
                    ? OptionalLong.of(options != null ? options.offerToken() : offerToken)
                    : OptionalLong.empty();
        }

        public Optional<InteractionDialogueNodeResponse.Node> node() {
            return nodeVisible ? Optional.ofNullable(node) : Optional.empty();
        }

        public boolean nodeVisible() {
            return nodeVisible;
        }

        public boolean pendingAsync() {
            return pendingAsync;
        }

        public Component pendingLine() {
            return pendingLine;
        }

        public boolean awaitingReply() {
            return pendingAsync || pendingSelection != null || pendingReply != null || (menuMode && options == null);
        }

        public boolean revealingLine() {
            return !reviewingHistory() && (nodeVisible && !isFullyRevealed()
                    || hasPreview() && previewRevealed < previewCuts.size());
        }

        public boolean hasPreview() {
            return options != null && options.preview().isPresent();
        }

        public boolean canEngagePreview() {
            return hasPreview() && menuMode && pendingSelection == null;
        }

        public Component fullLine() {
            if (reviewingHistory()) {
                return speechHistory.get(reviewIndex).line();
            }
            return hasPreview() && !nodeVisible ? previewLine : resolvedLine;
        }

        /**
         * The parchment belongs to the whole interaction, including menus that
         * have no speech preview. Never attribute an old node's line to a new
         * menu while a server response is pending.
         */
        public Component paperFullLine() {
            return nodeVisible || hasPreview() ? fullLine() : PAPER_PLACEHOLDER;
        }

        public Component paperVisibleLine() {
            return nodeVisible || hasPreview() ? visibleLine() : PAPER_PLACEHOLDER;
        }

        public Component visibleLine() {
            if (reviewingHistory()) {
                return speechHistory.get(reviewIndex).line();
            }
            if (hasPreview() && !nodeVisible) {
                return visiblePrefix(previewLine, previewCuts, previewRevealed);
            }
            return nodeVisible ? visiblePrefix(resolvedLine, revealCuts, revealedCharacters) : EMPTY_LINE;
        }

        private Component visiblePrefix(Component source, List<Integer> cuts, int revealed) {
            if (revealed == 0) {
                return EMPTY_LINE;
            }
            if (revealed >= cuts.size()) {
                return source;
            }
            int length = cuts.get(revealed - 1);
            if (prefixSource != source || prefixLength != length) {
                prefix = head(source, length);
                prefixSource = source;
                prefixLength = length;
            }
            return prefix;
        }

        public boolean revealFully() {
            if (reviewingHistory()) {
                return false;
            }
            if (hasPreview() && !nodeVisible) {
                if (previewRevealed >= previewCuts.size()) {
                    return false;
                }
                previewRevealed = previewCuts.size();
                return true;
            }
            if (!nodeVisible || isFullyRevealed()) {
                return false;
            }
            revealedCharacters = revealCuts.size();
            return true;
        }

        public boolean canAdvance() {
            return advanceKind().isPresent();
        }

        public Optional<DialogueEngine.AdvanceKind> advanceKind() {
            if (reviewingHistory() || awaitingReply()) {
                return Optional.empty();
            }
            if (!(hasPreview() && !nodeVisible ? previewRevealed >= previewCuts.size() : isFullyRevealed())) {
                return Optional.empty();
            }
            DialogueEngine.AdvanceKind kind = nodeVisible && node != null
                    ? node.advanceKind()
                    : options == null ? DialogueEngine.AdvanceKind.NONE
                    : options.preview().map(InteractionDialogueNodeResponse.Node::advanceKind)
                            .orElse(DialogueEngine.AdvanceKind.NONE);
            return kind == DialogueEngine.AdvanceKind.NONE ? Optional.empty() : Optional.of(kind);
        }

        public List<InteractionDialogueNodeResponse.Choice> visibleChoices() {
            if (reviewingHistory() || awaitingReply()) {
                return List.of();
            }
            if (!(hasPreview() && !nodeVisible ? previewRevealed >= previewCuts.size() : isFullyRevealed())) {
                return List.of();
            }
            if (nodeVisible && node != null) {
                return node.choices();
            }
            return options == null ? List.of() : options.preview()
                    .map(InteractionDialogueNodeResponse.Node::choices).orElse(List.of());
        }

        public void clear() {
            options = null;
            clearPending();
            previewLine = Component.empty();
            previewCuts = List.of();
            previewRevealed = 0;
            terminatedSessionId = null;
            hasLatestToken = false;
            latestToken = 0L;
            menuMode = false;
            pendingSelection = null;
            pendingReply = null;
            dropSnapshot();
        }

        public boolean reviewingHistory() {
            return nodeVisible && reviewIndex >= 0;
        }

        public Optional<HistoryEntry> reviewedEntry() {
            return reviewingHistory() ? Optional.of(speechHistory.get(reviewIndex)) : Optional.empty();
        }

        public boolean canReviewPrevious() {
            return nodeVisible && (reviewIndex < 0 ? speechHistory.size() > 1 : reviewIndex > 0);
        }

        public boolean reviewPrevious() {
            if (!canReviewPrevious()) {
                return false;
            }
            reviewIndex = reviewIndex < 0 ? speechHistory.size() - 2 : reviewIndex - 1;
            return true;
        }

        public boolean reviewNext() {
            if (!reviewingHistory()) {
                return false;
            }
            reviewIndex++;
            if (reviewIndex == speechHistory.size() - 1) {
                reviewIndex = -1;
            }
            return true;
        }

        /** Return directly to the current speech without progressing the server. */
        public boolean reviewLatest() {
            if (!reviewingHistory()) {
                return false;
            }
            reviewIndex = -1;
            return true;
        }

        private void beginSpeechHistory() {
            speechHistory.clear();
            reviewIndex = -1;
            if (pendingSelection == DialogueEngine.DialogueSelection.AMBIENT && hasPreview()
                    && !previewLine.getString().isEmpty()) {
                var opening = options.preview().orElseThrow();
                Optional<String> answer = pendingReply == null || pendingReply.sessionId() != null
                        || pendingReply.offerToken() != options.offerToken() ? Optional.empty() : pendingReply.choiceId();
                speechHistory.add(new HistoryEntry(previewLine, opening.choices(), opening.advanceKind(), answer));
            }
        }

        private void rememberSpeech(Component line, List<InteractionDialogueNodeResponse.Choice> choices,
                                    DialogueEngine.AdvanceKind advanceKind) {
            if (line.getString().isEmpty()) {
                return;
            }
            speechHistory.add(new HistoryEntry(line, choices, advanceKind, Optional.empty()));
            if (speechHistory.size() > MAX_REVIEW_LINES) {
                speechHistory.removeFirst();
            }
            reviewIndex = -1;
        }

        private void acknowledgeChoice(UUID acceptedSession, long acceptedToken) {
            if (pendingReply == null || pendingReply.choiceId().isEmpty()
                    || !acceptedSession.equals(pendingReply.sessionId())
                    || !isNewerToken(acceptedToken, pendingReply.offerToken())
                    || pendingReply.historyIndex() < 0 || pendingReply.historyIndex() >= speechHistory.size()) {
                return;
            }
            int index = pendingReply.historyIndex();
            HistoryEntry entry = speechHistory.get(index);
            speechHistory.set(index, new HistoryEntry(entry.line(), entry.choices(), entry.advanceKind(),
                    pendingReply.choiceId()));
        }

        public record HistoryEntry(Component line, List<InteractionDialogueNodeResponse.Choice> choices,
                                   DialogueEngine.AdvanceKind advanceKind, Optional<String> selectedChoiceId) {
            public HistoryEntry {
                Objects.requireNonNull(line, "line");
                choices = List.copyOf(choices);
                Objects.requireNonNull(advanceKind, "advanceKind");
                Objects.requireNonNull(selectedChoiceId, "selectedChoiceId");
            }
        }

        private record ReplyRequest(UUID sessionId, long offerToken, Optional<String> choiceId, int historyIndex) { }

        private void dropSnapshot() {
            prefixSource = null;
            prefix = null;
            speechHistory.clear();
            reviewIndex = -1;
            sessionId = null;
            offerToken = 0L;
            node = null;
            resolvedLine = Component.empty();
            revealCuts = List.of();
            revealedCharacters = 0;
            nextRevealAt = 0L;
            nodeVisible = false;
        }

        private void clearPending() {
            pendingAsync = false;
            pendingLine = Component.empty();
        }

        private boolean isFullyRevealed() {
            return revealedCharacters >= revealCuts.size();
        }

        private boolean acceptsNewToken(long candidate) {
            return !hasLatestToken || isNewerToken(candidate, latestToken);
        }

        private void rememberToken(long token) {
            latestToken = token;
            hasLatestToken = true;
        }

        private static boolean isNewerToken(long candidate, long current) {
            return candidate != current && candidate - current > 0L;
        }

        private static long saturatingAdd(long value, long delta) {
            if (delta > 0L && value > Long.MAX_VALUE - delta) {
                return Long.MAX_VALUE;
            }
            return value + delta;
        }

        private static ResolvedLine resolveOnce(Component source) {
            MutableComponent resolved = Component.empty();
            StringBuilder plain = new StringBuilder();
            appendResolved(source, Style.EMPTY, resolved, plain);
            return new ResolvedLine(resolved, plain.toString());
        }

        private static void appendResolved(Component source, Style parent, MutableComponent resolved, StringBuilder plain) {
            Style style = source.getStyle().applyTo(parent);
            ClickEvent click = source.getStyle().getClickEvent();
            if (source.getContents() == PlainTextContents.EMPTY && click != null
                    && click.getAction() == ClickEvent.Action.COPY_TO_CLIPBOARD) {
                // Rich-text closing markers have no glyphs and are skipped by Component.visit.
                resolved.append(Component.empty().setStyle(style));
            }
            source.getContents().visit((partStyle, text) -> {
                if (!text.isEmpty()) {
                    resolved.append(Component.literal(text).setStyle(partStyle));
                    plain.append(text);
                }
                return Optional.empty();
            }, style);
            for (Component sibling : source.getSiblings()) {
                appendResolved(sibling, style, resolved, plain);
            }
        }

        private static List<Integer> revealCuts(String text, Locale locale) {
            if (text.isEmpty()) {
                return List.of();
            }
            BreakIterator iterator = BreakIterator.getCharacterInstance(locale);
            iterator.setText(text);
            List<Integer> cuts = new ArrayList<>();
            iterator.first();
            for (int end = iterator.next(); end != BreakIterator.DONE; end = iterator.next()) {
                cuts.add(end);
            }
            return List.copyOf(cuts);
        }

        private static Component head(Component source, int utf16Length) {
            MutableComponent result = Component.empty();
            int[] remaining = {utf16Length};
            source.visit((style, text) -> {
                if (remaining[0] <= 0) {
                    return Optional.of(Boolean.TRUE);
                }
                int take = Math.min(remaining[0], text.length());
                if (take > 0) {
                    result.append(Component.literal(text.substring(0, take)).setStyle(style));
                    remaining[0] -= take;
                }
                return remaining[0] <= 0 ? Optional.of(Boolean.TRUE) : Optional.empty();
            }, Style.EMPTY);
            return result;
        }

        private record ResolvedLine(Component component, String text) {
        }
    }
}
