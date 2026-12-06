package net.conczin.mca.network.c2s;

import io.netty.handler.codec.DecoderException;
import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.s2c.AppearanceCatalogSync;
import net.conczin.mca.network.s2c.AppearanceClothingUpdate;
import net.conczin.mca.network.s2c.AppearanceHairUpdate;
import net.conczin.mca.server.world.data.CustomClothingManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public record RemoveCustomClothingMessage(Type kind, String identifier) implements HandleablePayload {
    public static final CustomPacketPayload.Type<RemoveCustomClothingMessage> TYPE = new CustomPacketPayload.Type<>(MCA.locate("remove_custom_clothing"));
    public static final StreamCodec<FriendlyByteBuf, RemoveCustomClothingMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.INT.map(Type::fromOrdinal, Type::ordinal), RemoveCustomClothingMessage::kind,
            ByteBufCodecs.stringUtf8(AddCustomClothingMessage.MAX_ID_LENGTH), RemoveCustomClothingMessage::identifier,
            RemoveCustomClothingMessage::new
    );

    public RemoveCustomClothingMessage(Type kind, Identifier identifier) {
        this(kind, String.valueOf(identifier));
    }

    @Override
    public void handleServer(ServerPlayer player) {
        if (!CustomClothingManager.canManage(player) || !AddCustomClothingMessage.isValidLibraryId(identifier)) {
            return;
        }

        var server = player.level().getServer();
        if (kind == Type.CLOTHING) {
            if (CustomClothingManager.getClothing(server).removeEntry(identifier)) {
                AppearanceCatalogSync.broadcastChange(server, AppearanceClothingUpdate.current(server, identifier),
                        AppearanceCatalogSync.fittingSnapshot(server, null));
            }
        } else if (kind == Type.HAIR) {
            if (CustomClothingManager.getHair(server).removeEntry(identifier)) {
                AppearanceCatalogSync.broadcastChange(server, AppearanceHairUpdate.current(server, identifier),
                        AppearanceCatalogSync.fittingSnapshot(server, null));
            }
        }
    }

    @Override
    public CustomPacketPayload.Type<RemoveCustomClothingMessage> type() {
        return TYPE;
    }

    public enum Type {
        CLOTHING,
        HAIR;

        private static final Type[] VALUES = values();

        private static Type fromOrdinal(int ordinal) {
            if (ordinal < 0 || ordinal >= VALUES.length) {
                throw new DecoderException("Invalid custom clothing removal type: " + ordinal);
            }
            return VALUES[ordinal];
        }
    }
}
