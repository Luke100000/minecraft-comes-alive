package net.conczin.mca.client.gui;

import com.mojang.blaze3d.platform.InputConstants;

import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.widget.LegacyImageButton;
import net.conczin.mca.client.gui.widget.TooltipButtonWidget;
import net.conczin.mca.client.gui.widget.WidgetUtils;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.GetVillageRequest;
import net.conczin.mca.network.c2s.RenameVillageMessage;
import net.conczin.mca.network.c2s.ReportBuildingMessage;
import net.conczin.mca.network.c2s.SaveVillageMessage;
import net.conczin.mca.resources.BuildingTypes;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.data.BuildingType;
import net.conczin.mca.resources.data.tasks.Task;
import net.conczin.mca.server.world.data.*;
import net.conczin.mca.util.compat.ButtonWidget;
import net.conczin.mca.util.localization.FlowingText;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.joml.Matrix3x2fStack;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;
import java.util.function.Consumer;

@SuppressWarnings("deprecation")
public class BlueprintScreen extends ExtendedScreen {
    private static final Component WAITING = Component.translatable("gui.blueprint.waiting");
    private static final Component EMPTY = Component.translatable("gui.blueprint.empty");
    private static Object sessionLevelIdentity;

    public static void maintainSessionState(Minecraft client) {
        BlueprintTerrainRenderer.onClientLevelChanged(client.level);
        onClientLevelChanged(client.level);
    }

    //gui element Y positions
    private static final int POSITION_TAXES = -60;
    private static final int POSITION_BIRTH = -10;
    private static final int POSITION_MARRIAGE = 40;
    private static final Identifier ICON_TEXTURES = MCA.locate("textures/buildings.png");
    private static final int MAP_HALF_SIZE = 75;
    private static final int MAP_MAX_HALF_SIZE = 90;
    private static final int MAP_TITLE_GAP = 29;
    private static final int MAP_CONTROL_ROWS_HEIGHT = 46;
    private static final int LAYOUT_MARGIN = 12;
    private static final int MAP_INNER_MARGIN = 6;
    private static final float MAP_MAX_FIT_SCALE = 2.0f;
    private static final int MAP_CONTROL_GAP = 2;
    private static final int MAP_ICONS_BUTTON_WIDTH = 47;
    private static final int MAP_TERRAIN_BUTTON_WIDTH = 52;
    private static final int MAP_SCALE_BUTTON_WIDTH = 47;
    private static final int PLAYER_CENTERED_BUTTON_WIDTH = 88;
    private static final int PLAYER_HEAD_BUTTON_SIZE = 20;
    private static final int PLAYER_HEAD_ICON_SIZE = 16;
    private static final int MAP_SIDE_CONTROL_GUTTER = 14;
    private static final int MAP_SIDE_CONTROL_WIDTH = 110;
    private static final int NAVIGATION_WIDTH = 80;
    private static final int MAP_NAVIGATION_OFFSET = 180;
    private static final float MAP_MIN_SCALE = 0.5F;
    private static final float MAP_MAX_SCALE = 8.0F;
    private static final double MAP_ZOOM_FACTOR = 1.1D;
    private static final double MAP_DRAG_THRESHOLD = 3.0D;
    private static final float[] MAP_SCALE_PRESETS = {0.5F, 1.0F, 2.0F, 3.0F, 4.0F, 6.0F, 8.0F};
    private static Integer selectedFloorOrdinal = 0;
    private static boolean mapScaleFit = true;
    private static float mapScale = 1.0F;
    private static boolean playerCentered;
    private static boolean showPlayerHead = true;
    // 1.19.3: This needs to be the MC type, DO NOT TOUCH !!!
    private final List<net.minecraft.client.gui.components.Button> catalogButtons = new LinkedList<>();
    private Village village;
    private int reputation;
    private boolean isVillage;
    private Rank rank;
    private Set<String> completedTasks;
    private String page;
    private ButtonWidget[] buttonTaxes;
    private ButtonWidget[] buttonBirths;
    private ButtonWidget[] buttonMarriage;
    private ButtonWidget buttonPage;
    private int pageNumber = 0;
    private ButtonWidget floorPreviousButton;
    private ButtonWidget floorLabelButton;
    private ButtonWidget floorNextButton;
    private ButtonWidget buildingIconsButton;
    private ButtonWidget terrainButton;
    private ButtonWidget mapScaleButton;
    private ButtonWidget playerCenteredButton;
    private ButtonWidget playerHeadButton;
    private TooltipButtonWidget inheritanceButton;
    private TooltipButtonWidget mainRoomButton;
    private TooltipButtonWidget structureScanButton;
    private TooltipButtonWidget removeRoomButton;
    private ButtonWidget removeBuildingButton;
    private boolean selectPlayerFloorOnNextVillageResponse;
    private static boolean showBuildingIcons = true;
    private static boolean showTerrain = true;
    private List<Integer> floorOrdinals = List.of();
    private int structureCount;
    private RoomTypeResolver roomTypeResolver = RoomTypeResolver.create(null);
    private BlueprintTooltipFactory tooltipFactory = BlueprintTooltipFactory.empty();
    private BlueprintMapGeometry mapGeometry = BlueprintMapGeometry.empty();
    private final BlueprintMapRenderer mapRenderer = new BlueprintMapRenderer();
    private final MapPanState mapPanState = new MapPanState();
    private static Integer mapCenterVillageId;
    private static boolean mapCenterAutomatic = true;
    private static double mapCenterX;
    private static double mapCenterZ;
    private BuildingType selectedBuilding;
    private BlockPos lastRoomScanPosition;
    private Village.ClientPositionTarget cachedClientTarget;
    private BlockPos openingScanPosition;
    private boolean openingScanDone;
    private RoomWorkflow.ScanPreview openingScanPreview;

    private int mouseX;
    private int mouseY;

    private Map<Rank, List<Task>> tasks;

    public BlueprintScreen() {
        super(Component.literal("Blueprint"));
    }

    static void onClientLevelChanged(Object levelIdentity) {
        if (sessionLevelIdentity == levelIdentity) return;
        sessionLevelIdentity = levelIdentity;
        selectedFloorOrdinal = 0;
        mapScaleFit = true;
        mapScale = 1.0F;
        playerCentered = false;
        showPlayerHead = true;
        showBuildingIcons = true;
        showTerrain = true;
        mapCenterVillageId = null;
        mapCenterAutomatic = true;
        mapCenterX = 0.0D;
        mapCenterZ = 0.0D;
    }

    private void changeSetting(SaveVillageMessage.Field field, float delta) {
        if (!Network.canSendToServer(SaveVillageMessage.TYPE)) {
            if (minecraft != null && minecraft.player != null) minecraft.player.sendOverlayMessage(
                    Component.translatableWithFallback("gui.mca.matchServerVersion", "This feature needs matching MCA versions on client and server."));
            return;
        }
        float current = field.get(village);
        float value = Math.max(0.0f, Math.min(1.0f, current + delta));
        if (Float.compare(current, value) == 0) return;
        field.set(village, value);
        Network.sendToServer(SaveVillageMessage.change(village, field, value));
    }

    private void changeTaxes(float delta) { changeSetting(SaveVillageMessage.Field.TAXES, delta); }
    private void changePopulationThreshold(float delta) { changeSetting(SaveVillageMessage.Field.POPULATION, delta); }
    private void changeMarriageThreshold(float delta) { changeSetting(SaveVillageMessage.Field.MARRIAGE, delta); }

    private ButtonWidget[] createValueChanger(int x, int y, int w, int h, Consumer<Boolean> onPress, Component tooltip) {
        ButtonWidget[] buttons = new ButtonWidget[3];

        buttons[1] = addRenderableWidget(new ButtonWidget(x - w / 2, y, w / 4, h,
                Component.literal("<<"), b -> onPress.accept(false)));

        buttons[2] = addRenderableWidget(new ButtonWidget(x + w / 4, y, w / 4, h,
                Component.literal(">>"), b -> onPress.accept(true)));

        buttons[0] = addRenderableWidget(new ButtonWidget(x - w / 4, y, w / 2, h,
                Component.literal(""), b -> {
        },
                tooltip
        ));

        return buttons;
    }

    @Override
    public void init() {
        if (openingScanPosition == null && minecraft != null && minecraft.player != null) {
            openingScanPosition = minecraft.player.blockPosition().immutable();
        }
        if (needsVillageRequestOnInit()) {
            Network.sendToServer(new GetVillageRequest());
            setPage("waiting");
            return;
        }
        setPage(page == null ? "map" : page);
    }

    boolean needsVillageRequestOnInit() {
        return village == null;
    }

    private void setPage(String page) {
        if (page.equals("close")) {
            assert minecraft != null;
            minecraft.gui.setScreen(null);
            return;
        }

        this.page = page;

        clearWidgets();
        floorPreviousButton = null;
        floorLabelButton = null;
        floorNextButton = null;
        buildingIconsButton = null;
        terrainButton = null;
        mapScaleButton = null;
        playerCenteredButton = null;
        playerHeadButton = null;
        inheritanceButton = null;
        mainRoomButton = null;
        structureScanButton = null;
        removeRoomButton = null;
        removeBuildingButton = null;

        addRenderableWidget(new NavigationButton(5, 5, 20, "gui.button.backarrow", b -> setPage("close")));

        //page selection
        int layoutY = layoutBaseY();
        int bx = width / 2 - MAP_NAVIGATION_OFFSET;
        int by = height / 2 - 56;
        if (page.equals("empty")) {
            var addBuilding = new NavigationButton(width / 2 - 48, layoutY + 5, 96, "gui.blueprint.addBuilding",
                    b -> Network.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.ADD_BUILDING)));
            addBuilding.setTooltip(Tooltip.create(Component.translatable("gui.blueprint.addBuilding.tooltip")));
            addRenderableWidget(addBuilding);
        } else if (!page.equals("rename") && !page.equals("waiting")) {
            for (String p : new String[]{"map", "rank", "catalog", "villagers", "rules"}) {
                ButtonWidget widget = new NavigationButton(bx, by, NAVIGATION_WIDTH, "gui.blueprint." + p, b -> setPage(p));
                addRenderableWidget(widget);
                if (page.equals(p) || ("advanced".equals(page) && "map".equals(p))) {
                    widget.active = false;
                }
                by += 22;
            }
        }

        switch (page) {
            case "map", "advanced": {
                bx = width / 2 + mapHalfSize() + MAP_SIDE_CONTROL_GUTTER;
                int floorControlY = layoutY + 8 + mapHalfSize() + 4;

                int floorControlX = width / 2 - MAP_HALF_SIZE;
                floorPreviousButton = addRenderableWidget(new ButtonWidget(floorControlX, floorControlY, 24, 20,
                        Component.literal("<"), b -> changeSelectedFloor(-1)));
                floorLabelButton = addRenderableWidget(new ButtonWidget(floorControlX + 26, floorControlY, 98, 20,
                        Component.empty(), b -> selectFloor(null)));
                floorNextButton = addRenderableWidget(new ButtonWidget(floorControlX + 126, floorControlY, 24, 20,
                        Component.literal(">"), b -> changeSelectedFloor(1)));
                int mapControlY = floorControlY + 22;
                buildingIconsButton = addRenderableWidget(new ButtonWidget(
                        floorControlX, mapControlY, MAP_ICONS_BUTTON_WIDTH, 20,
                        toggleLabel("gui.blueprint.buildingIcons.short", showBuildingIcons), b -> {
                    showBuildingIcons = !showBuildingIcons;
                    updateToggleControl(buildingIconsButton,
                            "gui.blueprint.buildingIcons.short", showBuildingIcons);
                }, Component.translatable("gui.blueprint.buildingIcons")));
                int terrainControlX = floorControlX + MAP_ICONS_BUTTON_WIDTH + MAP_CONTROL_GAP;
                terrainButton = addRenderableWidget(new ButtonWidget(
                        terrainControlX, mapControlY, MAP_TERRAIN_BUTTON_WIDTH, 20,
                        toggleLabel("gui.blueprint.terrain", showTerrain), b -> {
                    showTerrain = !showTerrain;
                    updateToggleControl(terrainButton, "gui.blueprint.terrain", showTerrain);
                }, Component.translatable("gui.blueprint.terrain.tooltip")));
                int scaleControlX = terrainControlX + MAP_TERRAIN_BUTTON_WIDTH + MAP_CONTROL_GAP;
                mapScaleButton = addRenderableWidget(new ButtonWidget(
                        scaleControlX, mapControlY, MAP_SCALE_BUTTON_WIDTH, 20,
                        Component.literal(getMapScaleLabel()), b -> cycleMapScale(1), getMapScaleTooltip()));

                playerCenteredButton = addRenderableWidget(new ButtonWidget(
                        bx, floorControlY, PLAYER_CENTERED_BUTTON_WIDTH, 20,
                        getPlayerCenteredLabel(), b -> togglePlayerCentered(),
                        Component.translatable("gui.blueprint.playerCentered.tooltip")) {
                    @Override
                    public boolean isHoveredOrFocused() {
                        return isHovered();
                    }
                });
                playerHeadButton = addRenderableWidget(new ButtonWidget(
                        bx + PLAYER_CENTERED_BUTTON_WIDTH + MAP_CONTROL_GAP,
                        floorControlY + (20 - PLAYER_HEAD_BUTTON_SIZE) / 2,
                        PLAYER_HEAD_BUTTON_SIZE, PLAYER_HEAD_BUTTON_SIZE,
                        Component.empty(), b -> togglePlayerHead(),
                        Component.translatable("gui.blueprint.playerHead.tooltip")) {
                    @Override
                    public boolean isHoveredOrFocused() {
                        return isHovered();
                    }
                });

                if ("advanced".equals(page)) {
                    SideControlColumn column = new SideControlColumn(bx, layoutY - 56);
                    MutableComponent text = Component.translatable("gui.blueprint.autoScan");
                    if (village.isAutoScan()) {
                        text.withStyle(ChatFormatting.GREEN);
                    } else {
                        text.withStyle(ChatFormatting.GRAY).withStyle(ChatFormatting.STRIKETHROUGH);
                    }
                    column.addTooltip(text, Component.translatable("gui.blueprint.autoScan.tooltip"), b -> {
                        Network.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.AUTO_SCAN));
                        village.toggleAutoScan();
                        setPage(page);
                    });
                    column.addButton(Component.translatable("gui.blueprint.refresh"), b ->
                            Network.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.FULL_SCAN)));
                    addInheritanceControl(column);
                    column.addTooltip("gui.blueprint.restrictAccess", b ->
                            targetedEditMessage(
                                    ReportBuildingMessage.Action.FORCE_TYPE,
                                    village, getPlayerClientTarget())
                                    .ifPresent(Network::sendToServer));
                    mainRoomButton = column.addTooltip("gui.blueprint.setMainRoom", b -> {
                        targetedEditMessage(
                                ReportBuildingMessage.Action.SET_MAIN_ROOM,
                                village, getPlayerClientTarget())
                                .ifPresent(message -> {
                                    selectPlayerFloorOnNextVillageResponse = true;
                                    Network.sendToServer(message);
                                });
                    });
                    if (isVillage) {
                        column.addButton(Component.translatable("gui.blueprint.renameVillage"), b -> setPage("rename"));
                    }

                    addRenderableWidget(new ButtonWidget(
                            bx, floorControlY + 22, MAP_SIDE_CONTROL_WIDTH, 20,
                            Component.translatable("gui.back"), b -> setPage("map")));
                } else {
                    SideControlColumn column = new SideControlColumn(bx, layoutY - 56 + 22 * 3);
                    structureScanButton = column.addTooltip(
                            "gui.blueprint.addStructure", b -> requestPrimaryStructureScan());
                    removeRoomButton = column.addTooltip("gui.blueprint.removeRoom", b -> {
                        Village.ClientPositionTarget target = getPlayerClientTarget();
                        RemovalControlState state = removalControlState(village, target);
                        if (state.visible() && state.active() && state.action() != null) {
                            targetedEditMessage(state.action(), village, target)
                                    .ifPresent(Network::sendToServer);
                        }
                    });
                    removeBuildingButton = column.addButton(
                            Component.translatable("gui.blueprint.removeBuilding"), b ->
                                    targetedEditMessage(
                                            ReportBuildingMessage.Action.REMOVE,
                                            village, getPlayerClientTarget())
                                            .ifPresent(Network::sendToServer));

                    addRenderableWidget(new ButtonWidget(
                            bx, floorControlY + 22, MAP_SIDE_CONTROL_WIDTH, 20,
                            Component.translatable("gui.blueprint.advanced"), b -> setPage("advanced")));
                }
                updateMapControls(getPlayerClientTarget());
                break;
            }
            case "rank":
                break;
            case "catalog":
                int row = 0;
                int col = 0;
                int size = 21;
                int x = width / 2 - 4 * size - 8;
                int y = layoutY - 2 * size;
                catalogButtons.clear();
                for (BuildingType bt : BuildingTypes.getInstance()) {
                    if (bt.visible()) {
                        Button widget;
                        if (bt.hasIcon()) {
                            widget = new LegacyImageButton(
                                    row * size + x + 10, col * size + y - 10, 20, 20, bt.iconU(), bt.iconV() + 20, 20, ICON_TEXTURES, 256, 256, button -> {
                                selectBuilding(bt);
                                catalogButtons.forEach(b -> b.active = true);
                                button.active = false;
                            }, Component.translatable("buildingType." + bt.name()));
                        } else {
                            widget = new ButtonWidget(row * size + x + 10, col * size + y - 10, 20, 20, Component.empty(), button -> {
                                selectBuilding(bt);
                                catalogButtons.forEach(b -> b.active = true);
                                button.active = false;
                            }, Component.translatable("buildingType." + bt.name()));
                        }
                        if (selectedBuilding != null && selectedBuilding.name().equals(bt.name())) {
                            widget.active = false;
                        }
                        catalogButtons.add(addRenderableWidget(widget));

                        row++;
                        if (row > 4) {
                            row = 0;
                            col++;
                        }
                    }
                }
                break;
            case "villagers":
                addRenderableWidget(new ButtonWidget(width / 2 - 24 - 20, layoutY + 54, 20, 20, Component.literal("<"), b -> {
                    if (pageNumber > 0) {
                        pageNumber--;
                    }
                }));
                addRenderableWidget(new ButtonWidget(width / 2 + 24, layoutY + 54, 20, 20, Component.literal(">"), b -> {
                    if (pageNumber < Math.ceil(village.getPopulation() / 9.0) - 1) {
                        pageNumber++;
                    }
                }));
                buttonPage = addRenderableWidget(new ButtonWidget(width / 2 - 24, layoutY + 54, 48, 20, Component.literal("0/0"), b -> {
                }));
                break;
            case "rules":
                //taxes
                buttonTaxes = createValueChanger(width / 2, layoutY + POSITION_TAXES + 10, 80, 20, b -> changeTaxes(b ? 0.125f : -0.125f), Component.translatable("gui.blueprint.tooltip.taxes"));
                toggleButtons(buttonTaxes, false);

                //birth threshold
                buttonBirths = createValueChanger(width / 2, layoutY + POSITION_BIRTH + 10, 80, 20, b -> changePopulationThreshold(b ? 0.125f : -0.125f), Component.translatable("gui.blueprint.tooltip.births"));
                toggleButtons(buttonBirths, false);

                //marriage threshold
                buttonMarriage = createValueChanger(width / 2, layoutY + POSITION_MARRIAGE + 10, 80, 20, b -> changeMarriageThreshold(b ? 0.125f : -0.125f), Component.translatable("gui.blueprint.tooltip.marriage"));
                toggleButtons(buttonMarriage, false);
                break;
            case "rename":
                EditBox field = addRenderableWidget(new EditBox(font, width / 2 - 65, layoutY - 16, 130, 20, Component.translatable("gui.blueprint.renameVillage")));
                field.setMaxLength(32);
                field.setValue(village.getName());

                addRenderableWidget(new ButtonWidget(width / 2 - 66, layoutY + 8, 64, 20, Component.translatable("gui.blueprint.cancel"), b -> {
                    setPage("map");
                }));
                addRenderableWidget(new ButtonWidget(width / 2 + 2, layoutY + 8, 64, 20, Component.translatable("gui.blueprint.rename"), b -> {
                    Network.sendToServer(new RenameVillageMessage(village.getId(), field.getValue()));
                    village.setName(field.getValue());
                    setPage("map");
                }));
                break;
        }
    }

    static final class NavigationButton extends ButtonWidget {
        private FormattedCharSequence measuredText;
        private Font measuredFont;
        private int textWidth;

        NavigationButton(int x, int y, int width, String key, OnPress onPress) {
            super(x, y, width, 20, Component.translatable(key), onPress);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            extractDefaultSprite(graphics);
            extractLabel(graphics.textRendererForWidget(this, GuiGraphicsExtractor.HoveredTextEffects.NONE),
                    Minecraft.getInstance().font);
        }

        void extractLabel(ActiveTextCollector output, Font font) {
            var message = getMessage();
            var text = message.getVisualOrderText();
            if (text != measuredText || font != measuredFont) {
                textWidth = font.width(text);
                measuredText = text;
                measuredFont = font;
            }
            // Native deferred text carries its own clipping; no manual flush is needed.
            output.defaultScrollingHelper(message, getX() + getWidth() / 2, getX() + 2, getX() + getWidth() - 2,
                    getY(), getY() + getHeight(), textWidth, font.lineHeight, output.defaultParameters());
        }
    }

    private void selectBuilding(BuildingType b) {
        selectedBuilding = b;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (village == null || !("map".equals(page) || "advanced".equals(page))
                || minecraft == null || minecraft.player == null) {
            return;
        }
        if (cachedClientTarget == null || !minecraft.player.blockPosition().equals(lastRoomScanPosition)) {
            updateMapControls(getPlayerClientTarget());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int sizeX, int sizeY, float offset) {
        super.extractRenderState(context, sizeX, sizeY, offset);

        assert minecraft != null;
        this.mouseX = (int) (minecraft.mouseHandler.xpos() * width / minecraft.getWindow().getWidth());
        this.mouseY = (int) (minecraft.mouseHandler.ypos() * height / minecraft.getWindow().getHeight());

        switch (page) {
            case "waiting" ->
                    context.centeredText(font, WAITING, width / 2, layoutBaseY(), 0xffaaaaaa);
            case "empty" ->
                    context.centeredText(font, EMPTY, width / 2, layoutBaseY() - 20, 0xffaaaaaa);
            case "map" -> {
                renderStats(context);
                renderName(context);
                renderMap(context, offset);
            }
            case "advanced" -> {
                renderName(context);
                renderMap(context, offset);
            }
            case "rank" -> {
                renderTasks(context);
                renderStats(context);
            }
            case "catalog" -> renderCatalog(context);
            case "villagers" -> renderVillagers(context);
            case "rules" -> renderRules(context);
        }

        minecraft.gui.hud.extractOverlayMessage(context, minecraft.getDeltaTracker());
    }

    private void requestPrimaryStructureScan() {
        selectPlayerFloorOnNextVillageResponse = true;
        RoomWorkflow.ScanPreview preview = getOpeningScanPreview();
        if (preview == null) {
            Network.sendToServer(structureScanMessage(getPlayerClientTarget()));
        } else {
            ReportBuildingMessage.Action action = preview.mode() == Village.RoomScanMode.ADD_ATTACHMENT
                    ? ReportBuildingMessage.Action.ADD_ATTACHMENT : ReportBuildingMessage.Action.SCAN_ROOM;
            Network.sendToServer(new ReportBuildingMessage(action, null, preview.expectedTargetId()));
        }
    }

    static ReportBuildingMessage structureScanMessage(Village.ClientPositionTarget target) {
        if (target == null) {
            return new ReportBuildingMessage(ReportBuildingMessage.Action.ADD_BUILDING, null, -1);
        }
        if (target.room().isPresent()) {
            return new ReportBuildingMessage(
                    ReportBuildingMessage.Action.SCAN_ROOM, null, target.room().get().getId());
        }
        if (target.structureId() >= 0) {
            return new ReportBuildingMessage(ReportBuildingMessage.Action.SCAN_ROOM, null, -1);
        }
        return new ReportBuildingMessage(ReportBuildingMessage.Action.ADD_BUILDING, null, -1);
    }

    static Optional<ReportBuildingMessage> targetedEditMessage(ReportBuildingMessage.Action action,
                                                               Village village,
                                                               Village.ClientPositionTarget target) {
        if (village == null || target == null) return Optional.empty();
        Building room = target.room().orElse(null);
        int expectedTargetId = switch (action) {
            case FORCE_TYPE, SET_MAIN_ROOM, REMOVE_ROOM -> room == null ? -1 : room.getId();
            case REMOVE_FLOOR, REMOVE -> village.getLogicalBuildingId(target.structureId());
            default -> -1;
        };
        Integer floorNumber = action == ReportBuildingMessage.Action.REMOVE_FLOOR
                ? interactionFloorNumber(village, target) : null;
        if (expectedTargetId < 0 || action == ReportBuildingMessage.Action.REMOVE_FLOOR
                && (floorNumber == null || !village.canRemoveFloor(expectedTargetId, floorNumber))) {
            return Optional.empty();
        }
        String data = switch (action) {
            case FORCE_TYPE -> "blocked";
            case REMOVE_FLOOR -> floorRemovalData(village, expectedTargetId, floorNumber);
            default -> null;
        };
        if (action == ReportBuildingMessage.Action.REMOVE_FLOOR && data == null) return Optional.empty();
        return Optional.of(new ReportBuildingMessage(action, data, expectedTargetId));
    }

    private static Integer interactionFloorNumber(Village village, Village.ClientPositionTarget target) {
        if (village == null || target == null || target.structureId() < 0) return null;
        return village.getStructure(target.structureId())
                .flatMap(structure -> structure.getFloor(target.floorId()))
                .map(StructureFloor::floorNumber)
                .orElse(null);
    }

    private static String floorRemovalData(Village village, int logicalBuildingId, int floorNumber) {
        FloorTarget target = village.getStructures().values().stream()
                .filter(structure -> village.getLogicalBuildingId(structure.getId()) == logicalBuildingId)
                .flatMap(structure -> structure.getFloors().stream()
                        .filter(floor -> floor.floorNumber() == floorNumber)
                        .map(floor -> new FloorTarget(structure.getId(), floor.id())))
                .min(Comparator.comparingInt(FloorTarget::structureId)
                        .thenComparingInt(FloorTarget::floorId))
                .orElse(null);
        return target == null ? null
                : floorNumber + ":" + target.structureId() + ":" + target.floorId();
    }

    private record FloorTarget(int structureId, int floorId) {
    }

    void cancelPendingFloorSelection() {
        selectPlayerFloorOnNextVillageResponse = false;
    }

    private Village.ClientPositionTarget getPlayerClientTarget() {
        if (village == null || minecraft == null || minecraft.player == null) {
            return Village.ClientPositionTarget.NONE;
        }

        BlockPos position = minecraft.player.blockPosition();
        if (!position.equals(lastRoomScanPosition) || cachedClientTarget == null) {
            lastRoomScanPosition = position.immutable();
            cachedClientTarget = village.resolveClientTarget(position);
        }
        return cachedClientTarget;
    }

    private RoomWorkflow.ScanPreview getOpeningScanPreview() {
        return openingScanPreview != null && isAtOpeningScanPosition() ? openingScanPreview : null;
    }

    private boolean isAtOpeningScanPosition() {
        return minecraft != null && minecraft.player != null
                && minecraft.player.blockPosition().equals(openingScanPosition);
    }

    private String getStructureScanTranslationKey(Village.ClientPositionTarget target) {
        RoomWorkflow.ScanPreview preview = getOpeningScanPreview();
        if (preview != null) {
            return switch (preview.mode()) {
                case UPDATE_ROOM -> "gui.blueprint.updateRoom";
                case ADD_ROOM -> "gui.blueprint.addRoom";
                case ADD_ATTACHMENT -> preview.floorNumber() < 0
                        ? "gui.blueprint.addBasement" : "gui.blueprint.addFloor";
                case ADD_BUILDING -> "gui.blueprint.addStructure";
            };
        }
        if (target != null && target.room().isPresent()) return "gui.blueprint.updateRoom";
        if (target != null && target.structureId() >= 0) return "gui.blueprint.addRoom";
        return "gui.blueprint.addStructure";
    }

    private void updateMapControls(Village.ClientPositionTarget target) {
        updateFloorControls();
        updateToggleControl(buildingIconsButton, "gui.blueprint.buildingIcons.short", showBuildingIcons);
        updateToggleControl(terrainButton, "gui.blueprint.terrain", showTerrain);
        updateMapScaleControl();
        updateStructureScanControl(target);
        updateInheritanceControl(target);
        updateMainRoomControl(target);
    }

    private void updateStructureScanControl(Village.ClientPositionTarget target) {
        if (structureScanButton == null) return;

        boolean insideBuilding = target != null && target.structureId() >= 0;
        RemovalControlState removalState = removalControlState(village, target);
        int y = layoutBaseY() - 56 + 22 * 3;

        structureScanButton.setMessage(getStructureScanTranslationKey(target));
        structureScanButton.active = true;
        structureScanButton.setY(y);
        y += 22;

        if (removeRoomButton != null) {
            removeRoomButton.visible = removalState.visible();
            removeRoomButton.active = removalState.active();
            removeRoomButton.setMessage(Component.translatable(removalState.labelKey()));
            removeRoomButton.setTooltip(Tooltip.create(Component.translatable(removalState.tooltipKey())));
            removeRoomButton.setY(y);
            if (removeRoomButton.visible) y += 22;
        }

        if (removeBuildingButton != null) {
            removeBuildingButton.visible = insideBuilding;
            removeBuildingButton.active = insideBuilding;
            removeBuildingButton.setY(y);
        }
    }

    static RemovalControlState removalControlState(Village village,
                                                   Village.ClientPositionTarget target) {
        if (village == null || target == null) return RemovalControlState.hidden();

        Integer playerFloor = interactionFloorNumber(village, target);
        if (playerFloor != null
                && village.canRemoveFloor(village.getLogicalBuildingId(target.structureId()), playerFloor)) {
            return new RemovalControlState(true, true, ReportBuildingMessage.Action.REMOVE_FLOOR,
                    "gui.blueprint.removeFloor", "gui.blueprint.removeFloor.tooltip");
        }

        Building room = target.room().orElse(null);
        if (room == null) return RemovalControlState.hidden();

        boolean mainRoom = village.isMainRoom(room);
        return new RemovalControlState(true, !mainRoom, ReportBuildingMessage.Action.REMOVE_ROOM,
                "gui.blueprint.removeRoom",
                mainRoom ? "gui.blueprint.removeRoom.disabled.mainRoom"
                        : "gui.blueprint.removeRoom.tooltip");
    }

    record RemovalControlState(boolean visible, boolean active, ReportBuildingMessage.Action action,
                               String labelKey, String tooltipKey) {
        private static RemovalControlState hidden() {
            return new RemovalControlState(false, false, null,
                    "gui.blueprint.removeRoom", "gui.blueprint.removeRoom.tooltip");
        }
    }

    private void renderName(GuiGraphicsExtractor context) {
        final Matrix3x2fStack matrices = context.pose();
        //name
        matrices.pushMatrix();
        matrices.translate(width / 2.0F, layoutTitleY());
        matrices.scale(2.0f, 2.0f);
        if (isVillage) {
            context.centeredText(font, village.getName(), 0, 0, 0xffffffff);
        } else {
            context.centeredText(font, Component.translatable("gui.blueprint.settlement"), 0, 0, 0xffffffff);
        }
        matrices.popMatrix();
    }

    private void renderStats(GuiGraphicsExtractor context) {
        int x = width / 2 + (page.equals("rank") ? -70 : mapHalfSize() + 30);
        int y = layoutBaseY() - 50;

        //rank
        Component rankStr = Component.translatable(rank.getTranslationKey());
        int rankColor = rank.ordinal() == 0 ? 0xffff0000 : 0xffffff00;

        context.text(font, Component.translatable("gui.blueprint.currentRank", rankStr), x, y, rankColor);
        context.text(font, Component.translatable("gui.blueprint.reputation", String.valueOf(reputation)), x, y + 11, rank.ordinal() == 0 ? 0xffff0000 : 0xffffffff);
        context.text(font, Component.translatable("gui.blueprint.buildings", structureCount), x, y + 22, 0xffffffff);
        context.text(font, Component.translatable("gui.blueprint.population", village.getPopulation(), village.getMaxPopulation()), x, y + 33, 0xffffffff);
    }

    private void renderMap(GuiGraphicsExtractor context, float partialTick) {
        Integer selectedFloor = selectedFloorOrdinal;

        if (!village.isAutoScan() && structureCount <= 1) {
            context.centeredText(font, Component.translatable("gui.blueprint.autoScanDisabled"),
                    width / 2, layoutBaseY() + 8 - mapHalfSize() - 10, 0xaaffffff);
        }

        LocalPlayer player = minecraft == null ? null : minecraft.player;
        double playerRenderX = player == null ? 0.0D : Mth.lerp(partialTick, player.xo, player.getX());
        double playerRenderZ = player == null ? 0.0D : Mth.lerp(partialTick, player.zo, player.getZ());
        if (playerCentered && player != null) {
            mapCenterX = playerRenderX;
            mapCenterZ = playerRenderZ;
        }

        BlueprintMapViewport viewport = currentViewport();
        BlueprintMapRenderer.RenderResult renderResult = mapRenderer.render(
                context,
                viewport,
                mapGeometry.get(selectedFloor),
                selectedFloor,
                showTerrain,
                showBuildingIcons,
                showPlayerHead,
                player,
                playerRenderX,
                playerRenderZ,
                mouseX,
                mouseY
        );
        renderPlayerHeadButtonIcon(context, player);

        List<BlueprintMapRenderer.HoverTarget> hoverTargets = tooltipTargets(
                renderResult.hoverTargets(), renderResult.hoveredLogicalBuildingId());
        if (hoverTargets.isEmpty()) return;

        BlueprintMapRenderer.HoverTarget active = hoverTargets.getFirst();

        List<Component> tooltip = new ArrayList<>(tooltipFactory.tooltip(
                active.building(), active.floorOrdinal(), active.structure(),
                active.logicalBuildingId()));
        List<BlueprintMapRenderer.HoverTarget> alternatives = hoverTargets.subList(1, hoverTargets.size());
        if (!alternatives.isEmpty()) {
            tooltip.add(Component.empty());
            tooltip.add(Component.translatable("gui.blueprint.roomTooltip.alsoHere")
                    .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
            for (BlueprintMapRenderer.HoverTarget target : alternatives) {
                tooltip.add(tooltipFactory.compactTooltip(
                        target.building(), target.floorOrdinal(),
                        Integer.compare(target.anchorY(), active.anchorY())));
            }
        }

        int tooltipY = mouseY - getTooltipHeight(tooltip) / 2 + 12;
        WidgetUtils.drawTooltip(context, font, tooltip, mouseX, tooltipY);
    }

    static List<BlueprintMapRenderer.HoverTarget> tooltipTargets(
            List<BlueprintMapRenderer.HoverTarget> hoverTargets,
            int preferredLogicalBuildingId) {
        List<BlueprintMapRenderer.HoverTarget> ordered = new ArrayList<>(hoverTargets);
        ordered.sort(Comparator.comparingInt(BlueprintMapRenderer.HoverTarget::anchorY).reversed()
                .thenComparing(Comparator.comparingInt(
                        BlueprintMapRenderer.HoverTarget::logicalBuildingId).reversed()));
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).logicalBuildingId() != preferredLogicalBuildingId) continue;
            if (i > 0) ordered.addFirst(ordered.remove(i));
            break;
        }
        return List.copyOf(ordered);
    }

    private void renderPlayerHeadButtonIcon(GuiGraphicsExtractor context, LocalPlayer player) {
        if (playerHeadButton == null || !playerHeadButton.visible || player == null) {
            return;
        }
        int iconSize = PLAYER_HEAD_ICON_SIZE;
        int iconX = playerHeadButton.getX() + (PLAYER_HEAD_BUTTON_SIZE - iconSize) / 2;
        int iconY = playerHeadButton.getY() + (playerHeadButton.getHeight() - iconSize) / 2;
        BlueprintMapRenderer.renderCurrentPlayerFace(context, player, iconX, iconY, iconSize);
        if (!showPlayerHead) {
            context.fill(iconX, iconY, iconX + iconSize, iconY + iconSize, 0x88000000);
        }
    }

    private void togglePlayerCentered() {
        playerCentered = !playerCentered;
        if (!playerCentered) {
            centerMapOnVillage();
        }
        updatePlayerCenteredControl();
    }

    private void togglePlayerHead() {
        showPlayerHead = !showPlayerHead;
    }

    private Component getPlayerCenteredLabel() {
        MutableComponent label = Component.translatable("gui.blueprint.playerCentered");
        return playerCentered
                ? label.withStyle(ChatFormatting.GREEN)
                : label.withStyle(ChatFormatting.GRAY);
    }

    private void updatePlayerCenteredControl() {
        if (playerCenteredButton != null) {
            playerCenteredButton.setMessage(getPlayerCenteredLabel());
        }
    }

    private float getMapScale() {
        if (!mapScaleFit || village == null) return mapScale;
        int horizontalSpan = Math.max(village.getBox().getXSpan(), village.getBox().getZSpan());
        int usablePixels = (mapHalfSize() - MAP_INNER_MARGIN) * 2;
        return Math.min((float) usablePixels / Math.max(1, horizontalSpan), MAP_MAX_FIT_SCALE);
    }

    private void cycleMapScale(int direction) {
        if (mapScaleFit) {
            float scale = direction > 0 ? MAP_SCALE_PRESETS[0] : MAP_SCALE_PRESETS[MAP_SCALE_PRESETS.length - 1];
            mapScale = scale;
            mapScaleFit = false;
        } else {
            float currentScale = mapScale;
            float snapped = snapMapScale(currentScale, direction);
            boolean wrapsToFit = direction > 0 && currentScale >= MAP_MAX_SCALE
                    || direction < 0 && currentScale <= MAP_MIN_SCALE;
            mapScale = wrapsToFit ? currentScale : snapped;
            mapScaleFit = wrapsToFit;
        }
        updateMapScaleControl();
    }

    private Component getMapScaleTooltip() {
        return mapScaleFit
                ? Component.translatable("gui.blueprint.mapScale.fit.tooltip")
                : Component.literal("Map scale: " + formatMapScale(mapScale));
    }

    private void updateMapScaleControl() {
        if (mapScaleButton != null) {
            mapScaleButton.setMessage(Component.literal(getMapScaleLabel()));
            mapScaleButton.setTooltip(Tooltip.create(getMapScaleTooltip()));
        }
    }

    private String getMapScaleLabel() {
        return mapScaleFit ? "Fit" : formatMapScale(mapScale);
    }

    private void centerMapOnVillage() {
        if (village == null) return;
        mapCenterX = (village.getBox().minX() + village.getBox().maxX() + 1) / 2.0D;
        mapCenterZ = (village.getBox().minZ() + village.getBox().maxZ() + 1) / 2.0D;
        mapCenterAutomatic = true;
    }

    private boolean isMouseOverMap(double mouseX, double mouseY) {
        BlueprintMapViewport viewport = currentViewport();
        return mouseX >= viewport.left() && mouseX < viewport.right()
                && mouseY >= viewport.top() && mouseY < viewport.bottom();
    }

    private int mapHalfSize() {
        int horizontalSpace = width / 2 - MAP_SIDE_CONTROL_WIDTH - MAP_SIDE_CONTROL_GUTTER - LAYOUT_MARGIN;
        int verticalSpace = (height - MAP_TITLE_GAP - MAP_CONTROL_ROWS_HEIGHT - 2 * LAYOUT_MARGIN) / 2;
        return Math.max(MAP_HALF_SIZE, Math.min(MAP_MAX_HALF_SIZE, Math.min(horizontalSpace, verticalSpace)));
    }

    private int layoutTitleY() {
        int layoutHeight = mapHalfSize() * 2 + MAP_TITLE_GAP + MAP_CONTROL_ROWS_HEIGHT;
        return (height - layoutHeight) / 2;
    }

    private int layoutBaseY() {
        return layoutTitleY() + MAP_TITLE_GAP + mapHalfSize() - 8;
    }

    private BlueprintMapViewport currentViewport() {
        return BlueprintMapViewport.create(
                width / 2,
                layoutBaseY() + 8,
                mapHalfSize(),
                mapCenterX,
                mapCenterZ,
                getMapScale()
        );
    }

    static float snapMapScale(float currentScale, int direction) {
        if (direction > 0) {
            for (float preset : MAP_SCALE_PRESETS) {
                if (preset > currentScale) return preset;
            }
            return MAP_MAX_SCALE;
        }
        for (int i = MAP_SCALE_PRESETS.length - 1; i >= 0; i--) {
            if (MAP_SCALE_PRESETS[i] < currentScale) return MAP_SCALE_PRESETS[i];
        }
        return MAP_MIN_SCALE;
    }

    static float zoomMapScale(float currentScale, double scrollY) {
        double zoomed = currentScale * Math.pow(MAP_ZOOM_FACTOR, scrollY);
        return (float) Math.max(MAP_MIN_SCALE, Math.min(MAP_MAX_SCALE, zoomed));
    }

    static String formatMapScale(float scale) {
        DecimalFormat formatter = new DecimalFormat(
                "0.##", DecimalFormatSymbols.getInstance(Locale.ROOT));
        formatter.setGroupingUsed(false);
        return formatter.format(scale) + ":1";
    }

    static final class MapPanState {
        private double startX;
        private double startY;
        private boolean active;
        private boolean panning;

        void begin(double x, double y) {
            startX = x;
            startY = y;
            active = true;
            panning = false;
        }

        boolean update(double x, double y) {
            if (!active) return false;
            if (!panning) {
                panning = Math.hypot(x - startX, y - startY) >= MAP_DRAG_THRESHOLD;
            }
            return panning;
        }

        boolean end() {
            boolean wasPanning = active && panning;
            active = false;
            panning = false;
            return wasPanning;
        }
    }

    private void changeSelectedFloor(int direction) {
        List<Integer> ordinals = floorOrdinals;
        List<Integer> floors = getFloorNavigationOrder(ordinals);
        if (ordinals.size() <= 1) {
            updateFloorControls();
            return;
        }

        int currentIndex = floors.indexOf(selectedFloorOrdinal);
        if (currentIndex < 0) {
            reconcileSelectedFloor(ordinals);
            updateFloorControls();
            return;
        }

        int nextIndex = currentIndex + direction;
        if (nextIndex < 0 || nextIndex >= floors.size()) {
            updateFloorControls();
            return;
        }
        selectFloor(floors.get(nextIndex));
    }

    private void selectFloor(Integer ordinal) {
        selectedFloorOrdinal = ordinal;
        updateFloorControls();
    }

    private void updateFloorControls() {
        List<Integer> ordinals = floorOrdinals;
        reconcileSelectedFloor(ordinals);
        if (floorPreviousButton == null || floorLabelButton == null || floorNextButton == null) {
            return;
        }

        List<Integer> floors = getFloorNavigationOrder(ordinals);
        boolean canChangeFloors = ordinals.size() > 1;
        Integer selectedFloor = selectedFloorOrdinal;
        int selectedIndex = floors.isEmpty() ? -1 : floors.indexOf(selectedFloor);
        Component tooltip = getFloorControlTooltip(ordinals);
        floorPreviousButton.active = canChangeFloors && selectedIndex > 0;
        floorNextButton.active = canChangeFloors && selectedIndex >= 0 && selectedIndex < floors.size() - 1;
        floorLabelButton.active = canChangeFloors && selectedFloor != null;
        floorLabelButton.setTooltip(Tooltip.create(tooltip));

        floorLabelButton.setMessage(getFloorLabel(selectedFloor));
    }

    private List<Integer> getFloorNavigationOrder(List<Integer> ordinals) {
        if (ordinals.isEmpty()) {
            return List.of();
        }

        List<Integer> floors = new ArrayList<>(ordinals.size() + 1);
        ordinals.stream().filter(ordinal -> ordinal < 0).forEach(floors::add);
        floors.add(null);
        ordinals.stream().filter(ordinal -> ordinal >= 0).forEach(floors::add);
        return Collections.unmodifiableList(floors);
    }

    private Component getFloorControlTooltip(List<Integer> ordinals) {
        if (ordinals.isEmpty()) {
            return Component.translatable("gui.blueprint.floor.disabled.noBuilding");
        }
        return ordinals.size() == 1
                ? Component.translatable("gui.blueprint.floor.disabled.single")
                : Component.translatable("gui.blueprint.floor.tooltip");
    }

    private Component getFloorLabel(Integer floorOrdinal) {
        if (floorOrdinal == null) {
            return Component.translatable("gui.blueprint.floor.all");
        }
        if (floorOrdinal == 0) {
            return Component.translatable("gui.blueprint.floor.ground");
        }
        return floorOrdinal > 0
                ? Component.translatable("gui.blueprint.floor.upper", floorOrdinal)
                : Component.translatable("gui.blueprint.floor.basement", -floorOrdinal);
    }

    private void reconcileSelectedFloor(List<Integer> ordinals) {
        if (ordinals.isEmpty()) {
            selectedFloorOrdinal = null;
        } else if (ordinals.size() == 1) {
            selectedFloorOrdinal = ordinals.getFirst();
        } else if (selectedFloorOrdinal != null
                && !ordinals.contains(selectedFloorOrdinal)) {
            int previous = selectedFloorOrdinal;
            selectedFloorOrdinal = ordinals.stream()
                    .min(Comparator.comparingInt(ordinal -> Math.abs(ordinal - previous)))
                    .orElse(null);
        }
    }

    private static Component toggleLabel(String key, boolean enabled) {
        MutableComponent label = Component.translatable(key);
        return enabled ? label.withStyle(ChatFormatting.GREEN)
                : label.withStyle(ChatFormatting.GRAY, ChatFormatting.STRIKETHROUGH);
    }

    private static void updateToggleControl(ButtonWidget button, String key, boolean enabled) {
        if (button != null) button.setMessage(toggleLabel(key, enabled));
    }

    private void addInheritanceControl(SideControlColumn column) {
        Village.ClientPositionTarget target = getPlayerClientTarget();
        Building room = target.room().orElse(null);
        InheritanceControlState state = inheritanceControlState(village, room);
        inheritanceButton = column.addTooltip(
                Component.translatable(state.labelKey()),
                Component.translatable(state.tooltipKey()), button -> {
            Building currentRoom = getPlayerClientTarget().room().orElse(null);
            if (currentRoom == null) return;
            Network.sendToServer(inheritanceMessage(village, currentRoom));
        });
        updateInheritanceControl(target);
    }

    static ReportBuildingMessage inheritanceMessage(Village village, Building room) {
        InheritanceControlState state = inheritanceControlState(village, room);
        return new ReportBuildingMessage(
                ReportBuildingMessage.Action.SET_ROOM_INHERITANCE,
                Boolean.toString(state.nextEnabled()),
                room == null ? -1 : room.getId());
    }

    static InheritanceControlState inheritanceControlState(Village village, Building room) {
        boolean mainRoom = village != null && village.isMainRoom(room);
        boolean enabled = room != null && (mainRoom
                ? village.isBuildingInheritanceEnabled(room)
                : room.contributesToMain());
        boolean nextEnabled = !enabled;
        if (nextEnabled) {
            return new InheritanceControlState(
                    "gui.blueprint.roomInheritance.enable",
                    mainRoom
                            ? "gui.blueprint.roomInheritance.enableMain.tooltip"
                            : "gui.blueprint.roomInheritance.enable.tooltip",
                    true);
        }
        return mainRoom
                ? new InheritanceControlState(
                "gui.blueprint.roomInheritance.disable",
                "gui.blueprint.roomInheritance.disable.tooltip", false)
                : new InheritanceControlState(
                "gui.blueprint.roomInheritance.remove",
                "gui.blueprint.roomInheritance.remove.tooltip", false);
    }

    record InheritanceControlState(String labelKey, String tooltipKey, boolean nextEnabled) {
    }

    private void updateInheritanceControl(Village.ClientPositionTarget target) {
        if (inheritanceButton == null) return;
        Building room = target == null ? null : target.room().orElse(null);
        boolean available = room != null;
        inheritanceButton.visible = available;
        inheritanceButton.active = available;
        if (room == null) return;
        InheritanceControlState state = inheritanceControlState(village, room);
        inheritanceButton.setMessage(Component.translatable(state.labelKey()));
        inheritanceButton.setTooltip(Tooltip.create(Component.translatable(state.tooltipKey())));
    }

    private final class SideControlColumn {
        private final int x;
        private int y;

        private SideControlColumn(int x, int y) {
            this.x = x;
            this.y = y;
        }

        private TooltipButtonWidget addTooltip(String key, Button.OnPress action) {
            return add(new TooltipButtonWidget(x, y, MAP_SIDE_CONTROL_WIDTH, 20, key, action));
        }

        private TooltipButtonWidget addTooltip(Component label,
                                               Component tooltip,
                                               Button.OnPress action) {
            return add(new TooltipButtonWidget(
                    x, y, MAP_SIDE_CONTROL_WIDTH, 20, label, tooltip, action));
        }

        private ButtonWidget addButton(Component label, Button.OnPress action) {
            return add(new ButtonWidget(x, y, MAP_SIDE_CONTROL_WIDTH, 20, label, action));
        }

        private <T extends Button> T add(T button) {
            addRenderableWidget(button);
            y += 22;
            return button;
        }
    }

    private void updateMainRoomControl(Village.ClientPositionTarget target) {
        if (mainRoomButton == null) {
            return;
        }
        Optional<Building> room = village == null || target == null ? Optional.empty() : target.room();
        Structure structure = room.flatMap(village::getStructureFor).orElse(null);
        mainRoomButton.active = room.isPresent() && structure != null
                && !roomTypeResolver.resolve(room.orElse(null)).isMainRoom();
        mainRoomButton.setMessage(Component.translatable("gui.blueprint.setMainRoom"));
        mainRoomButton.setTooltip(Tooltip.create(Component.translatable("gui.blueprint.setMainRoom.tooltip")));
    }

    private void renderTasks(GuiGraphicsExtractor context) {
        if (rank == null) {
            return;
        }

        int y = layoutBaseY() + 5;
        int x = width / 2 - 70;

        for (Task task : tasks.get(rank.promote())) {
            boolean completed = completedTasks.contains(task.getId());
            Component t = task.getTranslatable().withStyle(completed ? ChatFormatting.STRIKETHROUGH : ChatFormatting.RESET);
            context.text(font, t, x, y, completed ? 0xff88ff88 : 0xffff5555);
            y += 11;
        }
    }

    private void renderCatalog(GuiGraphicsExtractor context) {
        final Matrix3x2fStack matrices = context.pose();
        //title
        matrices.pushMatrix();
        matrices.translate(width / 2.0F, layoutTitleY());
        matrices.scale(2.0f, 2.0f);
        context.centeredText(font, Component.translatable("gui.blueprint.catalogFull"), 0, 0, 0xffffffff);
        matrices.popMatrix();

        //explanation
        context.centeredText(font, Component.translatable("gui.blueprint.catalogHint").withStyle(ChatFormatting.GRAY), width / 2, layoutTitleY() + 22, 0xffffffff);

        //building
        int x = width / 2 + 35;
        int y = layoutBaseY() - 50;
        if (selectedBuilding != null) {
            Building currentRoom = selectedBuilding.grouped()
                    ? null : getPlayerClientTarget().room().orElse(null);
            Map<Identifier, Integer> requirementCounts = currentRoom == null
                    ? Map.of() : catalogRequirementCounts(
                    selectedBuilding, roomTypeResolver.resolve(currentRoom).classificationPoi());

            //name
            context.text(font, Component.translatable("buildingType." + selectedBuilding.name()), x, y, selectedBuilding.getColor());
            y += 12;

            //description
            List<Component> wrap = FlowingText.wrap(Component.translatable("buildingType." + selectedBuilding.name() + ".description").withStyle(ChatFormatting.GRAY).withStyle(ChatFormatting.ITALIC), 150);
            for (Component t : wrap) {
                context.text(font, t, x, y, 0xffffffff);
                y += 10;
            }
            y += 24;

            //required blocks
            for (Map.Entry<Identifier, Integer> b : selectedBuilding.getGroups().entrySet()) {
                int current = requirementCounts.getOrDefault(b.getKey(), 0);
                Component count = currentRoom == null
                        ? Component.literal(b.getValue() + "x")
                        : Component.literal(current + "/" + b.getValue()).withStyle(
                        current >= b.getValue() ? ChatFormatting.GREEN
                                : current > 0 ? ChatFormatting.YELLOW : ChatFormatting.GRAY);
                int textY = y + 4;

                context.text(font, count, x, textY, 0xffffffff);

                int iconX = x + font.width(count) + 4;
                ItemStack icon = getBlockIcon(b.getKey());
                if (!icon.isEmpty()) {
                    context.item(icon, iconX, y);
                    iconX += 18;
                }

                context.text(font, BlueprintTooltipFactory.blockName(b.getKey()), iconX, textY, 0xffffffff);
                y += 18;
            }
        } else {
            //help
            List<Component> wrap = FlowingText.wrap(Component.translatable("gui.blueprint.buildingTypes").withStyle(ChatFormatting.GRAY).withStyle(ChatFormatting.ITALIC), 150);
            for (Component t : wrap) {
                context.text(font, t, x, y, 0xffffffff);
                y += 10;
            }
        }
    }

    static Map<Identifier, Integer> catalogRequirementCounts(
            BuildingType type, Map<Identifier, List<BlockPos>> roomBlocks) {
        if (type == null || roomBlocks == null || roomBlocks.isEmpty()) return Map.of();
        Map<Identifier, Integer> counts = new HashMap<>();
        type.getGroups(roomBlocks).forEach((group, positions) -> counts.put(group, positions.size()));
        return Map.copyOf(counts);
    }

    private void renderVillagers(GuiGraphicsExtractor context) {
        int maxPages = (int) Math.ceil(village.getPopulation() / 9.0);
        buttonPage.setMessage(Component.literal(maxPages == 0 ? "0/0" : (pageNumber + 1) + "/" + maxPages));

        List<Map.Entry<UUID, String>> residents = sortedResidents();

        for (int i = 0; i < 9; i++) {
            int index = i + pageNumber * 9;
            if (index < residents.size()) {
                int y = residentRowY(i);
                boolean hover = isOverResidentRow(mouseX, mouseY, i);
                context.centeredText(font, Component.literal(residents.get(index).getValue()), width / 2, y, hover ? 0xFFD7D784 : 0xFFFFFFFF);
            } else {
                break;
            }
        }
    }

    private List<Map.Entry<UUID, String>> sortedResidents() {
        return village.getResidentNames().entrySet().stream().sorted(Map.Entry.comparingByValue()).toList();
    }

    private int residentRowY(int row) {
        return layoutBaseY() - 51 + row * 11;
    }

    private boolean isOverResidentRow(double x, double y, int row) {
        int left = width / 2 - 50;
        int top = residentRowY(row) - 1;
        return x >= left && x < left + 100 && y >= top && y < top + 11;
    }

    private void renderRules(GuiGraphicsExtractor context) {
        buttonTaxes[0].setMessage(Component.literal((int) (village.getTaxes() * 100) + "%"));
        buttonMarriage[0].setMessage(Component.literal((int) (village.getMarriageThreshold() * 100) + "%"));
        buttonBirths[0].setMessage(Component.literal((int) (village.getPopulationThreshold() * 100) + "%"));

        //taxes
        context.centeredText(font, Component.translatable("gui.blueprint.taxes"), width / 2, layoutBaseY() + POSITION_TAXES, 0xffffffff);
        if (!rank.isAtLeast(Rank.MERCHANT)) {
            context.centeredText(font, Component.translatable("gui.blueprint.rankTooLow"), width / 2, layoutBaseY() + POSITION_TAXES + 15, 0xffffffff);
            toggleButtons(buttonTaxes, false);
        } else {
            toggleButtons(buttonTaxes, true);
        }

        //births
        context.centeredText(font, Component.translatable("gui.blueprint.birth"), width / 2, layoutBaseY() + POSITION_BIRTH, 0xffffffff);
        if (!rank.isAtLeast(Rank.NOBLE)) {
            context.centeredText(font, Component.translatable("gui.blueprint.rankTooLow"), width / 2, layoutBaseY() + POSITION_BIRTH + 15, 0xffffffff);
            toggleButtons(buttonBirths, false);
        } else {
            toggleButtons(buttonBirths, true);
        }

        //marriages
        context.centeredText(font, Component.translatable("gui.blueprint.marriage"), width / 2, layoutBaseY() + POSITION_MARRIAGE, 0xffffffff);
        if (!rank.isAtLeast(Rank.MAYOR)) {
            context.centeredText(font, Component.translatable("gui.blueprint.rankTooLow"), width / 2, layoutBaseY() + POSITION_MARRIAGE + 15, 0xffffffff);
            toggleButtons(buttonMarriage, false);
        } else {
            toggleButtons(buttonMarriage, true);
        }
    }

    private ItemStack getBlockIcon(Identifier id) {
        if (BuiltInRegistries.BLOCK.containsKey(id)) {
            return BuiltInRegistries.BLOCK.get(id)
                    .map(holder -> new ItemStack(holder.value()))
                    .orElse(ItemStack.EMPTY);
        }

        TagKey<Block> tag = TagKey.create(Registries.BLOCK, id);
        return BuiltInRegistries.BLOCK.get(tag)
                .flatMap(blocks -> blocks.stream().findFirst())
                .map(holder -> new ItemStack(holder.value()))
                .orElse(ItemStack.EMPTY);
    }

    private void toggleButtons(ButtonWidget[] buttons, boolean active) {
        for (ButtonWidget b : buttons) {
            b.active = active;
            b.visible = active;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (button == InputConstants.MOUSE_BUTTON_LEFT && isMouseOverMap(mouseX, mouseY) && ("map".equals(page) || "advanced".equals(page))) {
            mapPanState.begin(mouseX, mouseY);
            return true;
        }

        if (button == InputConstants.MOUSE_BUTTON_RIGHT && mapScaleButton != null && mapScaleButton.visible && mapScaleButton.active
                && mapScaleButton.isMouseOver(mouseX, mouseY)) {
            cycleMapScale(-1);
            return true;
        }

        if (button == InputConstants.MOUSE_BUTTON_LEFT && "villagers".equals(page) && village != null) {
            if (super.mouseClicked(event, doubleClick)) {
                return true;
            }
            List<Map.Entry<UUID, String>> residents = sortedResidents();
            for (int row = 0; row < 9; row++) {
                int index = row + pageNumber * 9;
                if (index >= residents.size()) {
                    break;
                }
                if (isOverResidentRow(mouseX, mouseY, row)) {
                    assert minecraft != null;
                    minecraft.gui.setScreen(new FamilyTreeScreen(residents.get(index).getKey()));
                    return true;
                }
            }
            return false;
        }

        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (button == InputConstants.MOUSE_BUTTON_LEFT && mapPanState.update(mouseX, mouseY)) {
            float scale = getMapScale();
            mapCenterX -= dragX / scale;
            mapCenterZ -= dragY / scale;
            mapCenterAutomatic = false;
            playerCentered = false;
            updatePlayerCenteredControl();
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && mapPanState.end()) return true;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0.0D && isMouseOverMap(mouseX, mouseY) && ("map".equals(page) || "advanced".equals(page))) {
            BlueprintMapViewport currentViewport = currentViewport();
            float currentScale = currentViewport.scale();
            float newScale = zoomMapScale(currentScale, scrollY);
            BlueprintMapViewport zoomedViewport = currentViewport.zoomedAround(mouseX, mouseY, newScale);

            mapScale = newScale;
            mapScaleFit = false;
            mapCenterX = zoomedViewport.mapCenterX();
            mapCenterZ = zoomedViewport.mapCenterZ();
            mapCenterAutomatic = false;
            playerCentered = false;
            updatePlayerCenteredControl();
            updateMapScaleControl();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    protected boolean isMouseWithin(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < h + y;
    }

    public void setVillage(Village village) {
        this.village = village;
        lastRoomScanPosition = null;
        cachedClientTarget = null;
        openingScanPreview = null;
        if (village != null && !openingScanDone) {
            openingScanDone = true;
            if (isAtOpeningScanPosition() && minecraft.level != null
                    && getPlayerClientTarget().equals(Village.ClientPositionTarget.NONE)) {
                openingScanPreview = RoomWorkflow.preview(village, minecraft.level, openingScanPosition).orElse(null);
            }
        }
        if (village == null) {
            mapCenterVillageId = null;
        } else if (!Objects.equals(mapCenterVillageId, village.getId())) {
            mapCenterVillageId = village.getId();
            centerMapOnVillage();
        } else if (mapScaleFit && mapCenterAutomatic && !playerCentered) {
            centerMapOnVillage();
        }
        TreeSet<Integer> availableFloors = new TreeSet<>();
        if (village != null) {
            for (Structure s : village.getStructures().values()) {
                for (StructureFloor f : s.getFloors()) {
                    availableFloors.add(f.floorNumber());
                }
            }
        }
        this.floorOrdinals = List.copyOf(availableFloors);
        this.structureCount = village == null ? 0 : village.getStructureCount();
        this.roomTypeResolver = RoomTypeResolver.create(village);
        this.tooltipFactory = BlueprintTooltipFactory.create(village, roomTypeResolver);
        this.mapGeometry = BlueprintMapGeometry.build(village, roomTypeResolver);
        boolean mapPage = "map".equals(page) || "advanced".equals(page)
                || (village != null && (page == null || "waiting".equals(page) || "empty".equals(page)));
        Village.ClientPositionTarget target = (selectPlayerFloorOnNextVillageResponse || mapPage)
                ? getPlayerClientTarget() : null;
        if (selectPlayerFloorOnNextVillageResponse && selectedFloorOrdinal != null
                && target != null && target.room().isPresent()) {
            selectPlayerFloor(target);
        }
        selectPlayerFloorOnNextVillageResponse = false;

        if (village == null) {
            setPage("empty");
        } else if (page == null || page.equals("waiting") || page.equals("empty")) {
            setPage("map");
        } else if (target != null) {
            updateMapControls(target);
        }
    }

    private void selectPlayerFloor(Village.ClientPositionTarget target) {
        target.room().ifPresent(room -> selectedFloorOrdinal = room.getFloorNumber(village));
    }

    public void setVillageData(Rank rank, int reputation, boolean isVillage, Set<String> completedTasks, Map<Rank, List<Task>> tasks) {
        this.rank = rank;
        this.reputation = reputation;
        this.isVillage = isVillage;
        this.completedTasks = completedTasks;
        this.tasks = tasks;
    }
}
