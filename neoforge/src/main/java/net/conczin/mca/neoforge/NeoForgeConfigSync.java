package net.conczin.mca.neoforge;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.MCAClient;
import net.conczin.mca.config.ServerPolicyHandshake;
import net.conczin.mca.config.ServerPolicyPayloads;
import net.conczin.mca.config.ServerPolicyPayloads.Ack;
import net.conczin.mca.config.ServerPolicyPayloads.Snapshot;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.Consumer;

final class NeoForgeConfigSync {
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type(MCA.locate("server_policy"));

    private NeoForgeConfigSync() {}

    static void registerPayloads(PayloadRegistrar registrar) {
        registrar.commonToClient(Snapshot.TYPE, Snapshot.CODEC, NeoForgeConfigSync::receive);
        registrar.configurationToServer(Ack.TYPE, Ack.CODEC, NeoForgeConfigSync::acknowledge);
        Config.onWorldPolicyUpdate(server -> {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) sendCurrent(player);
        });
    }

    static void registerTask(RegisterConfigurationTasksEvent event) {
        var listener = event.getListener();
        var connection = listener.getConnection();
        if (connection.isMemoryConnection()) return;
        if (!listener.hasChannel(Snapshot.TYPE)) {
            listener.disconnect(ServerPolicyPayloads.VERSION_MISMATCH);
            return;
        }
        MCA.getServer().ifPresent(server -> event.register(new PolicyTask(connection, server)));
    }

    private static void acknowledge(Ack ack, IPayloadContext context) {
        MCA.getServer().ifPresent(server -> ServerPolicyHandshake.acknowledge(context.connection(), server, ack,
                context::reply, () -> context.finishCurrentTask(TASK)));
    }

    private static void receive(Snapshot snapshot, IPayloadContext context) {
        if (!ServerPolicyHandshake.receive(context.connection(), snapshot)) return;
        if (context.protocol() == ConnectionProtocol.CONFIGURATION) {
            context.reply(new Ack(snapshot.revision()));
        } else {
            MCAClient.refreshPlayerDataDependentDimensions();
        }
    }

    static void sendCurrent(ServerPlayer player) {
        Connection connection = player.connection.getConnection();
        if (!connection.isMemoryConnection()) {
            ServerPolicyHandshake.sendCurrent(connection, player.server,
                    snapshot -> PacketDistributor.sendToPlayer(player, snapshot));
        }
    }

    private record PolicyTask(Connection connection, MinecraftServer server) implements ConfigurationTask {
        @Override
        public void start(Consumer<Packet<?>> sender) {
            ServerPolicyHandshake.sendInitial(connection, server, snapshot ->
                    sender.accept(new ClientboundCustomPayloadPacket(snapshot)));
        }

        @Override
        public Type type() {
            return TASK;
        }
    }
}
