package net.conczin.mca.network.s2c;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import net.conczin.mca.ClientProxy;
import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.Network;
import net.conczin.mca.resources.ClothingList;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.ServerAppearanceCatalog;
import net.conczin.mca.resources.data.skin.*;
import net.conczin.mca.server.world.data.CustomClothingManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Full server-authoritative appearance catalog sent on player join and datapack reload.
 * Custom clothing and hair mutations use per-entry appearance updates.
 */
public record AppearanceCatalogSync(
        HashMap<String, Clothing> clothing,
        HashMap<String, BodySkin> bodySkins,
        HashMap<String, LayeredHair> layeredHair,
        HashMap<String, HairStyle> hairStyles,
        HashMap<String, Hair> hair,
        HashMap<Identifier, EyeDefinition> eyes
) implements HandleablePayload {
    // Keep the entire snapshot within Minecraft's clientbound custom-payload allowance.
    private static final int MAX_PAYLOAD_BYTES = 1_048_576;
    private static final int MAX_ENTRIES_PER_CATEGORY = 4096;
    // Play callbacks use the server thread and the connection survives a player respawn.
    private static final Set<ServerGamePacketListenerImpl> UNAVAILABLE_CONNECTIONS = new HashSet<>();
    public static final CustomPacketPayload.Type<AppearanceCatalogSync> TYPE =
            new CustomPacketPayload.Type<>(MCA.locate("appearance_catalog_sync"));
    private static final StreamCodec<FriendlyByteBuf, AppearanceCatalogSync> CONTENTS_CODEC = StreamCodec.composite(
            entryMap(Clothing.STREAM_CODEC), AppearanceCatalogSync::clothing,
            entryMap(BodySkin.STREAM_CODEC), AppearanceCatalogSync::bodySkins,
            entryMap(LayeredHair.STREAM_CODEC), AppearanceCatalogSync::layeredHair,
            entryMap(HairStyle.STREAM_CODEC), AppearanceCatalogSync::hairStyles,
            entryMap(Hair.STREAM_CODEC), AppearanceCatalogSync::hair,
            ByteBufCodecs.map(AppearanceCatalogSync::newEntryMap, Identifier.STREAM_CODEC, EyeDefinition.STREAM_CODEC,
                    MAX_ENTRIES_PER_CATEGORY), AppearanceCatalogSync::eyes,
            AppearanceCatalogSync::new
    );
    public static final StreamCodec<FriendlyByteBuf, AppearanceCatalogSync> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public AppearanceCatalogSync decode(FriendlyByteBuf buffer) {
            if (buffer.readableBytes() > MAX_PAYLOAD_BYTES) {
                throw new DecoderException("Appearance catalog exceeds payload budget");
            }
            return CONTENTS_CODEC.decode(buffer);
        }

        @Override
        public void encode(FriendlyByteBuf buffer, AppearanceCatalogSync value) {
            int start = buffer.writerIndex();
            CONTENTS_CODEC.encode(buffer, value);
            if (buffer.writerIndex() - start > MAX_PAYLOAD_BYTES) {
                throw new EncoderException("Appearance catalog exceeds payload budget");
            }
        }
    };

    private static <T> StreamCodec<FriendlyByteBuf, HashMap<String, T>> entryMap(
            StreamCodec<? super FriendlyByteBuf, T> valueCodec) {
        return ByteBufCodecs.map(AppearanceCatalogSync::newEntryMap, ByteBufCodecs.STRING_UTF8, valueCodec,
                MAX_ENTRIES_PER_CATEGORY);
    }

    private static <K, V> HashMap<K, V> newEntryMap(int entries) {
        if (entries < 0) {
            throw new DecoderException("Negative appearance catalog entry count");
        }
        return new HashMap<>(entries);
    }

    private static AppearanceCatalogSync current(MinecraftServer server, @Nullable SkinListEntry replacement) {
        ServerAppearanceCatalog catalog = ServerAppearanceCatalog.current(server);

        Map<String, Clothing> customClothing = CustomClothingManager.getClothing(server).getEntries();
        if (replacement instanceof Clothing item) {
            customClothing = copy(customClothing);
            customClothing.put(item.getIdentifier(), item);
        }
        HashMap<String, Clothing> clothing = ClothingList.effectiveClothing(
                catalog.clothing().clothing, customClothing);
        HashMap<String, Hair> hair = copy(CustomClothingManager.getHair(server).getEntries());
        if (replacement instanceof Hair item) {
            hair.put(item.getIdentifier(), item);
        }
        HashMap<String, HairStyle> hairStyles = catalog.hairStyles().getAllStyles(hair);

        HashMap<String, BodySkin> bodySkins = copy(catalog.bodySkins().skins);
        HashMap<String, LayeredHair> layeredHair = copy(catalog.layeredHair().hair);
        HashMap<Identifier, EyeDefinition> eyes = copy(catalog.eyes().effectiveDefinitions());

        return new AppearanceCatalogSync(clothing, bodySkins, layeredHair, hairStyles, hair, eyes);
    }

    public static void sendToAll(MinecraftServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            return;
        }
        AppearanceCatalogSync snapshot = fittingSnapshot(server, null);
        for (ServerPlayer player : players) {
            sendSnapshot(player, snapshot);
        }
    }

    public static void send(ServerPlayer player) {
        sendSnapshot(player, fittingSnapshot(player.level().getServer(), null));
    }

    public static void forget(ServerGamePacketListenerImpl connection) {
        UNAVAILABLE_CONNECTIONS.remove(connection);
    }

    private static void sendSnapshot(ServerPlayer player, @Nullable AppearanceCatalogSync snapshot) {
        if (snapshot != null) {
            UNAVAILABLE_CONNECTIONS.remove(player.connection);
            Network.sendToPlayer(snapshot, player);
        } else if (UNAVAILABLE_CONNECTIONS.add(player.connection)) {
            MCA.LOGGER.warn("Appearance catalog is too large to synchronize with {}", player.getName().getString());
            Network.sendToPlayer(AppearanceCatalogUnavailable.INSTANCE, player);
        }
    }

    public static void broadcastChange(MinecraftServer server, HandleablePayload delta, @Nullable AppearanceCatalogSync snapshot) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (snapshot == null || UNAVAILABLE_CONNECTIONS.contains(player.connection)) {
                sendSnapshot(player, snapshot);
            } else {
                Network.sendToPlayer(delta, player);
            }
        }
    }

    public static @Nullable AppearanceCatalogSync fittingSnapshot(MinecraftServer server, @Nullable SkinListEntry replacement) {
        AppearanceCatalogSync snapshot = current(server, replacement);
        return snapshot.fitsPayload() ? snapshot : null;
    }

    private boolean fitsPayload() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer(1024, MAX_PAYLOAD_BYTES));
        try {
            CONTENTS_CODEC.encode(buffer, this);
            return true;
        } catch (EncoderException | IndexOutOfBoundsException oversized) {
            return false;
        } finally {
            buffer.release();
        }
    }

    private static <K, V> HashMap<K, V> copy(Map<K, V> source) {
        return new HashMap<>(source);
    }

    @Override
    public void handle(Player player) {
        ClientProxy.getNetworkHandler().handleAppearanceCatalogSync(this);
    }

    @Override
    public CustomPacketPayload.Type<AppearanceCatalogSync> type() {
        return TYPE;
    }
}
