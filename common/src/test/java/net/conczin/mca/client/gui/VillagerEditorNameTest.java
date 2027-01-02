package net.conczin.mca.client.gui;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.VillagerEditorSyncRequest;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VillagerEditorNameTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void openingEditorRestoresTheSavedCharacterNameIntoBothPreviews() throws Exception {
        LimitedTestScreen screen = limitedScreen();
        screen.villager.setCustomName(null);
        screen.villagerVisualization.setCustomName(null);
        screen.page = "loading";
        CompoundTag stored = new CompoundTag();
        stored.putString("CustomName", "Arturo");

        screen.setVillagerData(stored);

        assertEquals(Component.literal("Arturo"), screen.getName());
        assertEquals(Component.literal("Arturo"), screen.villager.getCustomName());
        assertEquals(Component.literal("Arturo"), screen.villagerVisualization.getCustomName());
    }

    @Test
    void confirmingANameOnlyChangeInTheLimitedEditorSendsTheNameToTheServer() throws Exception {
        LimitedTestScreen screen = limitedScreen();
        screen.updateName("Beatrice");
        List<HandleablePayload> sent = new ArrayList<>();
        Field clientSender = Network.class.getDeclaredField("clientSender");
        clientSender.setAccessible(true);
        Network.ClientSender previous = (Network.ClientSender) clientSender.get(null);
        try {
            Network.registerClientSender(sent::add);
            screen.done().onPress(new KeyEvent(257, 0, 0));
        } finally {
            Network.registerClientSender(previous);
        }

        assertEquals(1, sent.size());
        VillagerEditorSyncRequest packet = assertInstanceOf(VillagerEditorSyncRequest.class, sent.getFirst());
        assertEquals("sync", packet.command());
        assertEquals(screen.villagerUUID, packet.uuid());
        assertEquals("Beatrice", VillagerLike.parseCustomName(RegistryAccess.EMPTY, packet.data()).orElseThrow().getString());
        assertFalse(packet.data().contains("Traits"));
        assertTrue(screen.closed);
    }

    @Test
    void confirmingUnchangedNameInTheLimitedEditorDoesNotSendAnEdit() throws Exception {
        LimitedTestScreen screen = limitedScreen();
        List<HandleablePayload> sent = new ArrayList<>();
        Field clientSender = Network.class.getDeclaredField("clientSender");
        clientSender.setAccessible(true);
        Network.ClientSender previous = (Network.ClientSender) clientSender.get(null);
        try {
            Network.registerClientSender(sent::add);
            screen.done().onPress(new KeyEvent(257, 0, 0));
        } finally {
            Network.registerClientSender(previous);
        }
        assertTrue(sent.isEmpty());
        assertTrue(screen.closed);
    }

    @Test
    void editingAnUncommittedNameDoesNotChangeTheLivePlayer() throws Exception {
        LimitedTestScreen screen = limitedScreen();
        NamedLocalPlayer player = attachPlayer(screen);
        screen.updateName("Beatrice");

        assertEquals(Component.literal("Beatrice"), screen.villager.getCustomName());
        assertEquals(Component.literal("Arturo"), player.getCustomName());
    }

    @Test
    void confirmingAccountUsernameSendsAnExplicitNameReset() throws Exception {
        LimitedTestScreen screen = limitedScreen();
        attachPlayer(screen);
        screen.updateName("AccountName");
        List<HandleablePayload> sent = new ArrayList<>();
        Field clientSender = Network.class.getDeclaredField("clientSender");
        clientSender.setAccessible(true);
        Network.ClientSender previous = (Network.ClientSender) clientSender.get(null);
        try {
            Network.registerClientSender(sent::add);
            screen.done().onPress(new KeyEvent(257, 0, 0));
        } finally {
            Network.registerClientSender(previous);
        }
        assertEquals(1, sent.size());
        VillagerEditorSyncRequest packet = assertInstanceOf(VillagerEditorSyncRequest.class, sent.getFirst());
        assertTrue(packet.data().contains("CustomName"));
        assertEquals("", packet.data().getString("CustomName").orElseThrow());
    }

    private static NamedLocalPlayer attachPlayer(VillagerEditorScreen screen) throws Exception {
        Field field = Screen.class.getDeclaredField("minecraft");
        field.setAccessible(true);
        Minecraft minecraft = (Minecraft) field.get(screen);
        NamedLocalPlayer player = allocate(NamedLocalPlayer.class);
        player.setCustomName(Component.literal("Arturo"));
        minecraft.player = player;
        return player;
    }

    private static final class NamedLocalPlayer extends LocalPlayer {
        private Component name;

        private NamedLocalPlayer() {
            super(null, null, null, null, null, null, false, null);
        }

        @Override public Component getName() { return Component.literal("AccountName"); }
        @Override public Component getCustomName() { return name; }
        @Override public void setCustomName(Component name) { this.name = name; }
        @Override public void setCustomNameVisible(boolean visible) {}
    }

    private static LimitedTestScreen limitedScreen() throws Exception {
        LimitedTestScreen screen = allocate(LimitedTestScreen.class);
        NamedVillager preview = allocate(NamedVillager.class);
        Component original = Component.literal("Arturo");
        preview.setCustomName(original);
        UUID self = UUID.randomUUID();
        setField(VillagerEditorScreen.class, screen, "villagerUUID", self);
        setField(VillagerEditorScreen.class, screen, "playerUUID", self);
        setField(VillagerEditorScreen.class, screen, "villager", preview);
        setField(VillagerEditorScreen.class, screen, "villagerVisualization", allocate(NamedVillager.class));
        setField(VillagerEditorScreen.class, screen, "color", new ColorSelector());
        setField(Screen.class, screen, "minecraft", allocate(Minecraft.class));
        screen.villagerData = new CompoundTag();
        screen.villagerData.putString("CustomName", original.getString());
        screen.buttons = new ArrayList<>();
        screen.setPage("general");
        return screen;
    }

    private static final class LimitedTestScreen extends LimitedVillagerEditorScreen {
        private List<Button> buttons;
        private boolean closed;

        private LimitedTestScreen() {
            super(null, null);
        }

        @Override
        protected void clearWidgets() {
            buttons.clear();
        }

        @Override
        protected void drawName(int x, int y) {
            // Exercise the real save action, not Minecraft's font/keyboard implementation.
        }

        @Override
        void addModelSelectionWidgets(int x, int y) {
        }

        @Override
        protected void addSlimToggle(int x, int y) {
        }

        @Override
        protected <T extends GuiEventListener & Renderable & NarratableEntry> T addRenderableWidget(T widget) {
            if (widget instanceof Button button) {
                buttons.add(button);
            }
            return widget;
        }

        @Override
        public void onClose() {
            closed = true;
        }

        private Button done() {
            return buttons.stream().filter(button -> button.getMessage().equals(Component.translatable("gui.done")))
                    .findFirst().orElseThrow(() -> new AssertionError("Limited editor must offer a Done action"));
        }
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

    private static final class NamedVillager extends VillagerEntityMCA {
        private Component name;

        private NamedVillager() {
            super(null, null, Gender.MALE);
        }

        @Override
        public void readAdditionalSaveDataForEditor(CompoundTag ignored) {
            // Subclass data is outside this name test. Let the real syncFromEditor
            // restore the name through the two overridden vanilla name accessors.
        }

        @Override public int getHairDye() { return 0xFF000000; }
        @Override public int getSkinDye() { return 0xFF000000; }
        @Override public int getEyeDye() { return 0xFFFFFFFF; }
        @Override public int getEyeLeftDye() { return 0xFFFFFFFF; }
        @Override public void setAge(int age) {}
        @Override public void refreshDimensions() {}

        @Override
        public RegistryAccess registryAccess() {
            return RegistryAccess.EMPTY;
        }

        @Override
        public Component getCustomName() {
            return name;
        }

        @Override
        public boolean hasCustomName() {
            return name != null;
        }

        @Override
        public void setCustomName(Component name) {
            this.name = name;
        }
    }
}
