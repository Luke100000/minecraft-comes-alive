package net.conczin.mca.server.command;

/** Authority for server-wide provider changes is distinct from authority over the host's local TTS preferences. */
final class ChatAIConfigRole {
    private ChatAIConfigRole() {}

    static boolean mayEditServer(boolean host, boolean operator) { return host || operator; }
    static boolean mayEditHostPreferences(boolean integrated, boolean host) { return integrated && host; }
}
