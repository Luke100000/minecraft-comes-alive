package net.conczin.mca;

import net.conczin.mca.entity.ai.chatAI.ChatAI;
import net.conczin.mca.server.AsyncStructureLocator;
import net.conczin.mca.server.ServerInteractionManager;
import net.minecraft.resources.Identifier;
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
    private static MinecraftServer server;
    private static AsyncStructureLocator structureLocator;
    private static AsyncStructureLocator.RetiringWorker retiringLocatorWorker;

    public static Identifier locate(String id) {
        return Identifier.fromNamespaceAndPath(MOD_ID, id);
    }

    public static boolean isBlankString(String string) {
        return string == null || string.trim().isEmpty();
    }

    private static final java.util.regex.Pattern COMBINING_MARKS = java.util.regex.Pattern.compile("\\p{M}");

    public static String normalizeString(String string) {
        if (string == null) {
            return "";
        }
        String normalized = java.text.Normalizer.normalize(string, java.text.Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(normalized).replaceAll("").toLowerCase(java.util.Locale.ROOT);
    }

    public static Optional<MinecraftServer> getServer() {
        return Optional.ofNullable(server);
    }

    public static void startServer(MinecraftServer server) {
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
            ChatAI.clearServerSession();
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
        if (MCA.server == null && retiringLocatorWorker != null && retiringLocatorWorker.finishStopping(server)) {
            retiringLocatorWorker = null;
        }
    }

    public static AsyncStructureLocator getStructureLocator() {
        return structureLocator;
    }

    public interface RegisterHelper<T> {
        void register(Identifier name, T value);
    }

    public interface AttributeRegisterHelper {
        void register(EntityType<? extends LivingEntity> entity, AttributeSupplier.Builder attributes);
    }
}
