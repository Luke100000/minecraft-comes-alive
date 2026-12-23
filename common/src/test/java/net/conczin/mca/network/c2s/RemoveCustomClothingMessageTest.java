package net.conczin.mca.network.c2s;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RemoveCustomClothingMessageTest {
    @Test
    void invalidOrdinalIsRejected() {
        var codec = RemoveCustomClothingMessage.STREAM_CODEC;
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int ordinal : new int[]{-1, RemoveCustomClothingMessage.Type.values().length}) {
                buffer.clear();
                buffer.writeInt(ordinal);
                buffer.writeUtf("immersive_library:42");
                assertThrows(DecoderException.class, () -> codec.decode(buffer));
            }
            for (var kind : RemoveCustomClothingMessage.Type.values()) {
                buffer.clear();
                var message = new RemoveCustomClothingMessage(kind, "immersive_library:42");
                codec.encode(buffer, message);
                assertEquals(kind.ordinal(), buffer.getInt(0));
                assertEquals(message, codec.decode(buffer));
            }
        } finally {
            buffer.release();
        }
    }
}
