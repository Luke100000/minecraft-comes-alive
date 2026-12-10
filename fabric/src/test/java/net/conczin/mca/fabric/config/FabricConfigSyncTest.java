package net.conczin.mca.fabric.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import net.conczin.mca.Config;
import net.conczin.mca.config.ConfigSchema;
import net.conczin.mca.config.ServerPolicyPayloads;
import net.conczin.mca.config.ServerPolicyPayloads.Snapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FabricConfigSyncTest {
    private final Object connection = new Object();
    private long revision;

    @BeforeEach void begin() { Config.SERVER_SPEC.beginRemoteSync(connection); }
    @AfterEach void clear() { Config.SERVER_SPEC.clearRemote(connection); }

    private static Snapshot snapshot() {
        var defaults = new LinkedHashMap<String, Object>();
        for (var entry : Config.SERVER_SPEC.entries()) defaults.put(entry.name(), entry.defaultValue());
        return ServerPolicyPayloads.snapshot(new ConfigSchema.Policy(0, defaults));
    }

    private void apply(String json) {
        ServerPolicyPayloads.applyRemote(connection, new Snapshot(revision++, json));
    }

    @Test
    void clientCannotUseLocalServerPolicyWhileAuthoritativeSyncIsPending() {
        assertTrue(Config.SERVER_SPEC.isAwaitingRemote());
        assertThrows(IllegalStateException.class, () -> Config.SERVER.babyItemGrowUpTime.get());
        apply(snapshot().json());
        assertFalse(Config.SERVER_SPEC.isAwaitingRemote());
        assertEquals(24000, Config.SERVER.babyItemGrowUpTime.get());
    }

    @Test
    void serverOnlyValuesRoundTripIntoAtomicRemoteOverlay() {
        var packet = snapshot();
        assertTrue(packet.json().contains("babyItemGrowUpTime"));
        assertFalse(packet.json().contains("villagerChatAIToken"));
        assertFalse(packet.json().contains("onlineTTSModel"));

        apply(packet.json());
        assertTrue(Config.SERVER_SPEC.hasRemotePolicy(connection));
        assertEquals(24000, Config.SERVER.babyItemGrowUpTime.get());
    }

    @Test
    void badProtocolAndDuplicateKeysCannotChangeServerOverlay() {
        String json = snapshot().json();
        assertThrows(IllegalArgumentException.class, () ->
                apply(json.replace("\"protocolVersion\":1", "\"protocolVersion\":77")));
        assertFalse(Config.SERVER_SPEC.hasRemotePolicy(connection));

        assertThrows(IllegalArgumentException.class, () ->
                apply(json.replace("\"protocolVersion\":1", "\"protocolVersion\":1.9")));
        assertFalse(Config.SERVER_SPEC.hasRemotePolicy(connection));

        assertThrows(IllegalArgumentException.class, () ->
                apply(json.replace("\"values\":{", "\"values\":{\"villager_behavior.babyItemGrowUpTime\":15,")));
        assertFalse(Config.SERVER_SPEC.hasRemotePolicy(connection));
    }

    @Test
    void snapshotEnvelopeAllowsEitherFieldOrderButRejectsMissingAndDuplicateFields() {
        var payload = JsonParser.parseString(snapshot().json()).getAsJsonObject();
        String values = payload.getAsJsonObject("values").toString();
        String reordered = "{\"values\":" + values + ",\"protocolVersion\":1}";
        apply(reordered);
        assertEquals(24000, Config.SERVER.babyItemGrowUpTime.get());

        for (String invalid : List.of(
                "{\"values\":" + values + "}",
                "{\"protocolVersion\":1}",
                "{\"protocolVersion\":1,\"protocolVersion\":1,\"values\":" + values + "}",
                "{\"protocolVersion\":1,\"values\":" + values + ",\"values\":" + values + "}",
                reordered + "{}")) {
            assertThrows(IllegalArgumentException.class,
                    () -> apply(invalid));
            assertEquals(24000, Config.SERVER.babyItemGrowUpTime.get());
        }
    }

    @Test
    void missingOrOutOfRangeSettingCannotReplaceRemoteState() {
        var payload = JsonParser.parseString(snapshot().json()).getAsJsonObject();
        var values = payload.getAsJsonObject("values");
        values.addProperty("villager_behavior.babyItemGrowUpTime", 14000);
        apply(payload.toString());

        values.addProperty("villager_behavior.babyItemGrowUpTime", 38000);
        values.addProperty("villager_behavior.villagerMaxAgeTime", 3);
        assertThrows(IllegalArgumentException.class,
                () -> apply(payload.toString()));
        assertEquals(14000, Config.SERVER.babyItemGrowUpTime.get());

        values.remove("villager_behavior.villagerMaxAgeTime");
        assertThrows(IllegalArgumentException.class,
                () -> apply(payload.toString()));
        assertEquals(14000, Config.SERVER.babyItemGrowUpTime.get());
    }

    @Test
    void wrongTypeOrUnknownFieldIsRejectedAtomically() {
        String json = snapshot().json();
        String broken = json.replace("\"villager_behavior.babyItemGrowUpTime\":24000", "\"villager_behavior.babyItemGrowUpTime\":\"wrong\"");
        assertNotEquals(json, broken);
        assertThrows(IllegalArgumentException.class, () -> apply(broken));
        assertFalse(Config.SERVER_SPEC.hasRemotePolicy(connection));

        String unknown = json.replace("\"values\":{", "\"values\":{\"ai.villagerChatAIToken\":\"secret\",");
        assertThrows(IllegalArgumentException.class, () -> apply(unknown));
        assertFalse(Config.SERVER_SPEC.hasRemotePolicy(connection));
    }

    @Test
    void rejectsInvalidStringListElementsWithoutReplacingRemoteState() {
        var payload = JsonParser.parseString(snapshot().json()).getAsJsonObject();
        var values = payload.getAsJsonObject("values");
        String listKey = "villager_behavior.professionConversionsMap";
        String entry = "villagersplus:alchemist=minecraft:farmer";
        var flatList = new JsonArray();
        flatList.add(entry);
        values.add(listKey, flatList);
        values.addProperty("villager_behavior.babyItemGrowUpTime", 14000);

        apply(payload.toString());
        assertEquals(List.of(entry), Config.SERVER.professionConversionsMap.get());
        assertEquals(14000, Config.SERVER.babyItemGrowUpTime.get());

        values.addProperty("villager_behavior.babyItemGrowUpTime", 38000);
        String json = payload.toString();
        String field = "\"" + listKey + "\":" + flatList;
        String deeplyNested = "[".repeat(20000) + "\"x\"" + "]".repeat(20000);
        for (String invalidArray : List.of("[1]", "[true]", "[null]", "[{}]", "[[\"x\"]]", deeplyNested)) {
            String invalid = json.replace(field, "\"" + listKey + "\":" + invalidArray);
            assertNotEquals(json, invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> apply(invalid));
            assertTrue(Config.SERVER_SPEC.hasRemotePolicy(connection));
            assertEquals(14000, Config.SERVER.babyItemGrowUpTime.get());
            assertEquals(List.of(entry), Config.SERVER.professionConversionsMap.get());
        }
    }

    @Test
    void rejectsOversizedContentBeforeParsing() {
        var oversized = new Snapshot(0, " ".repeat(ServerPolicyPayloads.MAX_BYTES + 1));
        assertTrue(oversized.json().getBytes(StandardCharsets.UTF_8).length > ServerPolicyPayloads.MAX_BYTES);
        assertThrows(IllegalArgumentException.class, () -> apply(oversized.json()));
        assertFalse(Config.SERVER_SPEC.hasRemotePolicy(connection));
    }

    @Test
    void reconnectToDifferentServerNeverRetainsThePreviousServerSnapshot() {
        String original = snapshot().json();
        String a = original.replace("\"villager_behavior.babyItemGrowUpTime\":24000",
                "\"villager_behavior.babyItemGrowUpTime\":14000");
        String b = original.replace("\"villager_behavior.babyItemGrowUpTime\":24000",
                "\"villager_behavior.babyItemGrowUpTime\":38000");
        assertNotEquals(original, a);
        assertNotEquals(original, b);

        apply(a);
        assertEquals(14000, Config.SERVER.babyItemGrowUpTime.get());
        Object replacement = new Object();
        Config.SERVER_SPEC.beginRemoteSync(replacement);
        assertFalse(ServerPolicyPayloads.applyRemote(connection, new Snapshot(100, a)));
        assertTrue(ServerPolicyPayloads.applyRemote(replacement, new Snapshot(2, b)));
        Config.SERVER_SPEC.clearRemote(connection);
        assertFalse(ServerPolicyPayloads.applyRemote(replacement, new Snapshot(1, a)));
        assertEquals(38000, Config.SERVER.babyItemGrowUpTime.get());
        Config.SERVER_SPEC.clearRemote(replacement);
        assertNull(Config.SERVER_SPEC.remotePolicy());
    }
}
