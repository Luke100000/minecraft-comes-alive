package net.conczin.mca.entity.ai.chatAI;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecentDialoguePolicyTest {
    @Test
    void recentDialogueBelongsToOnePlayerAndOneStrategy() {
        var strategy = new OpenAIChatAI();
        var otherStrategy = new OpenAIChatAI();
        UUID alex = UUID.randomUUID();
        UUID steve = UUID.randomUUID();
        var dialogue = new OpenAIChatAI.DialogueEntry("user", "Alex", "Hello there");

        strategy.recentDialogueFor(alex, 100).add(dialogue);

        assertTrue(strategy.recentDialogueFor(steve, 101).isEmpty());
        assertTrue(otherStrategy.recentDialogueFor(alex, 101).isEmpty());
        assertEquals(java.util.List.of(dialogue), strategy.recentDialogueFor(alex, 102));
        assertTrue(strategy.recentDialogueFor(alex, 60_000).isEmpty(), "Idle conversations expire");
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
