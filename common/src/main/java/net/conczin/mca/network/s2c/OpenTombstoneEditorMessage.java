package net.conczin.mca.network.s2c;

import net.conczin.mca.ClientProxy;
import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.player.Player;

public record OpenTombstoneEditorMessage(BlockPos pos) implements HandleablePayload {
    public static final CustomPacketPayload.Type<OpenTombstoneEditorMessage> TYPE = new CustomPacketPayload.Type<>(MCA.locate("open_tombstone_editor"));
    public static final StreamCodec<FriendlyByteBuf, OpenTombstoneEditorMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, OpenTombstoneEditorMessage::pos,
            OpenTombstoneEditorMessage::new
    );

    @Override
    public void handle(Player player) {
        ClientProxy.getNetworkHandler().handleTombstoneEditor(this);
    }

    @Override
    public CustomPacketPayload.Type<OpenTombstoneEditorMessage> type() {
        return TYPE;
    }
}
