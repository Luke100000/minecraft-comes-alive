package net.conczin.mca.entity.ai.chatAI;

import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecentDialoguePolicyTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void twoPlayersShareNamedTurnsWithOneVillager() {
        var strategy = new OpenAIChatAI();
        var question = new OpenAIChatAI.DialogueEntry("user", "Alex", "Where is the library?");
        var answer = new OpenAIChatAI.DialogueEntry("assistant", "Ada", "By the bell.");
        var followUp = new OpenAIChatAI.DialogueEntry("user", "Steve", "Can I come too?");

        strategy.recentDialogue(100).addAll(List.of(question, answer));
        var next = strategy.recentDialogue(101);
        assertEquals(List.of(question, answer), next, "Steve should inherit Ada's recent conversation with Alex");
        next.add(followUp);
        assertEquals(List.of(question, answer, followUp), strategy.recentDialogue(102));
    }

    @Test
    void anotherVillagerOrServerNeverInheritsTheSameTranscript() throws ReflectiveOperationException {
        var lookup = ChatAI.class.getDeclaredMethod("computeStrategyIfAbsent", UUID.class);
        lookup.setAccessible(true);
        var ada = UUID.randomUUID();
        try {
            var original = (OpenAIChatAI) lookup.invoke(null, ada);
            original.recentDialogue(100).add(new OpenAIChatAI.DialogueEntry("user", "Alex", "Hi"));
            var other = (OpenAIChatAI) lookup.invoke(null, UUID.randomUUID());
            assertTrue(other.recentDialogue(101).isEmpty());

            ChatAI.clearServerSession();
            var restarted = (OpenAIChatAI) lookup.invoke(null, ada);
            assertTrue(restarted.recentDialogue(102).isEmpty());
        } finally {
            ChatAI.clearServerSession();
        }
    }

    @Test
    void inactivityAndWorldTimeRollbackClearDialogue() {
        var strategy = new OpenAIChatAI();
        var hello = new OpenAIChatAI.DialogueEntry("user", "Alex", "Hi");
        strategy.recentDialogue(100).add(hello);
        assertEquals(List.of(hello), strategy.recentDialogue(54_100));
        assertTrue(strategy.recentDialogue(108_101).isEmpty());
        strategy.recentDialogue(108_102).add(hello);
        assertTrue(strategy.recentDialogue(20).isEmpty());
    }

    @Test
    void shortTurnsStayBoundedAndNamesAreJsonData() {
        var strategy = new OpenAIChatAI();
        var user = new OpenAIChatAI.DialogueEntry("user", "Alex \"Blue\"", "Hi");
        var assistant = new OpenAIChatAI.DialogueEntry("assistant", "Ada", "Hi!");
        var entries = strategy.recentDialogue(100);
        for (int i = 0; i < 400; i++) {
            entries.add(user);
            entries.add(assistant);
        }
        var recent = strategy.recentDialogue(101);
        assertEquals(768, recent.size());
        var body = new StringBuilder("[");
        recent.getFirst().appendTo(body);
        recent.getLast().appendTo(body.append(','));
        var turns = JsonParser.parseString(body.append(']').toString()).getAsJsonArray();
        assertEquals("user", turns.get(0).getAsJsonObject().get("role").getAsString());
        assertEquals(user.speakerName(), turns.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("assistant", turns.get(1).getAsJsonObject().get("role").getAsString());
        assertEquals("Ada", turns.get(1).getAsJsonObject().get("name").getAsString());
        assertEquals("Hi!", turns.get(1).getAsJsonObject().get("content").getAsString());
    }

    @Test
    void onlyCurrentlyEnabledAndPreviouslyOfferedCommandsAreAccepted() {
        var offered = Set.of("greet");
        assertTrue(OpenAIChatAI.canApplyCommand("greet", true, offered));
        assertFalse(OpenAIChatAI.canApplyCommand("greet", false, offered));
        assertFalse(OpenAIChatAI.canApplyCommand("greet", true, Set.of()));
        assertFalse(OpenAIChatAI.canApplyCommand(null, true, offered));
    }
}
