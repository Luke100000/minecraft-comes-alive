package net.conczin.mca;

import net.conczin.mca.client.gui.BlueprintScreen;
import net.conczin.mca.client.gui.SkinLibraryScreen;
import net.conczin.mca.client.render.DynamicSkinCache;
import net.conczin.mca.client.render.layer.FaceLayer;
import net.conczin.mca.client.resources.ClientAppearanceCatalog;
import net.conczin.mca.client.tts.SpeechManager;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.network.Network;
import net.conczin.mca.network.c2s.ConfigRequest;
import net.conczin.mca.network.c2s.PlayerDataRequest;
import net.conczin.mca.registry.EntitiesMCA;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Player;

import java.util.*;

public class MCAClient {
    private static final Map<UUID, VillagerLike<?>> playerData = new HashMap<>();
    private static final Set<UUID> playerDataRequests = new HashSet<>();
    private static final DestinyManager destinyManager = new DestinyManager();
    private static VillagerEntityMCA fallbackVillager;
    private static boolean checkedLocalConfig;

    public static DestinyManager getDestinyManager() {
        return destinyManager;
    }

    public static void onLogin() {
        Config.setServerConfig(null);
        playerData.clear();
        playerDataRequests.clear();
        fallbackVillager = null;
        Network.sendToServer(new ConfigRequest());
        Player player = Minecraft.getInstance().player;
        if (player != null) {
            getPlayerData(player.getUUID());
        }
    }

    public static void onLogout() {
        playerData.clear();
        playerDataRequests.clear();
        fallbackVillager = null;
        ClientAppearanceCatalog.clear();
        FaceLayer.clearGeneratedEyeTextureCache();
        DynamicSkinCache.clear();
    }

    public static Optional<VillagerLike<?>> getPlayerData(UUID uuid) {
        if (!Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth && !isPlayerRendererAllowed()) {
            return Optional.empty();
        }

        return getOrRequestPlayerData(uuid);
    }

    private static Optional<VillagerLike<?>> getOrRequestPlayerData(UUID uuid) {
        if (!playerDataRequests.contains(uuid) && Minecraft.getInstance().getConnection() != null) {
            playerDataRequests.add(uuid);
            Network.sendToServer(new PlayerDataRequest(uuid));
        }
        return Optional.ofNullable(playerData.get(uuid));
    }

    public static VillagerLike<?> resolveVillager(Entity entity) {
        if (entity instanceof VillagerLike<?> villager) {
            return villager;
        }
        if (fallbackVillager == null || fallbackVillager.level() != entity.level()) {
            fallbackVillager = Objects.requireNonNull(
                    EntitiesMCA.MALE_VILLAGER.create(entity.level(), EntitySpawnReason.LOAD),
                    "Failed to create fallback MCA villager"
            );
        }
        return playerData.getOrDefault(entity.getUUID(), fallbackVillager);
    }

    public static boolean useExpandedPersonalityTranslations() {
        boolean isTTSPackActive = Minecraft.getInstance().getResourceManager().listPacks().anyMatch(pack -> {
            return pack.packId().contains("MCAVoices");
        });
        return !isTTSPackActive && Minecraft.getInstance().options.languageCode.equals("en_us") && !Config.getInstance().enableOnlineTTS;
    }

    public static float scalePlayerEyeHeight(UUID uuid, float original) {
        if (!Config.getInstance().scaleEyeHeightWithPlayerHeight
                || Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth) {
            return original;
        }
        return getRenderedGeneticsPlayerData(uuid)
                .map(villager -> original * villager.getVisualVerticalScaleFactor())
                .orElse(original);
    }

    public static boolean useGeneticsRenderer(UUID uuid) {
        return getRenderedGeneticsPlayerData(uuid).isPresent();
    }

    public static Optional<VillagerLike<?>> getRenderedGeneticsPlayerData(UUID uuid) {
        if (!isPlayerRendererAllowed()) {
            return Optional.empty();
        }
        return getOrRequestPlayerData(uuid).filter(data -> data.getPlayerModel() != VillagerLike.PlayerModel.VANILLA);
    }

    public static Optional<VillagerLike<?>> getRenderedVillagerPlayerData(UUID uuid) {
        if (!isPlayerRendererAllowed()) {
            return Optional.empty();
        }
        return getOrRequestPlayerData(uuid).filter(data -> data.getPlayerModel() == VillagerLike.PlayerModel.VILLAGER);
    }

    public static Optional<VillagerLike<?>> getGeneticsRendererData(UUID uuid) {
        return getPlayerData(uuid).filter(data -> data.getPlayerModel() != VillagerLike.PlayerModel.VANILLA);
    }

    public static void tickClient(Minecraft client) {
        showLocalConfigWarning(client);
        BlueprintScreen.maintainSessionState(client);
        destinyManager.tick(client);

        if (KeyBindings.SKIN_LIBRARY.consumeClick()) {
            Minecraft.getInstance().gui.setScreen(new SkinLibraryScreen());
        }

        SpeechManager.INSTANCE.tick(client);
    }

    private static void showLocalConfigWarning(Minecraft client) {
        if (checkedLocalConfig || !client.isGameLoadFinished() || client.gui.overlay() != null) {
            return;
        }

        checkedLocalConfig = true;
        if (Config.getInstance().isUsingTemporaryDefaults()) {
            SystemToast.add(client.gui.toastManager(), new SystemToast.SystemToastId(10_000L),
                    Component.translatable("mca.config.unreadable.title"),
                    Component.translatable("mca.config.unreadable.message"));
        }
    }

    public static void addPlayerData(UUID uuid, VillagerEntityMCA villager) {
        assignPlayerDataId(uuid, villager);
        playerData.put(uuid, villager);

        Minecraft client = Minecraft.getInstance();
        if (client.level != null) {
            Player player = client.level.getPlayerByUUID(uuid);
            if (player != null) {
                player.refreshDimensions();
            }
        }
    }

    private static void assignPlayerDataId(UUID uuid, VillagerEntityMCA villager) {
        try {
            villager.getId();
            return;
        } catch (IllegalStateException ignored) {
        }

        Minecraft client = Minecraft.getInstance();
        if (client.level != null) {
            Player player = client.level.getPlayerByUUID(uuid);
            if (player != null) {
                villager.setId(player.getId());
                return;
            }
        }

        villager.setId(stableNonZeroId(uuid.hashCode()));
    }

    private static int stableNonZeroId(int hash) {
        int id = Math.floorMod(hash, Integer.MAX_VALUE - 1) + 1;
        return id == 0 ? 1 : id;
    }

    public static void refreshPlayerDataDependentDimensions() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return;
        }

        for (Player player : client.level.players()) {
            if (Config.getServerConfig().scalePlayerHitboxWithSizeAndWidth) {
                getOrRequestPlayerData(player.getUUID());
            }
            player.refreshDimensions();
        }
    }

    public static boolean isPlayerRendererAllowed() {
        return Config.getInstance().enableVillagerPlayerModel && !isRendererBlocked("all", "block_player");
    }

    public static boolean isVillagerRendererAllowed() {
        return !Config.getInstance().forceVillagerPlayerModel && !isRendererBlocked("all", "block_villager");
    }

    public static boolean areShadersAllowed(String key) {
        return Config.getInstance().enablePlayerShaders && !isRendererBlocked("shaders", key);
    }

    private static boolean isRendererBlocked(String category, String key) {
        for (var entry : Config.getInstance().playerRendererBlacklist.entrySet()) {
            String value = entry.getValue();
            if ((value.equals(category) || value.equals(key)) && MCA.platformHelper.isModLoaded(entry.getKey())) {
                return true;
            }
        }
        return false;
    }

    public static boolean areShadersAllowed() {
        return areShadersAllowed("shaders");
    }
}
