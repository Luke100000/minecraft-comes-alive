package net.conczin.mca.network.c2s;

import net.conczin.mca.MCA;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.network.HandleablePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

public record EditTombstoneMessage(BlockPos pos, Optional<String> text) implements HandleablePayload {
    public static final CustomPacketPayload.Type<EditTombstoneMessage> TYPE = new CustomPacketPayload.Type<>(MCA.locate("edit_tombstone"));
    public static final int MAX_TEXT_LENGTH = TombstoneBlock.Data.MAX_TEXT_LENGTH;
    public static final StreamCodec<FriendlyByteBuf, EditTombstoneMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, EditTombstoneMessage::pos,
            ByteBufCodecs.optional(ByteBufCodecs.stringUtf8(MAX_TEXT_LENGTH)), EditTombstoneMessage::text,
            EditTombstoneMessage::new
    );

    @Override
    public void handleServer(ServerPlayer player) {
        ServerLevel level = player.level();
        if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof TombstoneBlock.Data grave) {
            grave.finishEditing(player, text);
        }
    }

    @Override
    public CustomPacketPayload.Type<EditTombstoneMessage> type() {
        return TYPE;
    }
}
