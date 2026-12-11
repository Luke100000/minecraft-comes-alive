package net.conczin.mca;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.conczin.mca.config.ConfigScope;
import net.neoforged.fml.config.NeoForgeTestConfigLoader;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigDefaultMapUpgradeTest {
    @Test
    void upgradedNativeBlacklistIsActiveBeforeTheNextLaunch() {
        var spec = NativeConfigDefaultsExtension.spec(ConfigScope.CLIENT);
        var document = CommentedConfig.inMemory();
        var blacklist = Config.CLIENT.playerRendererBlacklist;
        document.set(blacklist.getPath(), List.of("cpm=arms"));
        spec.resetCaches(net.neoforged.neoforge.common.ModConfigSpec.RestartType.GAME);
        NeoForgeTestConfigLoader.loadConfig(spec, document);
        try {
            assertEquals(Map.of("cpm", "arms"), Config.CLIENT.playerRendererBlacklist());
            assertTrue(Config.upgradeDefaultMaps(Config.CLIENT_SPEC));
            assertEquals("all", Config.CLIENT.playerRendererBlacklist().get("epicfight"));
            assertEquals("arms", Config.CLIENT.playerRendererBlacklist().get("cpm"));
            assertTrue(document.<List<String>>get(blacklist.getPath()).contains("epicfight=all"));

            document.set(blacklist.getPath(), List.of("cpm=arms"));
            spec.resetCaches(net.neoforged.neoforge.common.ModConfigSpec.RestartType.GAME);
            assertFalse(Config.upgradeDefaultMaps(Config.CLIENT_SPEC));
            assertEquals(Map.of("cpm", "arms"), Config.CLIENT.playerRendererBlacklist());
        } finally {
            NeoForgeTestConfigLoader.loadConfig(spec, CommentedConfig.inMemory());
            spec.resetCaches(net.neoforged.neoforge.common.ModConfigSpec.RestartType.GAME);
        }
    }

    @Test
    void upstreamMapDefaultsPreserveUserOverridesAndUnrelatedEntries() {
        Map<String, String> merged = Config.mergeDefaultMap(
                List.of("cpm=all", "mowziesmobs=all", "parcool=all"),
                List.of("cpm=arms", "custom=block_villager"),
                "playerRendererBlacklist");

        assertEquals(Map.of(
                "cpm", "arms",
                "mowziesmobs", "all",
                "parcool", "all",
                "custom", "block_villager"), merged);
        assertEquals(List.of("cpm=arms", "custom=block_villager",
                "mowziesmobs=all", "parcool=all"), Config.encodeMap(merged));
    }

    @Test
    void upstreamMapUpgradesHavePersistedVersionMarkersAndDefaults() {
        assertEquals(0, Config.SERVER.defaultMapsVersion.getDefault());
        assertEquals(0, Config.CLIENT.defaultMapsVersion.getDefault());
        assertTrue(Config.SERVER.defaultMapsVersion.accepts(1));
        assertTrue(Config.CLIENT.defaultMapsVersion.accepts(1));
        assertFalse(Config.SERVER.defaultMapsVersion.accepts(2));
        assertEquals("minecraft:cleric", Config.decodeMap(
                Config.SERVER.professionConversionsMap.getDefault(),
                String.class, String.class, "professionConversionsMap").get("villagersplus:alchemist"));
        assertEquals("all", Config.decodeMap(
                Config.CLIENT.playerRendererBlacklist.getDefault(),
                String.class, String.class, "playerRendererBlacklist").get("epicfight"));
    }
}
