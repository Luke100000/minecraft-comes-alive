package net.conczin.mca.client.gui;

import net.conczin.mca.client.render.VillagerVisuals;
import net.conczin.mca.client.resources.ClientAppearanceCatalog;
import net.conczin.mca.client.resources.EyeTextureLayers;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.VillagerDimensions;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.EyeStyles;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.Pose;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

class VillagerEditorGalleryRenderingTest {
    private static final AtomicInteger NEXT_PREVIEW_ID = new AtomicInteger(-1);

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void emptyGalleryDrawsConsecutiveFramesWithoutSerializingTheVillager() throws Exception {
        TestScreen screen = gallery(List.of());
        RecordingGraphics graphics = allocate(RecordingGraphics.class);

        screen.extractRenderState(graphics, 0, 0, 0);
        screen.extractRenderState(graphics, 0, 0, 0);

        assertEquals(2, graphics.emptyGalleryDraws);
    }

    @Test
    void galleryAppliesTheCardAndRestoresTheSkinIfDrawingStops() throws Exception {
        TestScreen screen = gallery(List.of("test:card"));
        RecordingGraphics graphics = allocate(RecordingGraphics.class);
        TestVillager preview = (TestVillager) screen.villagerVisualization;
        preview.setPose(Pose.SLEEPING);
        preview.sleeping = true;

        screen.stopBeforeDrawing = true;
        assertThrowsExactly(StopBeforeDrawing.class, () -> screen.extractRenderState(graphics, 0, 0, 0));

        assertEquals(Pose.STANDING, preview.getPose());
        assertFalse(preview.isSleeping());
        assertEquals("test:card", preview.skinAtDraw);
        assertEquals("test:base", preview.getSkin());
        assertEquals(0.0F, preview.yBodyRot, "Failed draws must restore the gallery model's pose");
        assertEquals(0.0F, preview.yHeadRot);
        assertEquals(0.0F, preview.getYRot());
    }

    @Test
    void separatelyCapturedCardsKeepDistinctEyeAppearanceAfterRestore() throws Exception {
        Identifier first = EyeStyles.DEFAULT;
        Identifier second = Identifier.parse("test:eyes");
        Minecraft originalClient = Minecraft.getInstance();
        Minecraft fakeClient = allocate(Minecraft.class);
        var resources = new ReloadableResourceManager(PackType.CLIENT_RESOURCES) {
            @Override
            public Optional<Resource> getResource(Identifier id) {
                String path = id.equals(second) ? first.getPath() : id.getPath();
                return Optional.of(new Resource(null, () -> {
                    InputStream image = getClass().getResourceAsStream("/assets/mca/" + path);
                    if (image == null) {
                        throw new java.io.FileNotFoundException(path);
                    }
                    return image;
                }));
            }
        };
        setField(Minecraft.class, fakeClient, "resourceManager", resources);
        setField(Minecraft.class, null, "instance", fakeClient);
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(first, new EyeDefinition(first, Gender.NEUTRAL, 1, Map.of()),
                        second, new EyeDefinition(second, Gender.MALE, 1, Map.of())));
        try {
            TestScreen screen = gallery(List.of());
            screen.page = "eyes_catalog";
            setField(VillagerEditorScreen.class, screen, "filteredEyes", List.of(first, second));
            TestVillager preview = (TestVillager) screen.villagerVisualization;
            preview.alternative = second;
            RecordingGraphics graphics = allocate(RecordingGraphics.class);
            graphics.cards = new ArrayList<>();

            screen.extractRenderState(graphics, 0, 0, 0);

            assertEquals(EyeStyles.DEFAULT, preview.getEyeTexture());
            assertEquals(List.of(first, second), graphics.cards.stream().map(card -> card.eyes().texture()).toList());
            assertEquals(List.of(0xFF336699, 0xFF996633), graphics.cards.stream().map(card -> card.staticEyeColor(false)).toList());
            assertEquals(List.of(-1, 0), graphics.cards.stream().map(card -> card.eyes().height()).toList());
        } finally {
            ClientAppearanceCatalog.clear();
            EyeTextureLayers.clearTextureCaches();
            setField(Minecraft.class, null, "instance", originalClient);
            resources.close();
        }
    }

    private static TestScreen gallery(List<String> skins) throws Exception {
        TestScreen screen = allocate(TestScreen.class);
        TestVillager edited = allocate(TestVillager.class);
        edited.setId(NEXT_PREVIEW_ID.getAndDecrement());
        edited.setSkin("test:base");
        TestVillager preview = allocate(TestVillager.class);
        preview.setId(NEXT_PREVIEW_ID.getAndDecrement());
        preview.setSkin(edited.getSkin());
        edited.setEyeTexture(EyeStyles.DEFAULT);
        preview.setEyeTexture(edited.getEyeTexture());
        setField(Entity.class, preview, "position", Vec3.ZERO);

        // Use the real render loop with a prepared gallery and without a running Minecraft client.
        screen.page = "skin";
        screen.width = 427;
        screen.height = 240;
        setField(Screen.class, screen, "renderables", List.of());
        setField(VillagerEditorScreen.class, screen, "villager", edited);
        setField(VillagerEditorScreen.class, screen, "villagerVisualization", preview);
        setField(VillagerEditorScreen.class, screen, "filteredBodySkins", skins);
        setField(VillagerEditorScreen.class, screen, "galleryView", VillagerEditorGalleryPolicy.View.AUTO);
        return screen;
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static final class TestScreen extends VillagerEditorScreen {
        private boolean stopBeforeDrawing;

        private TestScreen() {
            super(null, null, false, false);
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        }

        @Override
        EntityRenderState createInventoryRenderState(LivingEntity entity, float partialTick) {
            TestVillager preview = (TestVillager) entity;
            if (stopBeforeDrawing) {
                preview.skinAtDraw = preview.getSkin();
                throw new StopBeforeDrawing();
            }
            return new CardState(VillagerVisuals.capture(preview));
        }
    }

    private static final class TestVillager extends VillagerEntityMCA {
        private String skin;
        private String skinAtDraw;
        private Identifier eye;
        private Identifier alternative;
        // allocateInstance skips the constructor that normally creates SynchedEntityData.
        private Pose pose;
        private boolean sleeping;

        private TestVillager() {
            super(null, null, Gender.MALE);
        }

        @Override
        public Pose getPose() {
            return pose;
        }

        @Override
        public void setPose(Pose pose) {
            this.pose = pose;
        }

        @Override
        public boolean isSleeping() {
            return sleeping;
        }

        @Override
        public void clearSleepingPos() {
            sleeping = false;
        }

        @Override
        public String getSkin() {
            return skin;
        }

        @Override
        public void setSkin(String skin) {
            this.skin = skin;
        }

        @Override
        public float getHealth() {
            throw new AssertionError("Gallery drawing started saving the edited villager");
        }

        @Override
        public Identifier getEyeTexture() {
            return eye;
        }

        @Override public void setEyeTexture(Identifier eye) { this.eye = eye; }
        @Override public int getEyeDye() { return eye.equals(alternative) ? 0xFF996633 : 0xFF336699; }
        @Override public int getEyeHeightOffset() { return 0; }
        @Override public int getSkinDye() { return 0xFF000000; }
        @Override public int getHairDye() { return 0xFF000000; }
        @Override public String getClothes() { return ""; }
        @Override public String getLayeredHair(net.conczin.mca.resources.data.skin.LayeredHair.Category category) { return ""; }
        @Override public String getHairStyleId() { return ""; }
        @Override public boolean isBurned() { return false; }
        @Override public boolean isSlim() { return false; }
        @Override public boolean isDeadOrDying() { return false; }
        @Override public float getInfectionProgress() { return 0; }
        @Override public AgeState getAgeState() { return AgeState.ADULT; }
        @Override public VillagerDimensions getVillagerDimensions() { return AgeState.ADULT; }
        @Override public Genetics getGenetics() {
            return new Genetics(this) {
                @Override public Gender getGender() { return Gender.MALE; }
                @Override public float getGene(GeneType type) { return 0.5F; }
            };
        }
        @Override public Traits getTraits() {
            return new Traits(this) {
                @Override public boolean hasTrait(Trait trait) { return false; }
            };
        }
    }

    private static final class StopBeforeDrawing extends RuntimeException {
    }

    private static final class CardState extends EntityRenderState {
        private final VillagerVisuals appearance;

        CardState(VillagerVisuals appearance) {
            this.appearance = appearance;
        }
    }

    private static final class RecordingGraphics extends GuiGraphicsExtractor {
        private int emptyGalleryDraws;
        private List<VillagerVisuals> cards;

        private RecordingGraphics() {
            super(null, null, 0, 0);
        }

        @Override
        public void enableScissor(int left, int top, int right, int bottom) {
        }

        @Override
        public void disableScissor() {
        }

        @Override
        public void centeredText(Font font, Component text, int x, int y, int color) {
            emptyGalleryDraws++;
        }

        @Override
        public void entity(EntityRenderState state, float scale, Vector3fc translation, Quaternionfc rotation,
                           Quaternionfc camera, int x0, int y0, int x1, int y1) {
            cards.add(((CardState) state).appearance);
        }

        @Override
        public void fill(int x0, int y0, int x1, int y1, int color) {
        }
    }
}
