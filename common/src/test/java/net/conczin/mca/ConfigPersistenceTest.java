package net.conczin.mca;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class ConfigPersistenceTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void firstLaunchPersistsConfigWhenDirectoryDoesNotExist(@TempDir Path gameDirectory) throws Exception {
        Path configFile = gameDirectory.resolve("config/mca.json");

        Config.loadOrCreate(configFile.toFile());

        assertTrue(Files.isRegularFile(configFile));
        Config persisted = new Gson().fromJson(Files.readString(configFile), Config.class);
        assertEquals(2, persisted.version);
    }

    @Test
    void unreadableAndUnsupportedConfigsKeepOriginalBytes(@TempDir Path directory) throws Exception {
        Path configFile = directory.resolve("mca.json");
        for (String contents : new String[]{"{\nmalformed", "null", "{\"version\":99,\"custom\":\"keep me\"}"}) {
            Files.writeString(configFile, contents);
            byte[] original = Files.readAllBytes(configFile);

            var fallback = Config.loadOrCreate(configFile.toFile());

            assertArrayEquals(original, Files.readAllBytes(configFile), "Must preserve the original: " + contents);
            fallback.save(configFile.toFile());
            assertArrayEquals(original, Files.readAllBytes(configFile), "A later save must preserve it too");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"enabledTraits", "allowedSpawnReasons", "villagerDimensionBlacklist", "villagerTagBlacklist",
            "moddedVillagerWhitelist", "moddedZombieVillagerWhitelist", "playerRendererBlacklist", "professionConversionsMap",
            "villagerInteractionItemBlacklist", "validTreeSources", "maxTreeTicks", "guardsTargetEntities",
            "villagersFleeFromEntities",
            "inworldAIResourceNames", "elevenlabsMaleVoices", "elevenlabsFemaleVoices", "unSafeBlocksToTeleportOn",
            "structuresInRumors", "shaderLocationsMap", "destinySpawnLocations", "destinySpawnLocationBlacklist",
            "destinyDimensionBlacklist", "destinyLocationsToTranslationMap"})
    void nullRequiredCollectionUsesTemporaryDefaults(String setting, @TempDir Path directory) throws Exception {
        JsonObject saved = new JsonObject();
        saved.addProperty("configDefaultsVersion", 1);
        saved.add(setting, JsonNull.INSTANCE);
        assertTemporaryDefaultsPreserve(directory, saved);
    }

    @Test
    void defaultsMigrationDoesNotHideExplicitNullMap(@TempDir Path directory) throws Exception {
        JsonObject saved = new JsonObject();
        saved.add("playerRendererBlacklist", JsonNull.INSTANCE);
        assertTemporaryDefaultsPreserve(directory, saved);
    }

    @Test
    void emptyCollectionsStayEmptyAndMissingSettingsGetDefaults(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("mca.json");
        var saved = new JsonObject();
        saved.addProperty("version", 2);
        saved.addProperty("configDefaultsVersion", 1);
        saved.add("allowedSpawnReasons", new JsonArray());
        saved.add("playerRendererBlacklist", new JsonObject());
        Files.writeString(file, saved.toString());

        var loaded = Config.loadOrCreate(file.toFile());
        assertFalse(loaded.isUsingTemporaryDefaults());
        assertTrue(loaded.allowedSpawnReasons.isEmpty());
        assertTrue(loaded.playerRendererBlacklist.isEmpty());
        assertEquals(new Config().villagerTagBlacklist, loaded.villagerTagBlacklist);
    }

    @Test
    void overflowingRateUsesTemporaryDefaultsWithoutReplacingConfig(@TempDir Path directory) throws Exception {
        JsonObject saved = new JsonObject();
        saved.addProperty("taxesFactor", Double.MAX_VALUE);
        assertTemporaryDefaultsPreserve(directory, saved);
    }

    @Test
    void overflowingTaxPriceUsesTemporaryDefaultsWithoutReplacingConfig(@TempDir Path directory) throws Exception {
        JsonObject saved = new JsonObject();
        JsonObject prices = new JsonObject();
        prices.addProperty("minecraft:emerald", Double.MAX_VALUE);
        saved.add("taxesMap", prices);
        assertTemporaryDefaultsPreserve(directory, saved);
    }

    @Test
    void validCustomizationRemainsActiveAndWritable(@TempDir Path directory) throws Exception {
        Path configFile = directory.resolve("mca.json");
        var saved = new JsonObject();
        saved.addProperty("version", 2);
        saved.addProperty("taxesFactor", 0.75f);
        Files.writeString(configFile, saved.toString());

        var loaded = Config.loadOrCreate(configFile.toFile());
        assertFalse(loaded.isUsingTemporaryDefaults());
        assertEquals(0.75f, loaded.taxesFactor);
        loaded.taxesFactor = 0.6f;
        loaded.save(configFile.toFile());
        assertEquals(0.6f, Config.loadOrCreate(configFile.toFile()).taxesFactor);
    }

    private static void assertTemporaryDefaultsPreserve(Path directory, JsonObject saved) throws Exception {
        Path configFile = directory.resolve("mca.json");
        saved.addProperty("version", 2);
        Files.writeString(configFile, saved.toString());
        byte[] original = Files.readAllBytes(configFile);

        var fallback = assertDoesNotThrow(() -> Config.loadOrCreate(configFile.toFile()));
        assertTrue(fallback.isUsingTemporaryDefaults(), "client should be able to warn about temporary defaults");
        assertEquals(0.5f, fallback.taxesFactor, "bad file must not supply active settings");
        assertArrayEquals(original, Files.readAllBytes(configFile));
        fallback.save(configFile.toFile());
        assertArrayEquals(original, Files.readAllBytes(configFile));
    }

    @Test
    void invalidAgeMaxCannotDivideByZero() {
        CommonConfig previous = Config.getServerConfig();
        try {
            var tiny = new CommonConfig();
            tiny.villagerMaxAgeTime = 3;
            Config.setServerConfig(tiny);
            assertEquals(AgeState.ADULT, AgeState.byCurrentAge(0));
            assertTrue(Float.isFinite(AgeState.getDelta(-1)));
        } finally {
            Config.setServerConfig(previous == Config.getInstance() ? null : previous);
        }
    }
}
