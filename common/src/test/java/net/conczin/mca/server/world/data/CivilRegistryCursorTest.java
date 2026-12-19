package net.conczin.mca.server.world.data;

import io.netty.buffer.Unpooled;
import net.conczin.mca.network.c2s.CivilRegistryPageRequest;
import net.conczin.mca.network.s2c.CivilRegistryResponse.JournalId;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CivilRegistryCursorTest {
    private static final JournalId VILLAGE = new JournalId(ResourceLocation.withDefaultNamespace("overworld"), 12);

    @org.junit.jupiter.api.BeforeAll
    static void bootstrapMinecraft() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void initialAndBoundCursorsRoundTripWithoutLosingIdentity() {
        for (var request : List.of(new CivilRegistryPageRequest(3, 0, -1, Optional.empty()),
                new CivilRegistryPageRequest(4, 14, 17, Optional.of(VILLAGE)))) {
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                CivilRegistryPageRequest.STREAM_CODEC.encode(buf, request);
                assertEquals(request, CivilRegistryPageRequest.STREAM_CODEC.decode(buf));
                assertFalse(buf.isReadable());
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void outOfRangeCursorHasNoEntriesAndCannotAdvance() {
        var journal = new CivilRegistryManager((ServerLevel) null);
        journal.addText(Component.literal("entry"));
        for (var request : List.of(new CivilRegistryPageRequest(1, -1, 1, Optional.of(VILLAGE)),
                new CivilRegistryPageRequest(2, 2, 1, Optional.of(VILLAGE)),
                new CivilRegistryPageRequest(3, 0, 2, Optional.of(VILLAGE)))) {
            var result = request.read(VILLAGE, journal);
            assertTrue(result.lines().isEmpty());
            assertEquals(0, result.snapshotSize());
        }
    }
}
