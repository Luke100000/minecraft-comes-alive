package net.conczin.mca.network.s2c;

import net.conczin.mca.ClientProxy;
import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.player.Player;

public record AppearanceCatalogUnavailable() implements HandleablePayload {
    public static final AppearanceCatalogUnavailable INSTANCE = new AppearanceCatalogUnavailable();
    public static final CustomPacketPayload.Type<AppearanceCatalogUnavailable> TYPE =
            new CustomPacketPayload.Type<>(MCA.locate("appearance_catalog_unavailable"));
    public static final StreamCodec<FriendlyByteBuf, AppearanceCatalogUnavailable> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    @Override
    public void handle(Player player) {
        ClientProxy.getNetworkHandler().handleAppearanceCatalogUnavailable();
    }

    @Override
    public CustomPacketPayload.Type<AppearanceCatalogUnavailable> type() {
        return TYPE;
    }
}
