package net.conczin.mca;

import net.conczin.mca.resources.ServerAppearanceCatalog;
import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PlatformHelper {
    private final Map<String, Boolean> modCache = new ConcurrentHashMap<>();

    final public boolean isModLoaded(String namespace) {
        return modCache.computeIfAbsent(namespace, this::isModLoadedUncached);
    }

    protected boolean isModLoadedUncached(String namespace) {
        return false;
    }

    public boolean isDevelopmentEnvironment() {
        return false;
    }

    public String getModVersion() {
        return "unknown";
    }

    public ServerAppearanceCatalog getServerAppearanceCatalog(MinecraftServer server) {
        throw new IllegalStateException("No server appearance catalog provider");
    }
}
