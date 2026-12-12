package net.conczin.mca.network.c2s;

import net.conczin.mca.MCA;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.s2c.CivilRegistryResponse;
import net.conczin.mca.network.s2c.CivilRegistryResponse.JournalId;
import net.conczin.mca.server.world.data.CivilRegistryManager;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** from counts source entries consumed; snapshotSize excludes entries prepended since this book opened. */
public record CivilRegistryPageRequest(int index, int from, int snapshotSize, Optional<JournalId> journal) implements HandleablePayload {
    public static final CustomPacketPayload.Type<CivilRegistryPageRequest> TYPE = new Type<>(MCA.locate("civil_registry_page_request_v3"));
    public static final StreamCodec<FriendlyByteBuf, CivilRegistryPageRequest> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.INT, CivilRegistryPageRequest::index, ByteBufCodecs.INT, CivilRegistryPageRequest::from,
            ByteBufCodecs.INT, CivilRegistryPageRequest::snapshotSize,
            ByteBufCodecs.optional(JournalId.STREAM_CODEC), CivilRegistryPageRequest::journal, CivilRegistryPageRequest::new);

    public CivilRegistryResponse read(JournalId source, CivilRegistryManager entries) {
        return read(source, List.of(entries));
    }

    private CivilRegistryResponse read(JournalId source, List<CivilRegistryManager> history) {
        int size = history.stream().mapToInt(CivilRegistryManager::entryCount).sum();
        int snapshot = snapshotSize == -1 && from == 0 ? size : snapshotSize;
        if (from < 0 || snapshot < 0 || snapshot > size || from > snapshot) {
            return new CivilRegistryResponse(index, 0, Optional.of(source), List.of());
        }
        int start = size - snapshot + from;
        List<Component> lines = new ArrayList<>(CivilRegistryManager.PAGE_ENTRIES);
        for (var section : history) {
            int entries = section.entryCount();
            if (start >= entries) {
                start -= entries;
                continue;
            }
            lines.addAll(section.getPage(start, start + CivilRegistryManager.PAGE_ENTRIES - lines.size()));
            if (lines.size() == CivilRegistryManager.PAGE_ENTRIES) break;
            start = 0;
        }
        return new CivilRegistryResponse(index, snapshot, Optional.of(source), lines);
    }

    @Override
    public void handleServer(ServerPlayer player) {
        var level = player.serverLevel();
        boolean opening = from == 0 && snapshotSize == -1 && journal.isEmpty();
        // Resolve only the player's current server-side village. A cursor never grants access to a village.
        var result = PlayerSaveData.get(player).getLastSeenVillage(VillageManager.get(level)).flatMap(village -> {
            var current = new JournalId(level.dimension().location(), village.getId());
            if (!opening && (snapshotSize < 0 || from < 0 || from > snapshotSize || journal.filter(current::equals).isEmpty())) {
                return Optional.empty();
            }
            return village.getCivilRegistry().flatMap(entries -> (opening
                    ? Optional.of(entries.openReader(player, village))
                    : entries.continueReader(player, village))
                    .map(history -> read(current, history)));
        }).orElseGet(() -> new CivilRegistryResponse(index, 0, Optional.empty(), List.of()));
        Network.sendToPlayer(result, player);
    }

    @Override public CustomPacketPayload.Type<CivilRegistryPageRequest> type() { return TYPE; }
}
