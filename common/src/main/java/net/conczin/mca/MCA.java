package net.conczin.mca;

import net.conczin.mca.server.AsyncStructureLocator;
import net.conczin.mca.server.ServerInteractionManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class MCA {
    public static final String MOD_ID = "mca";
    public static final Logger LOGGER = LogManager.getLogger();

    public static Map<String, String> storage = new HashMap<>();
    public static String language;
    public static PlatformHelper platformHelper = new PlatformHelper();
    private static volatile MinecraftServer server;
    private static AsyncStructureLocator structureLocator;
    private static AsyncStructureLocator.RetiringWorker retiringLocatorWorker;

    public static ResourceLocation locate(String id) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, id);
    }

    public static boolean isBlankString(String string) {
        return string == null || string.trim().isEmpty();
    }

    public static Optional<MinecraftServer> getServer() {
        return Optional.ofNullable(server);
    }

    public static void startServer(MinecraftServer server) {
        Config.SERVER_SPEC.openWorld(server);
        if (retiringLocatorWorker != null && retiringLocatorWorker.isTerminated()) {
            retiringLocatorWorker = null;
        }
        if (retiringLocatorWorker != null) {
            LOGGER.warn("Previous structure locator has not terminated; starting the server with "
                    + "structure lookups unavailable until the old worker exits");
        }
        structureLocator = new AsyncStructureLocator(server, retiringLocatorWorker);
        MCA.server = server;
    }

    public static void stopServer(MinecraftServer server) {
        if (MCA.server == server) {
            ServerInteractionManager.getInstance().clearPendingRelationshipRequests();
            var retiring = structureLocator.retire();
            // A server that was blocked for its entire life never supersedes the older worker.
            if (retiringLocatorWorker == null || retiringLocatorWorker.isTerminated()) {
                retiringLocatorWorker = retiring.isTerminated() ? null : retiring;
            }
            structureLocator = null;
            MCA.server = null;
        }
    }

    public static void finishServerStop(MinecraftServer server) {
        // A failed startup/crashed run can reach STOPPED without the normal STOPPING hook.
        stopServer(server);
        Config.SERVER_SPEC.closeWorld(server);
        if (MCA.server == null && retiringLocatorWorker != null && retiringLocatorWorker.finishStopping(server)) {
            retiringLocatorWorker = null;
        }
    }

    public static AsyncStructureLocator getStructureLocator() {
        return structureLocator;
    }

    public interface RegisterHelper<T> {
        void register(ResourceLocation name, T value);
    }

    public interface AttributeRegisterHelper {
        void register(EntityType<? extends LivingEntity> entity, AttributeSupplier.Builder attributes);
    }
}
