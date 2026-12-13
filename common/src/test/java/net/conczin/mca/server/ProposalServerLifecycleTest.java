package net.conczin.mca.server;

import com.mojang.authlib.GameProfile;
import net.conczin.mca.MCA;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProposalServerLifecycleTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void replacementSaveDoesNotRecognizePreviousPlayersPendingProposal() throws ReflectiveOperationException {
        Field uf = Unsafe.class.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        var unsafe = (Unsafe) uf.get(null);
        MinecraftServer first = server(unsafe);
        MinecraftServer next = server(unsafe);
        var receiver = player(unsafe);
        var proposer = player(unsafe);
        var manager = ServerInteractionManager.getInstance();
        Field field = ServerInteractionManager.class.getDeclaredField("proposals");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<UUID, List<UUID>> proposals = (Map<UUID, List<UUID>>) field.get(manager);
        try {
            MCA.startServer(first);
            // Seed one open offer without loading a real world or persisting either player's data.
            proposals.put(receiver.id, new ArrayList<>(List.of(proposer.id)));
            MCA.stopServer(first);
            MCA.finishServerStop(first);
            MCA.startServer(next);
            manager.rejectProposal(receiver, proposer);
            assertEquals("server.noProposal", receiver.lastMessage,
                    "the same players in a new save must not see the old proposal");
        } finally {
            proposals.remove(receiver.id);
            MCA.getServer().ifPresent(MCA::finishServerStop);
        }
    }

    private static MinecraftServer server(Unsafe unsafe) throws ReflectiveOperationException {
        MinecraftServer server = (MinecraftServer) unsafe.allocateInstance(DedicatedServer.class);
        Field thread = MinecraftServer.class.getDeclaredField("serverThread");
        thread.setAccessible(true);
        thread.set(server, Thread.currentThread());
        return server;
    }

    private static TestPlayer player(Unsafe unsafe) throws InstantiationException {
        TestPlayer player = (TestPlayer) unsafe.allocateInstance(TestPlayer.class);
        player.id = UUID.randomUUID();
        return player;
    }

    private static final class TestPlayer extends ServerPlayer {
        private UUID id;
        private String lastMessage;
        private TestPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation client) {
            super(server, level, profile, client);
        }
        @Override public UUID getUUID() { return id; }
        @Override public String getScoreboardName() { return id.toString(); }
        @Override public Component getDisplayName() { return Component.literal(getScoreboardName()); }
        @Override public void sendSystemMessage(Component msg) {
            lastMessage = ((TranslatableContents) msg.getContents()).getKey();
        }
    }
}
