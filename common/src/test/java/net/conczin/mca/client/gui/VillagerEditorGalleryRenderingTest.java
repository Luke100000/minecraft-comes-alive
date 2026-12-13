package net.conczin.mca.client.gui;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Pose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

class VillagerEditorGalleryRenderingTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void emptyGalleryDrawsConsecutiveFramesWithoutSerializingTheVillager() throws Exception {
        TestScreen screen = gallery(List.of());
        RecordingGraphics graphics = allocate(RecordingGraphics.class);

        screen.render(graphics, 0, 0, 0);
        screen.render(graphics, 0, 0, 0);

        assertEquals(2, graphics.emptyGalleryDraws);
    }

    @Test
    void galleryAppliesTheCardAndRestoresTheSkinIfDrawingStops() throws Exception {
        TestScreen screen = gallery(List.of("test:card"));
        RecordingGraphics graphics = allocate(RecordingGraphics.class);
        TestVillager preview = (TestVillager) screen.villagerVisualization;
        preview.setPose(Pose.SLEEPING);
        preview.sleeping = true;

        assertThrowsExactly(StopBeforeDrawing.class, () -> screen.render(graphics, 0, 0, 0));

        assertEquals(Pose.STANDING, preview.getPose());
        assertFalse(preview.isSleeping());
        assertEquals("test:card", preview.skinAtDraw);
        assertEquals("test:base", preview.getSkin());
        assertEquals(0.0F, preview.yBodyRot, "Failed draws must restore the gallery model's pose");
        assertEquals(0.0F, preview.yHeadRot);
        assertEquals(0.0F, preview.getYRot());
    }

    private static TestScreen gallery(List<String> skins) throws Exception {
        TestScreen screen = allocate(TestScreen.class);
        TestVillager edited = allocate(TestVillager.class);
        edited.setSkin("test:base");
        TestVillager preview = allocate(TestVillager.class);
        preview.setSkin(edited.getSkin());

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
        private TestScreen() {
            super(null, null, false, false);
        }

        @Override
        public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        }
    }

    private static final class TestVillager extends VillagerEntityMCA {
        private String skin;
        private String skinAtDraw;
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
        public float getScale() {
            skinAtDraw = skin;
            throw new StopBeforeDrawing();
        }
    }

    private static final class StopBeforeDrawing extends RuntimeException {
    }

    private static final class RecordingGraphics extends GuiGraphics {
        private int emptyGalleryDraws;

        private RecordingGraphics() {
            super(null, null);
        }

        @Override
        public void enableScissor(int left, int top, int right, int bottom) {
        }

        @Override
        public void disableScissor() {
        }

        @Override
        public void drawCenteredString(Font font, Component text, int x, int y, int color) {
            emptyGalleryDraws++;
        }
    }
}
