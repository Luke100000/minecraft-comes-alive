package net.conczin.mca.config;

import net.conczin.mca.Config;
import net.conczin.mca.config.ServerPolicyPayloads.Ack;
import net.conczin.mca.config.ServerPolicyPayloads.Snapshot;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@PrefixGameTestTemplate(false)
public final class ServerPolicyGameTests {
    private ServerPolicyGameTests() {}

    @GameTest(batch = "mca_server_policy", templateNamespace = "minecraft", template = "bastion/blocks/air")
    public static void joinAcknowledgesTheCurrentRevisionAfterLiveUpdate(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var connection = new TestConnection();
        var other = new TestConnection();
        List<Snapshot> sent = new ArrayList<>();
        var completed = new AtomicInteger();
        boolean previous = Config.SERVER.useMCAVoices.get();
        try {
            ServerPolicyHandshake.sendInitial(connection, server, sent::add);
            long initial = sent.getFirst().revision();
            ServerPolicyHandshake.acknowledge(other, server, new Ack(initial), sent::add, completed::incrementAndGet);
            helper.assertTrue(other.rejected && completed.get() == 0, "another connection advanced the task");

            Config.SERVER.useMCAVoices.setSaved(!previous);
            helper.assertTrue(Config.SERVER_SPEC.refreshWorld(server), "the live edit did not change the running policy");
            ServerPolicyHandshake.acknowledge(connection, server, new Ack(initial), sent::add, completed::incrementAndGet);
            helper.assertTrue(sent.size() == 2 && !connection.rejected && completed.get() == 0,
                    "the task should send the latest revision before completing");
            long current = sent.getLast().revision();
            helper.assertTrue(current > initial, "the resend did not include the live policy edit");

            ServerPolicyHandshake.acknowledge(connection, server, new Ack(current), sent::add, completed::incrementAndGet);
            helper.assertTrue(completed.get() == 1 && !connection.rejected, "the current acknowledgement did not finish the task");
            ServerPolicyHandshake.acknowledge(connection, server, new Ack(current), sent::add, completed::incrementAndGet);
            helper.assertTrue(completed.get() == 1 && connection.rejected, "a duplicate acknowledgement advanced the task");
        } finally {
            Config.SERVER.useMCAVoices.setSaved(previous);
            Config.SERVER_SPEC.refreshWorld(server);
        }
        helper.succeed();
    }

    private static final class TestConnection extends Connection {
        private boolean rejected;

        private TestConnection() {
            super(PacketFlow.SERVERBOUND);
        }

        @Override
        public void disconnect(Component reason) {
            rejected = true;
        }
    }
}
