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

import java.util.Optional;

public record EditTombstoneMessage(BlockPos pos, Optional<String> text) implements HandleablePayload {
    public static final CustomPacketPayload.Type<EditTombstoneMessage> TYPE = new CustomPacketPayload.Type<>(MCA.locate("edit_tombstone"));
    public static final int MAX_TEXT_LENGTH = 120;
    public static final StreamCodec<FriendlyByteBuf, EditTombstoneMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, EditTombstoneMessage::pos,
            ByteBufCodecs.optional(ByteBufCodecs.stringUtf8(MAX_TEXT_LENGTH)), EditTombstoneMessage::text,
            EditTombstoneMessage::new
    );

    @Override
    @SuppressWarnings("deprecation")
    public void handleServer(ServerPlayer player) {
        if (!player.serverLevel().hasChunkAt(pos)) {
            return;
        }
        TombstoneBlock.Data.of(player.serverLevel().getBlockEntity(pos)).ifPresent(data ->
                data.finishEditing(player, text.filter(value -> value.length() <= MAX_TEXT_LENGTH).map(EditTombstoneMessage::sanitize)));
    }

    static String sanitize(String text) {
        return text.replaceAll("[\\p{Cntrl}&&[^\n]]", "").strip();
    }

    @Override
    public CustomPacketPayload.Type<EditTombstoneMessage> type() {
        return TYPE;
    }
}
