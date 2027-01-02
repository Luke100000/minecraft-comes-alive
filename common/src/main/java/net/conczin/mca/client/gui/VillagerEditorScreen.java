package net.conczin.mca.client.gui;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.MCAClient;
import net.conczin.mca.client.gui.widget.*;
import net.conczin.mca.client.render.PlayerRenderState;
import net.conczin.mca.client.resources.*;
import net.conczin.mca.client.tts.SpeechManager;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.Personality;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.GetVillagerRequest;
import net.conczin.mca.network.c2s.VillagerEditorSyncRequest;
import net.conczin.mca.network.c2s.VillagerNameRequest;
import net.conczin.mca.registry.ProfessionsMCA;
import net.conczin.mca.resources.EyeStyles;
import net.conczin.mca.resources.SkinSelection;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.conczin.mca.util.NbtHelper;
import net.conczin.mca.util.compat.ButtonWidget;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2fStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

public class VillagerEditorScreen extends Screen implements AppearanceCatalogUpdateListener {
    protected static final int DATA_WIDTH = 175;

    private static final int TRAITS_PER_PAGE = 8;
    private static final int LAYERED_HAIR_PER_PAGE = 6;

    private static final float MIN_PREVIEW_ZOOM = 0.7F;
    private static final float MAX_PREVIEW_ZOOM = 1.4F;
    private static final Identifier PREVIEW_MOUSE_FOLLOW_TEXTURE = MCA.locate("textures/gui/preview_mouse_follow.png");

    private static final int VOICE_PREVIEW_BUTTON_WIDTH = 22;
    private static final int STEVE_PROPORTIONS_BUTTON_WIDTH = 22;
    private static final int SELECTION_GENDER_BUTTON_WIDTH = 60;
    private static final int EYE_FILTER_WIDTH = 26;
    private static final int EYE_FILTER_HEIGHT = 16;
    private static final WidgetSprites EYE_FILTER_SPRITES = new WidgetSprites(
            MCA.locate("villager_editor/eye_filter_enabled"),
            MCA.locate("villager_editor/eye_filter_disabled"),
            MCA.locate("villager_editor/eye_filter_enabled_highlighted"),
            MCA.locate("villager_editor/eye_filter_disabled_highlighted"));
    private static final List<Gender> SELECTION_GENDER_FILTERS = List.of(
            Gender.UNASSIGNED,
            Gender.NEUTRAL,
            Gender.FEMALE,
            Gender.MALE
    );
    private static final float STEVE_RAW_WIDTH_SCALE = 1.0F;
    private static final float STEVE_RAW_HEIGHT_SCALE = 0.9F;

    @NotNull
    protected final VillagerEntityMCA villager = PreviewEntities.villager();
    @NotNull
    protected final VillagerEntityMCA villagerVisualization = PreviewEntities.villager();

    final UUID villagerUUID;
    final UUID playerUUID;
    final boolean allowPlayerModel;
    final boolean allowVillagerModel;
    final int CLOTHES_H = 8;
    final int CLOTHES_V = 2;
    final int CLOTHES_PER_PAGE = CLOTHES_H * CLOTHES_V + 1;
    private final ColorSelector color = new ColorSelector();
    protected String page;
    protected CompoundTag villagerData;
    private final EnumMap<Gender, ButtonWidget> selectionGenderWidgets = new EnumMap<>(Gender.class);
    private int villagerBreedingAge;
    private int traitPage = 0;
    private EditBox villagerNameField;
    private boolean hsvColoredSkin;
    private boolean hsvColoredHair;
    private boolean editingLeftEye;
    // White uses the natural-dye sentinel, so the editor must retain the current color-picker mode.
    private boolean hsvColoredEyes = false;
    private boolean hsvColoredEyesLeft = false;
    private boolean genderSpecificEyeStyles = true;
    private int clothingPage;
    private int clothingPageCount;
    private VillagerEditorGalleryPolicy.View galleryView = VillagerEditorGalleryPolicy.View.AUTO;
    private int galleryViewAnchor = -1;
    private int commandsInFlightCount = 0;
    private ButtonWidget pageButtonWidget;
    private ButtonWidget previousSelectionPageButton;
    private ButtonWidget nextSelectionPageButton;
    private List<String> filteredClothing = new LinkedList<>();
    private List<String> filteredHairStyles = new LinkedList<>();
    private List<String> filteredBodySkins = new LinkedList<>();
    private List<String> filteredLayeredHair = new LinkedList<>();
    private List<Identifier> filteredEyes = List.of();
    private Gender filterGender = Gender.UNASSIGNED;
    private String searchString = "";
    private EditBox gallerySearchWidget;
    private int hoveredClothingId;
    private ButtonWidget villagerSkinWidget;
    private ButtonWidget playerSkinWidget;
    private ButtonWidget vanillaSkinWidget;
    protected ButtonWidget doneWidget;
    private ButtonWidget presetsButton;
    private ButtonWidget exportSkinButton;
    private ButtonWidget genderButtonFemale;
    private ButtonWidget genderButtonMale;
    private boolean restoreHudHidden;
    private float previewRotation;
    private float previewZoom = 1.0F;
    private boolean draggingPreview;
    private long lastFrameTime = -1L;
    private boolean rotatePreviewLeft;
    private boolean rotatePreviewRight;
    private boolean previewFollowsMouse = true;

    private static final int PRESETS_PER_PAGE = 4;
    private final File presetsDir = new File(Minecraft.getInstance().gameDirectory, "config/mca/presets");
    private final List<String> presetNames = new ArrayList<>();
    private String selectedPreset = null;
    private String presetsReturnPage = "general";
    private int currentPage = 0;
    private int maxPage = 0;
    private EditBox nameField;
    private ButtonWidget useButton;
    private ButtonWidget deleteButton;
    private CompoundTag presetsBackupNbt = null;
    private boolean hasVisualChange = false;
    private ButtonWidget slimButtonWide;
    private ButtonWidget slimButtonSlim;

    public VillagerEditorScreen(UUID villagerUUID, UUID playerUUID, boolean allowPlayerModel, boolean allowVillagerModel) {
        super(Component.translatable("gui.VillagerEditorScreen.title"));
        this.villagerUUID = villagerUUID;
        this.playerUUID = playerUUID;
        this.allowPlayerModel = allowPlayerModel;
        this.allowVillagerModel = allowVillagerModel;

        requestVillagerData();
        setPage(Objects.requireNonNullElse(page, "loading"));
    }

    public VillagerEditorScreen(UUID villagerUUID, UUID playerUUID) {
        this(villagerUUID, playerUUID, MCAClient.isPlayerRendererAllowed(), MCAClient.isVillagerRendererAllowed());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void added() {
        super.added();
        Minecraft minecraft = Minecraft.getInstance();
        // 26.2 keeps HUD visibility on Hud instead of Options, so preserve the current state here.
        restoreHudHidden = minecraft.gui.hud.isHidden();
        if (!restoreHudHidden) {
            minecraft.gui.hud.toggle();
        }
    }

    @Override
    public void removed() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.hud.isHidden() != restoreHudHidden) {
            minecraft.gui.hud.toggle();
        }
        if (villager != null) {
            SpeechManager.INSTANCE.stopPreview(villager);
        }
        super.removed();
    }

    @Override
    public boolean showsActiveEffects() {
        return true;
    }

    @Override
    public void init() {
        setPage(page);
    }

    private int doubleGeneSliders(int y, Genetics.GeneType... genes) {
        boolean right = false;
        for (Genetics.GeneType g : genes) {
            int x = width / 2 + (right ? DATA_WIDTH / 2 : 0);
            int widgetWidth = DATA_WIDTH / 2;
            if (g == Genetics.VOICE_TONE) {
                addVoicePreviewButton(x, y);
                addGeneSlider(x + VOICE_PREVIEW_BUTTON_WIDTH + 2, y, widgetWidth - VOICE_PREVIEW_BUTTON_WIDTH - 2, g);
            } else {
                addGeneSlider(x, y, widgetWidth, g);
            }
            if (right) {
                y += 20;
            }
            right = !right;
        }
        return y + 4 + (right ? 20 : 0);
    }

    private void addGeneSlider(int x, int y, int widgetWidth, Genetics.GeneType gene) {
        Genetics genetics = villager.getGenetics();
        addRenderableWidget(new GeneSliderWidget(x, y, widgetWidth, 20, Component.translatable(gene.getTranslationKey()), genetics.getGene(gene), b -> genetics.setGene(gene, b.floatValue())));
    }

    private void addVoicePreviewButton(int x, int y) {
        ButtonWidget previewButton = addRenderableWidget(new ButtonWidget(
                x,
                y,
                VOICE_PREVIEW_BUTTON_WIDTH,
                20,
                Component.literal(">"),
                b -> SpeechManager.INSTANCE.playPreview(villager),
                Component.translatable("gui.villager_editor.preview_voice.tooltip")
        ));
        previewButton.active = SpeechManager.INSTANCE.canPreviewVoiceTone();
    }

    private void addSteveProportionsButton(int x, int y) {
        addRenderableWidget(new TooltipButtonWidget(
                x,
                y,
                STEVE_PROPORTIONS_BUTTON_WIDTH,
                20,
                Component.literal("V"),
                Component.translatable("gui.villager_editor.steve_proportions.tooltip"),
                b -> {
                    setSteveProportions();
                    init();
                }
        ));
    }

    private void setSteveProportions() {
        Genetics genetics = villager.getGenetics();
        // PlayerRenderer already applies Steve's scale on both axes.
        float targetScale = villagerUUID.equals(playerUUID) ? 1.0F : VillagerLike.PLAYER_RENDER_SCALE;
        genetics.setGene(Genetics.SIZE, geneValueForRawScale(targetScale, getNonGeneticVerticalScaleFactor()));
        genetics.setGene(Genetics.WIDTH, geneValueForRawScale(targetScale, getNonGeneticHorizontalScaleFactor()));
        villager.refreshDimensions();
    }

    private float geneValueForRawScale(float targetRawScale, float nonGeneticScaleFactor) {
        return Mth.clamp(2.0F * (targetRawScale / nonGeneticScaleFactor - 0.75F), 0.0F, 1.0F);
    }

    private float getNonGeneticVerticalScaleFactor() {
        return villager.getTraits().getVerticalScaleFactor()
               * villager.getVillagerDimensions().getHeight()
               * villager.getGenetics().getGender().getScaleFactor();
    }

    private float getNonGeneticHorizontalScaleFactor() {
        return villager.getTraits().getHorizontalScaleFactor()
               * villager.getVillagerDimensions().getWidth()
               * villager.getGenetics().getGender().getHorizontalScaleFactor();
    }

    private int integerChanger(int y, IntConsumer onClick, Supplier<Component> content) {
        int bw = 22;
        ButtonWidget current = addRenderableWidget(new ButtonWidget(width / 2 + bw * 2, y, DATA_WIDTH - bw * 4, 20, content.get(), b -> {
        }));
        addRenderableWidget(new ButtonWidget(width / 2, y, bw, 20, Component.literal("-5"), b -> {
            onClick.accept(-5);
            current.setMessage(content.get());
        }));
        addRenderableWidget(new ButtonWidget(width / 2 + bw, y, bw, 20, Component.literal("-50"), b -> {
            onClick.accept(-50);
            current.setMessage(content.get());
        }));
        addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH - bw * 2, y, bw, 20, Component.literal("+50"), b -> {
            onClick.accept(50);
            current.setMessage(content.get());
        }));
        addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH - bw, y, bw, 20, Component.literal("+5"), b -> {
            onClick.accept(5);
            current.setMessage(content.get());
        }));
        return y + 22;
    }

    protected void setPage(String page) {
        String prevPage = this.page;
        boolean preserveGalleryState = Objects.equals(page, prevPage)
                && VillagerEditorGalleryPolicy.usesUnifiedGallery(page);
        boolean restoreSearchFocus = preserveGalleryState && gallerySearchWidget != null
                && gallerySearchWidget.isFocused();
        boolean keepSelectedPresetPreview = page.equals("presets")
                && "presets".equals(prevPage)
                && selectedPreset != null;
        if (page.equals("presets") && prevPage != null && !prevPage.equals("presets") && !prevPage.equals("loading")) {
            presetsReturnPage = prevPage;
        }
        if (this.page != null && this.page.equals("presets") && presetsBackupNbt != null && !page.equals("presets")) {
            if (villagerData != null) {
                villager.load(TagValueInput.create(ProblemReporter.DISCARDING, villager.registryAccess(), villagerData));
            }
            villager.readNbtForConversion(presetsBackupNbt);
            villager.refreshDimensions();
            presetsBackupNbt = null;
        }

        this.page = page;
        if (villager != null && !keepSelectedPresetPreview) {
            refreshPreview(saveEntityData(villager));
        }

        clearWidgets();
        gallerySearchWidget = null;
        pageButtonWidget = null;
        previousSelectionPageButton = null;
        nextSelectionPageButton = null;

        if (page.equals("loading")) {
            return;
        }

        if (page.equals("presets")) {
            if (presetsBackupNbt == null) {
                presetsBackupNbt = villager.toNbtForConversion();
            }
            if (prevPage == null || !prevPage.equals("presets")) {
                hasVisualChange = false;
                selectedPreset = null;
            }
            refreshPresets();
        }

        //page selection
        if (shouldShowPageSelection()) {
            String[] pages = getPages();
            int w = DATA_WIDTH * 2 / pages.length;
            int x = (int) (width / 2.0 - pages.length / 2.0 * w);
            for (String p : pages) {
                addRenderableWidget(new ButtonWidget(x, height / 2 - 105, w, 20, Component.translatable("gui.villager_editor.page." + p), sender -> setPage(p))).active = !isMainPageSelected(p);
                x += w;
            }

            //close
            doneWidget = addRenderableWidget(new ButtonWidget(width / 2 - DATA_WIDTH + 20, height / 2 + 98, DATA_WIDTH - 40, 20, Component.translatable("gui.done"), sender -> {
                syncVillagerData();
                onClose();
            }));

            boolean isPresetsPage = page.equals("presets");
            boolean isTraitsPage = page.equals("traits");
            int presetsX = width / 2 - DATA_WIDTH + 10;

            presetsButton = addRenderableWidget(new ButtonWidget(
                    presetsX,
                    height / 2 - 80,
                    75,
                    20,
                    Component.translatable("gui.mca.presets"),
                    b -> setPage("presets")
            ));
            presetsButton.active = !isPresetsPage;

            exportSkinButton = addRenderableWidget(new ButtonWidget(
                    width / 2 - DATA_WIDTH + 90,
                    height / 2 - 80,
                    75,
                    20,
                    isTraitsPage
                            ? Component.translatable("gui.mca.trait_shaders",
                            Component.translatable(Config.getInstance().enablePlayerShaders
                                                   ? "gui.mca.trait_shaders.on" : "gui.mca.trait_shaders.off")
                            .withStyle(Config.getInstance().enablePlayerShaders ? ChatFormatting.GREEN : ChatFormatting.GRAY))
                            : Component.translatable(isPresetsPage ? "gui.mca.export_skin" : "gui.mca.quick_export"),
                    b -> {
                        if (page.equals("traits")) {
                            Config.getInstance().enablePlayerShaders = !Config.getInstance().enablePlayerShaders;
                            b.setMessage(Component.translatable("gui.mca.trait_shaders",
                                    Component.translatable(Config.getInstance().enablePlayerShaders
                                                    ? "gui.mca.trait_shaders.on" : "gui.mca.trait_shaders.off")
                                            .withStyle(Config.getInstance().enablePlayerShaders ? ChatFormatting.GREEN : ChatFormatting.GRAY)));
                        } else {
                            exportSkinFromCurrentPage();
                        }
                    }
            ));
        }

        addPreviewRotationWidgets();

        int y = height / 2 - 80;
        int margin = 40;
        Genetics genetics = villager.getGenetics();
        EditBox textFieldWidget;

        switch (page) {
            case "general" -> {
                //name
                drawName(width / 2, y);
                y += 20;

                //gender
                drawGender(width / 2, y);
                y += 22;

                if (villagerUUID.equals(playerUUID)) {
                    addModelSelectionWidgets(width / 2, y);
                    y += 22;
                }

                y = doubleGeneSliders(y, Genetics.VOICE_TONE, Genetics.VOICE);

                addSlimToggle(width / 2, y);
                y += 22;

                //age
                if (!villagerUUID.equals(playerUUID)) {
                    addRenderableWidget(new GeneSliderWidget(width / 2, y, DATA_WIDTH, 20, Component.translatable("gui.villager_editor.age"), 1.0 + villagerBreedingAge / (double) AgeState.getMaxAge(), b -> {
                        villagerBreedingAge = -(int) ((1.0 - b) * AgeState.getMaxAge()) + 1;
                        villager.setAge(villagerBreedingAge);
                        villager.refreshDimensions();
                    }));
                    y += 28;
                }

                if (!(this instanceof DestinyScreen)) {
                    //relations
                    for (String who : new String[]{"Father", "Mother", "Spouse"}) {
                        Component relationLabel = Component.translatable("gui.villager_editor.relation." + who.toLowerCase(Locale.ROOT));
                        int relationLabelWidth = DATA_WIDTH / 2 - 2;
                        int relationTextWidth = font.width(relationLabel);
                        addRenderableWidget(new StringWidget(width / 2 + relationLabelWidth - relationTextWidth - 4, y, relationTextWidth, 18, relationLabel, font));
                        textFieldWidget = addRenderableWidget(new EditBox(this.font, width / 2 + DATA_WIDTH / 2, y, DATA_WIDTH / 2, 18, relationLabel));
                        textFieldWidget.setMaxLength(64);
                        textFieldWidget.setValue(villagerData.getStringOr("FamilyTree" + who + "Name", ""));
                        textFieldWidget.setResponder(name -> villagerData.putString("FamilyTreeNew" + who + "Name", name));
                        y += 20;
                    }

                    //UUID
                    y += 4;
                    textFieldWidget = addRenderableWidget(new EditBox(this.font, width / 2, y, DATA_WIDTH, 18, Component.literal("UUID")));
                    textFieldWidget.setMaxLength(64);
                    textFieldWidget.setValue(villagerUUID.toString());
                }
            }
            case "body" -> {
                int appearanceWidth = getAppearancePanelWidth();
                VillagerEditorAppearancePanelPolicy.PanelLayout appearanceLayout = getAppearancePanelLayout();
                y = addCharacterSubpageTabs(y, "body");

                y = addSkinSelectionWidgets(y);
                y += appearanceLayout.groupGap();

                //genes
                if (!Config.getServerConfig().allowPlayerSizeAdjustment && villagerUUID.equals(playerUUID)) {
                    genetics.setGene(Genetics.SIZE, 0.80f);
                    genetics.setGene(Genetics.WIDTH, 0.80f);
                } else {
                    addSteveProportionsButton(width / 2, y);
                    int buttonWidth = (appearanceWidth - STEVE_PROPORTIONS_BUTTON_WIDTH) / 2 - 2;
                    addGeneSlider(width / 2 + STEVE_PROPORTIONS_BUTTON_WIDTH + 2, y, buttonWidth, Genetics.SIZE);
                    addGeneSlider(width / 2 + STEVE_PROPORTIONS_BUTTON_WIDTH + 4 + buttonWidth, y, buttonWidth, Genetics.WIDTH);
                    y += 24;
                }

                addGeneSlider(width / 2, y, appearanceLayout.leftActionWidth(), Genetics.BREAST);
                addRenderableWidget(new TooltipButtonWidget(
                        width / 2 + appearanceLayout.leftActionWidth(),
                        y,
                        appearanceLayout.rightActionWidth(),
                        20,
                        Component.translatable("gui.villager_editor.skin_color_selection", Component.translatable(hsvColoredSkin ? "gui.villager_editor.color_mode_rgb" : "gui.villager_editor.color_mode_natural")),
                        Component.translatable("gui.villager_editor.skin_color_mode.tooltip"),
                        b -> {
                            hsvColoredSkin = !hsvColoredSkin;
                            if (hsvColoredSkin) {
                                int skinDye = villager.getSkinDye();
                                if (skinDye == 0xFF000000) {
                                    int naturalSkinColor = ColorPalette.SKIN.getColor(
                                            genetics.getGene(Genetics.MELANIN),
                                            genetics.getGene(Genetics.HEMOGLOBIN),
                                            villager.getInfectionProgress()
                                    );
                                    color.setRGB(
                                            ARGB.red(naturalSkinColor) / 255.0,
                                            ARGB.green(naturalSkinColor) / 255.0,
                                            ARGB.blue(naturalSkinColor) / 255.0
                                    );
                                } else {
                                    color.setRGB(
                                            ARGB.red(skinDye) / 255.0,
                                            ARGB.green(skinDye) / 255.0,
                                            ARGB.blue(skinDye) / 255.0
                                    );
                                }
                                refreshSkinColor();
                            } else {
                                villager.clearSkinDye();
                            }
                            init();
                        }));
                y += 24;

                //skin color
                if (hsvColoredSkin) {
                    loadDyeIntoColorSelector(villager.getSkinDye());
                    addRgbColorSliders(y + 8, this::refreshSkinColor);
                } else {
                    int pickerSize = fitColorPickerSize(y + 8, appearanceWidth - 20);
                    int pickerX = width / 2 + (appearanceWidth - pickerSize) / 2;
                    addRenderableWidget(new ColorPickerWidget(pickerX, y + 8, pickerSize, pickerSize,
                            genetics.getGene(Genetics.HEMOGLOBIN),
                            genetics.getGene(Genetics.MELANIN),
                            MCA.locate("textures/colormap/villager_skin.png"),
                            (vx, vy) -> {
                                villager.clearSkinDye();
                                genetics.setGene(Genetics.HEMOGLOBIN, vx.floatValue());
                                genetics.setGene(Genetics.MELANIN, vy.floatValue());
                            }));
                }
            }
            case "clothing_style" -> {
                y = addCharacterSubpageTabs(y, "clothing_style");

                addCycleCommandRow(y, "clothing", getClothingText());
                y += 20 + getAppearancePanelLayout().rowGap();

                addAppearanceActionRow(
                        y,
                        Component.translatable("gui.villager_editor.randClothing"),
                        this::randomClothing,
                        Component.translatable("gui.villager_editor.selectClothing"),
                        () -> setPage("clothing")
                );
            }
            case "hair_style", "head" -> {
                int appearanceWidth = getAppearancePanelWidth();
                VillagerEditorAppearancePanelPolicy.PanelLayout appearanceLayout = getAppearancePanelLayout();
                y = addCharacterSubpageTabs(y, "hair_style");

                addCycleCommandRow(y, "hair", getHairStyleText());
                y += 20 + appearanceLayout.rowGap();

                addAppearanceActionRow(
                        y,
                        Component.translatable("gui.villager_editor.randHair"),
                        this::randomHairStyle,
                        Component.translatable("gui.villager_editor.selectHair"),
                        () -> setPage("hair")
                );
                y += 20 + appearanceLayout.groupGap();

                addRenderableWidget(new TooltipButtonWidget(
                        width / 2,
                        y,
                        appearanceLayout.leftActionWidth(),
                        20,
                        Component.translatable(hsvColoredHair ? "gui.villager_editor.hair_hsv" : "gui.villager_editor.hair_genetic"),
                        Component.translatable("gui.villager_editor.hair_mode.tooltip"),
                        b -> {
                            hsvColoredHair = !hsvColoredHair;
                            if (!hsvColoredHair) {
                                villager.clearHairDye();
                            }
                            init();
                        }));
                addRenderableWidget(new ButtonWidget(
                        width / 2 + appearanceLayout.leftActionWidth(),
                        y,
                        appearanceLayout.rightActionWidth(),
                        20,
                        Component.translatable("gui.villager_editor.advancedHair"), b -> {
                    // Advanced hair intentionally keeps its legacy editor flow.
                    setPage("hair_advanced");
                }));
                y += 20 + appearanceLayout.groupGap();

                if (hsvColoredHair) {
                    //hue
                    color.hueWidget = addRenderableWidget(new HorizontalColorPickerWidget(width / 2 + 20, y, appearanceWidth - 40, 15,
                            color.hue / 360.0,
                            MCA.locate("textures/colormap/hue.png"),
                            (vx, vy) -> {
                                color.setHSV(
                                        vx * 360,
                                        color.saturation,
                                        color.brightness
                                );
                                refreshHairColor();
                            }));

                    //saturation
                    color.saturationWidget = addRenderableWidget(new HorizontalGradientWidget(width / 2 + 20, y + 20, appearanceWidth - 40, 15,
                            color.saturation,
                            () -> {
                                double[] doubles = ClientUtils.HSV2RGB(color.hue, 0.0, 1.0);
                                return new float[]{
                                        (float) doubles[0], (float) doubles[1], (float) doubles[2], 1.0f,
                                };
                            },
                            () -> {
                                double[] doubles = ClientUtils.HSV2RGB(color.hue, 1.0, 1.0);
                                return new float[]{
                                        (float) doubles[0], (float) doubles[1], (float) doubles[2], 1.0f,
                                };
                            },
                            (vx, vy) -> {
                                color.setHSV(
                                        color.hue,
                                        vx,
                                        color.brightness
                                );
                                refreshHairColor();
                            }));


                    //brightness
                    color.brightnessWidget = addRenderableWidget(new HorizontalGradientWidget(width / 2 + 20, y + 40, appearanceWidth - 40, 15,
                            color.brightness,
                            () -> {
                                double[] doubles = ClientUtils.HSV2RGB(color.hue, color.saturation, 0.0);
                                return new float[]{
                                        (float) doubles[0], (float) doubles[1], (float) doubles[2], 1.0f,
                                };
                            },
                            () -> {
                                double[] doubles = ClientUtils.HSV2RGB(color.hue, color.saturation, 1.0);
                                return new float[]{
                                        (float) doubles[0], (float) doubles[1], (float) doubles[2], 1.0f,
                                };
                            },
                            (vx, vy) -> {
                                color.setHSV(
                                        color.hue,
                                        color.saturation,
                                        vx
                                );
                                refreshHairColor();
                            }));

                    y += 65;
                } else {
                    int pickerSize = fitColorPickerSize(y, appearanceWidth - 20);
                    int pickerX = width / 2 + (appearanceWidth - pickerSize) / 2;
                    addRenderableWidget(new ColorPickerWidget(pickerX, y, pickerSize, pickerSize,
                            genetics.getGene(Genetics.PHEOMELANIN),
                            genetics.getGene(Genetics.EUMELANIN),
                            MCA.locate("textures/colormap/villager_hair.png"),
                            (vx, vy) -> {
                                villager.clearHairDye();
                                genetics.setGene(Genetics.PHEOMELANIN, vx.floatValue());
                                genetics.setGene(Genetics.EUMELANIN, vy.floatValue());
                            }));
                }
            }
            case "eyes" -> {
                int appearanceWidth = getAppearancePanelWidth();
                var eyeRows = VillagerEditorAppearancePanelPolicy.eyeRows(height);
                var appearanceLayout = VillagerEditorAppearancePanelPolicy.layout(appearanceWidth, eyeRows.rowGap(), eyeRows.groupGap());
                y = addCharacterSubpageTabs(eyeRows.top(), "eyes", appearanceLayout);

                boolean hasHetero = villager.getTraits().hasTrait(Traits.HETEROCHROMIA);
                if (!hasHetero) {
                    editingLeftEye = false;
                }

                Runnable refreshEyeSelector = addEyeTextureChanger(y);
                y += 20 + appearanceLayout.rowGap();
                y = addEyeHeightChanger(y) + appearanceLayout.rowGap();
                ButtonWidget selectEyesButton = addRenderableWidget(new ButtonWidget(
                        width / 2,
                        y,
                        appearanceWidth - EYE_FILTER_WIDTH,
                        20,
                        Component.translatable("gui.villager_editor.selectEyes"),
                        b -> setPage("eyes_catalog")
                ));
                selectEyesButton.active = !ClientAppearanceCatalog.eyeIdsForEditor(Gender.UNASSIGNED).isEmpty();
                ImageButton eyeFilterButton = addRenderableWidget(new ImageButton(
                        width / 2 + appearanceWidth - EYE_FILTER_WIDTH,
                        y + (20 - EYE_FILTER_HEIGHT) / 2,
                        EYE_FILTER_WIDTH, EYE_FILTER_HEIGHT,
                        EYE_FILTER_SPRITES,
                        b -> {
                            genderSpecificEyeStyles = !genderSpecificEyeStyles;
                            Component filterLabel = getEyeFilterLabel();
                            b.setMessage(filterLabel);
                            b.setTooltip(Tooltip.create(filterLabel));
                            refreshEyeSelector.run();
                        }, getEyeFilterLabel()) {
                    @Override
                    public void extractContents(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
                        context.blitSprite(RenderPipelines.GUI_TEXTURED, sprites.get(genderSpecificEyeStyles, isHoveredOrFocused()),
                                getX(), getY(), getWidth(), getHeight());
                    }
                });
                eyeFilterButton.setTooltip(Tooltip.create(eyeFilterButton.getMessage()));
                y += 20 + appearanceLayout.groupGap();
                addGeneSlider(width / 2, y, appearanceWidth, Genetics.EYE_BRIGHTNESS);
                y += 20 + appearanceLayout.rowGap();

                if (hasHetero) {
                    addRenderableWidget(new ButtonWidget(width / 2, y, appearanceLayout.leftActionWidth(), 20,
                            Component.translatable(editingLeftEye ? "gui.villager_editor.customize_eyes_right" : "gui.villager_editor.customize_eyes_left"),
                            b -> {
                                editingLeftEye = !editingLeftEye;
                                loadDyeIntoColorSelector(getEditableEyeColor(editingLeftEye));
                                init();
                            }));
                } else {
                    addRenderableWidget(new TooltipButtonWidget(width / 2, y, appearanceLayout.leftActionWidth(), 20,
                            Component.translatable("gui.villager_editor.customize_eyes"),
                            Component.translatable("gui.villager_editor.heterochromia_required.tooltip"),
                            b -> {
                            })).active = false;
                }

                boolean activeHsv = editingLeftEye ? hsvColoredEyesLeft : hsvColoredEyes;
                addRenderableWidget(new TooltipButtonWidget(
                        width / 2 + appearanceLayout.leftActionWidth(),
                        y,
                        appearanceLayout.rightActionWidth(),
                        20,
                        Component.translatable(activeHsv ? "gui.villager_editor.eye_hsv" : "gui.villager_editor.eye_genetic"),
                        Component.translatable("gui.villager_editor.eye_mode.tooltip"),
                        b -> {
                            if (editingLeftEye) {
                                hsvColoredEyesLeft = !activeHsv;
                            } else {
                                hsvColoredEyes = !activeHsv;
                            }
                            if (!activeHsv) {
                                loadDyeIntoColorSelector(getEditableEyeColor(editingLeftEye));
                                refreshEyeColor();
                            } else if (editingLeftEye) {
                                villager.clearEyeLeftDye();
                            } else {
                                villager.clearEyeDye();
                            }
                            init();
                        }));
                y += 20 + appearanceLayout.rowGap();

                if (activeHsv) {
                    addRgbColorSliders(y, this::refreshEyeColor, eyeRows.sliderHeight(), eyeRows.sliderGap());
                }
            }
            case "personality" -> {
                //personality
                List<ButtonWidget> personalityButtons = new LinkedList<>();
                int row = 0;
                final int BUTTONS_PER_ROW = 2;
                for (Personality p : Personality.all()) {
                    if (p != Personality.UNASSIGNED) {
                        if (row == BUTTONS_PER_ROW) {
                            row = 0;
                            y += 19;
                        }
                        ButtonWidget widget = addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH / BUTTONS_PER_ROW * row, y, DATA_WIDTH / BUTTONS_PER_ROW, 20, p.getName(), b -> {
                            villager.getVillagerBrain().setPersonality(p);
                            personalityButtons.forEach(v -> v.active = true);
                            b.active = false;
                        }));
                        widget.active = p != villager.getVillagerBrain().getPersonality();
                        personalityButtons.add(widget);
                        row++;
                    }
                }
            }
            case "traits" -> {
                //traits
                addRenderableWidget(new ButtonWidget(width / 2, y, 32, 20, Component.literal("<"), b -> setTraitPage(traitPage - 1)));
                addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH - 32, y, 32, 20, Component.literal(">"), b -> setTraitPage(traitPage + 1)));
                addRenderableWidget(new ButtonWidget(width / 2 + 32, y, DATA_WIDTH - 32 * 2, 20, Component.translatable("gui.villager_editor.page", traitPage + 1), b -> traitPage++));
                y += 22;
                Traits.Trait[] traits = getValidTraits();
                for (int i = 0; i < TRAITS_PER_PAGE; i++) {
                    int index = i + traitPage * TRAITS_PER_PAGE;
                    if (index < traits.length) {
                        Traits.Trait t = traits[index];
                        MutableComponent name = t.getName().copy().withStyle(villager.getTraits().hasTrait(t) ? ChatFormatting.GREEN : ChatFormatting.GRAY);
                        addRenderableWidget(new ButtonWidget(width / 2, y, DATA_WIDTH, 20, name, b -> {
                            if (villager.getTraits().hasTrait(t)) {
                                villager.getTraits().removeTrait(t);
                            } else {
                                villager.getTraits().addTrait(t);
                            }
                            b.setMessage(t.getName().copy().withStyle(villager.getTraits().hasTrait(t) ? ChatFormatting.GREEN : ChatFormatting.GRAY));
                        }));
                        y += 20;
                    } else {
                        break;
                    }
                }
            }
            case "debug" -> {
                //profession
                boolean right = false;
                List<ButtonWidget> professionButtons = new LinkedList<>();
                for (VillagerProfession p : new VillagerProfession[]{
                        BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.NONE),
                        ProfessionsMCA.GUARD,
                        ProfessionsMCA.ARCHER,
                        ProfessionsMCA.OUTLAW,
                        ProfessionsMCA.ADVENTURER,
                        ProfessionsMCA.CULTIST,
                }) {
                    ButtonWidget widget = addRenderableWidget(new ButtonWidget(width / 2 + (right ? DATA_WIDTH / 2 : 0), y, DATA_WIDTH / 2, 20, p.name(), b -> {
                        CompoundTag compound = VillagerEditorSyncRequest.createEditorPatch(createEditorData());
                        compound.putString("profession", BuiltInRegistries.VILLAGER_PROFESSION.getKey(p).toString());
                        Network.sendToServer(new VillagerEditorSyncRequest("profession", villagerUUID, compound));
                        professionButtons.forEach(button -> button.active = true);
                        b.active = false;
                    }));
                    professionButtons.add(widget);
                    widget.active = villager.getProfession() != p;
                    if (right) {
                        y += 20;
                    }
                    right = !right;
                }
                y += 4;

                //infection
                addRenderableWidget(new GeneSliderWidget(width / 2, y, DATA_WIDTH, 20, Component.translatable("gui.villager_editor.infection"), villager.getInfectionProgress(), b -> {
                    villager.setInfected(b > 0);
                    villager.setInfectionProgress(b.floatValue());
                }));
                y += 22;

                //hearts
                if (minecraft.player != null) {
                    Memories player = villager.getVillagerBrain().getMemoriesForPlayer(minecraft.player);
                    y = integerChanger(y, player::modHearts, () -> Component.translatable("gui.blueprint.reputation", player.getHearts()));
                }

                //mood
                integerChanger(y, v -> villager.getVillagerBrain().modifyMoodValue(v), () -> Component.translatable("gui.interact.label.mood", villager.getVillagerBrain().getMoodValue()));
            }
            case "hair_advanced" -> {
                addRenderableWidget(new ButtonWidget(width / 2, y, DATA_WIDTH, 20, Component.translatable("gui.villager_editor.randLayeredHair"), b -> randomLayeredHair()));
                y += 24;

                for (LayeredHair.Category category : LayeredHair.Category.values()) {
                    addLayeredHairCyclerRow(y, category);
                    y += 22;
                }

                y += 4;
                addRenderableWidget(new ButtonWidget(width / 2, y, DATA_WIDTH, 20, Component.translatable("gui.button.back"), b -> {
                    setPage(this instanceof CombScreen ? "hair" : "hair_style");
                }));
            }
            case "clothing", "hair", "skin", "eyes_catalog", "hair_base", "hair_bangs", "hair_back", "hair_front", "hair_extra" -> {
                boolean spaciousGallery = isAppearanceGallery();
                if (!preserveGalleryState) {
                    filterGender = page.equals("eyes_catalog") ? Gender.UNASSIGNED : villager.getGenetics().getGender();
                    searchString = "";
                    clothingPage = 0;
                }
                VillagerEditorGalleryPolicy.GalleryLayout galleryLayout = spaciousGallery
                        ? VillagerEditorGalleryPolicy.layout(width, height)
                        : null;
                VillagerEditorGalleryPolicy.NavigationLayout navigation = spaciousGallery
                        ? VillagerEditorGalleryPolicy.navigation(width, page.equals("clothing") || page.equals("hair"))
                        : null;
                int searchWidth = spaciousGallery ? Math.clamp(width - 32, 1, 300) : DATA_WIDTH;
                int searchX = (width - searchWidth) / 2;
                textFieldWidget = addRenderableWidget(new EditBox(this.font, searchX,
                        spaciousGallery ? galleryLayout.searchY() : height / 2 - 100, searchWidth, 18,
                        Component.translatable("gui.villager_editor.search")));
                textFieldWidget.setMaxLength(64);
                if (spaciousGallery) {
                    gallerySearchWidget = textFieldWidget;
                    textFieldWidget.setValue(searchString);
                    if (restoreSearchFocus) {
                        setFocused(textFieldWidget);
                        textFieldWidget.setFocused(true);
                    }
                }
                textFieldWidget.setResponder(v -> {
                    searchString = v;
                    clothingPage = 0;
                    filter();
                });
                if (page.equals("hair") && this instanceof CombScreen) {
                    addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH / 2 + 5,
                            spaciousGallery ? galleryLayout.searchY() : height / 2 - 100,
                            80, 20, Component.translatable("gui.villager_editor.advancedHair"),
                            b -> setPage("hair_advanced")));
                }
                y = spaciousGallery ? galleryLayout.footerY() : height / 2 + 85;
                pageButtonWidget = addRenderableWidget(new ButtonWidget(spaciousGallery ? navigation.page().left() : width / 2 - 30,
                        y, spaciousGallery ? navigation.page().right() - navigation.page().left() : 60, 20, Component.literal(""), b -> {
                }));
                pageButtonWidget.active = false;
                previousSelectionPageButton = addRenderableWidget(new ButtonWidget(spaciousGallery ? navigation.previous().left() : width / 2 - 60,
                        y, spaciousGallery ? navigation.previous().right() - navigation.previous().left() : 28, 20,
                        Component.literal("<"), b -> {
                    clothingPage = Math.max(0, clothingPage - 1);
                    galleryViewAnchor = -1;
                    updateClothingPageWidget();
                }));
                nextSelectionPageButton = addRenderableWidget(new ButtonWidget(spaciousGallery ? navigation.next().left() : width / 2 + 32,
                        y, spaciousGallery ? navigation.next().right() - navigation.next().left() : 28, 20,
                        Component.literal(">"), b -> {
                    clothingPage = Math.max(0, Math.min(clothingPageCount - 1, clothingPage + 1));
                    galleryViewAnchor = -1;
                    updateClothingPageWidget();
                }));
                if (spaciousGallery) {
                    addGalleryViewButton(navigation.view(), y);
                }
                int backX = spaciousGallery ? navigation.back().left() : width / 2 + 64;
                int backWidth = spaciousGallery ? navigation.back().right() - navigation.back().left() : 64;
                int backY = spaciousGallery ? y + navigation.back().top() : y;
                addRenderableWidget(new ButtonWidget(backX, backY, backWidth, 20,
                        Component.translatable(spaciousGallery ? "gui.button.back" : "gui.button.done"), b -> {
                    if (page.equals("clothing")) {
                        setPage("clothing_style");
                    } else if (page.equals("skin")) {
                        setPage("body");
                    } else if (page.equals("eyes_catalog")) {
                        setPage("eyes");
                    } else if (isLayeredHairPage()) {
                        setPage("hair_advanced");
                    } else {
                        setPage("hair_style");
                    }
                }));
                if (page.equals("clothing") || page.equals("hair")) {
                    int libraryX = spaciousGallery ? navigation.library().left() : width / 2 + 128;
                    int libraryWidth = spaciousGallery ? navigation.library().right() - navigation.library().left() : 64;
                    int libraryY = spaciousGallery ? y + navigation.library().top() : y;
                    addRenderableWidget(new ButtonWidget(libraryX, libraryY, libraryWidth, 20, Component.translatable("gui.button.library"), b -> {
                        Minecraft.getInstance().gui.setScreen(new SkinLibraryScreen(this));
                    }));
                }
                addSelectionGenderFilterWidgets(spaciousGallery ? galleryLayout.filterY() : y);
                filter();
            }
            case "presets" -> {
                int startIdx = currentPage * PRESETS_PER_PAGE;
                int count = Math.min(PRESETS_PER_PAGE, presetNames.size() - startIdx);
                int startY = height / 2 - 100;
                int yVal = startY + 20;

                for (int i = 0; i < count; i++) {
                    String name = presetNames.get(startIdx + i);
                    Component btnText = Component.literal(name).withStyle(name.equals(selectedPreset) ? ChatFormatting.GREEN : ChatFormatting.GRAY);
                    addRenderableWidget(new ButtonWidget(width / 2, yVal, DATA_WIDTH, 20, btnText, b -> selectPreset(name.equals(this.selectedPreset) ? null : name)));
                    yVal += 20;
                }

                yVal += 2;

                addRenderableWidget(new ButtonWidget(width / 2, yVal, 28, 20, Component.literal("<<"), b -> {
                    currentPage = Math.max(0, currentPage - 1);
                    setPage("presets");
                }));
                addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH - 28, yVal, 28, 20, Component.literal(">>"), b -> {
                    currentPage = Math.min(maxPage, currentPage + 1);
                    setPage("presets");
                }));
                yVal += 25;

                nameField = addRenderableWidget(new EditBox(this.font, width / 2, yVal + 1, DATA_WIDTH - 82, 18, Component.translatable("gui.mca.presets.name_field")));
                nameField.setMaxLength(32);
                if (selectedPreset != null) {
                    nameField.setValue(selectedPreset);
                }

                ButtonWidget presetActionButton = addRenderableWidget(new ButtonWidget(width / 2 + DATA_WIDTH - 80, yVal, 80, 20,
                        Component.empty(), b -> performPresetAction()));
                updatePresetActionButton(presetActionButton);

                nameField.setResponder(val -> updatePresetActionButton(presetActionButton));
                yVal += 23;

                useButton = addRenderableWidget(new ButtonWidget(width / 2, yVal, 87, 20, Component.translatable("gui.mca.presets.use"), b -> usePreset()));
                useButton.active = selectedPreset != null;

                deleteButton = addRenderableWidget(new ButtonWidget(width / 2 + 88, yVal, 87, 20, Component.translatable("gui.mca.presets.delete"), b -> deletePreset()));
                deleteButton.active = selectedPreset != null;
                yVal += 24;

                // Back Button
                addRenderableWidget(new ButtonWidget(width / 2, yVal, DATA_WIDTH, 20, Component.translatable("gui.back"), b -> setPage(presetsReturnPage)));
            }
        }
    }

    private void addPreviewRotationWidgets() {
        if (isAppearanceGallery()) {
            VillagerEditorGalleryPolicy.GalleryLayout galleryLayout = VillagerEditorGalleryPolicy.layout(width, height);
            VillagerEditorGalleryPolicy.NavigationLayout navigation = VillagerEditorGalleryPolicy.navigation(width,
                    page.equals("clothing") || page.equals("hair"));
            int lockWidth = page.equals("clothing") ? ClothingLockButtonWidget.SIZE : 0;
            int y = galleryLayout.previewControlsY();
            addPreviewRotationControls(navigation.previewLeft(), y,
                    navigation.buttonWidth(), 20, navigation.gap());
            if (lockWidth > 0) {
                addPreviewControlRowExtraButtons(navigation.clothingLockLeft(lockWidth), y, 20);
            }
            return;
        }

        boolean selectionPage = isSelectionPage();
        int centerX = selectionPage ? width / 2 : width / 2 - DATA_WIDTH / 2;
        int buttonWidth = selectionPage ? 24 : 28;
        int y = selectionPage ? height / 2 - 78 : height / 2 + 75;
        int gap = 2;
        int rowWidth = 5 * buttonWidth + 4 * gap;
        addPreviewControlRow(centerX - rowWidth / 2, y, buttonWidth, 20, gap);
    }

    private void finishSkinExport(boolean fromPresets) {
        if (shouldCloseAfterSkinExport()) {
            onClose();
        } else if (fromPresets) {
            setPage(presetsReturnPage);
        }
    }

    private void exportSkinFromCurrentPage() {
        boolean fromPresets = page.equals("presets");
        VillagerEntityMCA exportTarget = fromPresets && selectedPreset != null ? villagerVisualization : villager;
        String exportName = fromPresets ? selectedPreset : null;
        if (SkinExporter.export(exportTarget, exportName)) {
            finishSkinExport(fromPresets);
        }
    }

    protected boolean shouldCloseAfterSkinExport() {
        return true;
    }

    private void addPreviewControlRow(int x, int y, int buttonWidth, int buttonHeight, int gap) {
        int step = buttonWidth + gap;

        addRenderableWidget(new ButtonWidget(x, y, buttonWidth, buttonHeight, Component.literal("-"),
                b -> zoomPreview(-0.1F), Component.translatable("gui.villager_editor.preview_zoom_out.tooltip")));
        addPreviewRotationControls(x + step, y, buttonWidth, buttonHeight, gap);
        addRenderableWidget(new ButtonWidget(x + step * 4, y, buttonWidth, buttonHeight, Component.literal("+"),
                b -> zoomPreview(0.1F), Component.translatable("gui.villager_editor.preview_zoom_in.tooltip")));
    }

    private void addPreviewRotationControls(int x, int y, int buttonWidth, int buttonHeight, int gap) {
        int step = buttonWidth + gap;
        addRenderableWidget(new ButtonWidget(x, y, buttonWidth, buttonHeight, Component.literal("<"),
                b -> rotatePreview(22.5F), Component.translatable("gui.villager_editor.preview_rotate_left.tooltip")));
        addRenderableWidget(new ToggleableTextureButtonWidget(
                x + step,
                y,
                buttonWidth,
                buttonHeight,
                PREVIEW_MOUSE_FOLLOW_TEXTURE,
                previewFollowsMouse,
                Component.translatable("gui.villager_editor.preview_mouse_follow.tooltip"),
                b -> {
                    previewFollowsMouse = !previewFollowsMouse;
                    setPage(page);
                }
        ));
        addRenderableWidget(new ButtonWidget(x + step * 2, y, buttonWidth, buttonHeight, Component.literal(">"),
                b -> rotatePreview(-22.5F), Component.translatable("gui.villager_editor.preview_rotate_right.tooltip")));
    }

    private void addGalleryViewButton(VillagerEditorGalleryPolicy.SlotBounds bounds, int footerY) {
        addRenderableWidget(CycleButton.<VillagerEditorGalleryPolicy.View>builder(view -> Component.translatable(
                        "gui.villager_editor.view." + view.name().toLowerCase(Locale.ROOT)), galleryView)
                .withValues(VillagerEditorGalleryPolicy.View.values())
                .displayOnlyValue()
                .withTooltip(view -> Tooltip.create(Component.translatable("gui.villager_editor.view."
                        + view.name().toLowerCase(Locale.ROOT) + ".tooltip")))
                .create(bounds.left(), footerY + bounds.top(), bounds.right() - bounds.left(), 20,
                        Component.translatable("gui.villager_editor.view"), (button, view) -> setGalleryView(view)));
    }

    private void addPreviewControlRowExtraButtons(int x, int y, int buttonHeight) {
        if (!page.equals("clothing")) {
            return;
        }

        addRenderableWidget(new ClothingLockButtonWidget(
                x,
                y + (buttonHeight - ClothingLockButtonWidget.SIZE) / 2,
                villager.isClothingLocked(),
                Component.translatable("gui.villager_editor.clothing_lock.tooltip"),
                b -> {
                    villager.setClothingLocked(!villager.isClothingLocked());
                    syncVillagerData();
                    setPage(page);
                }
        ));
    }

    private void refreshHairColor() {
        villager.setHairDye(getSelectedDye());
    }

    private void refreshSkinColor() {
        villager.setSkinDye(getSelectedDye());
    }

    private void refreshEyeColor() {
        if (editingLeftEye) {
            villager.setEyeLeftDye(getSelectedDye());
        } else {
            villager.setEyeDye(getSelectedDye());
        }
    }

    private int getEditableEyeColor(boolean targetLeftEye) {
        return EyeTextureLayers.getStaticEyeColor(villager, targetLeftEye);
    }

    private void addRgbColorSliders(int y, Runnable onChange) {
        addRgbColorSliders(y, onChange, 15, 5);
    }

    private void addRgbColorSliders(int y, Runnable onChange, int sliderHeight, int sliderGap) {
        int appearanceWidth = getAppearancePanelWidth();
        int step = sliderHeight + sliderGap;
        color.hueWidget = addRenderableWidget(new HorizontalColorPickerWidget(width / 2 + 20, y, appearanceWidth - 40, sliderHeight,
                color.hue / 360.0,
                MCA.locate("textures/colormap/hue.png"),
                (vx, vy) -> {
                    color.setHSV(vx * 360, color.saturation, color.brightness);
                    onChange.run();
                }));

        color.saturationWidget = addRenderableWidget(new HorizontalGradientWidget(width / 2 + 20, y + step, appearanceWidth - 40, sliderHeight,
                color.saturation,
                () -> {
                    double[] rgb = ClientUtils.HSV2RGB(color.hue, 0.0, 1.0);
                    return new float[]{(float) rgb[0], (float) rgb[1], (float) rgb[2], 1.0f};
                },
                () -> {
                    double[] rgb = ClientUtils.HSV2RGB(color.hue, 1.0, 1.0);
                    return new float[]{(float) rgb[0], (float) rgb[1], (float) rgb[2], 1.0f};
                },
                (vx, vy) -> {
                    color.setHSV(color.hue, vx, color.brightness);
                    onChange.run();
                }));

        color.brightnessWidget = addRenderableWidget(new HorizontalGradientWidget(width / 2 + 20, y + 2 * step, appearanceWidth - 40, sliderHeight,
                color.brightness,
                () -> {
                    double[] rgb = ClientUtils.HSV2RGB(color.hue, color.saturation, 0.0);
                    return new float[]{(float) rgb[0], (float) rgb[1], (float) rgb[2], 1.0f};
                },
                () -> {
                    double[] rgb = ClientUtils.HSV2RGB(color.hue, color.saturation, 1.0);
                    return new float[]{(float) rgb[0], (float) rgb[1], (float) rgb[2], 1.0f};
                },
                (vx, vy) -> {
                    color.setHSV(color.hue, color.saturation, vx);
                    onChange.run();
                }));

    }

    private void loadDyeIntoColorSelector(int dye) {
        color.setRGB(
                ARGB.red(dye) / 255.0,
                ARGB.green(dye) / 255.0,
                ARGB.blue(dye) / 255.0
        );
    }

    private int getSelectedDye() {
        return ARGB.colorFromFloat(
                1.0f,
                nonZeroColorChannel(color.red),
                nonZeroColorChannel(color.green),
                nonZeroColorChannel(color.blue)
        );
    }

    private static float nonZeroColorChannel(double value) {
        return Math.max(1.0f / 255.0f, (float) value);
    }

    private void refreshEyeLeftColor() {
        villager.setEyeLeftDye(getSelectedDye());
    }

    private int getAppearancePanelWidth() {
        return VillagerEditorAppearancePanelPolicy.panelWidth(width);
    }

    private VillagerEditorAppearancePanelPolicy.PanelLayout getAppearancePanelLayout() {
        return VillagerEditorAppearancePanelPolicy.layout(getAppearancePanelWidth());
    }

    private Component getEyeFilterLabel() {
        return Component.translatable(genderSpecificEyeStyles
                ? "gui.villager_editor.eye_filter.gender_specific" : "gui.villager_editor.eye_filter.all");
    }

    private Runnable addEyeTextureChanger(int y) {
        int bw = 22;
        int appearanceWidth = getAppearancePanelWidth();
        Gender gender = villager.getGenetics().getGender();
        Supplier<List<Identifier>> catalog = () -> ClientAppearanceCatalog.eyeIdsForQuickSelector(gender, genderSpecificEyeStyles);
        List<Identifier> allEyes = ClientAppearanceCatalog.eyeIdsForEditor(Gender.UNASSIGNED);
        if (allEyes.isEmpty()) {
            addRenderableWidget(new ButtonWidget(
                    width / 2,
                    y,
                    appearanceWidth,
                    20,
                    Component.translatable("gui.villager_editor.subpage.eyes"),
                    b -> {
                    }
            )).active = false;
            return () -> {};
        }

        Identifier selected = ClientAppearanceCatalog.resolveEye(villager.getEyeTexture(), gender);
        int styleNumber = allEyes.indexOf(selected) + 1;

        ButtonWidget previous = addRenderableWidget(new ButtonWidget(width / 2, y, bw, 20, Component.literal("<"), b -> {
            List<Identifier> choices = catalog.get();
            if (choices.isEmpty()) {
                return;
            }
            int currentIndex = choices.indexOf(selected);
            int prevIndex = currentIndex < 0 ? choices.size() - 1 : Math.floorMod(currentIndex - 1, choices.size());
            villager.setEyeTexture(choices.get(prevIndex));
            init();
        }));

        addRenderableWidget(new ButtonWidget(width / 2 + bw, y, appearanceWidth - bw * 2, 20,
                EyeStyles.CLOSED_EYES.equals(selected)
                        ? Component.translatable("gui.villager_editor.eyes.closed")
                        : Component.translatable("gui.villager_editor.subpage.eyes").append(styleNumber == 0 ? "" : ": " + styleNumber),
                b -> {
                })).active = false;

        ButtonWidget next = addRenderableWidget(new ButtonWidget(width / 2 + appearanceWidth - bw, y, bw, 20, Component.literal(">"), b -> {
            List<Identifier> choices = catalog.get();
            if (choices.isEmpty()) {
                return;
            }
            int nextIndex = (choices.indexOf(selected) + 1) % choices.size();
            villager.setEyeTexture(choices.get(nextIndex));
            init();
        }));

        Runnable refresh = () -> {
            boolean hasChoices = !catalog.get().isEmpty();
            previous.active = hasChoices;
            next.active = hasChoices;
        };
        refresh.run();
        return refresh;
    }

    private int fitColorPickerSize(int y, int preferredSize) {
        return VillagerEditorAppearancePanelPolicy.colorPickerSize(height, y, preferredSize);
    }

    private int addEyeHeightChanger(int y) {
        int current = villager.getEyeHeightOffset();
        Gender gender = villager.getGenetics().getGender();
        Identifier style = EyeTextureLayers.resolveTexture(villager);
        var definition = ClientAppearanceCatalog.eyeDefinition(style);
        Identifier eye = EyeTextureLayers.openEyeImage(style, villager);
        int defaultHeight = EyeTextureLayers.defaultHeight(definition, gender);
        int height = EyeTextureLayers.effectiveHeight(eye, definition, gender, current);
        int displayedOffset = EyeTextureLayers.displayedHeightOffset(defaultHeight, current, height);
        boolean canRaise = current > 0 || (current == 0 && definition != null
                && EyeTextureLayers.effectiveHeight(eye, definition, gender, -1) == defaultHeight - 1);
        int lowerHeight = defaultHeight + 1;
        boolean canLower = current < 0 || (current == 0 && definition != null && height < lowerHeight
                && EyeTextureLayers.effectiveHeight(eye, definition, gender, 1) == lowerHeight);
        int arrowWidth = getAppearancePanelLayout().cycleArrowWidth();
        int panelWidth = getAppearancePanelWidth();
        int x = width / 2;
        String choice = switch (displayedOffset) {
            case -1 -> "higher";
            case 1 -> "lower";
            default -> "normal";
        };
        addRenderableWidget(new ButtonWidget(x, y, arrowWidth, 20, Component.literal("<"), b -> {
            villager.setEyeHeightOffset(current - 1);
            init();
        })).active = canRaise;
        ButtonWidget heightLabel = addRenderableWidget(new ButtonWidget(x + arrowWidth, y, panelWidth - arrowWidth * 2, 20,
                Component.translatable("gui.villager_editor.eye_height", Component.translatable("gui.villager_editor.eye_height." + choice)),
                b -> {}));
        heightLabel.active = false;
        if (current != displayedOffset || (current == 0 && !canRaise && !canLower)) {
            heightLabel.setTooltip(Tooltip.create(Component.translatable("gui.villager_editor.eye_height.unavailable")));
        }
        addRenderableWidget(new ButtonWidget(x + panelWidth - arrowWidth, y, arrowWidth, 20, Component.literal(">"), b -> {
            villager.setEyeHeightOffset(current + 1);
            init();
        })).active = canLower;
        return y + 20;
    }

    private int addCharacterSubpageTabs(int y, String selectedPage) {
        return addCharacterSubpageTabs(y, selectedPage, getAppearancePanelLayout());
    }

    private int addCharacterSubpageTabs(int y, String selectedPage, VillagerEditorAppearancePanelPolicy.PanelLayout appearanceLayout) {
        int tabWidth = appearanceLayout.tabWidth();
        int x = width / 2;
        addCharacterSubpageTab(x, y, tabWidth, "body", selectedPage);
        addCharacterSubpageTab(x + tabWidth, y, tabWidth, "clothing_style", selectedPage);
        addCharacterSubpageTab(x + tabWidth * 2, y, tabWidth, "hair_style", selectedPage);
        addCharacterSubpageTab(x + tabWidth * 3, y, appearanceLayout.lastTabWidth(), "eyes", selectedPage);
        return y + 20 + appearanceLayout.groupGap();
    }

    private void addCharacterSubpageTab(int x, int y, int width, String page, String selectedPage) {
        ButtonWidget button = addRenderableWidget(new ButtonWidget(x, y, width, 20,
                Component.translatable("gui.villager_editor.subpage." + page),
                b -> setPage(page)));
        button.active = !page.equals(selectedPage);
    }

    private void addCycleCommandRow(int y, String command, Component label) {
        int appearanceWidth = getAppearancePanelWidth();
        int arrowWidth = getAppearancePanelLayout().cycleArrowWidth();
        addRenderableWidget(new ButtonWidget(width / 2, y, arrowWidth, 20, Component.literal("<"), b -> {
            if (command.equals("clothing")) {
                cycleClothing(-1);
            } else if (command.equals("hair")) {
                cycleHairStyle(-1);
            }
        }));
        addRenderableWidget(new ButtonWidget(width / 2 + arrowWidth, y, appearanceWidth - arrowWidth * 2, 20, label, b -> {
        })).active = false;
        addRenderableWidget(new ButtonWidget(width / 2 + appearanceWidth - arrowWidth, y, arrowWidth, 20, Component.literal(">"), b -> {
            if (command.equals("clothing")) {
                cycleClothing(1);
            } else if (command.equals("hair")) {
                cycleHairStyle(1);
            }
        }));
    }

    private void addLayeredHairCyclerRow(int y, LayeredHair.Category category) {
        int arrowWidth = 20;
        int selectWidth = 45;
        int labelWidth = DATA_WIDTH - arrowWidth * 2 - selectWidth;
        addRenderableWidget(new ButtonWidget(width / 2, y, arrowWidth, 20, Component.literal("<"), b -> cycleLayeredHair(category, -1)));
        addRenderableWidget(new ButtonWidget(width / 2 + arrowWidth, y, labelWidth, 20, getLayeredHairText(category), b -> {
        }));
        addRenderableWidget(new ButtonWidget(width / 2 + arrowWidth + labelWidth, y, arrowWidth, 20, Component.literal(">"), b -> cycleLayeredHair(category, 1)));
        addRenderableWidget(new ButtonWidget(width / 2 + arrowWidth * 2 + labelWidth, y, selectWidth, 20, Component.translatable("gui.villager_editor.select"), b -> {
            setPage("hair_" + category.getId());
        }));
    }

    private void addAppearanceActionRow(int y, Component randomLabel, Runnable randomAction, Component selectLabel, Runnable selectAction) {
        VillagerEditorAppearancePanelPolicy.PanelLayout appearanceLayout = getAppearancePanelLayout();
        addRenderableWidget(new ButtonWidget(width / 2, y, appearanceLayout.leftActionWidth(), 20, randomLabel, b -> randomAction.run()));
        addRenderableWidget(new ButtonWidget(
                width / 2 + appearanceLayout.leftActionWidth(),
                y,
                appearanceLayout.rightActionWidth(),
                20,
                selectLabel,
                b -> selectAction.run()
        ));
    }

    private int addSkinSelectionWidgets(int y) {
        int appearanceWidth = getAppearancePanelWidth();
        VillagerEditorAppearancePanelPolicy.PanelLayout appearanceLayout = getAppearancePanelLayout();
        if (ClientAppearanceCatalog.bodySkins().isEmpty()) {
            addRenderableWidget(new ButtonWidget(width / 2, y, appearanceWidth, 20, Component.translatable("gui.loading"), b -> {
            })).active = false;
        } else {
            int arrowWidth = appearanceLayout.cycleArrowWidth();
            addRenderableWidget(new ButtonWidget(width / 2, y, arrowWidth, 20, Component.literal("<"), b -> {
                cycleSkin(-1);
            }));
            addRenderableWidget(new ButtonWidget(width / 2 + arrowWidth, y, appearanceWidth - arrowWidth * 2, 20, getSkinIndexText(), b -> {
            })).active = false;
            addRenderableWidget(new ButtonWidget(width / 2 + appearanceWidth - arrowWidth, y, arrowWidth, 20, Component.literal(">"), b -> {
                cycleSkin(1);
            }));
        }
        y += 20 + appearanceLayout.rowGap();

        addAppearanceActionRow(
                y,
                Component.translatable("gui.villager_editor.randSkin"),
                this::randomSkin,
                Component.translatable("gui.villager_editor.selectSkin"),
                () -> setPage("skin")
        );
        return y + 20;
    }

    private List<Clothing> getClothingChoices() {
        return SkinSelection.editorClothing(ClientAppearanceCatalog.clothing().values(), villager.getGenetics().getGender());
    }

    private List<Clothing> getRandomClothingChoices() {
        Gender gender = villager.getGenetics().getGender();
        String agePool = SkinSelection.agePool(villager.getAgeState());
        if (agePool != null) {
            return SkinSelection.clothingForProfession(ClientAppearanceCatalog.clothing().values(), gender, agePool);
        }

        String profession = villagerUUID.equals(playerUUID)
                ? "minecraft:none"
                : BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().profession().value()).toString();
        String mappedProfession = SkinSelection.mapProfession(profession, Config.getInstance().professionConversionsMap);
        List<Clothing> options = SkinSelection.clothingForProfession(ClientAppearanceCatalog.clothing().values(), gender, mappedProfession);
        if (!options.isEmpty()) {
            return options;
        }
        String fallbackProfession = SkinSelection.mapProfession("minecraft:none", Config.getInstance().professionConversionsMap);
        return SkinSelection.clothingForProfession(ClientAppearanceCatalog.clothing().values(), gender, fallbackProfession);
    }

    private List<HairStyle> getHairStyleChoices() {
        return SkinSelection.forGender(ClientAppearanceCatalog.hairStyles().values(), villager.getGenetics().getGender());
    }

    private List<SkinListEntry> getBodySkinChoices() {
        return new ArrayList<>(SkinSelection.forGender(ClientAppearanceCatalog.bodySkins().values(), villager.getGenetics().getGender()));
    }

    private List<LayeredHair> getLayeredHairChoices(LayeredHair.Category category) {
        return SkinSelection.layeredHair(ClientAppearanceCatalog.layeredHair().values(), category, villager.getGenetics().getGender());
    }

    private Component getClothingText() {
        List<String> clothes = getClothingChoices().stream()
                .map(Clothing::getIdentifier)
                .distinct()
                .sorted(SkinListEntry::compareIdentifiers)
                .toList();
        return getSelectionIndexText("gui.villager_editor.clothing_index", clothes, villager.getClothes());
    }

    private void randomClothing() {
        Optional<String> selected = SkinSelection.pickDifferentWeightedId(getRandomClothingChoices(), entry -> entry.getIdentifier().equals(villager.getClothes()));
        if (selected.isEmpty() || !beginEditorCommand()) {
            return;
        }
        villager.setClothes(selected.get());
        sendCommandLocked("clothing");
    }

    private void cycleClothing(int offset) {
        List<String> clothes = getClothingChoices().stream()
                .map(Clothing::getIdentifier)
                .distinct()
                .sorted(SkinListEntry::compareIdentifiers)
                .toList();
        Optional<String> selected = SkinSelection.cycleValue(clothes, villager.getClothes(), offset);
        if (selected.isEmpty() || !beginEditorCommand()) {
            return;
        }
        villager.setClothes(selected.get());
        sendCommandLocked("clothing");
    }

    private void randomHairStyle() {
        Optional<String> selected = SkinSelection.pickDifferentWeightedId(getHairStyleChoices(), this::styleMatchesCurrentHair);
        if (selected.isEmpty() || !beginEditorCommand()) {
            return;
        }
        applyHairStyle(villager, selected.get());
        sendCommandLocked("hair");
    }

    private void cycleHairStyle(int offset) {
        List<String> styles = getIdsForCurrentGender(ClientAppearanceCatalog.hairStyles().values());
        Optional<String> selected = SkinSelection.cycleValue(styles, findCurrentHairStyle(styles).orElse(""), offset);
        if (selected.isEmpty() || !beginEditorCommand()) {
            return;
        }
        applyHairStyle(villager, selected.get());
        sendCommandLocked("hair");
    }

    private void randomSkin() {
        Optional<String> selected = SkinSelection.pickDifferentWeightedId(getBodySkinChoices(), entry -> entry.getIdentifier().equals(villager.getSkin()));
        if (selected.isEmpty() || !beginEditorCommand()) {
            return;
        }
        villager.setSkin(selected.get());
        sendCommandLocked("skin");
    }

    private void cycleSkin(int offset) {
        List<String> skins = getBodySkinIdsForCurrentGender();
        Optional<String> selected = SkinSelection.cycleValue(skins, villager.getSkin(), offset);
        if (selected.isEmpty() || !beginEditorCommand()) {
            return;
        }
        villager.setSkin(selected.get());
        sendCommandLocked("skin");
    }

    private void refreshAppearanceForCurrentGender() {
        SkinSelection.pickWeightedId(getBodySkinChoices()).ifPresent(villager::setSkin);
        SkinSelection.pickWeightedId(getRandomClothingChoices()).ifPresent(villager::setClothes);
    }

    private void randomLayeredHair() {
        if (ClientAppearanceCatalog.layeredHair().isEmpty() || !beginEditorCommand()) {
            return;
        }
        villager.setHair("");
        for (LayeredHair.Category category : LayeredHair.Category.values()) {
            villager.setLayeredHair(category, pickRandomLayeredHair(category));
        }
        sendCommandLocked("layered_hair");
    }

    private String pickRandomLayeredHair(LayeredHair.Category category) {
        return SkinSelection.pickLayeredHair(getLayeredHairChoices(category), category).orElse("");
    }

    private Component getHairStyleText() {
        List<String> styles = getIdsForCurrentGender(ClientAppearanceCatalog.hairStyles().values());
        return getSelectionIndexText("gui.villager_editor.hair_index", styles, findCurrentHairStyle(styles).orElse(""));
    }

    private Optional<String> findCurrentHairStyle(List<String> styleIds) {
        String currentStyleId = villager.getHairStyleId();
        if (!MCA.isBlankString(currentStyleId) && styleIds.contains(currentStyleId)) {
            return Optional.of(currentStyleId);
        }
        Map<String, HairStyle> hairStyles = ClientAppearanceCatalog.hairStyles();
        for (String styleId : styleIds) {
            HairStyle style = hairStyles.get(styleId);
            if (style != null && styleMatchesCurrentHair(style)) {
                return Optional.of(styleId);
            }
        }
        return Optional.empty();
    }

    private boolean styleMatchesCurrentHair(HairStyle style) {
        for (LayeredHair.Category category : LayeredHair.Category.values()) {
            if (!Objects.equals(style.layer(category), getCurrentLayeredHair(category))) {
                return false;
            }
        }
        return true;
    }

    private String getCurrentLayeredHair(LayeredHair.Category category) {
        return villager.getLayeredHair(category);
    }

    private Component getSelectionIndexText(String key, List<String> values, String selected) {
        int index = values.indexOf(selected);
        int displayTotal = values.size();
        int displayIndex = values.isEmpty() ? 0 : index < 0 ? 1 : index + 1;
        return Component.translatable(key, displayIndex, displayTotal);
    }

    private Component getSkinIndexText() {
        List<String> skins = getBodySkinIdsForCurrentGender();
        return getSelectionIndexText("gui.villager_editor.skin_index", skins, villager.getSkin());
    }

    private List<String> getBodySkinIdsForCurrentGender() {
        return getIdsForCurrentGender(ClientAppearanceCatalog.bodySkins().values());
    }

    private List<String> getIdsForCurrentGender(Collection<? extends SkinListEntry> entries) {
        return SkinSelection.sortedIds(entries, villager.getGenetics().getGender());
    }

    private boolean matchesCurrentGender(SkinListEntry entry) {
        return SkinSelection.matchesGender(entry, villager.getGenetics().getGender());
    }

    private List<String> getLayeredHairIdsForCurrentGender(LayeredHair.Category category) {
        Gender gender = villager.getGenetics().getGender();
        List<String> layers = ClientAppearanceCatalog.layeredHair().values().stream()
                .filter(hair -> hair.getCategory() == category)
                .filter(hair -> SkinSelection.matchesGender(hair, gender))
                .map(SkinListEntry::getIdentifier)
                .distinct()
                .sorted(SkinListEntry::compareIdentifiers)
                .toList();
        if (category.isRequired()) {
            return layers;
        }

        List<String> optionalLayers = new ArrayList<>(layers.size() + 1);
        optionalLayers.add("");
        optionalLayers.addAll(layers);
        return optionalLayers;
    }

    private void cycleLayeredHair(LayeredHair.Category category, int offset) {
        if (ClientAppearanceCatalog.layeredHair().isEmpty()) {
            return;
        }
        List<String> layers = getLayeredHairIdsForCurrentGender(category);
        if (layers.isEmpty()) {
            return;
        }

        int index = layers.indexOf(villager.getLayeredHair(category));
        int next = index < 0 ? (offset < 0 ? layers.size() - 1 : 0) : Math.floorMod(index + offset, layers.size());
        villager.setHair("");
        villager.setLayeredHair(category, layers.get(next));
        eventCallback("hair_" + category.getId());
        setPage(page);
    }

    private Component getLayeredHairText(LayeredHair.Category category) {
        String selected = villager.getLayeredHair(category);
        Component layerName = getLayerDisplayName(category);
        if (MCA.isBlankString(selected)) {
            return Component.translatable("gui.villager_editor.hair_layer_value", layerName, Component.translatable("gui.villager_editor.none"));
        }
        List<String> displayLayers = getLayeredHairIdsForCurrentGender(category).stream()
                .filter(layer -> !MCA.isBlankString(layer))
                .toList();
        int index = displayLayers.indexOf(selected);
        int displayIndex = index < 0 ? 1 : index + 1;
        return Component.translatable("gui.villager_editor.hair_layer_index", layerName, displayIndex, Math.max(1, displayLayers.size()));
    }

    private Component getLayerDisplayName(LayeredHair.Category category) {
        return Component.translatable("gui.villager_editor.hair_layer_display." + category.getId());
    }

    private Traits.Trait[] getValidTraits() {
        return Traits.all().stream().filter(e -> {
            if (villagerUUID.equals(playerUUID)) {
                return (Config.getInstance().bypassTraitRestrictions || e.isUsableOnPlayer()) && e.isEnabled();
            }
            return e.isEnabled();
        }).toList().toArray(Traits.Trait[]::new);
    }

    private void updateClothingPageWidget() {
        if (pageButtonWidget != null) {
            Component counter = Component.literal((clothingPage + 1) + " / " + clothingPageCount);
            pageButtonWidget.setMessage(isAppearanceGallery()
                    ? Component.translatable("gui.villager_editor.page", counter) : counter);
        }
        if (previousSelectionPageButton != null) {
            previousSelectionPageButton.active = clothingPage > 0;
        }
        if (nextSelectionPageButton != null) {
            nextSelectionPageButton.active = clothingPage + 1 < clothingPageCount;
        }
    }

    private void filter() {
        galleryViewAnchor = -1;
        if (Objects.equals(page, "eyes_catalog")) {
            filteredEyes = ClientAppearanceCatalog.eyeIdsForEditor(filterGender).stream()
                    .filter(id -> MCA.isBlankString(searchString) || id.toString().contains(searchString))
                    .toList();
        } else if (Objects.equals(page, "clothing")) {
            filteredClothing = filter(ClientAppearanceCatalog.clothing());
        } else if (Objects.equals(page, "hair")) {
            filteredHairStyles = filter(ClientAppearanceCatalog.hairStyles());
        } else if (Objects.equals(page, "skin")) {
            filteredBodySkins = filter(ClientAppearanceCatalog.bodySkins());
        } else if (isLayeredHairPage()) {
            LayeredHair.Category category = getLayeredHairCategory();
            filteredLayeredHair = filter(ClientAppearanceCatalog.layeredHair().entrySet().stream()
                    .filter(entry -> entry.getValue().getCategory() == category)
                    .collect(HashMap::new, (map, entry) -> map.put(entry.getKey(), entry.getValue()), HashMap::putAll));
        } else {
            return;
        }

        clothingPageCount = Math.max(1, (int)Math.ceil(getFilteredSelectionSize() / (float)getSelectionItemsPerPage()));
        clothingPage = Math.max(0, Math.min(clothingPage, clothingPageCount - 1));
        updateClothingPageWidget();
    }

    private <T extends SkinListEntry> List<String> filter(Map<String, T> map) {
        return map.entrySet().stream()
                .filter(v -> SkinSelection.matchesEditorGender(v.getValue().getGender(), filterGender))
                .filter(v -> {
                    if (v.getValue() instanceof Clothing c) {
                        return !c.exclude;
                    } else {
                        return true;
                    }
                })
                .filter(v -> MCA.isBlankString(searchString) || v.getKey().contains(searchString))
                .map(v -> v.getValue().getIdentifier())
                .distinct()
                .sorted(SkinListEntry::compareIdentifiers)
                .toList();
    }

    private void addSelectionGenderFilterWidgets(int y) {
        List<VillagerEditorGalleryPolicy.FilterOption<Gender>> options = VillagerEditorGalleryPolicy.filterOptions(
                SELECTION_GENDER_FILTERS,
                this::hasSelectionGender,
                Gender.UNASSIGNED
        );
        List<Gender> filters = options.stream()
                .map(VillagerEditorGalleryPolicy.FilterOption::value)
                .toList();

        boolean selectedFilterAvailable = options.stream()
                .anyMatch(option -> option.value() == filterGender && option.available());
        if (!selectedFilterAvailable) {
            filterGender = Gender.UNASSIGNED;
        }

        boolean spaciousGallery = isAppearanceGallery();
        int gap = spaciousGallery ? 4 : 0;
        int regionLeft = spaciousGallery ? 12 : 4;
        int regionWidth = spaciousGallery ? width - 24 : Math.max(filters.size(), width / 2 - 64 - regionLeft);
        int buttonWidth = Math.min(spaciousGallery ? 58 : SELECTION_GENDER_BUTTON_WIDTH,
                (regionWidth - gap * (filters.size() - 1)) / filters.size());
        int rowWidth = buttonWidth * filters.size() + gap * (filters.size() - 1);
        int x = spaciousGallery ? (width - rowWidth) / 2 : regionLeft + (regionWidth - rowWidth) / 2;
        selectionGenderWidgets.clear();
        for (int i = 0; i < options.size(); i++) {
            VillagerEditorGalleryPolicy.FilterOption<Gender> option = options.get(i);
            Gender gender = option.value();
            Component label = gender == Gender.UNASSIGNED
                    ? Component.translatable("gui.villager_editor.all")
                    : Gender.getText(gender);
            ButtonWidget widget = addRenderableWidget(new ButtonWidget(
                    x + (buttonWidth + gap) * i,
                    y,
                    buttonWidth,
                    20,
                    label,
                    b -> setSelectionGenderFilter(gender)
            ));
            widget.active = option.available() && filterGender != gender;
            selectionGenderWidgets.put(gender, widget);
        }
    }

    private boolean hasSelectionGender(Gender gender) {
        if (page.equals("eyes_catalog")) {
            return !ClientAppearanceCatalog.eyeIdsForEditor(gender).isEmpty();
        }
        if (page.equals("clothing")) {
            return ClientAppearanceCatalog.clothing().values().stream()
                    .filter(entry -> !entry.exclude)
                    .anyMatch(entry -> SkinSelection.matchesEditorGender(entry.getGender(), gender));
        }
        if (page.equals("hair")) {
            return hasSelectionGender(ClientAppearanceCatalog.hairStyles().values(), gender);
        }
        if (page.equals("skin")) {
            return hasSelectionGender(ClientAppearanceCatalog.bodySkins().values(), gender);
        }
        if (isLayeredHairPage()) {
            LayeredHair.Category category = getLayeredHairCategory();
            return ClientAppearanceCatalog.layeredHair().values().stream()
                    .filter(entry -> entry.getCategory() == category)
                    .anyMatch(entry -> SkinSelection.matchesEditorGender(entry.getGender(), gender));
        }
        return false;
    }

    private static boolean hasSelectionGender(Collection<? extends SkinListEntry> entries, Gender gender) {
        return entries.stream().anyMatch(entry -> SkinSelection.matchesEditorGender(entry.getGender(), gender));
    }

    private void setSelectionGenderFilter(Gender gender) {
        filterGender = gender;
        clothingPage = 0;
        filter();
        updateSelectionGenderFilterWidgets();
    }

    private void updateSelectionGenderFilterWidgets() {
        selectionGenderWidgets.forEach((gender, widget) ->
                widget.active = filterGender != gender && (gender == Gender.UNASSIGNED || hasSelectionGender(gender)));
    }

    protected String[] getPages() {
        if (villagerUUID.equals(playerUUID)) {
            return new String[]{"general", "body", "traits"};
        } else {
            return new String[]{"general", "body", "personality", "traits", "debug"};
        }
    }

    private boolean isSelectionPage() {
        return page.equals("clothing") || page.equals("hair") || page.equals("skin") || page.equals("eyes_catalog") || isLayeredHairPage();
    }

    private int getFilteredSelectionSize() {
        return switch (page) {
            case "clothing" -> filteredClothing.size();
            case "hair" -> filteredHairStyles.size();
            case "skin" -> filteredBodySkins.size();
            case "eyes_catalog" -> filteredEyes.size();
            default -> filteredLayeredHair.size();
        };
    }

    private String getFilteredSelectionIdentifier(int index) {
        return switch (page) {
            case "clothing" -> filteredClothing.get(index);
            case "hair" -> filteredHairStyles.get(index);
            case "skin" -> filteredBodySkins.get(index);
            case "eyes_catalog" -> filteredEyes.get(index).toString();
            default -> filteredLayeredHair.get(index);
        };
    }

    private int getSelectionItemsPerPage() {
        return isLayeredHairPage()
                ? LAYERED_HAIR_PER_PAGE
                : isAppearanceGallery() ? getGalleryLayout().itemsPerPage() : CLOTHES_PER_PAGE;
    }

    private VillagerEditorGalleryPolicy.GalleryLayout getGalleryLayout() {
        return VillagerEditorGalleryPolicy.layout(width, height, galleryView, getFilteredSelectionSize());
    }

    private String getSelectedGalleryId() {
        return switch (page) {
            case "clothing" -> Objects.toString(villager.getClothes(), "");
            case "hair" -> findCurrentHairStyle(filteredHairStyles).orElse("");
            case "skin" -> Objects.toString(villager.getSkin(), "");
            case "eyes_catalog" -> Objects.toString(villager.getEyeTexture(), "");
            default -> "";
        };
    }

    private boolean isAppearanceGallery() {
        return VillagerEditorGalleryPolicy.usesUnifiedGallery(page);
    }

    protected boolean isLayeredHairPage() {
        return page.startsWith("hair_") && LayeredHair.Category.byNameOrNull(page.substring("hair_".length())) != null;
    }

    private LayeredHair.Category getLayeredHairCategory() {
        return LayeredHair.Category.byName(page.substring("hair_".length()));
    }

    protected void drawName(int x, int y) {
        drawName(x, y, name -> {
            this.updateName(name);
            if (doneWidget != null) {
                doneWidget.active = !MCA.isBlankString(name);
            }
        });
    }

    protected void drawName(int x, int y, Consumer<String> onChanged) {
        villagerNameField = addRenderableWidget(new EditBox(this.font, x, y, DATA_WIDTH / 3 * 2, 18, Component.translatable("structure_block.structure_name")));
        villagerNameField.setMaxLength(32);
        villagerNameField.setValue(getName().getString());
        villagerNameField.setResponder(onChanged);
        addRenderableWidget(new ButtonWidget(x + DATA_WIDTH / 3 * 2 + 1, y - 1, DATA_WIDTH / 3 - 2, 20, Component.translatable("gui.button.random"), b ->
                Network.sendToServer(new VillagerNameRequest(villager.getGenetics().getGender()))
        ));
    }

    public Component getName() {
        Component name = villager.getCustomName();
        if (name != null && !MCA.isBlankString(name.getString())) {
            return name;
        }
        if (villagerUUID.equals(playerUUID)) {
            return minecraft.player == null ? Component.empty() : minecraft.player.getName();
        }
        String familyTreeName = villagerData == null ? "" : villagerData.getString("FamilyTreeName").orElse("");
        return Component.literal(familyTreeName);
    }

    public void updateName(String name) {
        if (!MCA.isBlankString(name)) {
            Component newName = Component.literal(name);
            if (villagerUUID.equals(playerUUID) && minecraft.player != null && minecraft.player.getName().getString().equals(name)) {
                // The account name does not need a separate MCA custom name.
                newName = null;
            }
            villager.setCustomName(newName);
            villagerVisualization.setCustomName(newName);
        }
    }

    protected CompoundTag createNamePatch() {
        Component name = villager.getCustomName();
        Component previous = villagerData == null ? null : VillagerLike.parseCustomName(villager.registryAccess(), villagerData).orElse(null);
        CompoundTag patch = new CompoundTag();
        if (!Objects.equals(previous, name)) {
            if (name == null) {
                patch.putString("CustomName", "");
            } else {
                ComponentSerialization.CODEC.encodeStart(villager.registryAccess().createSerializationContext(NbtOps.INSTANCE), name)
                        .result().ifPresent(tag -> patch.put("CustomName", tag));
            }
        }
        return patch;
    }

    void drawGender(int x, int y) {
        genderButtonFemale = new ButtonWidget(x, y, DATA_WIDTH / 2, 20, Component.translatable("gui.villager_editor.feminine"), sender -> {
            updateGender(Gender.FEMALE);
            genderButtonFemale.active = false;
            genderButtonMale.active = true;
        });
        addRenderableWidget(genderButtonFemale);

        genderButtonMale = new ButtonWidget(x + DATA_WIDTH / 2, y, DATA_WIDTH / 2, 20, Component.translatable("gui.villager_editor.masculine"), sender -> {
            updateGender(Gender.MALE);
            genderButtonFemale.active = true;
            genderButtonMale.active = false;
        });
        addRenderableWidget(genderButtonMale);

        genderButtonFemale.active = villager.getGenetics().getGender() != Gender.FEMALE;
        genderButtonMale.active = villager.getGenetics().getGender() != Gender.MALE;
    }

    private void updateGender(Gender gender) {
        if (!beginEditorCommand()) {
            return;
        }
        villager.getGenetics().setGender(gender);
        refreshAppearanceForCurrentGender();
        sendCommandLocked("gender");
    }

    void addModelSelectionWidgets(int x, int y) {
        if (allowPlayerModel && allowVillagerModel) {
            VillagerLike.PlayerModel selectedModel = getSelectedPlayerModel();
            villagerSkinWidget = addRenderableWidget(new TooltipButtonWidget(x, y, DATA_WIDTH / 3, 20, "gui.villager_editor.villager_skin", b -> {
                getOrCreateMcaData(villagerData).putInt("PlayerModel", VillagerLike.PlayerModel.VILLAGER.ordinal());
                syncVillagerData();
                playerSkinWidget.active = true;
                villagerSkinWidget.active = false;
                vanillaSkinWidget.active = true;
            }));
            villagerSkinWidget.active = selectedModel != VillagerLike.PlayerModel.VILLAGER;

            playerSkinWidget = addRenderableWidget(new TooltipButtonWidget(x + DATA_WIDTH / 3, y, DATA_WIDTH / 3, 20, "gui.villager_editor.player_skin", b -> {
                getOrCreateMcaData(villagerData).putInt("PlayerModel", VillagerLike.PlayerModel.PLAYER.ordinal());
                syncVillagerData();
                playerSkinWidget.active = false;
                villagerSkinWidget.active = true;
                vanillaSkinWidget.active = true;
            }));
            playerSkinWidget.active = selectedModel != VillagerLike.PlayerModel.PLAYER;

            vanillaSkinWidget = addRenderableWidget(new TooltipButtonWidget(x + DATA_WIDTH / 3 * 2, y, DATA_WIDTH / 3, 20, "gui.villager_editor.vanilla_skin", b -> {
                getOrCreateMcaData(villagerData).putInt("PlayerModel", VillagerLike.PlayerModel.VANILLA.ordinal());
                syncVillagerData();
                villagerSkinWidget.active = true;
                playerSkinWidget.active = true;
                vanillaSkinWidget.active = false;
            }));
            vanillaSkinWidget.active = selectedModel != VillagerLike.PlayerModel.VANILLA;
        } else {
            addRenderableWidget(new TooltipButtonWidget(x, y, DATA_WIDTH, 20, "gui.villager_editor.model_blacklist_hint", b -> {
            })).active = false;
        }
    }

    protected void addSlimToggle(int x, int y) {
        slimButtonWide = new ButtonWidget(x, y, DATA_WIDTH / 2, 20, Component.translatable("gui.villager_editor.wide"), sender -> {
            villager.setSlim(false);
            sendCommandLocked("sync");
            slimButtonWide.active = false;
            slimButtonSlim.active = true;
        });
        addRenderableWidget(slimButtonWide);

        slimButtonSlim = new ButtonWidget(x + DATA_WIDTH / 2, y, DATA_WIDTH / 2, 20, Component.translatable("gui.villager_editor.slim"), sender -> {
            villager.setSlim(true);
            sendCommandLocked("sync");
            slimButtonWide.active = true;
            slimButtonSlim.active = false;
        });
        addRenderableWidget(slimButtonSlim);

        slimButtonWide.active = villager.isSlim();
        slimButtonSlim.active = !villager.isSlim();
    }

    private boolean beginEditorCommand() {
        return true;
    }

    private void syncVisualizationFromEditor(CompoundTag commandData) {
        refreshPreview(commandData);
    }

    private void sendCommandLocked(String command) {
        sendCommandLocked(command, new CompoundTag());
    }

    private void sendCommandLocked(String command, CompoundTag nbt) {
        CompoundTag commandData = createEditorData();
        commandData.merge(nbt);

        commandsInFlightCount++;

        syncVisualizationFromEditor(commandData);

        CompoundTag patch = VillagerEditorSyncRequest.createEditorPatch(commandData);
        Network.sendToServer(new VillagerEditorSyncRequest(command, villagerUUID, patch));
    }

    private void setTraitPage(int i) {
        Traits.Trait[] traits = getValidTraits();
        int maxPage = Math.max(0, (int) Math.ceil((double) traits.length / TRAITS_PER_PAGE) - 1);
        traitPage = Math.clamp(i, 0, maxPage);
        setPage("traits");
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (nameField != null) {
            double mx = event.x();
            double my = event.y();
            boolean overEditBox = mx >= nameField.getX() && mx < nameField.getX() + nameField.getWidth()
                                  && my >= nameField.getY() && my < nameField.getY() + nameField.getHeight();
            if (!overEditBox) {
                nameField.setFocused(false);
                if (getFocused() == nameField) {
                    setFocused(null);
                }
            }
        }
        if (isAppearanceGallery()) {
            // Mounted controls receive their clicks before the portrait hit test.
            if (super.mouseClicked(event, doubleClick)) {
                return true;
            }
            if (event.button() != 0) {
                return false;
            }
            VillagerEditorGalleryPolicy.GalleryLayout layout = getGalleryLayout();
            int itemsPerPage = layout.itemsPerPage();
            int visible = Math.min(itemsPerPage,
                    Math.max(0, getFilteredSelectionSize() - clothingPage * itemsPerPage));
            int indexOnPage = VillagerEditorGalleryPolicy.hitIndex(layout, width, visible, event.x(), event.y());
            if (indexOnPage < 0) {
                return false;
            }
            int index = clothingPage * itemsPerPage + indexOnPage;
            switch (page) {
                case "clothing" -> {
                    villager.setClothes(filteredClothing.get(index));
                    markClothingSelected();
                    setPage("clothing_style");
                    eventCallback("clothing");
                }
                case "hair" -> {
                    applyHairStyle(villager, filteredHairStyles.get(index));
                    setPage("hair_style");
                    eventCallback("hair");
                }
                case "skin" -> {
                    villager.setSkin(filteredBodySkins.get(index));
                    setPage("body");
                    eventCallback("skin");
                }
                case "eyes_catalog" -> {
                    villager.setEyeTexture(filteredEyes.get(index));
                    setPage("eyes");
                }
                default -> throw new IllegalStateException("Unexpected gallery page: " + page);
            }
            return true;

        }
        if (isLayeredHairPage() && (hoveredClothingId >= 0 && filteredLayeredHair.size() > hoveredClothingId)) {
            String selectedLayerPage = page;
            LayeredHair.Category category = getLayeredHairCategory();
            String selectedLayer = filteredLayeredHair.get(hoveredClothingId);
            villager.setHair("");
            villager.setLayeredHair(category, selectedLayer);
            villagerVisualization.setHair("");
            villagerVisualization.setLayeredHair(category, selectedLayer);
            setPage("hair_advanced");
            eventCallback(selectedLayerPage);
            return true;

        }

        if (event.button() == 0 && isMouseOverMainPreview(event.x(), event.y())) {
            draggingPreview = true;
        }

        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0) {
            draggingPreview = false;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (acceptsPreviewRotationInput()) {
            if (event.key() == GLFW.GLFW_KEY_A || event.key() == GLFW.GLFW_KEY_LEFT) {
                rotatePreviewLeft = true;
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_D || event.key() == GLFW.GLFW_KEY_RIGHT) {
                rotatePreviewRight = true;
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_R) {
                double mouseX = minecraft.mouseHandler.xpos() * width / minecraft.getWindow().getScreenWidth();
                double mouseY = minecraft.mouseHandler.ypos() * height / minecraft.getWindow().getScreenHeight();
                if (isMouseOverPreview(mouseX, mouseY)) {
                    if (!isAppearanceGallery()) {
                        zoomPreview(1.0F - previewZoom);
                    }
                    previewRotation = 0.0F;
                    return true;
                }
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_A || event.key() == GLFW.GLFW_KEY_LEFT) {
            rotatePreviewLeft = false;
        } else if (event.key() == GLFW.GLFW_KEY_D || event.key() == GLFW.GLFW_KEY_RIGHT) {
            rotatePreviewRight = false;
        }
        return super.keyReleased(event);
    }

    @Override
    public void tick() {
        super.tick();
        villager.tickCount++;
        villagerVisualization.tickCount++;
    }

    private boolean acceptsPreviewRotationInput() {
        return !page.equals("loading") && !(getFocused() instanceof EditBox);
    }

    void rotatePreview(float degrees) {
        previewRotation = (previewRotation + degrees) % 360.0F;
    }

    void zoomPreview(float amount) {
        previewZoom = Mth.clamp(previewZoom + amount, MIN_PREVIEW_ZOOM, MAX_PREVIEW_ZOOM);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (isMouseOverMainPreview(mouseX, mouseY)) {
            zoomPreview((float) scrollY * 0.1F);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (event.button() == 0 && draggingPreview) {
            rotatePreview((float) -deltaX);
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    private boolean isMouseOverPreview(double mouseX, double mouseY) {
        if (isAppearanceGallery()) {
            return getGalleryLayout().containsY(mouseY);
        }
        if (isSelectionPage()) {
            return mouseY >= height / 2.0 - 90 && mouseY <= height / 2.0 + 75;
        }

        int x = width / 2 - DATA_WIDTH;
        int y = height / 2 - 8;
        return mouseX >= x && mouseX <= x + DATA_WIDTH && mouseY >= y - 57 && mouseY <= y + 88;
    }

    private boolean isMouseOverMainPreview(double mouseX, double mouseY) {
        if (isSelectionPage()) {
            return false;
        }
        return isMouseOverPreview(mouseX, mouseY);
    }

    protected void eventCallback(String event) {
        // nop
    }

    protected boolean shouldUsePlayerModel() {
        return getSelectedPlayerModel() != VillagerLike.PlayerModel.VILLAGER && page.equals("general");
    }

    protected boolean shouldPrintPlayerHint() {
        return true;
    }

    public boolean isPlayerPreview(Player player) {
        return player == playerPreview;
    }

    public boolean hasVillagerData() {
        return villagerData != null;
    }

    public VillagerLike.PlayerModel getSelectedPlayerModel() {
        int id = villagerData == null
                ? VillagerLike.PlayerModel.VILLAGER.ordinal()
                : getMcaData(villagerData).getInt("PlayerModel").orElse(VillagerLike.PlayerModel.VILLAGER.ordinal());
        return VillagerLike.PlayerModel.byId(id);
    }

    private void setGalleryView(VillagerEditorGalleryPolicy.View view) {
        int oldCapacity = getSelectionItemsPerPage();
        int count = getFilteredSelectionSize();
        if (galleryViewAnchor < 0) {
            int first = clothingPage * oldCapacity;
            galleryViewAnchor = first;
            String selected = getSelectedGalleryId();
            for (int i = first; i < Math.min(count, first + oldCapacity); i++) {
                if (selected.equals(getFilteredSelectionIdentifier(i))) {
                    galleryViewAnchor = i;
                    break;
                }
            }
        }
        galleryView = view;
        int capacity = getSelectionItemsPerPage();
        clothingPageCount = Math.max(1, (int)Math.ceil(count / (float)capacity));
        clothingPage = Math.min(clothingPageCount - 1, galleryViewAnchor / capacity);
        updateClothingPageWidget();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        super.extractRenderState(context, mouseX, mouseY, delta);

        long currentTime = System.currentTimeMillis();
        if (lastFrameTime == -1L) {
            lastFrameTime = currentTime;
        }
        float frameTime = Math.clamp((currentTime - lastFrameTime) / 1000.0F, 0.0F, 0.1F);
        lastFrameTime = currentTime;
        if (rotatePreviewLeft) {
            rotatePreview(120.0F * frameTime);
        }
        if (rotatePreviewRight) {
            rotatePreview(-120.0F * frameTime);
        }

        if (shouldDrawEntity()) {
            int x = width / 2 - DATA_WIDTH;
            int y = height / 2 - 8;
            if (page.equals("presets") && hasVisualChange) {
                // Left: Original (centered under Presets button)
                extractEntityPreview(context, x + 8, y - 57, x + 88, y + 88, 40, 0, mouseX, mouseY, delta, villager);
                // Right: Preset (centered under Export Skin button)
                extractEntityPreview(context, x + 88, y - 57, x + 168, y + 88, 40, 0, mouseX, mouseY, delta, villagerVisualization);

                // Draw labels above the preview models
                final Matrix3x2fStack matrices = context.pose();
                matrices.pushMatrix();
                matrices.translate(x + 47.5F, y - 37);
                matrices.scale(0.75f, 0.75f);
                context.centeredText(font, Component.translatable("gui.mca.presets.original"), 0, 0, 0xAAFFFFFF);
                matrices.popMatrix();

                matrices.pushMatrix();
                matrices.translate(x + 127.5F, y - 37);
                matrices.scale(0.75f, 0.75f);
                context.centeredText(font, Component.translatable("gui.mca.presets.preview"), 0, 0, 0xAAFFFFFF);
                matrices.popMatrix();
            } else {
                extractEntityPreview(context, x, y - 57, x + DATA_WIDTH, y + 95, 55, 0, mouseX, mouseY, delta, getMainPreviewEntity());

                // hint for confused people
                if (shouldPrintPlayerHint() && villagerUUID.equals(playerUUID) && getSelectedPlayerModel() != VillagerLike.PlayerModel.VILLAGER) {
                    final Matrix3x2fStack matrices = context.pose();
                    matrices.pushMatrix();
                    matrices.translate(width / 2.0F, height / 2.0F - 117);
                    matrices.scale(0.5f, 0.5f);
                    context.centeredText(font, Component.translatable("gui.villager_editor.model_hint"), 0, 0, 0xAAFFFFFF);
                    matrices.popMatrix();
                }
            }
        }

        if (isSelectionPage()) {
            renderSelectionGallery(context, mouseX, mouseY);
        }

        if (page.equals("presets")) {
            int startIdx = currentPage * PRESETS_PER_PAGE;
            int count = Math.min(PRESETS_PER_PAGE, presetNames.size() - startIdx);
            int startY = height / 2 - 100;

            int rightX = width / 2;
            int paginationY = startY + 22 + count * 20 + 6;
            context.centeredText(font, Component.literal((currentPage + 1) + " / " + (maxPage + 1)), rightX + DATA_WIDTH / 2, paginationY, 0xFFAAAAAA);
        }
    }

    private void renderSelectionGallery(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        hoveredClothingId = -1;
        boolean spaciousGallery = isAppearanceGallery();
        VillagerEditorGalleryPolicy.GalleryLayout galleryLayout = spaciousGallery
                ? getGalleryLayout()
                : null;
        int itemsPerPage = spaciousGallery ? galleryLayout.itemsPerPage() : getSelectionItemsPerPage();
        int totalOnPage = Math.min(itemsPerPage, Math.max(0, getFilteredSelectionSize() - clothingPage * itemsPerPage));
        if (totalOnPage == 0) {
            context.centeredText(font, Component.translatable("gui.villager_editor.none"), width / 2, height / 2, 0xFFAAAAAA);
            return;
        }

        LayeredHair.Category layer = isLayeredHairPage() ? getLayeredHairCategory() : null;
        boolean layeredHairSelection = layer != null;
        int hoveredOnPage = spaciousGallery
                ? VillagerEditorGalleryPolicy.hitIndex(galleryLayout, width, totalOnPage, mouseX, mouseY)
                : -1;
        int row0Count = Math.min(totalOnPage, spaciousGallery ? galleryLayout.columns() : layeredHairSelection ? LAYERED_HAIR_PER_PAGE : CLOTHES_H);
        int row1Count = Math.max(0, totalOnPage - row0Count);
        String selectedGalleryId = getSelectedGalleryId();

        List<Runnable> selectionIndicators = new ArrayList<>(2);
        if (spaciousGallery) {
            context.enableScissor(0, galleryLayout.galleryTop(), width, galleryLayout.galleryBottom());
        }
        try {
            for (int i = 0; i < totalOnPage; i++) {
                int index = clothingPage * itemsPerPage + i;
                int row = i < row0Count ? 0 : 1;
                int column = row == 0 ? i : i - row0Count;
                int countInRow = row == 0 ? row0Count : row1Count;
                String appearanceId = getFilteredSelectionIdentifier(index);

                switch (page) {
                    case "clothing" -> villagerVisualization.setClothes(appearanceId);
                    case "hair" -> applyHairStyle(villagerVisualization, appearanceId);
                    case "skin" -> villagerVisualization.setSkin(appearanceId);
                    case "eyes_catalog" -> villagerVisualization.setEyeTexture(filteredEyes.get(index));
                    default -> {
                        villagerVisualization.setHair("");
                        villagerVisualization.setLayeredHair(layer, appearanceId);
                    }
                }

                int x0, y0, x1, y1, cx;
                if (spaciousGallery) {
                    VillagerEditorGalleryPolicy.SlotBounds slot =
                            VillagerEditorGalleryPolicy.slotBounds(galleryLayout, width, i, totalOnPage);
                    x0 = slot.left();
                    y0 = slot.top();
                    x1 = slot.right();
                    y1 = slot.bottom();
                    cx = (x0 + x1) / 2;
                } else {
                    int spacing = layeredHairSelection ? 56 : 40;
                    double stagger = 0.5 * (row % 2);
                    cx = width / 2 + (int) ((column - countInRow / 2.0 + 0.5 - stagger) * spacing);
                    int cy = layeredHairSelection ? height / 2 + 8
                            : height / 2 + (int) ((row - CLOTHES_V / 2.0 + 0.5) * 65) + 10;
                    int rx = layeredHairSelection ? 25 : 20;
                    int ry0 = layeredHairSelection ? 60 : 35;
                    int ry1 = layeredHairSelection ? 60 : 45;
                    x0 = cx - rx;
                    y0 = cy - ry0;
                    x1 = cx + rx;
                    y1 = cy + ry1;
                }

                int hoverYMax = spaciousGallery || layeredHairSelection ? y1 : y1 - 5;
                if (spaciousGallery ? hoveredOnPage == i
                        : mouseX >= x0 && mouseX <= x1 && mouseY >= y0 && mouseY <= hoverYMax) {
                    hoveredClothingId = index;
                }

                boolean hovered = hoveredClothingId == index;
                boolean selected = spaciousGallery && selectedGalleryId.equals(appearanceId);
                int previewPadding = spaciousGallery ? 0 : hovered ? 5 : 0;
                float rotationOffset = layer == LayeredHair.Category.BACK ? 180.0F : 0.0F;
                int previewSize = (layeredHairSelection ? 40 : 30) + (hovered ? 5 : 0);
                int markerY = extractEntityPreview(
                        context,
                        x0 - previewPadding,
                        y0 - previewPadding,
                        x1 + previewPadding,
                        y1 + previewPadding,
                        previewSize,
                        0.0F,
                        mouseX,
                        mouseY,
                        villagerVisualization,
                        rotationOffset,
                        galleryLayout
                );
                if (spaciousGallery && (selected || hovered)) {
                    int halfWidth = Math.min(12, Math.max(1, (x1 - x0) / 3));
                    selectionIndicators.add(() -> context.fill(cx - halfWidth, markerY, cx + halfWidth, markerY + 2,
                            selected ? 0xFFFFD35A : 0xFFBFBFBF));
                }
            }
            if (spaciousGallery) {
                selectionIndicators.forEach(Runnable::run);
            }
        } finally {
            if (spaciousGallery) {
                context.disableScissor();
            }
            restoreGalleryAppearance(layer);
        }
    }

    private void restoreGalleryAppearance(LayeredHair.Category layer) {
        switch (page) {
            case "clothing" -> villagerVisualization.setClothes(villager.getClothes());
            case "skin" -> villagerVisualization.setSkin(villager.getSkin());
            case "eyes_catalog" -> villagerVisualization.setEyeTexture(villager.getEyeTexture());
            default -> {
                villagerVisualization.setTrackedValue(VillagerLike.HAIR_STYLE, villager.getTrackedValue(VillagerLike.HAIR_STYLE));
                villagerVisualization.setTrackedValue(VillagerLike.HAIR, villager.getHair());
                if (layer != null) {
                    villagerVisualization.setLayeredHair(layer, villager.getLayeredHair(layer));
                } else {
                    for (LayeredHair.Category category : LayeredHair.Category.values()) {
                        villagerVisualization.setLayeredHair(category, villager.getLayeredHair(category));
                    }
                }
            }
        }
    }

    protected boolean shouldDrawEntity() {
        return !page.equals("loading") && !isSelectionPage();
    }

    protected boolean shouldShowPageSelection() {
        return !isSelectionPage();
    }

    private boolean isMainPageSelected(String mainPage) {
        return mainPage.equals(page)
               || (mainPage.equals("body") && List.of(
                       "clothing_style",
                       "hair_style",
                       "head",
                       "eyes",
                       "eyes_catalog",
                       "hair_advanced",
                       "skin",
                       "clothing",
                       "hair",
                       "hair_base",
                       "hair_bangs",
                       "hair_back",
                       "hair_front",
                       "hair_extra"
               ).contains(page));
    }

    public void setVillagerName(String name) {
        villagerNameField.setValue(name);
        updateName(name);
    }

    public void setVillagerData(CompoundTag villagerData) {
        if (commandsInFlightCount > 0) {
            commandsInFlightCount--;
        }

        this.villagerData = villagerData;
        if (commandsInFlightCount == 0) {
            villager.setCustomName(null);
            villager.syncFromEditor(villagerData);
            villagerVisualization.setCustomName(null);
            villagerVisualization.syncFromEditor(villagerData);
        }

        int hairDye = villager.getHairDye();
        int eyeDye = villager.getEyeDye();
        int eyeLeftDye = villager.getEyeLeftDye();
        int skinDye = villager.getSkinDye();

        if (page.equals("loading")) {
            hsvColoredSkin = skinDye != 0xFF000000;
            hsvColoredHair = hairDye != 0xFF000000;
            hsvColoredEyes = eyeDye != 0xFFFFFFFF;
            hsvColoredEyesLeft = eyeLeftDye != 0xFFFFFFFF;
            editingLeftEye = false;
        }

        int initialDye = switch (page) {
            case "body" -> skinDye;
            case "eyes" -> getEditableEyeColor(editingLeftEye);
            default -> hairDye;
        };

        int currentPick = ARGB.colorFromFloat(1.0f, (float) color.red, (float) color.green, (float) color.blue);
        if (initialDye != currentPick) {
            loadDyeIntoColorSelector(initialDye);
        }

        if (commandsInFlightCount == 0) {
            villagerBreedingAge = villagerData.getIntOr("Age", 0);
            villager.setAge(villagerBreedingAge);
        }
        if (minecraft.player != null) {
            villager.setPosRaw(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ());
            villagerVisualization.setPosRaw(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ());
        }
        if (commandsInFlightCount == 0) {
            villager.refreshDimensions();
        }
        if (page.equals("loading")) {
            setPage("general");
        } else {
            setPage(page);
        }
    }

    protected void requestVillagerData() {
        Network.sendToServer(new GetVillagerRequest(villagerUUID));
    }

    public void syncVillagerData() {
        CompoundTag patch = VillagerEditorSyncRequest.createEditorPatch(createEditorData());
        Network.sendToServer(new VillagerEditorSyncRequest("sync", villagerUUID, patch));
    }

    private CompoundTag createEditorData() {
        CompoundTag nbt = saveEntityData(villager);
        if (villagerUUID.equals(playerUUID)) {
            nbt.remove("CustomName");
            nbt.merge(createNamePatch());
        }
        copyEditorFields(nbt,
                "FamilyTreeNewFatherName",
                "FamilyTreeNewMotherName",
                "FamilyTreeNewSpouseName",
                "VillagerDataFinalized"
        );
        copyEditorMcaFields(nbt, "PlayerModel");
        nbt.putInt("Age", villagerBreedingAge);
        return nbt;
    }

    void markClothingSelected() {
        villager.setClothingLocked(true);
    }

    @Override
    public void appearanceCatalogUpdated() {
        rebuildCurrentPageFromData();
    }

    private void copyEditorFields(CompoundTag target, String... keys) {
        if (villagerData == null) {
            return;
        }
        for (String key : keys) {
            if (villagerData.contains(key)) {
                target.put(key, Objects.requireNonNull(villagerData.get(key)).copy());
            }
        }
    }

    private void copyEditorMcaFields(CompoundTag target, String... keys) {
        if (villagerData == null) {
            return;
        }
        CompoundTag source = getMcaData(villagerData);
        for (String key : keys) {
            if (source.contains(key)) {
                getOrCreateMcaData(target).put(key, Objects.requireNonNull(source.get(key)).copy());
            }
        }
    }

    private CompoundTag getMcaData(CompoundTag data) {
        return NbtHelper.getCompoundOrSelf(data, VillagerEntityMCA.MCA_DATA_KEY);
    }

    private CompoundTag getOrCreateMcaData(CompoundTag data) {
        return NbtHelper.getOrCreateCompound(data, VillagerEntityMCA.MCA_DATA_KEY);
    }

    private CompoundTag saveEntityData(VillagerEntityMCA entity) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, entity.registryAccess());
        entity.save(output);
        return output.buildResult();
    }

    private void applyHairStyle(VillagerLike<?> villager, String styleId) {
        HairStyle style = ClientAppearanceCatalog.hairStyles().get(styleId);
        if (style != null) {
            villager.setHairStyle(style);
        }
    }

    void extractEntityPreview(GuiGraphicsExtractor context, int x0, int y0, int x1, int y1, int size, float offsetY, float mouseX, float mouseY, float delta, LivingEntity entity) {
        extractEntityPreview(context, x0, y0, x1, y1, size, offsetY, mouseX, mouseY, delta, entity, 0.0F);
    }

    void extractEntityPreview(GuiGraphicsExtractor context, int x0, int y0, int x1, int y1, int size, float offsetY, float mouseX, float mouseY, float delta, LivingEntity entity, float rotationOffset) {
        extractEntityPreview(context, x0, y0, x1, y1, size, offsetY, mouseX, mouseY, entity, rotationOffset, null);
    }

    private int extractEntityPreview(GuiGraphicsExtractor context, int x0, int y0, int x1, int y1, int size,
                                     float offsetY, float mouseX, float mouseY, LivingEntity entity, float rotationOffset,
                                     VillagerEditorGalleryPolicy.GalleryLayout galleryLayout) {
        // Preview entities are detached copies. stopSleeping() would also update a real bed.
        if (entity.hasPose(Pose.SLEEPING) || entity.isSleeping()) {
            entity.clearSleepingPos();
            entity.setPose(Pose.STANDING);
        }
        float centerX = (x0 + x1) / 2.0F;
        float centerY = (y0 + y1) / 2.0F;
        float xAngle = previewFollowsMouse ? (float) Math.atan((centerX - mouseX) / 40.0F) : 0.0F;
        float yAngle = previewFollowsMouse ? (float) Math.atan((centerY - mouseY) / 40.0F) : 0.0F;

        Quaternionf rotation = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf xRotation = new Quaternionf().rotateX(yAngle * 20.0F * ((float) Math.PI / 180.0F));
        rotation.mul(xRotation);

        float displayRotation = previewRotation + rotationOffset;
        float followXAngle = xAngle * (float) Math.cos(Math.toRadians(displayRotation));

        float previousBodyRot = entity.yBodyRot;
        float previousBodyRotO = entity.yBodyRotO;
        float previousYRot = entity.getYRot();
        float previousYRotO = entity.yRotO;
        float previousXRot = entity.getXRot();
        float previousXRotO = entity.xRotO;
        float previousHeadRot = entity.yHeadRot;
        float previousHeadRotO = entity.yHeadRotO;

        entity.yBodyRot = 180.0F + displayRotation + followXAngle * 20.0F;
        entity.yBodyRotO = entity.yBodyRot;
        entity.setYRot(180.0F + displayRotation + followXAngle * 40.0F);
        entity.yRotO = entity.getYRot();
        entity.setXRot(-yAngle * 20.0F);
        entity.xRotO = entity.getXRot();
        entity.yHeadRot = entity.getYRot();
        entity.yHeadRotO = entity.yHeadRot;

        EntityRenderState renderState;
        try {
            renderState = PreviewEntityAnimation.withPreviewTime(entity,
                    () -> createInventoryRenderState(entity, PreviewEntityAnimation.getActivePartialTick()));
        } finally {
            entity.yBodyRot = previousBodyRot;
            entity.yBodyRotO = previousBodyRotO;
            entity.setYRot(previousYRot);
            entity.yRotO = previousYRotO;
            entity.setXRot(previousXRot);
            entity.xRotO = previousXRotO;
            entity.yHeadRot = previousHeadRot;
            entity.yHeadRotO = previousHeadRotO;
        }

        if (renderState instanceof LivingEntityRenderState livingRenderState) {
            livingRenderState.bodyRot = 180.0F + displayRotation + followXAngle * 20.0F;
            livingRenderState.yRot = followXAngle * 20.0F;
            livingRenderState.xRot = livingRenderState.pose == Pose.FALL_FLYING ? 0.0F : -yAngle * 20.0F;
            livingRenderState.boundingBoxWidth = livingRenderState.boundingBoxWidth / livingRenderState.scale;
            livingRenderState.boundingBoxHeight = livingRenderState.boundingBoxHeight / livingRenderState.scale;
            livingRenderState.scale = 1.0F;
        }

        float scale = Math.round(size * previewZoom);
        int markerY = y1 - 3;
        // Keep the main preview feet aligned independently of the entity collision height.
        float anchorHeight = galleryLayout == null && !isSelectionPage()
                ? EntityTypes.PLAYER.getDimensions().height() : renderState.boundingBoxHeight;
        Vector3f translation = new Vector3f(0.0F, anchorHeight / 2.0F + offsetY, 0.0F);
        if (galleryLayout != null) {
            float modelHeight = Math.max(renderState.boundingBoxHeight, villagerVisualization.getVisualVerticalScaleFactor() * 2.0F);
            float modelWidth = Math.max(renderState.boundingBoxWidth, villagerVisualization.getVisualHorizontalScaleFactor() * 1.13F);
            float fitHeight = modelHeight * 1.08F;
            scale = VillagerEditorGalleryPolicy.fitPreviewScale(galleryLayout.slotWidth(), galleryLayout.slotHeight(),
                    fitHeight, modelWidth);
            markerY = Math.min(markerY, Mth.ceil(centerY + fitHeight * scale / 2.0F) + 1);
            rotation.transform(translation.set(0.0F, modelHeight / 2.0F, 0.0F)).negate();
        }
        context.entity(renderState, scale, translation, rotation, xRotation, x0, y0, x1, y1);
        return markerY;
    }

    EntityRenderState createInventoryRenderState(LivingEntity entity, float delta) {
        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        EntityRenderer<? super LivingEntity, ?> renderer = dispatcher.getRenderer(entity);
        EntityRenderState renderState = renderer.createRenderState(entity, delta);
        renderState.shadowPieces.clear();
        renderState.outlineColor = 0;
        renderState.isInvisible = false;
        return renderState;
    }

    void applyLibraryHair(String hairId) {
        villager.setHairStyle(HairStyle.singleLayer(hairId, villager.getGenetics().getGender(), 1.0F));
        if (isLayeredHairPage()) {
            setPage("hair_advanced");
        }
    }

    protected void rebuildCurrentPageFromData() {
        setPage(page);
    }

    private void refreshPreview(CompoundTag data) {
        villagerVisualization.readAdditionalSaveDataForEditor(data);
        villagerVisualization.setAge(villager.getVisualAge());
        villagerVisualization.refreshDimensions();
        if (page.equals("eyes_catalog")) {
            villagerVisualization.setEyeDye(EyeTextureLayers.getStaticEyeColor(villager, false));
            villagerVisualization.setEyeLeftDye(EyeTextureLayers.getStaticEyeColor(villager, true));
        }
    }

    private void refreshPresets() {
        if (!presetsDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            presetsDir.mkdirs();
        }
        presetNames.clear();
        File[] files = presetsDir.listFiles((d, name) -> name.endsWith(".json"));
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                presetNames.add(name.substring(0, name.length() - 5)); // remove .json
            }
        }
        presetNames.sort(String::compareToIgnoreCase);
        maxPage = Math.max(0, (presetNames.size() - 1) / PRESETS_PER_PAGE);
        currentPage = Math.min(currentPage, maxPage);
    }

    private void selectPreset(String name) {
        if (name != null && !isValidPresetName(name)) {
            MCA.LOGGER.warn("Ignoring invalid preset name: {}", name);
            return;
        }
        this.selectedPreset = name;
        setPage("presets");
        if (name != null) {
            if (nameField != null) {
                nameField.setValue(name);
            }
            try {
                File presetFile = getPresetFile(name);
                if (presetFile.exists()) {
                    String json = FileUtils.readFileToString(presetFile, StandardCharsets.UTF_8);
                    CompoundTag tag = PresetCodec.fromJsonString(json);

                    // Load selected preset NBT into villagerVisualization for preview/comparison
                    if (villagerData != null) {
                        villagerVisualization.load(TagValueInput.create(ProblemReporter.DISCARDING, villagerVisualization.registryAccess(), villagerData));
                    }
                    CompoundTag baseline = saveEntityData(villager);
                    CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(
                            baseline, VillagerEditorSyncRequest.createEditorPatch(tag));
                    villagerVisualization.readAdditionalSaveDataForEditor(merged);
                    villagerVisualization.refreshDimensions();

                    // Restore main villager back to the original backup NBT to keep it unmodified until "Use" is clicked
                    if (presetsBackupNbt != null) {
                        if (villagerData != null) {
                            villager.load(TagValueInput.create(ProblemReporter.DISCARDING, villager.registryAccess(), villagerData));
                        }
                        villager.readNbtForConversion(presetsBackupNbt);
                        villager.refreshDimensions();
                    }

                    // Cache the visual change flag
                    if (presetsBackupNbt != null) {
                        hasVisualChange = !baseline.equals(merged);
                    } else {
                        hasVisualChange = false;
                    }
                }
            } catch (Exception e) {
                MCA.LOGGER.error("Failed to load preset for preview", e);
            }
        } else {
            hasVisualChange = false;
        }
    }

    private void performPresetAction() {
        if (nameField == null) return;
        String name = nameField.getValue().trim();
        if (!isValidPresetName(name)) return;

        if (selectedPreset == null) {
            if (!presetNames.contains(name)) {
                savePreset();
            }
        } else if (selectedPreset.equals(name)) {
            confirmPresetUpdate();
        } else if (!presetNames.contains(name)) {
            renamePreset();
        }
    }

    private void updatePresetActionButton(ButtonWidget button) {
        String name = nameField == null ? "" : nameField.getValue().trim();
        boolean valid = isValidPresetName(name);
        boolean existingOtherPreset = presetNames.contains(name) && !Objects.equals(selectedPreset, name);

        button.active = valid && !existingOtherPreset;
        if (selectedPreset == null) {
            button.setMessage(Component.translatable("gui.mca.presets.save"));
        } else if (selectedPreset.equals(name)) {
            button.setMessage(Component.translatable("gui.mca.presets.update"));
        } else {
            button.setMessage(Component.translatable("gui.mca.presets.rename"));
        }
    }

    private void confirmPresetUpdate() {
        Minecraft client = Objects.requireNonNull(minecraft);
        client.gui.setScreen(new ConfirmScreen(confirmed -> {
            client.gui.setScreen(this);
            if (confirmed) {
                savePreset();
            }
        }, Component.translatable("gui.mca.presets.update_confirm.title"),
                Component.translatable("gui.mca.presets.update_confirm", selectedPreset),
                Component.translatable("gui.mca.presets.update"), CommonComponents.GUI_CANCEL));
    }

    private void savePreset() {
        if (nameField == null) return;
        String name = nameField.getValue().trim();
        if (!isValidPresetName(name)) return;

        try {
            CompoundTag tag = villager.toNbtForConversion();

            // Extract PlayerModel from villagerData NBT if present
            if (villagerData != null) {
                CompoundTag parentMca = getMcaData(villagerData);
                if (parentMca.contains("PlayerModel")) {
                    tag.putInt("PlayerModel", parentMca.getInt("PlayerModel").orElse(0));
                }
            }

            File file = getPresetFile(name);
            String json = PresetCodec.toJsonString(tag);
            FileUtils.writeStringToFile(file, json, StandardCharsets.UTF_8);

            // Update backup NBT so saving doesn't trigger visual difference anymore
            presetsBackupNbt = tag.copy();
            hasVisualChange = false;

            refreshPresets();
            selectPreset(name);
        } catch (Exception e) {
            MCA.LOGGER.error("Failed to save preset", e);
        }
    }

    private void renamePreset() {
        if (selectedPreset == null || nameField == null) return;
        String newName = nameField.getValue().trim();
        if (!isValidPresetName(selectedPreset) || !isValidPresetName(newName) || newName.equals(selectedPreset)) return;

        try {
            File oldFile = getPresetFile(selectedPreset);
            File newFile = getPresetFile(newName);
            if (oldFile.exists() && !newFile.exists()) {
                if (oldFile.renameTo(newFile)) {
                    selectedPreset = newName;
                    refreshPresets();
                    selectPreset(newName);
                }
            }
        } catch (Exception e) {
            MCA.LOGGER.error("Failed to rename preset", e);
        }
    }

    private void deletePreset() {
        if (selectedPreset == null) return;
        try {
            File file = getPresetFile(selectedPreset);
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            selectedPreset = null;
            hasVisualChange = false;
            refreshPresets();
            setPage("presets");
        } catch (Exception e) {
            MCA.LOGGER.error("Failed to delete preset", e);
        }
    }

    private void usePreset() {
        if (selectedPreset == null) return;
        try {
            File presetFile = getPresetFile(selectedPreset);
            if (presetFile.exists()) {
                String json = FileUtils.readFileToString(presetFile, StandardCharsets.UTF_8);
                CompoundTag tag = PresetCodec.fromJsonString(json);

                // Permanently apply to main villager
                CompoundTag baseline = saveEntityData(villager);
                villager.readAdditionalSaveDataForEditor(VillagerEditorSyncRequest.mergeAllowedEditorPatch(
                        baseline, VillagerEditorSyncRequest.createEditorPatch(tag)));
                villager.refreshDimensions();

                if (tag.contains("PlayerModel")) {
                    int modelVal = tag.getInt("PlayerModel").orElse(0);
                    if (villagerData != null) {
                        getOrCreateMcaData(villagerData).putInt("PlayerModel", modelVal);
                    }
                }

                presetsBackupNbt = null; // Discard backup so it doesn't restore on exit
                hasVisualChange = false;
                syncVillagerData();
                setPage("general");
            }
        } catch (Exception e) {
            MCA.LOGGER.error("Failed to apply preset", e);
        }
    }

    private boolean isValidPresetName(String name) {
        return name != null
               && !name.isBlank()
               && name.indexOf('/') < 0
               && name.indexOf('\\') < 0
               && !name.equals(".")
               && !name.equals("..");
    }

    private File getPresetFile(String name) throws IOException {
        File directory = presetsDir.getCanonicalFile();
        File file = new File(directory, name + ".json").getCanonicalFile();
        if (!directory.equals(file.getParentFile())) {
            throw new IOException("Preset path escapes preset directory: " + name);
        }
        return file;
    }

    public VillagerEntityMCA getVillager() {
        return villager;
    }

    private PlayerPreview playerPreview;

    private LivingEntity getMainPreviewEntity() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !villagerUUID.equals(playerUUID) || !shouldUsePlayerModel()) {
            return villager;
        }
        if (playerPreview == null || playerPreview.source != player) {
            // The inventory renderer and animation mods may keep pose state for the rendered entity.
            playerPreview = new PlayerPreview(player);
        }
        playerPreview.appearance = getSelectedPlayerModel() == VillagerLike.PlayerModel.PLAYER
                && MCAClient.isPlayerRendererAllowed() ? villager : null;
        return playerPreview;
    }

    private static final class PlayerPreview extends RemotePlayer implements PlayerRenderState.AccountPreview {
        private final LocalPlayer source;
        private @Nullable VillagerLike<?> appearance;

        @Override
        public @Nullable VillagerLike<?> previewAppearance() {
            return appearance;
        }

        private PlayerPreview(LocalPlayer player) {
            super((net.minecraft.client.multiplayer.ClientLevel) player.level(), player.getGameProfile());
            source = player;
            PreviewEntities.assignRenderId(this);
            byte skinParts = 0;
            for (PlayerModelPart part : PlayerModelPart.values()) {
                if (player.isModelPartShown(part)) {
                    skinParts |= part.getMask();
                }
            }
            getEntityData().set(DATA_PLAYER_MODE_CUSTOMISATION, skinParts);
            setMainArm(player.getMainArm());
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                setItemSlot(slot, player.getItemBySlot(slot).copy());
            }
        }

        @Override
        public PlayerSkin getSkin() {
            // Player and Vanilla previews use the account skin even while a mode change is syncing.
            var playerInfo = getPlayerInfo();
            return playerInfo == null ? DefaultPlayerSkin.get(getUUID()) : playerInfo.getSkin();
        }
    }
}
