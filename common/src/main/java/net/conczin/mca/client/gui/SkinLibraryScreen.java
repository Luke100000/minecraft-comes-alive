package net.conczin.mca.client.gui;

import com.mojang.blaze3d.Blaze3D;
import com.mojang.blaze3d.platform.NativeImage;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.gui.immersive_library.*;
import net.conczin.mca.client.gui.immersive_library.responses.*;
import net.conczin.mca.client.gui.immersive_library.types.Content;
import net.conczin.mca.client.gui.immersive_library.types.LiteContent;
import net.conczin.mca.client.gui.immersive_library.types.User;
import net.conczin.mca.client.gui.widget.*;
import net.conczin.mca.client.resources.*;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.AddCustomClothingMessage;
import net.conczin.mca.network.c2s.RemoveCustomClothingMessage;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.conczin.mca.util.compat.ButtonWidget;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.joml.Matrix3x2fStack;
import com.mojang.blaze3d.platform.InputConstants;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.Collectors;

public class SkinLibraryScreen extends Screen implements AppearanceCatalogUpdateListener {
    static final int CLOTHES_H = 7;
    static final int CLOTHES_V = 2;
    static final int CLOTHES_PER_PAGE = CLOTHES_H * CLOTHES_V + 1;
    private static final Identifier TEMPLATE_IDENTIFIER = MCA.locate("textures/skin_template.png");
    private static final Identifier EMPTY_IDENTIFIER = MCA.locate("skins/empty.png");
    private static final Identifier CANVAS_IDENTIFIER = MCA.locate("temp");
    private static Workspace registeredCanvas;
    private static final float CANVAS_SCALE = 2.35f;
    private static final long SEARCH_DEBOUNCE_MILLIS = 400;
    private static final Pattern WINDOWS_DRIVE_PATH = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    private static final int PROFESSION_AREA_WIDTH = 105;
    private static final int PROFESSION_AREA_HEIGHT = 110;
    private static final int PROFESSION_CELL = 21;

    // Screen
    private final VillagerEditorScreen previousScreen;
    private Page page;
    private Thread thread;
    private Component error;
    private int timeSinceLastRebuild;
    private final RequestEpoch requestEpoch = new RequestEpoch();

    // Preview
    protected final VillagerEntityMCA villagerVisualization = PreviewEntities.villager();
    private final CompoundTag basePreviewData;

    // Account
    private boolean authenticated = false;
    private boolean awaitingAuthentication = false;
    private boolean isBrowserOpen = false;
    private User currentUser;
    private final Map<Integer, Boolean> likeOverrides = new HashMap<>();
    private long nextAuthenticationPollAt;
    private Page resumeAfterAuthentication = Page.LIBRARY;

    // Listed content
    private final List<LiteContent> serverContent = new ArrayList<>();
    private final List<LiteContent> remoteContents = new ArrayList<>();
    private final List<LiteContent> contents = new ArrayList<>();
    private ContentQuery loadedQuery;
    private ContentQuery pendingQuery;
    private boolean hasMore;
    private int selectionPage;
    private ButtonWidget pageWidget;

    // Search and filters
    private String filteredString = "";
    private EditBox searchWidget;
    private long searchDueAt;
    private SortingMode sortingMode = SortingMode.RECOMMENDATIONS;
    private SubscriptionFilter subscriptionFilter = SubscriptionFilter.LIBRARY;
    private boolean filterInvalidSkins = true;
    private boolean filterHair = false;
    private boolean filterClothing = false;
    private LiteContent similarTo;

    // Selected content
    private LiteContent hoveredContent;
    private LiteContent focusedContent;
    private LiteContent deleteConfirmationContent;
    private LiteContent reportConfirmationContent;
    private ButtonWidget deleteConfirmButton;
    private ToggleableTooltipIconButtonWidget detailLikeButton;
    private final Set<String> pendingMutations = new HashSet<>();

    // Editor
    private Workspace workspace;
    private EditBox professionSearchWidget;
    private final ColorSelector color = new ColorSelector();
    private boolean uploading = false;
    private boolean skipHairWarning;

    // Editor viewport and input
    private float x0, x1, y0, y1;
    private boolean isPanning;
    private boolean hasPanned;
    private double lastMouseX;
    private double lastMouseY;
    private int activeMouseButton = -1;
    private int lastPixelMouseX;
    private int lastPixelMouseY;

    private record ContentQuery(
            int page,
            SubscriptionFilter subscription,
            String search,
            SortingMode sorting,
            boolean filterInvalid,
            boolean filterHair,
            boolean filterClothing,
            Integer similarTo
    ) {
        private Map<String, String> parameters() {
            List<String> terms = new ArrayList<>(4);
            if (filterInvalid) terms.add("-#invalid");
            if (filterHair) terms.add("-#hair");
            if (filterClothing) terms.add("-#clothing");
            terms.add(search);

            Map<String, String> parameters = new HashMap<>(Map.of(
                    "q", String.join(",", terms),
                    "order", sorting.order,
                    "descending", "true",
                    "offset", Integer.toString(page * CLOTHES_PER_PAGE),
                    "limit", Integer.toString(CLOTHES_PER_PAGE)
            ));
            if (subscription == SubscriptionFilter.LIKED) {
                parameters.put("liked_by", "me");
            } else if (subscription == SubscriptionFilter.SUBMISSIONS) {
                parameters.put("author_id", "me");
                // Authors see their own uploads even when reports hide them from others
                parameters.put("filter_reported", "false");
            }
            if (similarTo != null) {
                parameters.put("similar_to", similarTo.toString());
            }
            return parameters;
        }
    }

    public SkinLibraryScreen() {
        this(null, null);
    }

    public SkinLibraryScreen(VillagerEditorScreen screen, VillagerEntityMCA villagerVisualization) {
        super(Component.translatable("gui.skin_library.title"));

        this.previousScreen = screen;

        if (this.previousScreen instanceof NeedleScreen) {
            filterHair = true;
        }
        if (this.previousScreen instanceof CombScreen) {
            filterClothing = true;
        }

        if (villagerVisualization != null) {
            this.villagerVisualization.load(TagValueInput.create(ProblemReporter.DISCARDING, this.villagerVisualization.registryAccess(), saveEntityData(villagerVisualization)));
        } else {
            assert Minecraft.getInstance().player != null;
            VillagerLike<?> villagerLike = MCAClient.resolveVillager(Minecraft.getInstance().player);
            if (villagerLike instanceof VillagerEntityMCA villager) {
                this.villagerVisualization.load(TagValueInput.create(ProblemReporter.DISCARDING, this.villagerVisualization.registryAccess(), saveEntityData(villager)));
            }
        }
        basePreviewData = saveEntityData(this.villagerVisualization);
    }

    private static CompoundTag saveEntityData(VillagerEntityMCA entity) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, entity.registryAccess());
        entity.save(output);
        return output.buildResult();
    }

    private static MutableComponent getProfessionText(String profession) {
        if (MCA.isBlankString(profession)) {
            return Component.translatable("entity.minecraft.villager");
        }
        String fallback = profession.substring(profession.lastIndexOf('.') + 1);
        fallback = Character.toUpperCase(fallback.charAt(0)) + fallback.substring(1);
        return Component.translatableWithFallback("entity.minecraft.villager." + profession, fallback);
    }

    static final class RequestEpoch {
        private volatile long account;
        private long authPoll;
        private long contentRequest;
        private long page;
        private long upload;
        private long imageImport;

        record Snapshot(long account, long authPoll, long contentRequest, long page, long upload, long imageImport,
                        String token, Page originPage) {
        }

        Snapshot capture(String token, Page originPage) {
            return new Snapshot(account, authPoll, contentRequest, page, upload, imageImport, token, originPage);
        }

        Snapshot beginAuthPoll(String token, Page originPage) {
            authPoll++;
            return capture(token, originPage);
        }

        Snapshot beginContentRequest(String token, Page originPage) {
            contentRequest++;
            return capture(token, originPage);
        }

        Snapshot beginUpload(String token, Page originPage) {
            upload++;
            return capture(token, originPage);
        }

        Snapshot beginImport(Page originPage) {
            imageImport++;
            return capture(null, originPage);
        }

        void onPageChange() {
            imageImport++;
            page++;
        }

        void invalidateContentRequest() {
            contentRequest++;
        }

        void invalidateUpload() {
            upload++;
        }

        void invalidateImport() {
            imageImport++;
        }

        void invalidateAccount() {
            account++;
        }

        boolean matchesAccount(long session, String token) {
            return session == account && Auth.isCurrentToken(token);
        }

        boolean matchesAccount(Snapshot snapshot) {
            return matchesAccount(snapshot.account(), snapshot.token());
        }

        boolean matchesAuthPoll(Snapshot snapshot, Page currentPage) {
            return authPoll == snapshot.authPoll() && matchesAccount(snapshot) && currentPage == snapshot.originPage();
        }

        boolean matchesContentRequest(long generation, long session, String token, Page currentPage) {
            return generation == contentRequest && matchesAccount(session, token) && currentPage == Page.LIBRARY;
        }

        boolean matchesUpload(Snapshot snapshot) {
            return upload == snapshot.upload();
        }

        boolean matchesPage(Snapshot snapshot, Page currentPage) {
            return page == snapshot.page() && currentPage == snapshot.originPage();
        }

        boolean matchesImport(Snapshot snapshot, Page currentPage) {
            return imageImport == snapshot.imageImport() && currentPage == snapshot.originPage();
        }
    }

    @Override
    public void onClose() {
        requestEpoch.invalidateImport();
        invalidateAccountRequests();
        discardWorkspace();
        if (previousScreen == null) {
            super.onClose();
        } else {
            Minecraft.getInstance().gui.setScreen(previousScreen);
        }
    }

    @Override
    protected void init() {
        super.init();

        refreshServerContent();

        thread = Thread.currentThread();

        if (page == null) {
            if (Auth.loadToken() == null) {
                setPage(Page.LIBRARY);
            } else {
                setPage(Page.LOGIN);
            }
        } else {
            refreshPage();
        }
    }

    private ContentQuery createQuery() {
        return new ContentQuery(selectionPage, subscriptionFilter, filteredString, sortingMode,
                filterInvalidSkins, filterHair, filterClothing, similarTo == null ? null : similarTo.content_id());
    }

    private void loadPage() {
        if (page != Page.LIBRARY) {
            return;
        }
        ContentQuery query = createQuery();
        if (query.equals(loadedQuery) || query.equals(pendingQuery)) {
            return;
        }

        loadedQuery = null;
        hasMore = false;
        remoteContents.clear();
        pendingQuery = query;
        RequestEpoch.Snapshot context = requestEpoch.beginContentRequest(Auth.getToken(), page);

        CompletableFuture
                .supplyAsync(() -> Api.requestWithToken(Api.HttpMethod.GET, ContentListResponse.class,
                        "v3/content/mca", query.parameters(), null, context.token()))
                .whenComplete((response, failure) -> Minecraft.getInstance().executeIfPossible(
                        () -> acceptContents(query, context.contentRequest(), context.account(), context.token(), response, failure)));
    }

    private void acceptContents(ContentQuery query, long generation, long session, String token, Response response, Throwable failure) {
        if (!requestEpoch.matchesContentRequest(generation, session, token, page) || !query.equals(pendingQuery)) {
            return;
        }

        pendingQuery = null;
        if (!query.equals(createQuery())) {
            return;
        }

        if (failure == null && response instanceof ContentListResponse(Content[] loadedContents, boolean more) && loadedContents != null) {
            loadedQuery = query;
            hasMore = more;
            remoteContents.clear();
            Arrays.stream(loadedContents).filter(Objects::nonNull).map(Content::lite).forEach(remoteContents::add);
            clearError();
            refreshContentList();
        } else {
            setError(Component.translatable("gui.skin_library.list_fetch_failed"));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        super.extractRenderState(context, mouseX, mouseY, delta);

        final Matrix3x2fStack matrices = context.pose();

        hoveredContent = null;

        villagerVisualization.setAge(0);
        villagerVisualization.refreshDimensions();

        List<Component> tooltip = null;

        switch (page) {
            case LIBRARY -> {
                for (ContentSlot slot : contentSlots()) {
                    LiteContent c = slot.content();
                    int cx = slot.cx();
                    int cy = slot.cy();
                    setDummyTexture(villagerVisualization, c);

                    if (Math.abs(cx - mouseX) <= 15 && Math.abs(cy - mouseY - 10) <= 25) {
                        hoveredContent = c;
                        tooltip = getMetaDataText(c);
                    }

                    villagerVisualization.getGenetics().setGender(SkinCache.getMeta(c).map(SkinMeta::getGender).orElse(Gender.MALE).binary());
                    PreviewEntityAnimation.withPreviewTime(villagerVisualization, () -> {
                        InventoryScreen.extractEntityInInventoryFollowsMouse(context, cx - 25, cy - 50, cx + 25, cy + 30, hoveredContent == c ? 30 : 28, 0, mouseX, mouseY, villagerVisualization);
                        return null;
                    });
                }

                if (!authenticated && (subscriptionFilter == SubscriptionFilter.LIKED || subscriptionFilter == SubscriptionFilter.SUBMISSIONS)) {
                    drawTextBox(context, Component.translatable("gui.skin_library.like_locked"));
                }
            }
            case EDITOR_LOCKED -> {
                drawTextBox(context, Component.translatable("gui.skin_library.locked"));
            }
            case EDITOR_PREPARE -> {
                drawTextBox(context, Component.translatable("gui.skin_library.drop"));
            }
            case EDITOR_TYPE -> {
                drawTextBox(context, Component.translatable("gui.skin_library.prepare"));
            }
            case DELETE -> {
                drawTextBox(context, Component.translatable("gui.skin_library.delete_confirm"));
            }
            case REPORT -> {
                drawTextBox(context, Component.translatable("gui.skin_library.report_confirm"));
            }
            case EDITOR -> {
                if (workspace.isDirty()) {
                    workspace.backendTexture.upload();
                    Minecraft.getInstance().getTextureManager().register(CANVAS_IDENTIFIER, workspace.backendTexture);
                    registeredCanvas = workspace;
                    workspace.setDirty(false);
                }

                //painting area
                int tw = 64;
                int th = 64;
                matrices.pushMatrix();
                matrices.translate(width / 2.0f - tw * CANVAS_SCALE / 2.0f, height / 2.0f - th * CANVAS_SCALE / 2.0f);
                matrices.scale(CANVAS_SCALE, CANVAS_SCALE);

                // Calculate the clamped vertex and UV coordinates
                float vx0 = Mth.clamp(0, x0, x1);
                float vx1 = Mth.clamp(1, x0, x1);
                float vy0 = Mth.clamp(0, y0, y1);
                float vy1 = Mth.clamp(1, y0, y1);

                float uvx0 = (vx0 - x0) / (x1 - x0);
                float uvx1 = (vx1 - x0) / (x1 - x0);
                float uvy0 = (vy0 - y0) / (y1 - y0);
                float uvy1 = (vy1 - y0) / (y1 - y0);

                //draw template
                WidgetUtils.drawTexturedQuad(context, TEMPLATE_IDENTIFIER, vx0 * 64, vx1 * 64, vy0 * 64, vy1 * 64, uvx0, uvx1, uvy0, uvy1, ARGB.white(0.25f));

                //draw canvas
                WidgetUtils.drawTexturedQuad(context, CANVAS_IDENTIFIER, vx0 * 64, vx1 * 64, vy0 * 64, vy1 * 64, uvx0, uvx1, uvy0, uvy1);

                //border
                WidgetUtils.drawRectangle(context, -1, -1, tw + 1, th + 1, 0xaaffffff);

                matrices.popMatrix();

                //dummy
                applyBasePreview(villagerVisualization);
                if (workspace.skinType == SkinType.CLOTHING) {
                    villagerVisualization.setClothes(CANVAS_IDENTIFIER);
                } else {
                    villagerVisualization.setHairStyle(HairStyle.singleLayer(CANVAS_IDENTIFIER.toString(), workspace.gender.binary(), 1.0F));
                    villagerVisualization.setClothes(EMPTY_IDENTIFIER);
                }

                int cx = width / 2 + 150;
                int cy = height / 2 - 10;

                villagerVisualization.getGenetics().setGender(workspace.gender.binary());
                WidgetUtils.drawBackgroundEntity(context, cx, cy, 50, mouseX, mouseY, villagerVisualization);

                if (workspace.skinType == SkinType.HAIR) {
                    context.centeredText(font, Component.translatable("gui.skin_library.hair_color"), width / 2 - 150, height / 2 - 40, 0xAAFFFFFF);
                }

                //hovered element
                int x = (int) getPixelX();
                int y = (int) getPixelY();
                if (x >= 0 && x < 64 && y >= 0 && y < 64) {
                    SkinLocations.Part part = SkinLocations.LOOKUP[x][y];
                    if (part != null) {
                        Component text = part.getTranslation();
                        int textWidth = font.width(text);
                        WidgetUtils.drawTooltip(context, font, text, width / 2 - textWidth / 2 - 12, height / 2 - 68);
                    }
                }
            }
            case LOGIN -> {
                pollAuthentication();

                // auth hint
                if (isBrowserOpen) {
                    drawTextBox(context, Component.translatable("gui.skin_library.authenticating_browser"));
                } else if (error != null) {
                    drawTextBox(context, Component.translatable("gui.skin_library.authenticating"));
                } else {
                    drawTextBox(context, Component.translatable("gui.skin_library.authenticating").append(Component.literal(" " + ".".repeat((int) (System.currentTimeMillis() / 500 % 4)))));
                }
            }
            case DETAIL -> {
                //dummy
                setDummyTexture(villagerVisualization, focusedContent);

                int cx = width / 2;
                int cy = height / 2;

                villagerVisualization.getGenetics().setGender(SkinCache.getMeta(focusedContent).map(SkinMeta::getGender).orElse(Gender.MALE).binary());
                InventoryScreen.extractEntityInInventoryFollowsMouse(context, cx - 30, cy - 60, cx + 30, cy + 60, 60, 0, mouseX, mouseY, villagerVisualization);

                //metadata
                WidgetUtils.drawTooltip(context, font, getMetaDataText(focusedContent), width / 2 + 200, height / 2 - 50);
            }
        }

        if (tooltip != null) {
            WidgetUtils.drawTooltip(context, font, tooltip, mouseX, mouseY);
        }

        if (error != null) {
            context.centeredText(font, error, width / 2, height / 2, 0xFFFF0000);
        }
    }

    private void setDummyTexture(VillagerEntityMCA preview, LiteContent content) {
        applyBasePreview(preview);
        if (content.hasTag("clothing")) {
            preview.setHair("");
            preview.setHairStyleId("");
            preview.clearLayeredHair();
            preview.setClothes(SkinCache.getTextureIdentifier(content));
        } else {
            preview.setHairStyle(HairStyle.singleLayer(SkinCache.getTextureIdentifier(content).toString(), preview.getGenetics().getGender(), 1.0F));
            preview.setClothes(EMPTY_IDENTIFIER);
        }
    }

    private void applyBasePreview(VillagerEntityMCA preview) {
        if (basePreviewData != null) {
            preview.load(TagValueInput.create(ProblemReporter.DISCARDING, preview.registryAccess(), basePreviewData));
        }
    }

    private List<Component> getMetaDataText(LiteContent content) {
        Optional<SkinMeta> meta = SkinCache.getMeta(content);
        if (meta.isEmpty()) {
            return List.of(Component.literal(content.title()));
        } else {
            List<Component> wrap = FlowingText.wrap(Component.literal(String.join(", ", content.tags())).withStyle(ChatFormatting.YELLOW), 160);
            ArrayList<Component> texts = new ArrayList<>(List.of(
                    Component.literal(content.title()),
                    Component.translatable("gui.skin_library.meta.by", content.username()).withStyle(ChatFormatting.ITALIC),
                    Component.translatable("gui.skin_library.meta.likes", getLikes(content)).withStyle(ChatFormatting.GRAY),
                    Component.translatable("gui.skin_library.gender", meta.get().getGender() == Gender.MALE ? Component.translatable("gui.villager_editor.masculine") : (meta.get().getGender() == Gender.FEMALE ? Component.translatable("gui.villager_editor.feminine") : Component.translatable("gui.villager_editor.neutral"))),
                    Component.translatable("gui.skin_library.profession", getProfessionText(meta.get().getProfession())),
                    Component.translatable("gui.skin_library.temperature", Component.translatable("gui.skin_library.temperature." + (meta.get().getTemperature() + 2))),
                    Component.translatable("gui.skin_library.chance_val", (int) (meta.get().getChance() * 100)).withStyle(ChatFormatting.GRAY)
            ));
            texts.addAll(wrap);

            if (content.tags().contains("invalid")) {
                texts.add(Component.translatable("gui.skin_library.probably_not_valids").withStyle(ChatFormatting.BOLD).withStyle(ChatFormatting.RED));
            }

            return texts;
        }
    }

    private double getScreenScaleX() {
        assert minecraft != null;
        return (double) this.minecraft.getWindow().getGuiScaledWidth() / (double) this.minecraft.getWindow().getScreenWidth();
    }

    private double getScreenScaleY() {
        assert minecraft != null;
        return (double) this.minecraft.getWindow().getGuiScaledHeight() / (double) this.minecraft.getWindow().getScreenHeight();
    }

    private double getCanvasX() {
        assert minecraft != null;
        double x = minecraft.mouseHandler.xpos() * getScreenScaleX();
        return (x - width / 2.0 + 32 * CANVAS_SCALE) / CANVAS_SCALE / 64.0;
    }

    private double getCanvasY() {
        assert minecraft != null;
        double y = minecraft.mouseHandler.ypos() * getScreenScaleY();
        return (y - height / 2.0 + 32 * CANVAS_SCALE) / CANVAS_SCALE / 64.0;
    }

    private float getPixelX() {
        double cx = getCanvasX();
        return (int) ((cx - x0) / (x1 - x0) * 64);
    }

    private float getPixelY() {
        double cy = getCanvasY();
        return (int) ((cy - y0) / (y1 - y0) * 64.0);
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        mouseDeltaMoved(lastMouseX - mouseX, lastMouseY - mouseY);

        lastMouseX = mouseX;
        lastMouseY = mouseY;

        super.mouseMoved(mouseX, mouseY);
    }

    protected void mouseDeltaMoved(double deltaX, double deltaY) {
        if (isPanning) {
            float ox = (float) (deltaX / 64 / CANVAS_SCALE);
            x0 -= ox;
            x1 -= ox;

            float oy = (float) (deltaY / 64 / CANVAS_SCALE);
            y0 -= oy;
            y1 -= oy;

            hasPanned = true;
        } else {
            hasPanned = false;
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int keyCode = event.key();
        if (keyCode == InputConstants.KEY_RETURN && searchWidget != null && getFocused() == searchWidget) {
            applySearch();
            return true;
        }

        boolean typing = getFocused() instanceof EditBox;

        // Pan
        if (keyCode == InputConstants.KEY_SPACE && !typing) {
            isPanning = true;
            return true;
        }

        if (page == Page.EDITOR && !typing) {
            // Reset viewport
            if (keyCode == InputConstants.KEY_R) {
                x0 = 0.0f;
                x1 = 1.0f;
                y0 = 0.0f;
                y1 = 1.0f;
                return true;
            }

            // Fill-delete
            if (keyCode == InputConstants.KEY_F) {
                workspace.fillDelete((int) getPixelX(), (int) getPixelY());
                return true;
            }

            // Undo
            if (keyCode == InputConstants.KEY_Y || keyCode == InputConstants.KEY_Z) {
                workspace.undo();
                return true;
            }

            // Color pick
            if (keyCode == InputConstants.KEY_P) {
                pickColor();
                return true;
            }
        }

        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (event.key() == InputConstants.KEY_SPACE) {
            isPanning = false;
        }

        return super.keyReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        double mouseX = event.x(), mouseY = event.y();
        int button = event.button();
        if (!isPanning && button == activeMouseButton && page == Page.EDITOR) {
            int x = canvasPixel(mouseX, width / 2.0, x0, x1);
            int y = canvasPixel(mouseY, height / 2.0, y0, y1);
            ClientUtils.bethlehemLine(lastPixelMouseX, lastPixelMouseY, x, y, this::paint);
            lastPixelMouseX = x;
            lastPixelMouseY = y;
            return true;
        }

        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (page == Page.EDITOR) {
            if (!Double.isFinite(scrollY)) {
                return true;
            }
            float[] horizontal = zoomSpan(x0, x1, mouseX, width / 2.0, scrollY);
            float[] vertical = zoomSpan(y0, y1, mouseY, height / 2.0, scrollY);
            x0 = horizontal[0];
            x1 = horizontal[1];
            y0 = vertical[0];
            y1 = vertical[1];
            return true;
        }

        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private static int canvasPixel(double coordinate, double center, float start, float end) {
        double normalized = (coordinate - center + 32 * CANVAS_SCALE) / CANVAS_SCALE / 64.0;
        return (int) ((normalized - start) / (end - start) * 64.0);
    }

    private static float[] zoomSpan(float start, float end, double mouseCoordinate, double center, double scrollY) {
        double span = end - start;
        double proposed = span * (1.0 + scrollY * 0.2);
        double newSpan = Math.clamp(proposed, 1.0 / 64.0, 16.0);
        double cursor = (mouseCoordinate - center + 32 * CANVAS_SCALE) / CANVAS_SCALE / 64.0;
        double newStart = cursor - (cursor - start) / span * newSpan;
        return new float[]{(float) newStart, (float) (newStart + newSpan)};
    }

    @Override
    public void tick() {
        super.tick();

        timeSinceLastRebuild++;
        if (searchDueAt != 0 && Util.getMillis() >= searchDueAt) {
            applySearch();
        }
    }

    private void applySearch() {
        searchDueAt = 0;
        String search = normalizeSearch(searchWidget.getValue());
        if (!search.equals(filteredString)) {
            filteredString = search;
            selectionPage = 0;
            if (page == Page.LIBRARY) {
                refreshContentList();
            }
        }
    }

    private static String normalizeSearch(String search) {
        return Arrays.stream(search.split(","))
                .map(String::strip)
                .filter(term -> term.codePoints().anyMatch(Character::isLetterOrDigit))
                .collect(Collectors.joining(","));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x(), mouseY = event.y();
        int button = event.button();
        if (timeSinceLastRebuild < 2) {
            return false;
        }

        // Clicking elsewhere leaves the text box.
        if (getFocused() instanceof EditBox box && !box.isMouseOver(event.x(), event.y())) {
            setFocused(null);
        }

        // Widgets own their pointer presses; an editor canvas stroke must not start beneath one.
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }

        if (page == Page.EDITOR) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT) {
                int x = canvasPixel(mouseX, width / 2.0, x0, x1);
                int y = canvasPixel(mouseY, height / 2.0, y0, y1);
                if (!workspace.validPixel(x, y) || isPanning) {
                    return false;
                }

                activeMouseButton = button;
                workspace.saveSnapshot(true);
                paint(x, y);
                lastPixelMouseX = x;
                lastPixelMouseY = y;
                return true;
            } else if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
                isPanning = true;
                hasPanned = false;
                return true;
            }
        } else if (page == Page.LIBRARY && button == InputConstants.MOUSE_BUTTON_LEFT) {
            for (ContentSlot slot : contentSlots()) {
                if (Math.abs(slot.cx() - mouseX) > 15 || Math.abs(slot.cy() - mouseY - 10) > 25) {
                    continue;
                }
                LiteContent selected = slot.content();
                if (previousScreen == null) {
                    focusedContent = selected;
                    setPage(Page.DETAIL);
                    return true;
                } else {
                    if (selected.hasTag("clothing")) {
                        var villager = previousScreen.getVillager();
                        villager.setClothes(SkinCache.libraryIdentifier(selected.content_id()));
                        previousScreen.markClothingSelected();
                        returnToPreviousScreen();
                    } else if (selected.hasTag("hair")) {
                        previousScreen.applyLibraryHair(SkinCache.libraryIdentifier(selected.content_id()));
                        returnToPreviousScreen();
                        return true;
                    }
                }
                return true;
            }
        }

        return false;
    }

    private void returnToPreviousScreen() {
        discardWorkspace();
        previousScreen.syncVillagerData();
        if (previousScreen instanceof NeedleScreen || previousScreen instanceof CombScreen) {
            previousScreen.onClose();
        } else {
            onClose();
        }
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        int button = event.button();
        if (button == activeMouseButton) {
            activeMouseButton = -1;
        }

        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE) {
            isPanning = false;
            if (!hasPanned && page == Page.EDITOR) {
                pickColor();
            }
        }

        return super.mouseReleased(event);
    }

    private void drawTextBox(GuiGraphicsExtractor context, Component text) {
        List<Component> wrap = FlowingText.wrap(text, 220);
        int y = height / 2 - 20 - wrap.size() * 12;
        context.fill(width / 2 - 115, y - 5, width / 2 + 115, y + 12 * wrap.size(), 0x50000000);
        for (Component t : wrap) {
            context.centeredText(font, t, width / 2, y, 0xFFFFFFFF);
            y += 12;
        }
    }

    private void paint(int x, int y) {
        if (page == SkinLibraryScreen.Page.EDITOR && workspace.validPixel(x, y)) {
            if (activeMouseButton == InputConstants.MOUSE_BUTTON_LEFT) {
                workspace.currentImage.setPixel(x, y, color.getColor());
                workspace.setDirty(true);
            } else if (activeMouseButton == InputConstants.MOUSE_BUTTON_RIGHT) {
                workspace.currentImage.setPixel(x, y, 0);
                workspace.setDirty(true);
            }
        }
    }

    private void pickColor() {
        int x = (int) getPixelX();
        int y = (int) getPixelY();
        if (workspace.validPixel(x, y)) {
            int pixel = workspace.currentImage.getPixel(x, y);
            color.setRGB(
                    ARGB.red(pixel) / 255.0,
                    ARGB.green(pixel) / 255.0,
                    ARGB.blue(pixel) / 255.0
            );
            if (workspace.skinType == SkinType.HAIR) color.setHSV(0, 0, color.brightness);
        }
    }

    private void rebuild() {
        clearWidgets();
        detailLikeButton = null;

        timeSinceLastRebuild = 0;

        if (page == Page.LIBRARY || page == Page.EDITOR_LOCKED || page == Page.EDITOR_PREPARE || page == Page.EDITOR_TYPE) {
            buildPageTabs();
        }

        switch (page) {
            case LIBRARY -> buildLibrary();
            case EDITOR_PREPARE -> buildEditorPrepare();
            case EDITOR_TYPE -> buildEditorType();
            case LOGIN -> addRenderableWidget(new ButtonWidget(width / 2 - 50, height / 2 + 25, 100, 20,
                    Component.translatable("gui.skin_library.cancel"),
                    v -> cancelAuthentication()));
            case DETAIL -> buildDetail();
            case DELETE -> buildDelete();
            case REPORT -> buildReport();
            case EDITOR -> buildEditor();
        }

        // clearWidgets() keeps the focus, which would leave keys going to a widget no longer shown
        if (getFocused() != null && !children().contains(getFocused())) {
            setFocused(null);
        }
    }

    private void buildPageTabs() {
        List<Page> tabs = List.of(Page.LIBRARY, Page.EDITOR_PREPARE, Page.HELP, authenticated ? Page.LOGOUT : Page.LOGIN);
        int x = page == Page.LIBRARY ? width / 2 - 20 : width / 2 - 110;
        int w = 220 / tabs.size();
        for (Page tab : tabs) {
            addRenderableWidget(new ButtonWidget(x, height / 2 - 110, w, 20,
                    Component.translatable("gui.skin_library.page." + tab.name().toLowerCase(Locale.ROOT)),
                    sender -> setPage(tab))).active = tab != page;
            x += w;
        }
    }

    private void buildLibrary() {
        //page
        addRenderableWidget(new ButtonWidget(width / 2 - 30 - 30, height / 2 + 80, 30, 20, Component.literal("<<"), sender -> {
            setSelectionPage(selectionPage - 1);
            refreshContentList();
        }));
        pageWidget = addRenderableWidget(new ButtonWidget(width / 2 - 30, height / 2 + 80, 60, 20, Component.literal(""), sender -> {
        }));
        addRenderableWidget(new ButtonWidget(width / 2 + 30, height / 2 + 80, 30, 20, Component.literal(">>"), sender -> {
            setSelectionPage(selectionPage + 1);
            refreshContentList();
        })).active = hasMore;
        setSelectionPage(selectionPage);

        //sorting icons, centered between the panel edge and the page buttons
        int iconX = width / 2 - 182;
        addSortingButton(iconX, 6 * 16, 3 * 16, SortingMode.LIKES, "gui.skin_library.sort_likes");
        addSortingButton(iconX + 22, 7 * 16, 3 * 16, SortingMode.NEWEST, "gui.skin_library.sort_newest");
        addSortingButton(iconX + 22 * 2, 14 * 16, 3 * 16, SortingMode.RECOMMENDATIONS, "gui.skin_library.sort_recommendations");
        addSortingButton(iconX + 22 * 3, 9 * 16, 16, SortingMode.HOT, "gui.skin_library.sort_hot");
        addSortingButton(iconX + 22 * 4, 10 * 16, 16, SortingMode.POPULAR, "gui.skin_library.sort_popular");

        //filters
        iconX = width / 2 + 42;
        if (subscriptionFilter != SubscriptionFilter.GLOBAL) {
            addRenderableWidget(new ToggleableTooltipIconButtonWidget(iconX + 22 * 2, height / 2 + 82, 9 * 16, 3 * 16,
                    filterInvalidSkins,
                    Component.translatable("gui.skin_library.filter_invalid"),
                    v -> {
                        filterInvalidSkins = !filterInvalidSkins;
                        refreshContentList();
                    }));

            addRenderableWidget(new ToggleableTooltipIconButtonWidget(iconX + 22 * 3, height / 2 + 82, 12 * 16, 3 * 16,
                    filterClothing,
                    Component.translatable("gui.skin_library.filter_clothing"),
                    v -> {
                        filterClothing = !filterClothing;
                        refreshContentList();
                    }));

            addRenderableWidget(new ToggleableTooltipIconButtonWidget(iconX + 22 * 4, height / 2 + 82, 13 * 16, 3 * 16,
                    filterHair,
                    Component.translatable("gui.skin_library.filter_hair"),
                    v -> {
                        filterHair = !filterHair;
                        refreshContentList();
                    }));
        }

        //website
        addRenderableWidget(new ToggleableTooltipIconButtonWidget(width / 2 + 172, height / 2 + 82, 11 * 16, 16,
                true,
                Component.translatable("gui.skin_library.website"),
                v -> openUri(Config.getInstance().immersiveLibraryUrl + "/mca")));

        //search, or the asset whose similar assets are listed
        if (similarTo != null) {
            addRenderableWidget(new TooltipButtonWidget(width / 2 - 200 + 65, height / 2 - 110, 110, 20,
                    Component.translatable("gui.skin_library.similar_to", similarTo.title()),
                    Component.translatable("gui.skin_library.similar_to.tooltip"),
                    v -> {
                        similarTo = null;
                        selectionPage = 0;
                        refreshContentList();
                    }));
        } else if (subscriptionFilter != SubscriptionFilter.GLOBAL) {
            // Kept across rebuilds, so it stays focused and keeps its cursor and selection
            if (searchWidget == null) {
                searchWidget = new EditBox(this.font, 0, 0, 110, 16, Component.translatable("gui.skin_library.search"));
                searchWidget.setMaxLength(64);
                searchWidget.setValue(filteredString);
                searchWidget.setHint(Component.translatable("gui.skin_library.search"));
                searchWidget.setTooltip(Tooltip.create(Component.translatable("gui.skin_library.search.tooltip")));
                searchWidget.setResponder(s -> searchDueAt = Util.getMillis() + SEARCH_DEBOUNCE_MILLIS);
            }
            searchWidget.setPosition(width / 2 - 200 + 65, height / 2 - 110 + 2);
            addRenderableWidget(searchWidget);
        }

        //group
        addRenderableWidget(CycleButton.builder(SubscriptionFilter::getText, subscriptionFilter)
                .withValues(SubscriptionFilter.values())
                .displayOnlyValue()
                .create(width / 2 - 200, height / 2 - 110, 60, 20, Component.literal(""), (button, filter) -> {
                    this.subscriptionFilter = filter;
                    selectionPage = 0;
                    refreshContentList();
                }));

        //controls below each listed asset
        for (ContentSlot slot : contentSlots()) {
            int cx = slot.cx();
            int cy = slot.cy() + 15;

            drawControls(slot.content(), false, cx, cy);

            if (slot.content().tags().contains("invalid")) {
                addRenderableWidget(new ToggleableTooltipIconButtonWidget(cx + 12, cy - 16, 9 * 16, 3 * 16,
                        true,
                        Component.translatable("gui.skin_library.probably_not_valids"),
                        v -> {
                        }));
            }
        }
    }

    private void buildEditorPrepare() {
        EditBox urlWidget = addRenderableWidget(new EditBox(this.font, width / 2 - 90, height / 2 - 18, 180, 16,
                Component.literal("URL")));
        urlWidget.setMaxLength(1024);

        addRenderableWidget(new ButtonWidget(width / 2 - 50, height / 2 + 5, 100, 20,
                Component.translatable("gui.skin_library.load_image"),
                sender -> loadImage(urlWidget.getValue())));
    }

    private void buildEditorType() {
        addRenderableWidget(new ButtonWidget(width / 2 - 100, height / 2, 95, 20,
                Component.translatable("gui.skin_library.prepare.hair"),
                v -> {
                    workspace.skinType = SkinType.HAIR;
                    color.setHSV(0, 0, 0.5);
                    setPage(Page.EDITOR);
                }));

        addRenderableWidget(new ButtonWidget(width / 2 + 5, height / 2, 95, 20,
                Component.translatable("gui.skin_library.prepare.clothing"),
                v -> {
                    workspace.skinType = SkinType.CLOTHING;
                    setPage(Page.EDITOR);
                }));

        addRenderableWidget(new TooltipButtonWidget(width / 2 - 10, height / 2 + 30, 20, 20,
                Component.literal("?"),
                Component.translatable("gui.skin_library.help"),
                v -> openHelp()));
    }

    private void buildDetail() {
        boolean canModify = canModifyContent(focusedContent);
        if (canModify) {
            //tag name
            EditBox tagNameWidget = addRenderableWidget(new EditBox(this.font, width / 2 - 200, height / 2 - 100 + 2, 95, 16,
                    Component.literal("")));
            tagNameWidget.setMaxLength(20);
            tagNameWidget.setHint(Component.literal("New Tag Name"));

            //add tag
            addRenderableWidget(new TooltipButtonWidget(width / 2 - 100, height / 2 - 100, 40, 20, "gui.skin_library.add", sender -> {
                String tag = tagNameWidget.getValue().trim().toLowerCase(Locale.ROOT);
                if (!tag.isEmpty()) {
                    setTag(focusedContent.content_id(), tag, true);
                }
            }));
        }

        drawControls(focusedContent, true, width / 2 + 130, height / 2 + 60);

        addRenderableWidget(new ButtonWidget(width / 2 - 40, height / 2 + 60, 80, 20,
                Component.translatable("gui.skin_library.close"),
                v -> setPage(Page.LIBRARY)));

        //tags
        int ty = height / 2 - 70;
        for (String tag : focusedContent.tags()) {
            if (Workspace.SYSTEM_TAGS.contains(tag) && !isModerator()) {
                continue;
            }
            if (canModify) {
                addRenderableWidget(new ButtonWidget(width / 2 - 200, ty, 20, 20,
                        Component.literal("X"),
                        v -> {
                            setTag(focusedContent.content_id(), tag, false);
                        }));
            }
            addRenderableWidget(new ButtonWidget(width / 2 - 200 + 20, ty, font.width(tag) + 10, 20,
                    Component.literal(tag),
                    v -> {
                    }));
            ty += 20;
        }
    }

    private void buildDelete() {
        addRenderableWidget(new ButtonWidget(width / 2 - 65, height / 2, 60, 20,
                Component.translatable("gui.skin_library.cancel"),
                v -> setPage(Page.DETAIL)));
        deleteConfirmButton = addRenderableWidget(new ButtonWidget(width / 2 + 5, height / 2, 60, 20,
                Component.translatable("gui.skin_library.delete"),
                v -> {
                    removeContent(deleteConfirmationContent.content_id());
                }));
        updateDeleteConfirmState();
    }

    private void buildReport() {
        addReportButton(width / 2 - 105, "INVALID", "gui.skin_library.report_invalid");
        addReportButton(width / 2 + 5, "DEFAULT", "gui.skin_library.report_default");

        addRenderableWidget(new ButtonWidget(width / 2 - 50, height / 2 + 22, 100, 20,
                Component.translatable("gui.skin_library.cancel"),
                v -> setPage(Page.DETAIL)));
    }

    private void buildEditor() {
        // name
        EditBox nameWidget = addRenderableWidget(new EditBox(this.font, width / 2 - 60, height / 2 - 105, 120, 20,
                Component.translatable("gui.skin_library.name")));
        nameWidget.setMaxLength(1024);
        nameWidget.setValue(workspace.title);
        nameWidget.setHint(Component.translatable("gui.skin_library.name"));
        nameWidget.setTooltip(Tooltip.create(Component.translatable("gui.skin_library.name.tooltip")));
        nameWidget.setResponder(v -> workspace.title = v);

        // tags
        EditBox tagsWidget = addRenderableWidget(new EditBox(this.font, width / 2 - 200, height / 2 + 82, 105, 16,
                Component.translatable("gui.skin_library.tags")));
        tagsWidget.setMaxLength(256);
        tagsWidget.setValue(workspace.tags);
        tagsWidget.setHint(Component.translatable("gui.skin_library.tags"));
        tagsWidget.setTooltip(Tooltip.create(Component.translatable("gui.skin_library.tags.tooltip", Workspace.MIN_TAGS)));
        tagsWidget.setResponder(v -> workspace.tags = v);

        // help
        addRenderableWidget(new TooltipButtonWidget(width / 2 + 65, height / 2 - 105, 20, 20,
                Component.literal("?"),
                Component.translatable("gui.skin_library.tool_help"),
                v -> openHelp()));

        // gender
        addRenderableWidget(CycleButton.builder(Gender::getText, workspace.gender)
                .withValues(Gender.MALE, Gender.NEUTRAL, Gender.FEMALE)
                .displayOnlyValue()
                .create(width / 2 - 200, height / 2 - 80, 105, 20, Component.literal(""),
                        (button, gender) -> workspace.gender = gender));

        if (workspace.skinType == SkinType.CLOTHING) {
            buildClothingProperties();
        }

        buildColorTools(height / 2 - 5);

        // cancel
        addRenderableWidget(new ButtonWidget(width / 2 - 80, height / 2 + 80, 75, 20,
                Component.translatable("gui.skin_library.cancel"),
                v -> setPage(Page.LIBRARY)));

        // publish
        addRenderableWidget(new ButtonWidget(width / 2 + 5, height / 2 + 80, 75, 20,
                Component.translatable("gui.skin_library.publish"),
                v -> publish()));
    }

    private void buildClothingProperties() {
        // temperature
        addRenderableWidget(new IntegerSliderWidget(width / 2 - 200, height / 2 - 60, 105, 20,
                workspace.temperature,
                -2, 2,
                v -> workspace.temperature = v,
                v -> Component.translatable("gui.skin_library.temperature." + (v + 2)),
                () -> Component.translatable("gui.skin_library.temperature.tooltip")
        ));

        buildProfessionPicker();
    }

    private void buildProfessionPicker() {
        List<VillagerProfession> professions = BuiltInRegistries.VILLAGER_PROFESSION.stream().toList();
        int x = width / 2 - 200;
        int y = height / 2 - 30;
        int columns = (PROFESSION_AREA_WIDTH + 1) / PROFESSION_CELL;
        int rows = (PROFESSION_AREA_HEIGHT + 1) / PROFESSION_CELL;

        if (professions.size() > columns * rows) {
            // Keep the search widget across rebuilds to preserve its text and focus.
            if (professionSearchWidget == null) {
                professionSearchWidget = new EditBox(this.font, 0, 0, PROFESSION_AREA_WIDTH, 16,
                        Component.translatable("gui.skin_library.search"));
                professionSearchWidget.setHint(Component.translatable("gui.skin_library.search"));
                professionSearchWidget.setResponder(v -> rebuild());
            }
            professionSearchWidget.setPosition(x, y);
            addRenderableWidget(professionSearchWidget);

            y += 18;
            rows = (PROFESSION_AREA_HEIGHT - 18 + 1) / PROFESSION_CELL;
            professions = findProfessions(professions, professionSearchWidget.getValue(), columns * rows);
        }

        List<ItemButtonWidget> widgets = new ArrayList<>();
        for (VillagerProfession profession : professions) {
            String professionName = getProfessionName(profession);
            String professionPath = BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession).getPath();
            int ox = widgets.size() % columns;
            int oy = widgets.size() / columns;
            ItemButtonWidget widget = addRenderableWidget(new ItemButtonWidget(
                    x + ox * PROFESSION_CELL, y + oy * PROFESSION_CELL, PROFESSION_CELL - 1,
                    getProfessionText(professionPath),
                    ProfessionIcons.ICONS.getOrDefault(professionPath, Items.OAK_SAPLING.getDefaultInstance()),
                    v -> {
                        workspace.profession = professionName;
                        widgets.forEach(b -> b.active = true);
                        v.active = false;
                    }));
            widget.active = !Objects.equals(workspace.profession, professionName);
            widgets.add(widget);
        }
    }

    private List<VillagerProfession> findProfessions(List<VillagerProfession> professions, String query, int limit) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        List<VillagerProfession> matches = professions.stream()
                .filter(profession -> {
                    String path = BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession).getPath();
                    return path.contains(needle)
                            || getProfessionText(path).getString().toLowerCase(Locale.ROOT).contains(needle);
                })
                .limit(limit)
                .collect(Collectors.toCollection(ArrayList::new));

        professions.stream()
                .filter(profession -> Objects.equals(workspace.profession, getProfessionName(profession))
                        && !matches.contains(profession))
                .findFirst()
                .ifPresent(selected -> {
                    if (matches.size() == limit) {
                        matches.removeLast();
                    }
                    matches.addFirst(selected);
                });
        return matches;
    }

    private static String getProfessionName(VillagerProfession profession) {
        String path = BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession).getPath();
        return "none".equals(path) ? null : path;
    }

    private void buildColorTools(int y) {
        if (workspace.skinType == SkinType.CLOTHING) {
            color.hueWidget = addRenderableWidget(new HorizontalColorPickerWidget(width / 2 + 100, y, 100, 15,
                    color.hue / 360.0,
                    MCA.locate("textures/colormap/hue.png"),
                    (vx, vy) -> color.setHSV(vx * 360, color.saturation, color.brightness)));

            color.saturationWidget = addRenderableWidget(new HorizontalGradientWidget(width / 2 + 100, y + 20, 100, 15,
                    color.saturation,
                    () -> toRGBA(color.hue, 0.0, 1.0),
                    () -> toRGBA(color.hue, 1.0, 1.0),
                    (vx, vy) -> color.setHSV(color.hue, vx, color.brightness)));
        }

        color.brightnessWidget = addRenderableWidget(new HorizontalGradientWidget(width / 2 + 100, y + 40, 100, 15,
                color.brightness,
                () -> toRGBA(color.hue, color.saturation, 0.0),
                () -> toRGBA(color.hue, color.saturation, 1.0),
                (vx, vy) -> color.setHSV(color.hue, color.saturation, vx)));

        // fill tool strength
        addRenderableWidget(new IntegerSliderWidget(width / 2 + 100, y + 60, 100, 20,
                workspace.fillToolThreshold,
                0, 128,
                v -> workspace.fillToolThreshold = v,
                v -> Component.translatable("gui.skin_library.fillToolThreshold"),
                () -> Component.translatable("gui.skin_library.fillToolThreshold.tooltip")
        ));

        addRenderableWidget(new ButtonWidget(width / 2 + 100, y + 85, 100, 20,
                Component.translatable("gui.skin_library.undo"),
                v -> workspace.undo()));

        if (workspace.skinType == SkinType.HAIR) {
            buildHairTools(y);
        }
    }

    private void buildHairTools(int y) {
        addRenderableWidget(new ButtonWidget(width / 2 + 100, y - 20, 100, 20,
                Component.translatable("gui.skin_library.remove_saturation"),
                v -> workspace.removeSaturation()));

        addRenderableWidget(new TooltipButtonWidget(width / 2 + 100, y, 50, 20,
                Component.literal("C -"),
                Component.translatable("gui.skin_library.less_contrast"),
                v -> workspace.addContrast(-0.15f)));

        addRenderableWidget(new TooltipButtonWidget(width / 2 + 150, y, 50, 20,
                Component.literal("C +"),
                Component.translatable("gui.skin_library.more_contrast"),
                v -> workspace.addContrast(0.15f)));

        addRenderableWidget(new TooltipButtonWidget(width / 2 + 100, y + 20, 50, 20,
                Component.literal("B -"),
                Component.translatable("gui.skin_library.less_brightness"),
                v -> workspace.addBrightness(-8)));

        addRenderableWidget(new TooltipButtonWidget(width / 2 + 150, y + 20, 50, 20,
                Component.literal("B +"),
                Component.translatable("gui.skin_library.more_brightness"),
                v -> workspace.addBrightness(8)));

        // hair color
        Genetics genetics = villagerVisualization.getGenetics();
        addRenderableWidget(new ColorPickerWidget(width / 2 - 200, height / 2 - 30, 100, 100,
                genetics.getGene(Genetics.PHEOMELANIN),
                genetics.getGene(Genetics.EUMELANIN),
                MCA.locate("textures/colormap/villager_hair.png"),
                (vx, vy) -> {
                    genetics.setGene(Genetics.PHEOMELANIN, vx.floatValue());
                    genetics.setGene(Genetics.EUMELANIN, vy.floatValue());
                }));
    }

    private static float[] toRGBA(double hue, double saturation, double brightness) {
        double[] rgb = ClientUtils.HSV2RGB(hue, saturation, brightness);
        return new float[]{(float) rgb[0], (float) rgb[1], (float) rgb[2], 1.0f};
    }

    private void drawControls(LiteContent content, boolean advanced, int cx, int cy) {
        int w = advanced ? 20 : 16;
        List<TooltipButtonWidget> widgets = new LinkedList<>();

        // subscribe
        if (canEditServerWideContent() || (Config.getServerConfig().allowEveryoneToAddContentGlobally
                && getServerContentById(content.content_id()).isEmpty())) {
            widgets.add(new ToggleableTooltipIconButtonWidget(0, 0, 0, 3 * 16,
                    getServerContentById(content.content_id()).isPresent(),
                    Component.translatable("gui.skin_library.subscribe"),
                    v -> {
                        if (((ToggleableTooltipButtonWidget) v).toggle) {
                            Network.sendToServer(new RemoveCustomClothingMessage(content.hasTag("clothing") ? RemoveCustomClothingMessage.Type.CLOTHING : RemoveCustomClothingMessage.Type.HAIR, Identifier.fromNamespaceAndPath("immersive_library", String.valueOf(content.content_id()))));
                        } else {
                            toListEntry(content).ifPresent(e -> {
                                Network.sendToServer(AddCustomClothingMessage.fromEntry(e));
                            });
                        }
                        ((ToggleableTooltipButtonWidget) v).toggle = !((ToggleableTooltipButtonWidget) v).toggle;
                    }));
        }

        // like
        if (authenticated) {
            ToggleableTooltipIconButtonWidget likeButton = new ToggleableTooltipIconButtonWidget(0, 0, 16, 3 * 16,
                    isLiked(content),
                    Component.translatable("gui.skin_library.like"),
                    v -> {
                        ToggleableTooltipButtonWidget button = (ToggleableTooltipButtonWidget) v;
                        boolean liked = !isLiked(content);
                        setLike(content, liked, success -> {
                            if (success && !advanced) {
                                button.toggle = liked;
                            }
                        });
                    });
            widgets.add(likeButton);
            if (advanced) {
                detailLikeButton = likeButton;
            }
        }

        // edit
        if (advanced && canModifyContent(content)) {
            widgets.add(new ToggleableTooltipIconButtonWidget(0, 0, 2 * 16, 3 * 16,
                    false,
                    Component.translatable("gui.skin_library.edit"),
                    v -> {

                        SkinCache.getImage(content).ifPresent(image -> {
                            SkinCache.getMeta(content).ifPresent(meta -> {
                                replaceWorkspace(new Workspace(image, meta, content));
                                setPage(Page.EDITOR);
                                if (workspace.skinType == SkinType.HAIR) color.setHSV(0, 0, 0.5);
                            });
                        });
                    }));
        }

        // similar
        if (advanced) {
            widgets.add(new ToggleableTooltipIconButtonWidget(0, 0, 15 * 16, 3 * 16,
                    true, Component.translatable("gui.skin_library.similar"),
                    v -> showSimilar(content)));
        }

        // report
        if (advanced && authenticated) {
            widgets.add(new ToggleableTooltipIconButtonWidget(cx - 12 + 25, cy, 10 * 16, 3 * 16,
                    !content.reports().isEmpty(),
                    Component.translatable("gui.skin_library.report"),
                    v -> {
                        reportConfirmationContent = content;
                        setPage(Page.REPORT);
                    }));
        }

        // delete
        if (advanced && canModifyContent(content)) {
            widgets.add(new ToggleableTooltipIconButtonWidget(cx - 12 + 25, cy, 3 * 16, 3 * 16,
                    true,
                    Component.translatable("gui.skin_library.delete"),
                    v -> {
                        deleteConfirmationContent = content;
                        setPage(Page.DELETE);
                    }));
        }

        // advanced
        if (!advanced) {
            widgets.add(new ToggleableTooltipIconButtonWidget(cx - 12 + 25, cy, 4 * 16, 4 * 16,
                    true,
                    Component.translatable("gui.skin_library.details"),
                    v -> {
                        focusedContent = content;
                        setPage(Page.DETAIL);
                    }));
        }

        // ban
        if (advanced && isModerator()) {
            widgets.add(new ToggleableTooltipIconButtonWidget(cx - 12 + 25, cy, 5 * 16, 3 * 16,
                    false,
                    Component.translatable("gui.skin_library.ban"),
                    v -> {
                        setBan(content.user_id(), true);
                    }));

            widgets.add(new ToggleableTooltipIconButtonWidget(cx - 12 + 25, cy, 11 * 16, 3 * 16,
                    false,
                    Component.translatable("gui.skin_library.unban"),
                    v -> {
                        setBan(content.user_id(), false);
                    }));
        }

        // add the widgets
        int wx = cx - widgets.size() * w / 2;
        for (TooltipButtonWidget buttonWidget : widgets) {
            addRenderableWidget(buttonWidget);
            buttonWidget.setX(wx);
            buttonWidget.setY(cy);
            wx += w;
        }
    }

    private Optional<SkinListEntry> toListEntry(LiteContent content) {
        return SkinCache.getMeta(content).map(meta -> {
            if (content.hasTag("clothing")) {
                return new Clothing(SkinCache.libraryIdentifier(content.content_id()), meta.getProfession(), meta.getTemperature(), false, meta.getGender());
            } else {
                return new Hair(SkinCache.libraryIdentifier(content.content_id()));
            }
        });
    }

    private boolean canModifyContent(LiteContent content) {
        return currentUser != null && (currentUser.moderator() || currentUser.user_id() == content.user_id());
    }

    private boolean isModerator() {
        return currentUser != null && currentUser.moderator();
    }

    private boolean isLiked(LiteContent content) {
        return likeOverrides.getOrDefault(content.content_id(), content.is_liked());
    }

    private int getLikes(LiteContent content) {
        return content.likes() + Boolean.compare(isLiked(content), content.is_liked());
    }

    private void showSimilar(LiteContent content) {
        similarTo = content;
        subscriptionFilter = SubscriptionFilter.LIBRARY;
        sortingMode = SortingMode.RECOMMENDATIONS;
        selectionPage = 0;
        setPage(Page.LIBRARY);
    }

    private void addReportButton(int x, String reason, String key) {
        LiteContent content = reportConfirmationContent;
        boolean reported = content.reports().contains(reason);
        addRenderableWidget(new TooltipButtonWidget(x, height / 2, 100, 20,
                reported ? Component.translatable("gui.skin_library.report_withdraw", Component.translatable(key)) : Component.translatable(key),
                Component.translatable(key + "_tooltip"),
                v -> {
                    setReport(content, reason, !reported);
                }));
    }

    private void addSortingButton(int x, int u, int v, SortingMode mode, String tooltip) {
        addRenderableWidget(new ToggleableTooltipIconButtonWidget(x, height / 2 + 82, u, v,
                sortingMode == mode, Component.translatable(tooltip),
                button -> {
                    sortingMode = mode;
                    refreshContentList();
                }));
    }

    public void setPage(Page page) {
        if (Thread.currentThread() != thread) {
            assert minecraft != null;
            minecraft.executeIfPossible(() -> setPage(page));
            return;
        }

        clearError();

        if ((page == Page.EDITOR_TYPE || page == Page.EDITOR_PREPARE) && !authenticated) {
            setPage(Page.EDITOR_LOCKED);
            return;
        }

        if (page == Page.HELP) {
            openHelp();
            return;
        }

        if (this.page != page) {
            requestEpoch.onPageChange();
        }

        // Authentication temporarily replaces this screen; its editor survives that trip.
        if (page != Page.EDITOR && page != Page.EDITOR_TYPE && page != Page.LOGIN) {
            discardWorkspace();
        }

        if (page == Page.LOGIN && this.page != Page.LOGIN) {
            resumeAfterAuthentication = workspace != null && (this.page == Page.EDITOR || this.page == Page.EDITOR_TYPE)
                    ? this.page : Page.LIBRARY;
        }

        if (page == Page.LOGIN && !Auth.hasToken()) {
            invalidateAccountRequests();
            String authUrl = Auth.authenticate(getPlayerName());
            isBrowserOpen = true;
            this.page = page;
            Minecraft.getInstance().gui.setScreen(new AuthLinkScreen(authUrl));
            return;
        }

        if (page == Page.LOGOUT) {
            invalidateAccountRequests();
            authenticated = false;
            currentUser = null;
            likeOverrides.clear();
            invalidateRemotePage();
            Auth.clearToken();
            refreshPage();
            return;
        }

        this.page = page;
        if (page != Page.LIBRARY) {
            requestEpoch.invalidateContentRequest();
            pendingQuery = null;
        }

        if (page == Page.EDITOR) {
            x0 = 0.0f;
            x1 = 1.0f;
            y0 = 0.0f;
            y1 = 1.0f;
            professionSearchWidget = null;
        }

        if (page == Page.LIBRARY) {
            refreshContentList();
        } else {
            rebuild();
        }
    }

    private void replaceWorkspace(Workspace replacement) {
        discardWorkspace();
        workspace = replacement;
    }

    private void discardWorkspace() {
        if (workspace == null) {
            return;
        }
        requestEpoch.invalidateUpload();
        uploading = false;
        // TextureManager#getTexture now loads missing entries, so track the canvas registration explicitly.
        if (registeredCanvas == workspace) {
            Minecraft.getInstance().getTextureManager().release(CANVAS_IDENTIFIER);
            registeredCanvas = null;
        }
        workspace.close();
        workspace = null;
    }

    private void invalidateAccountRequests() {
        requestEpoch.invalidateAccount();
        awaitingAuthentication = false;
        uploading = false;
        pendingMutations.clear();
        updateDeleteConfirmState();
        invalidateRemotePage();
    }

    private void pollAuthentication() {
        if (awaitingAuthentication || Util.getMillis() < nextAuthenticationPollAt) {
            return;
        }
        awaitingAuthentication = true;
        RequestEpoch.Snapshot context = requestEpoch.beginAuthPoll(Auth.getToken(), page);
        CompletableFuture.supplyAsync(() -> {
            try {
                String token = context.token();
                Response response = token == null ? null
                        : Api.requestWithToken(Api.HttpMethod.GET, IsAuthResponse.class, "v1/auth", null, null, token);
                if (response instanceof IsAuthResponse(boolean success)) {
                    if (success) {
                        return Api.requestWithToken(Api.HttpMethod.GET, UserResponse.class,
                                "v3/user/mca/me", null, null, token);
                    }
                }
                return response;
            } catch (RuntimeException e) {
                return new ErrorResponse(-1, e.toString());
            }
        }).whenComplete((response, failure) -> Minecraft.getInstance().executeIfPossible(() -> {
            if (!requestEpoch.matchesAuthPoll(context, page)) {
                return;
            }
            awaitingAuthentication = false;
            nextAuthenticationPollAt = Util.getMillis() + 2000;

            if (failure == null && response instanceof UserResponse(User user) && user != null) {
                authenticated = true;
                currentUser = user;
                likeOverrides.clear();
                isBrowserOpen = false;
                clearError();
                invalidateRemotePage();
                Auth.saveToken();
                setPage(workspace != null ? resumeAfterAuthentication : Page.LIBRARY);
            } else if (failure == null && response instanceof IsAuthResponse(boolean success) && !success) {
                // A generated token may still be waiting for browser approval.
                if (!isBrowserOpen) {
                    invalidateAccountRequests();
                    Auth.clearToken();
                    setPage(Page.LIBRARY);
                    setError(Component.translatable("gui.skin_library.is_auth_failed"));
                }
            } else {
                isBrowserOpen = false;
                setError(Component.translatable("gui.skin_library.is_auth_failed"));
            }
        }));
    }

    private void cancelAuthentication() {
        invalidateAccountRequests();
        requestEpoch.invalidateImport();
        Auth.clearToken();
        authenticated = false;
        currentUser = null;
        likeOverrides.clear();
        isBrowserOpen = false;
        invalidateRemotePage();
        page = Page.LIBRARY;
        Minecraft.getInstance().gui.setScreen(this);
    }

    private class AuthLinkScreen extends ConfirmLinkScreen {
        private final String authUrl;

        private AuthLinkScreen(String authUrl) {
            super(confirmed -> { },
                    Component.translatable("gui.skin_library.auth_link.title"),
                    Component.translatable("gui.skin_library.auth_link.message"),
                    URI.create(authUrl), CommonComponents.GUI_CANCEL, true);
            this.authUrl = authUrl;
        }

        @Override
        protected void addButtons(LinearLayout buttonLayout) {
            buttonLayout.addChild(Button.builder(Component.translatable("chat.link.open"), button -> {
                Blaze3D.openUri(URI.create(authUrl));
                Minecraft.getInstance().gui.setScreen(SkinLibraryScreen.this);
            }).width(100).build());
            buttonLayout.addChild(Button.builder(Component.translatable("chat.copy"), button -> {
                copyToClipboard();
                Minecraft.getInstance().gui.setScreen(SkinLibraryScreen.this);
            }).width(100).build());
            buttonLayout.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> cancelAuthentication()).width(100).build());
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (event.isEscape()) {
                cancelAuthentication();
                return true;
            }
            return super.keyPressed(event);
        }
    }

    private void openHelp() {
        openUri("https://github.com/Luke100000/minecraft-comes-alive/wiki/Skin-Editor");
    }

    private void openUri(String url) {
        try {
            Blaze3D.openUri(URI.create(url));
        } catch (Exception e) {
            MCA.LOGGER.error(e);
        }
    }

    private void invalidateRemotePage() {
        requestEpoch.invalidateContentRequest();
        loadedQuery = null;
        pendingQuery = null;
        remoteContents.clear();
    }

    private void refreshContentList() {
        if (Thread.currentThread() != thread) {
            assert minecraft != null;
            minecraft.executeIfPossible(this::refreshContentList);
            return;
        }

        refreshServerContent();

        // Installed content is local; personal collections are filtered by the v3 API.
        List<LiteContent> newList;
        if (subscriptionFilter == SubscriptionFilter.GLOBAL) {
            int from = Math.min(serverContent.size(), selectionPage * CLOTHES_PER_PAGE);
            int to = Math.min(serverContent.size(), (selectionPage + 1) * CLOTHES_PER_PAGE);
            newList = serverContent.subList(from, to);
            hasMore = to < serverContent.size();
        } else if (subscriptionFilter.personal && !authenticated) {
            newList = Collections.emptyList();
            hasMore = false;
        } else {
            loadPage();
            newList = remoteContents;
        }

        // add to visual list
        contents.clear();
        contents.addAll(newList);
        if (subscriptionFilter == SubscriptionFilter.LIKED) {
            contents.removeIf(content -> Boolean.FALSE.equals(likeOverrides.get(content.content_id())));
        }

        // last page reached, go one back
        if (contents.isEmpty() && selectionPage > 0 && pendingQuery == null) {
            selectionPage--;
            refreshContentList();
            return;
        }

        rebuild();

        setSelectionPage(selectionPage);
    }

    private String getPlayerName() {
        return Minecraft.getInstance().player == null ? "Unknown" : Minecraft.getInstance().player.getGameProfile().name();
    }

    private String encodeCurrentImage() throws IOException {
        Path tempPath = Files.createTempFile("mca-skin-library-upload-", ".png");
        try {
            workspace.currentImage.writeToFile(tempPath);
            return Base64.getEncoder().encodeToString(Files.readAllBytes(tempPath));
        } finally {
            Files.deleteIfExists(tempPath);
        }
    }

    private boolean canEditServerWideContent() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.hasSingleplayerServer()) {
            return true;
        }
        return minecraft.player != null
               && minecraft.player.permissions().hasPermission(new Permission.HasCommandLevel(
                        PermissionLevel.byId(Config.getServerConfig().addContentGloballyPermissionLevel)
                ));
    }

    private void setSelectionPage(int p) {
        if (pageWidget != null) {
            selectionPage = Math.max(0, p);
            pageWidget.setMessage(Component.translatable("gui.villager_editor.page", selectionPage + 1));
        }
    }

    @FunctionalInterface
    private interface ImageStreamSupplier {
        InputStream open() throws IOException;
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (paths.isEmpty()) {
            return;
        }
        Path path = paths.getFirst();
        loadImageFromSource(() -> Files.newInputStream(path));
    }

    private void loadImage(String path) {
        loadImageFromSource(() -> openImage(path));
    }

    private void loadImageFromSource(ImageStreamSupplier source) {
        RequestEpoch.Snapshot context = requestEpoch.beginImport(page);
        CompletableFuture.supplyAsync(() -> {
            try (InputStream stream = source.open()) {
                NativeImage image = NativeImage.read(stream);
                if (image.getWidth() == 64 && (image.getHeight() == 64 || image.getHeight() == 32)) {
                    return image;
                }
                image.close();
                return null;
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }).whenComplete((image, error) -> Minecraft.getInstance().executeIfPossible(() -> {
            if (!requestEpoch.matchesImport(context, page) || Minecraft.getInstance().gui.screen() != this) {
                if (image != null) image.close();
                return;
            }
            if (error != null) {
                MCA.LOGGER.warn("Unable to load skin library image", error);
                setError(Component.literal("Unable to load image."));
                return;
            }
            if (image == null) {
                setError(Component.translatable("gui.skin_library.not_64"));
                return;
            }

            NativeImage prepared = image;
            try {
                if (image.getHeight() == 32) {
                    // The legacy porter owns and closes its input on success.
                    prepared = SkinPorter.portLegacySkin(image);
                } else if (SkinPorter.isSlimFormat(image)) {
                    SkinPorter.convertSlimToDefault(image);
                }
                replaceWorkspace(new Workspace(prepared));
                setPage(Page.EDITOR_TYPE);
            } catch (RuntimeException e) {
                prepared.close();
                MCA.LOGGER.error("Unable to prepare skin library image", e);
                setError(Component.literal("Unable to load image."));
            } finally {
                if (prepared != image) {
                    image.close();
                }
            }
        }));
    }

    public static boolean isLocalPathInput(String input) {
        if (input == null || input.isBlank()) {
            return false;
        }
        String candidate = input.strip();
        if (WINDOWS_DRIVE_PATH.matcher(candidate).matches() || candidate.startsWith("\\\\")) {
            return true;
        }
        try {
            if (Files.isRegularFile(Path.of(candidate))) {
                return true;
            }
        } catch (InvalidPathException ignored) {
            // Fall through to URI classification
        }
        try {
            URI uri = URI.create(candidate);
            return uri.getScheme() == null;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    /**
     * Reads remote images with a bounded response; local file imports are handled separately.
     */
    private static InputStream openImage(String path) throws IOException {
        if (path == null || path.isBlank()) {
            throw new IOException("Empty image path");
        }
        String candidate = path.strip();
        if (isLocalPathInput(candidate)) {
            try {
                return Files.newInputStream(Path.of(candidate));
            } catch (InvalidPathException e) {
                throw new IOException("Invalid local file path: " + candidate, e);
            }
        }
        URI uri;
        try {
            uri = URI.create(candidate);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid image URL: " + candidate, e);
        }
        if (!isHttpImageUrl(uri)) {
            throw new IOException("Only HTTP(S) image URLs or local files are supported");
        }
        for (int redirects = 0; redirects <= 3; redirects++) {
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(10_000);
            connection.setInstanceFollowRedirects(false);
            try {
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || redirects == 3) {
                        throw new IOException("Image URL redirect limit exceeded");
                    }
                    uri = uri.resolve(location);
                    if (!isHttpImageUrl(uri)) {
                        throw new IOException("Image URL redirected outside HTTP(S)");
                    }
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new IOException("Image download failed with HTTP " + status);
                }
                try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (output.size() + count > 2 * 1024 * 1024) {
                            throw new IOException("Image download exceeds 2 MiB");
                        }
                        output.write(buffer, 0, count);
                    }
                    return new ByteArrayInputStream(output.toByteArray());
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Image URL redirect limit exceeded");
    }

    private static boolean isHttpImageUrl(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
    }

    private void publish() {
        String title = workspace.title.trim();
        if (title.isEmpty()) {
            setError(Component.translatable("gui.skin_library.choose_name"));
            return;
        }

        if (workspace.getCustomTags().size() < Workspace.MIN_TAGS) {
            setError(Component.translatable("gui.skin_library.choose_tags", Workspace.MIN_TAGS));
            return;
        }

        if (!Utils.verify(workspace.currentImage)) {
            setError(Component.translatable("gui.skin_library.read_the_help"));
            return;
        }

        if (workspace.skinType == SkinType.HAIR && !Utils.verifyHair(workspace.currentImage) && !skipHairWarning) {
            setError(Component.translatable("gui.skin_library.read_the_help_hair"));
            skipHairWarning = true;
            return;
        }
        skipHairWarning = false;

        if (uploading) {
            setError(Component.translatable("gui.skin_library.already_uploading"));
            return;
        }
        String token = Auth.getToken();
        if (token == null) {
            setError(Component.translatable("gui.skin_library.upload_failed"));
            return;
        }

        UploadSnapshot snapshot;
        try {
            snapshot = snapshotUpload(workspace, title);
        } catch (IOException e) {
            MCA.LOGGER.error("Unable to capture skin library upload", e);
            setError(Component.translatable("gui.skin_library.upload_failed"));
            return;
        }
        RequestEpoch.Snapshot context = requestEpoch.beginUpload(token, page);
        Workspace uploadedWorkspace = workspace;
        uploading = true;
        CompletableFuture.supplyAsync(() -> {
            Response sent = Api.requestWithToken(snapshot.method(), snapshot.newContent() ? ContentIdResponse.class : SuccessResponse.class,
                    snapshot.endpoint(), Map.of(), snapshot.body(), token);
            if (!(sent instanceof ContentIdResponse) && !(sent instanceof SuccessResponse)) {
                return new UploadResult(sent, null);
            }
            int contentId = sent instanceof ContentIdResponse(int createdId) ? createdId : snapshot.contentId();
            Response fetched = Api.requestWithToken(Api.HttpMethod.GET, ContentResponse.class,
                    "v3/content/mca/" + contentId, null, null, token);
            Content content = fetched instanceof ContentResponse(Content value) ? value : null;
            SkinCache.updateAfterUpload(contentId, content, () -> requestEpoch.matchesAccount(context));
            return new UploadResult(sent, content == null ? null : content.lite());
        }).whenComplete((result, failure) -> Minecraft.getInstance().executeIfPossible(() -> {
            if (!requestEpoch.matchesAccount(context)) {
                return;
            }
            boolean currentUpload = requestEpoch.matchesUpload(context) && workspace == uploadedWorkspace;
            if (currentUpload) {
                uploading = false;
            }
            boolean currentEditor = currentUpload && page == Page.EDITOR && requestEpoch.matchesPage(context, page);
            if (failure != null || result == null) {
                MCA.LOGGER.warn("Skin library upload failed", failure);
                if (currentEditor) {
                    setError(Component.translatable("gui.skin_library.upload_failed"));
                }
                return;
            }
            if (!currentEditor) {
                return;
            }
            if (result.sent() instanceof ContentIdResponse || result.sent() instanceof SuccessResponse) {
                invalidateRemotePage();
                if (result.content() != null) {
                    focusedContent = result.content();
                    setPage(Page.DETAIL);
                } else {
                    setPage(Page.LIBRARY);
                }
            } else {
                setError(Component.translatable(result.sent() instanceof ErrorResponse response && response.code() == 428
                        ? "gui.skin_library.upload_duplicate" : "gui.skin_library.upload_failed"));
            }
        }));
    }

    private record ContentSlot(LiteContent content, int cx, int cy) {
    }

    /** Lays the listed content out in rows, shared by rendering and input. */
    private List<ContentSlot> contentSlots() {
        List<ContentSlot> slots = new ArrayList<>(contents.size());
        for (int y = 0; y < CLOTHES_V; y++) {
            for (int x = 0; x < CLOTHES_H + y && slots.size() < contents.size(); x++) {
                int cx = width / 2 + (int) ((x - CLOTHES_H / 2.0 + 0.5 - 0.5 * (y % 2)) * 55);
                int cy = height / 2 + (int) ((y - CLOTHES_V / 2.0 + 0.5) * 80);
                slots.add(new ContentSlot(contents.get(slots.size()), cx, cy));
            }
        }
        return slots;
    }

    private record UploadSnapshot(Api.HttpMethod method, String endpoint, int contentId, boolean newContent, Map<String, Object> body) {
    }

    private record UploadResult(Response sent, LiteContent content) {
    }

    private static UploadSnapshot snapshotUpload(Workspace workspace, String title) throws IOException {
        boolean creating = workspace.contentid == -1;
        NativeImage image = workspace.currentImage;
        BufferedImage png = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        png.setRGB(0, 0, image.getWidth(), image.getHeight(), image.getPixels(), 0, image.getWidth());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(png, "png", bytes)) {
            throw new IOException("No PNG image writer available");
        }
        Map<String, Object> body = Map.of(
                "title", title,
                "meta", workspace.toListEntry().toJson().toString(),
                "data", Base64.getEncoder().encodeToString(bytes.toByteArray()),
                "tags", workspace.getUploadTags()
        );
        return new UploadSnapshot(creating ? Api.HttpMethod.POST : Api.HttpMethod.PUT,
                creating ? "v1/content/mca" : "v1/content/mca/" + workspace.contentid, workspace.contentid, creating, body);
    }

    private Optional<LiteContent> getContentById(int contentid) {
        return Stream.concat(remoteContents.stream(), serverContent.stream()).filter(v -> v.content_id() == contentid).findAny();
    }

    private Optional<LiteContent> getServerContentById(int contentid) {
        return serverContent.stream().filter(v -> v.content_id() == contentid).findAny();
    }

    private void setTag(int contentid, String tag, boolean add) {
        runMutation(add ? Api.HttpMethod.POST : Api.HttpMethod.DELETE,
                contentMutationTarget(contentid), "v1/tag/mca/" + contentid + "/" + tag, null, response -> {
            if (!(response instanceof SuccessResponse)) {
                setError(Component.translatable("gui.skin_library.upload_failed"));
                return;
            }
            getContentById(contentid).ifPresent(c -> {
                if (add) {
                    c.tags().add(tag);
                } else {
                    c.tags().remove(tag);
                }
            });
            rebuild();
        });
    }

    private void removeContent(int contentId) {
        runMutation(Api.HttpMethod.DELETE, contentMutationTarget(contentId), "v1/content/mca/" + contentId, null, response -> {
            if (!(response instanceof SuccessResponse)) {
                setError(Component.translatable("gui.skin_library.upload_failed"));
                return;
            }
            removeContentLocally(contentId);
            invalidateRemotePage();
            setPage(Page.LIBRARY);
        });
    }

    private void removeContentLocally(int contentId) {
        remoteContents.removeIf(v -> v.content_id() == contentId);
    }

    private void setReport(LiteContent content, String reason, boolean add) {
        runMutation(add ? Api.HttpMethod.POST : Api.HttpMethod.DELETE,
                contentMutationTarget(content.content_id()), "v1/report/mca/" + content.content_id() + "/" + reason, null, response -> {
            if (!(response instanceof SuccessResponse)) {
                setError(Component.translatable("gui.skin_library.upload_failed"));
                return;
            }
            if (add) {
                content.reports().add(reason);
                if (reason.equals("DEFAULT")) {
                    removeContentLocally(content.content_id());
                }
            } else {
                content.reports().remove(reason);
            }
            setPage(Page.DETAIL);
            setError(Component.translatable(add ? "gui.skin_library.reported" : "gui.skin_library.report_withdrawn"));
        });
    }

    private void setLike(LiteContent content, boolean add, Consumer<Boolean> completion) {
        int contentId = content.content_id();
        runMutation(add ? Api.HttpMethod.POST : Api.HttpMethod.DELETE,
                contentMutationTarget(contentId), "v1/like/mca/" + contentId, null, () -> {
            // List responses are cached for a minute, so remember the change locally.
            likeOverrides.put(contentId, add);
            if (page == Page.LIBRARY) {
                refreshContentList();
            } else if (page == Page.DETAIL && selectedId(focusedContent) == contentId && detailLikeButton != null) {
                detailLikeButton.toggle = isLiked(focusedContent);
            }
        }, response -> {
            boolean success = response instanceof SuccessResponse;
            if (!success) {
                setError(Component.translatable("gui.skin_library.upload_failed"));
            }
            completion.accept(success);
        });
    }

    private void setBan(int userid, boolean banned) {
        if (currentUser == null) {
            return;
        }
        runMutation(Api.HttpMethod.PUT, "user:" + userid, "v1/user/" + userid,
                Map.of("banned", Boolean.toString(banned)), response -> {
            if (response instanceof SuccessResponse) {
                refreshContentList();
            } else {
                setError(Component.translatable("gui.skin_library.upload_failed"));
            }
        });
    }

    private void runMutation(Api.HttpMethod method, String target, String path, Map<String, ?> body, Consumer<Response> resultHandler) {
        runMutation(method, target, path, body, null, resultHandler);
    }

    private void runMutation(Api.HttpMethod method, String target, String path, Map<String, ?> body,
                             Runnable onAccountSuccess, Consumer<Response> resultHandler) {
        String token = Auth.getToken();
        if (token == null) {
            setError(Component.translatable("gui.skin_library.upload_failed"));
            return;
        }
        if (!pendingMutations.add(target)) {
            return;
        }
        updateDeleteConfirmState();
        RequestEpoch.Snapshot context = requestEpoch.capture(token, page);
        int focusedId = selectedId(focusedContent);
        int deletionId = selectedId(deleteConfirmationContent);
        int reportId = selectedId(reportConfirmationContent);
        CompletableFuture.supplyAsync(() ->
                requestEpoch.matchesAccount(context) ? Api.requestWithToken(method, SuccessResponse.class, path, null, body, token) : null
        ).whenComplete((response, failure) -> Minecraft.getInstance().executeIfPossible(() -> {
            if (!requestEpoch.matchesAccount(context)) {
                return;
            }
            pendingMutations.remove(target);
            updateDeleteConfirmState();
            if (onAccountSuccess != null && response instanceof SuccessResponse) {
                onAccountSuccess.run();
            }
            if (!requestEpoch.matchesPage(context, page)
                    || (page == Page.DETAIL && selectedId(focusedContent) != focusedId)
                    || (page == Page.DELETE && selectedId(deleteConfirmationContent) != deletionId)
                    || (page == Page.REPORT && selectedId(reportConfirmationContent) != reportId)) {
                return;
            }
            if (failure != null) {
                MCA.LOGGER.warn("Skin library action failed", failure);
                setError(Component.translatable("gui.skin_library.upload_failed"));
                return;
            }
            resultHandler.accept(response);
        }));
    }

    private static int selectedId(LiteContent content) {
        return content == null ? -1 : content.content_id();
    }

    private static String contentMutationTarget(int contentId) {
        return "content:" + contentId;
    }

    private void updateDeleteConfirmState() {
        if (deleteConfirmButton != null && page == Page.DELETE && deleteConfirmationContent != null) {
            deleteConfirmButton.active = !pendingMutations.contains(contentMutationTarget(deleteConfirmationContent.content_id()));
        }
    }

    public void refreshPage() {
        setPage(page);
    }

    public void clearError() {
        this.error = null;
    }

    public void setError(Component text) {
        this.error = text;
    }

    private <T> void addServerContent(Map<String, T> map, String type) {
        for (Map.Entry<String, T> entry : map.entrySet()) {
            if (SkinCache.isLibraryIdentifier(entry.getKey())) {
                Integer contentid = SkinCache.getContentId(entry.getKey());
                if (contentid != null) {
                    serverContent.add(getContentById(contentid).orElse(new LiteContent(
                            contentid, -1, "unknown", -1, Set.of(type), "unknown", -1, false, Set.of()
                    )));
                }
            }
        }
    }

    @Override
    public void appearanceCatalogUpdated() {
        refreshServerContent();

        if (page == Page.LIBRARY) {
            refreshContentList();
        }
    }

    private void refreshServerContent() {
        serverContent.clear();
        addServerContent(ClientAppearanceCatalog.clothing(), "clothing");
        addServerContent(ClientAppearanceCatalog.hair(), "hair");
    }

    public enum Page {
        LIBRARY,
        EDITOR_LOCKED,
        EDITOR_PREPARE,
        EDITOR_TYPE,
        EDITOR,
        HELP,
        LOGIN,
        LOGOUT,
        DETAIL,
        DELETE,
        REPORT
    }

    public enum SkinType {
        CLOTHING,
        HAIR
    }

    public enum SortingMode {
        RECOMMENDATIONS("recommendations"),
        HOT("hot"),
        POPULAR("popular"),
        LIKES("likes"),
        NEWEST("date");

        public final String order;

        SortingMode(String order) {
            this.order = order;
        }
    }

    public enum SubscriptionFilter {
        LIBRARY(false),
        GLOBAL(false),
        LIKED(true),
        SUBMISSIONS(true);

        public final boolean personal;

        SubscriptionFilter(boolean personal) {
            this.personal = personal;
        }

        public static Component getText(SubscriptionFilter t) {
            return Component.translatable("gui.skin_library.subscription_filter." + t.name().toLowerCase(Locale.ROOT));
        }
    }
}
