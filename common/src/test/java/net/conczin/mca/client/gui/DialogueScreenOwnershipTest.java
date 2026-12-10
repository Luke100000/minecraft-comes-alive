package net.conczin.mca.client.gui;

import net.conczin.mca.ClientProxy;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.network.ClientHandler;
import net.conczin.mca.network.ClientHandlerImpl;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.InteractionDialogueSelectMessage;
import net.conczin.mca.network.s2c.InteractionDialogueOptionsResponse;
import net.conczin.mca.network.s2c.OpenGuiRequest;
import net.minecraft.client.GameNarrator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class DialogueScreenOwnershipTest {
    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void closingOwnerWhileViewingTreeDoesNotResurrectObsoleteTalk() throws Exception {
        try (var f = new ClientFixture()) {
            f.client.screen = f.talk;
            var tree = new FamilyTreeScreen(UUID.randomUUID());
            field(Screen.class, "minecraft").set(tree, f.client);
            f.client.screen = tree;
            f.handler.handleGuiRequest(new OpenGuiRequest(OpenGuiRequest.Type.CLOSE, f.villager, UUID.randomUUID()));
            tree.onClose();
            assertSame(f.talk, f.client.screen, "A different interaction must leave normal Back unchanged");
            f.client.screen = tree;
            f.handler.handleGuiRequest(new OpenGuiRequest(OpenGuiRequest.Type.CLOSE, f.villager, f.id));
            assertSame(tree, f.client.screen, "Taking over Talk must not dismiss the user's tree");
            tree.onClose();
            assertNull(f.client.screen, "Back must not return to a Talk screen the server already closed");
        }
    }

    @Test
    void keyboardAloneReachesAndActivatesLastOffscreenTopic() throws Exception {
        try (var f = new ClientFixture()) {
            var options = IntStream.range(0, 4).mapToObj(i ->
                    new InteractionDialogueOptionsResponse.EventOption(InteractionDialogueOptionsResponse.Mode.ASK,
                            ResourceLocation.parse("mca:keyboard_" + i), Component.translatableWithFallback("mca.test.topic_" + i, "Topic " + i), "small_talk")).toList();
            var presentation = f.handler.dialoguePresentation();
            presentation.beginRequest();
            assertTrue(presentation.acceptOptions(new InteractionDialogueOptionsResponse(88L, Optional.empty(), options, false)));
            var topics = InteractScreen.buildDialogueRows(presentation, new InteractScreen.ReplyIndicators(false, false),
                    Set.of(DialogueTopicSection.CONVERSATIONS)).stream().filter(InteractScreen.DialogueRow::nested).toList();
            assertEquals(4, topics.size());
            field(InteractScreen.class, "dialogueRenderedToken").setLong(f.talk, 88L);
            field(InteractScreen.class, "dialogueMode").setBoolean(f.talk, true);
            field(Screen.class, "font").set(f.talk, allocate(Font.class));
            var scroller = (DialogueMenuScrollWidget)field(InteractScreen.class, "dialogueScroller").get(f.talk);
            scroller.layout(0, 0, 120, 40, 80);
            var measured = topics.stream().map(topic -> new DialogueRenderContent.MeasuredRow(topic,
                    new DialogueRowLayout.Insets(0, 0, 72, 0), List.of(), 20)).toList();
            f.talk.drawDialogueRows(allocate(QuietGraphics.class), measured, 0, 120, 0, 40, 0L);
            for (int i = 0; i < topics.size(); i++) {
                assertTrue(f.talk.keyPressed(GLFW.GLFW_KEY_DOWN, 0, 0));
                // Redrawing MUST not repeat the last announcement.
                ((List<?>)field(InteractScreen.class, "dialogueHits").get(f.talk)).clear();
                f.talk.drawDialogueRows(allocate(QuietGraphics.class), measured, 0, 120, 0, 40, 0L);
            }
            assertTrue(f.talk.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0));
            assertEquals(1, f.sent.size());
            assertEquals(Optional.of(options.getLast().id()),
                    assertInstanceOf(InteractionDialogueSelectMessage.class, f.sent.getFirst()).eventId(),
                    "Down and Enter must select the fourth topic, although only two rows fit");
            assertEquals(40, scroller.offset(), "Keyboard focus must bring the whole selected row into view");
            assertEquals(List.of("Topic 0", "Topic 1", "Topic 2", "Topic 3"), f.client.recording.spoken,
                    "Each newly focused localized topic must reach vanilla narration exactly once before activation");
        }
    }

    private static class QuietGraphics extends GuiGraphics {
        private QuietGraphics() { super(null, null); }
        @Override public void fill(int x, int y, int right, int bottom, int color) {}
        @Override public void renderOutline(int x, int y, int width, int height, int color) {}
    }

    private static class RecordingNarrator extends GameNarrator {
        List<String> spoken;
        private RecordingNarrator() { super(null); }
        @Override public void sayNow(String message) { spoken.add(message); }
    }

    private static class RecordingClient extends Minecraft {
        RecordingNarrator recording;
        @Override public GameNarrator getNarrator() { return recording; }
        private RecordingClient() { super(null); }
        @Override public void setScreen(Screen next) { screen = next; }
    }

    private static final class ClientFixture implements AutoCloseable {
        final Object oldClient = field(Minecraft.class, "instance").get(null);
        final Object oldProxy = field(ClientProxy.class, "INSTANCE").get(null);
        final Object oldSender = field(Network.class, "clientSender").get(null);
        final RecordingClient client = allocate(RecordingClient.class);
        final List<HandleablePayload> sent = new ArrayList<>();
        final VillagerEntityMCA villager = allocate(VillagerEntityMCA.class);
        final UUID id = UUID.randomUUID();
        final ClientHandlerImpl handler;
        final InteractScreen talk;

        ClientFixture() throws Exception {
            client.recording = allocate(RecordingNarrator.class);
            client.recording.spoken = new ArrayList<>();
            client.player = allocate(LocalPlayer.class);
            client.level = allocate(ClientLevel.class);
            field(Minecraft.class, "instance").set(null, client);
            handler = new ClientHandlerImpl();
            new ClientProxy.Impl() {
                @Override public ClientHandler getNetworkHandler() { return handler; }
            };
            Network.registerClientSender(sent::add);
            villager.setId(40);
            talk = new InteractScreen(villager, id);
            field(Screen.class, "minecraft").set(talk, client);
        }

        @Override public void close() throws Exception {
            field(Network.class, "clientSender").set(null, oldSender);
            field(ClientProxy.class, "INSTANCE").set(null, oldProxy);
            field(Minecraft.class, "instance").set(null, oldClient);
        }
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field result = owner.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        return type.cast(((Unsafe) field(Unsafe.class, "theUnsafe").get(null)).allocateInstance(type));
    }
}
