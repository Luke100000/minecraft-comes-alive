package net.conczin.mca.gametest;

import net.conczin.mca.MCA;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * GameTestServer always writes chunks synchronously, and on a real disk the tests create them faster than that.
 * The unwritten ones pile up until the heap is full, so let the writer catch up regularly.
 */
@EventBusSubscriber(modid = MCA.MOD_ID)
public final class GameTestChunkWrites {
    private GameTestChunkWrites() {
    }

    @SubscribeEvent
    public static void flush(ServerTickEvent.Post event) {
        if (Boolean.getBoolean("mca.gametest.enabled") && event.getServer().getTickCount() % 100 == 0) {
            event.getServer().getAllLevels().forEach(level -> level.getChunkSource().chunkMap.synchronize(true).join());
        }
    }
}
