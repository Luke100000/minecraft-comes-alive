package net.conczin.mca.server.command;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatAIConfigRoleTest {
    @Test void serverSettingsBelongToTheHostOrAnOperator() {
        assertTrue(ChatAIConfigRole.mayEditServer(true, false));
        assertTrue(ChatAIConfigRole.mayEditServer(false, true));
        assertFalse(ChatAIConfigRole.mayEditServer(false, false));
    }

    @Test void clientPreferencesBelongOnlyToTheIntegratedHost() {
        assertTrue(ChatAIConfigRole.mayEditHostPreferences(true, true));
        assertFalse(ChatAIConfigRole.mayEditHostPreferences(true, false));
        assertFalse(ChatAIConfigRole.mayEditHostPreferences(false, false));
    }
}
