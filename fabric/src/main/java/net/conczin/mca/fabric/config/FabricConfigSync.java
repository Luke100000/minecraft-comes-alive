package net.conczin.mca.fabric.config;

import net.conczin.mca.Config;
import net.conczin.mca.MCAClient;
import net.conczin.mca.config.ServerPolicyHandshake;
import net.conczin.mca.config.ServerPolicyPayloads;
import net.conczin.mca.config.ServerPolicyPayloads.Ack;
import net.conczin.mca.config.ServerPolicyPayloads.Snapshot;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;

import java.util.function.Consumer;

public final class FabricConfigSync {
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type("mca:server_policy");

    private FabricConfigSync() {}

    public static void initializeCommon() {
        PayloadTypeRegistry.configurationS2C().register(Snapshot.TYPE, Snapshot.CODEC);
        PayloadTypeRegistry.configurationC2S().register(Ack.TYPE, Ack.CODEC);
        PayloadTypeRegistry.playS2C().register(Snapshot.TYPE, Snapshot.CODEC);
        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            if (handler.connection.isMemoryConnection()) return;
            if (!ServerConfigurationNetworking.canSend(handler, Snapshot.TYPE)) {
                handler.disconnect(ServerPolicyPayloads.VERSION_MISMATCH);
                return;
            }
            handler.addTask(new PolicyTask(handler, server));
        });
        ServerConfigurationNetworking.registerGlobalReceiver(Ack.TYPE, (ack, context) -> {
            var handler = context.networkHandler();
            var server = context.server();
            server.execute(() -> {
                if (handler.connection.isConnected()) {
                    ServerPolicyHandshake.acknowledge(handler.connection, server, ack,
                            context.responseSender()::sendPacket, () -> handler.completeTask(TASK));
                }
            });
        });
        Config.onWorldPolicyUpdate(server -> {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) sendCurrent(player);
        });
    }

    public static void initializeClient() {
        ClientConfigurationNetworking.registerGlobalReceiver(Snapshot.TYPE, (snapshot, context) ->
                context.client().execute(() -> {
                    if (ServerPolicyHandshake.receive(context.networkHandler().connection, snapshot)) {
                        context.responseSender().sendPacket(new Ack(snapshot.revision()));
                    }
                }));
        ClientPlayNetworking.registerGlobalReceiver(Snapshot.TYPE, (snapshot, context) -> {
            if (ServerPolicyHandshake.receive(context.player().connection.getConnection(), snapshot)) {
                MCAClient.refreshPlayerDataDependentDimensions();
            }
        });
    }

    public static void sendCurrent(ServerPlayer player) {
        if (!player.connection.connection.isMemoryConnection() && ServerPlayNetworking.canSend(player, Snapshot.TYPE)) {
            ServerPolicyHandshake.sendCurrent(player.connection.connection, player.server,
                    snapshot -> ServerPlayNetworking.send(player, snapshot));
        }
    }

    private record PolicyTask(ServerConfigurationPacketListenerImpl handler, MinecraftServer server)
            implements ConfigurationTask {
        @Override
        public void start(Consumer<Packet<?>> sender) {
            ServerPolicyHandshake.sendInitial(handler.connection, server, snapshot ->
                    sender.accept(ServerConfigurationNetworking.createS2CPacket(snapshot)));
        }

        @Override
        public Type type() {
            return TASK;
        }
    }
}
