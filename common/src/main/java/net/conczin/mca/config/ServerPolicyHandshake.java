package net.conczin.mca.config;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.config.ServerPolicyPayloads.Ack;
import net.conczin.mca.config.ServerPolicyPayloads.Snapshot;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

public final class ServerPolicyHandshake {
    private record Pending(MinecraftServer server, long revision) {}

    private static final Map<Connection, Pending> pending = Collections.synchronizedMap(new WeakHashMap<>());

    private ServerPolicyHandshake() {}

    public static Snapshot snapshot(MinecraftServer server) {
        return ServerPolicyPayloads.snapshot(Config.SERVER_SPEC.worldPolicy(server));
    }

    public static void sendInitial(Connection connection, MinecraftServer server, Consumer<Snapshot> send) {
        try {
            Snapshot snapshot = snapshot(server);
            pending.put(connection, new Pending(server, snapshot.revision()));
            send.accept(snapshot);
        } catch (RuntimeException ex) {
            pending.remove(connection);
            connection.disconnect(ServerPolicyPayloads.INVALID_POLICY);
            MCA.LOGGER.error("Could not send MCA server policy ({})", ex.getClass().getSimpleName());
        }
    }

    /** Run on the server thread so a live policy refresh cannot interleave with task completion. */
    public static void acknowledge(Connection connection, MinecraftServer server, Ack ack,
                                   Consumer<Snapshot> send, Runnable complete) {
        if (!pending.remove(connection, new Pending(server, ack.revision()))) {
            connection.disconnect(ServerPolicyPayloads.INVALID_POLICY);
        } else if (Config.SERVER_SPEC.worldPolicy(server).revision() != ack.revision()) {
            sendInitial(connection, server, send);
        } else {
            complete.run();
        }
    }

    public static void sendCurrent(Connection connection, MinecraftServer server, Consumer<Snapshot> send) {
        try {
            send.accept(snapshot(server));
        } catch (RuntimeException ex) {
            connection.disconnect(ServerPolicyPayloads.INVALID_POLICY);
            MCA.LOGGER.error("Could not update MCA server policy ({})", ex.getClass().getSimpleName());
        }
    }

    public static boolean receive(Connection connection, Snapshot packet) {
        if (!connection.isConnected() || connection.isMemoryConnection()) return false;
        try {
            return ServerPolicyPayloads.applyRemote(connection, packet);
        } catch (IllegalArgumentException ex) {
            MCA.LOGGER.warn("Rejected invalid MCA server policy ({})", ex.getClass().getSimpleName());
            connection.disconnect(ServerPolicyPayloads.INVALID_POLICY);
            return false;
        }
    }
}
