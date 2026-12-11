package net.conczin.mca;

import net.conczin.mca.config.ConfigScope;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ConfigProviderChangeTest {
    @Test void reportedServerSaveFailureRollsBackCredentialsAndDoesNotPublishModel() {
        var common = Config.COMMON_SPEC.savedValues();
        var server = Config.SERVER_SPEC.savedValues();
        var disk = new java.util.EnumMap<ConfigScope, Map<String,Object>>(ConfigScope.class);
        disk.put(ConfigScope.COMMON, common);
        disk.put(ConfigScope.SERVER, server);
        List<ConfigScope> writes = new ArrayList<>();
        Config.setBackend(scope -> {
            writes.add(scope);
            if (scope == ConfigScope.SERVER && writes.size() == 2) throw new IllegalStateException("simulated write failure");
            disk.put(scope, Config.schema(scope).savedValues());
        });
        try {
            assertFalse(Config.saveProvider(null, false, () -> {
                Config.COMMON.villagerChatAIEndpoint.setSaved("https://example.invalid/synthetic");
                Config.SERVER.villagerChatAIModel.setSaved("synthetic-model");
            }));
            assertEquals(common, disk.get(ConfigScope.COMMON));
            assertEquals(server, disk.get(ConfigScope.SERVER));
            assertEquals(common, Config.COMMON_SPEC.savedValues());
            assertEquals(server, Config.SERVER_SPEC.savedValues());
            assertEquals(ConfigScope.COMMON, writes.getFirst());
        } finally {
            Config.COMMON_SPEC.restoreSavedValues(common);
            Config.SERVER_SPEC.restoreSavedValues(server);
            Config.setBackend(NativeConfigDefaultsExtension.BACKEND);
        }
    }
}
