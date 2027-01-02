package net.conczin.mca;

import net.conczin.mca.entity.VillagerLike;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MCAClientRendererPolicyTest {
    private static final Map<UUID, VillagerLike<?>> playerData = clientState("playerData");
    private static final Set<UUID> playerDataRequests = clientState("playerDataRequests");
    private final UUID playerId = UUID.randomUUID();
    private final CountingBlacklist blacklist = new CountingBlacklist();
    private final String installedMod = "mca_lookup_test_" + UUID.randomUUID().toString().replace("-", "");
    private Map<String, String> previousBlacklist;
    private PlatformHelper previousPlatform;
    private boolean previousPlayerModel;
    private boolean previousForceModel;
    private boolean previousShaders;
    private boolean previousEyeScaling;
    private boolean previousHitboxScaling;

    @BeforeAll
    static void bootstrap() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @BeforeEach
    void setUp() {
        Config config = Config.getInstance();
        previousBlacklist = config.playerRendererBlacklist;
        previousPlayerModel = config.enableVillagerPlayerModel;
        previousForceModel = config.forceVillagerPlayerModel;
        previousShaders = config.enablePlayerShaders;
        previousEyeScaling = config.scaleEyeHeightWithPlayerHeight;
        previousHitboxScaling = Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth;
        config.playerRendererBlacklist = blacklist;
        config.enableVillagerPlayerModel = true;
        config.forceVillagerPlayerModel = false;
        config.enablePlayerShaders = true;
        previousPlatform = MCA.platformHelper;
        MCA.platformHelper = new PlatformHelper() {
            @Override
            protected boolean isModLoadedUncached(String namespace) {
                return namespace.equals(installedMod);
            }
        };
        blacklist.put("mca_lookup_test_absent", "all");
        playerDataRequests.add(playerId);
        playerData.put(playerId, playerData(VillagerLike.PlayerModel.VILLAGER));
    }

    @AfterEach
    void tearDown() {
        Config config = Config.getInstance();
        config.playerRendererBlacklist = previousBlacklist;
        config.enableVillagerPlayerModel = previousPlayerModel;
        config.forceVillagerPlayerModel = previousForceModel;
        config.enablePlayerShaders = previousShaders;
        MCA.platformHelper = previousPlatform;
        config.scaleEyeHeightWithPlayerHeight = previousEyeScaling;
        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = previousHitboxScaling;
        playerData.remove(playerId);
        playerDataRequests.remove(playerId);
    }

    @Test
    void rendererLookupDoesNotRepeatTheCompatibilityScanInsideTheDataLookup() {
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isPresent());
        assertEquals(1, blacklist.scans);

        blacklist.scans = 0;
        assertTrue(MCAClient.useGeneticsRenderer(playerId));
        assertEquals(1, blacklist.scans);
    }

    @Test
    void rendererChecksRespectLiveConfigurationAndPlayerModelChanges() {
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isPresent());
        Config.getInstance().enableVillagerPlayerModel = false;
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isEmpty());

        Config.getInstance().enableVillagerPlayerModel = true;
        blacklist.put(installedMod, "arms");
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isPresent());

        playerData.put(playerId, playerData(VillagerLike.PlayerModel.PLAYER));
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isEmpty());
        assertTrue(MCAClient.useGeneticsRenderer(playerId));

        playerData.put(playerId, playerData(VillagerLike.PlayerModel.VANILLA));
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isEmpty());
        assertFalse(MCAClient.useGeneticsRenderer(playerId));
    }

    @Test
    void visualEyeHeightFollowsRenderedGenetics() {
        Config config = Config.getInstance();
        config.scaleEyeHeightWithPlayerHeight = true;
        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = false;
        float original = 1.62F;
        assertEquals(original * 1.2F, MCAClient.scalePlayerEyeHeight(playerId, original));

        config.enableVillagerPlayerModel = false;
        assertEquals(original, MCAClient.scalePlayerEyeHeight(playerId, original));
        config.enableVillagerPlayerModel = true;
        blacklist.put(installedMod, "block_player");
        assertEquals(original, MCAClient.scalePlayerEyeHeight(playerId, original));

        blacklist.clear();
        playerData.put(playerId, playerData(VillagerLike.PlayerModel.VANILLA));
        assertEquals(original, MCAClient.scalePlayerEyeHeight(playerId, original));
        playerData.put(playerId, playerData(VillagerLike.PlayerModel.PLAYER));
        assertEquals(original * 1.2F, MCAClient.scalePlayerEyeHeight(playerId, original));
        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = true;
        assertEquals(original, MCAClient.scalePlayerEyeHeight(playerId, original));
        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = false;
        config.scaleEyeHeightWithPlayerHeight = false;
        assertEquals(original, MCAClient.scalePlayerEyeHeight(playerId, original));
    }

    @Test
    void disabledRenderingOnlyNeedsPlayerDataForPhysicalScaling() {
        Config config = Config.getInstance();
        config.enableVillagerPlayerModel = false;
        config.scaleEyeHeightWithPlayerHeight = true;
        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = false;
        assertTrue(MCAClient.getPlayerData(playerId).isEmpty());

        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = true;
        assertSame(playerData.get(playerId), MCAClient.getPlayerData(playerId).orElseThrow());
        assertSame(playerData.get(playerId), MCAClient.getGeneticsRendererData(playerId).orElseThrow());
        assertTrue(MCAClient.getRenderedGeneticsPlayerData(playerId).isEmpty());

        config.scaleEyeHeightWithPlayerHeight = false;
        assertSame(playerData.get(playerId), MCAClient.getPlayerData(playerId).orElseThrow());
        Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth = false;
        assertTrue(MCAClient.getPlayerData(playerId).isEmpty());
        assertTrue(playerDataRequests.contains(playerId));
    }

    @Test
    void blacklistCategoriesAndInPlaceEditsRemainLive() {
        blacklist.put(installedMod, "block_player");
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isEmpty());
        assertTrue(MCAClient.isVillagerRendererAllowed());

        blacklist.put(installedMod, "block_villager");
        assertTrue(MCAClient.getRenderedVillagerPlayerData(playerId).isPresent());
        assertFalse(MCAClient.isVillagerRendererAllowed());

        blacklist.put(installedMod, "all");
        assertFalse(MCAClient.isPlayerRendererAllowed());
        assertFalse(MCAClient.isVillagerRendererAllowed());

        blacklist.put(installedMod, "color_blind_shader");
        assertFalse(MCAClient.areShadersAllowed("color_blind_shader"));
        assertTrue(MCAClient.areShadersAllowed("sirben_shader"));
        blacklist.put(installedMod, "shaders");
        assertFalse(MCAClient.areShadersAllowed("sirben_shader"));
        blacklist.remove(installedMod);
        assertTrue(MCAClient.areShadersAllowed("sirben_shader"));
    }

    @SuppressWarnings("unchecked")
    private static <T> T clientState(String name) {
        try {
            Field field = MCAClient.class.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Unable to prepare MCA client state", e);
        }
    }

    private static VillagerLike<?> playerData(VillagerLike.PlayerModel model) {
        return (VillagerLike<?>) Proxy.newProxyInstance(VillagerLike.class.getClassLoader(),
                new Class<?>[]{VillagerLike.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getPlayerModel")) {
                        return model;
                    }
                    if (method.getName().equals("getVisualVerticalScaleFactor")) {
                        return 1.2F;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class CountingBlacklist extends LinkedHashMap<String, String> {
        private int scans;

        @Override
        public Set<Map.Entry<String, String>> entrySet() {
            scans++;
            return super.entrySet();
        }
    }
}
