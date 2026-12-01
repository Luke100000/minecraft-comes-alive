package net.conczin.mca;

import com.google.gson.Gson;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
