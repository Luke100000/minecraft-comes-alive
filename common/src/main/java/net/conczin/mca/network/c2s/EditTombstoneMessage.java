package net.conczin.mca.network.c2s;

import net.conczin.mca.MCA;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.network.HandleablePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public record EditTombstoneMessage(BlockPos pos, String text) implements HandleablePayload {
    public static final CustomPacketPayload.Type<EditTombstoneMessage> TYPE = new CustomPacketPayload.Type<>(MCA.locate("edit_tombstone"));
    public static final int MAX_TEXT_LENGTH = 120;
    private static final double MAX_DISTANCE_SQR = 8 * 8;
    public static final StreamCodec<FriendlyByteBuf, EditTombstoneMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, EditTombstoneMessage::pos,
            ByteBufCodecs.stringUtf8(MAX_TEXT_LENGTH), EditTombstoneMessage::text,
            EditTombstoneMessage::new
    );

    @Override
    public void handleServer(ServerPlayer player) {
        if (!player.level().isLoaded(pos) || player.distanceToSqr(pos.getCenter()) > MAX_DISTANCE_SQR) {
            return;
        }
        TombstoneBlock.Data.of(player.level().getBlockEntity(pos)).ifPresent(data -> data.setText(sanitize(text)));
    }

    static String sanitize(String text) {
        return text.replaceAll("[\\p{Cntrl}&&[^\n]]", "").strip();
    }

    @Override
    public CustomPacketPayload.Type<EditTombstoneMessage> type() {
        return TYPE;
    }
}
