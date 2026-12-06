package net.conczin.mca.network.c2s;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.network.HandleablePayload;
import net.conczin.mca.network.s2c.AppearanceCatalogSync;
import net.conczin.mca.network.s2c.AppearanceClothingUpdate;
import net.conczin.mca.network.s2c.AppearanceHairUpdate;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.conczin.mca.server.world.data.CustomClothingManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;

public record AddCustomClothingMessage(String identifier, boolean isHair, String json) implements HandleablePayload {
    static final int MAX_ID_LENGTH = "immersive_library:".length() + 10;
    private static final int MAX_JSON_LENGTH = 4096;
    public static final CustomPacketPayload.Type<AddCustomClothingMessage> TYPE = new CustomPacketPayload.Type<>(MCA.locate("add_custom_clothing"));
    public static final StreamCodec<FriendlyByteBuf, AddCustomClothingMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(MAX_ID_LENGTH), AddCustomClothingMessage::identifier,
            ByteBufCodecs.BOOL, AddCustomClothingMessage::isHair,
            ByteBufCodecs.stringUtf8(MAX_JSON_LENGTH), AddCustomClothingMessage::json,
            AddCustomClothingMessage::new
    );

    public static AddCustomClothingMessage fromEntry(SkinListEntry entry) {
        boolean hair = entry instanceof Hair;
        JsonObject j = entry.toJson();
        return new AddCustomClothingMessage(entry.getIdentifier(), hair, j.toString());
    }

    @Override
    public void handleServer(ServerPlayer player) {
        if (!isValidLibraryId(identifier) || json.length() > MAX_JSON_LENGTH) {
            return;
        }

        MinecraftServer server = player.level().getServer();
        boolean alreadyExists = isHair
                ? CustomClothingManager.getHair(server).getEntries().containsKey(identifier)
                : CustomClothingManager.getClothing(server).getEntries().containsKey(identifier);
        if (!CustomClothingManager.canAdd(player, alreadyExists)) {
            return;
        }
        SkinListEntry entry;
        try {
            entry = parseEntry(identifier, isHair, json);
        } catch (RuntimeException invalidPayload) {
            MCA.LOGGER.debug("Ignoring invalid global skin data for {}", identifier);
            return;
        }
        AppearanceCatalogSync snapshot = AppearanceCatalogSync.fittingSnapshot(server, entry);
        if (snapshot == null) {
            return;
        }
        if (entry instanceof Hair hair) {
            if (CustomClothingManager.getHair(server).addEntry(identifier, hair)) {
                AppearanceCatalogSync.broadcastChange(server, AppearanceHairUpdate.current(server, identifier), snapshot);
            }
        } else if (entry instanceof Clothing clothing) {
            if (CustomClothingManager.getClothing(server).addEntry(identifier, clothing)) {
                AppearanceCatalogSync.broadcastChange(server, AppearanceClothingUpdate.current(server, identifier), snapshot);
            }
        }
    }

    static SkinListEntry parseEntry(String identifier, boolean hair, String json) {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        float chance = GsonHelper.getAsFloat(obj, "chance", 1.0f);
        int gender = readIntegralMetadata(obj, "gender");
        if (!Float.isFinite(chance) || chance < 0 || gender < 0 || gender >= Gender.values().length) {
            throw new IllegalArgumentException("Invalid skin selection metadata");
        }
        if (hair) {
            return new Hair(identifier, obj);
        }
        int temperature = readIntegralMetadata(obj, "temperature");
        Clothing clothing = new Clothing(identifier, obj);
        if (temperature < -2 || temperature > 2
                || clothing.profession != null && (clothing.profession.length() > 128
                || clothing.profession.isEmpty() || Identifier.tryParse(clothing.profession) == null)) {
            throw new IllegalArgumentException("Invalid clothing metadata");
        }
        return clothing;
    }

    private static int readIntegralMetadata(JsonObject obj, String key) {
        return obj.has(key) ? obj.getAsJsonPrimitive(key).getAsBigDecimal().intValueExact() : 0;
    }

    static boolean isValidLibraryId(String identifier) {
        Identifier id = Identifier.tryParse(identifier);
        if (id == null || !"immersive_library".equals(id.getNamespace())
                || !id.getPath().matches("[0-9]{1,10}")) {
            return false;
        }

        // The library and its client-side texture cache both use integer content IDs.
        // Reject aliases ("0012") so server entry keys match client cache keys.
        try {
            return id.getPath().equals(Integer.toString(Integer.parseInt(id.getPath())));
        } catch (NumberFormatException outOfRange) {
            return false;
        }
    }

    @Override
    public CustomPacketPayload.Type<AddCustomClothingMessage> type() {
        return TYPE;
    }
}
