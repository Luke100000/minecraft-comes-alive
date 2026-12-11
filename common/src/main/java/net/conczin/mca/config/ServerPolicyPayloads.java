package net.conczin.mca.config;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Loader-neutral wire format for the running world's public SERVER policy. */
public final class ServerPolicyPayloads {
    public static final int MAX_BYTES = 1_048_576;
    public static final int PROTOCOL_VERSION = 1;
    public static final Component VERSION_MISMATCH =
            Component.literal("This connection requires matching MCA versions with server settings sync.");
    public static final Component INVALID_POLICY = Component.literal("Invalid MCA server settings received.");

    private ServerPolicyPayloads() {}

    public record Snapshot(long revision, String json) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(MCA.locate("effective_server_policy"));
        public static final StreamCodec<FriendlyByteBuf, Snapshot> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarLong(packet.revision());
                    byte[] utf8 = packet.json().getBytes(StandardCharsets.UTF_8);
                    if (utf8.length > MAX_BYTES) throw new IllegalArgumentException("MCA SERVER snapshot too large");
                    buf.writeVarInt(utf8.length);
                    buf.writeBytes(utf8);
                },
                buf -> {
                    long revision = buf.readVarLong();
                    if (revision < 0) throw new IllegalArgumentException("Invalid MCA SERVER policy revision");
                    int length = buf.readVarInt();
                    if (length < 0 || length > MAX_BYTES || length > buf.readableBytes())
                        throw new IllegalArgumentException("Invalid MCA SERVER snapshot size");
                    byte[] bytes = new byte[length];
                    buf.readBytes(bytes);
                    try {
                        return new Snapshot(revision, StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                                .decode(ByteBuffer.wrap(bytes)).toString());
                    } catch (CharacterCodingException ex) {
                        throw new IllegalArgumentException("Malformed UTF-8 MCA SERVER configuration", ex);
                    }
                });

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Ack(long revision) implements CustomPacketPayload {
        public static final Type<Ack> TYPE = new Type<>(MCA.locate("effective_server_policy_ack"));
        public static final StreamCodec<FriendlyByteBuf, Ack> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeVarLong(packet.revision()), buf -> new Ack(buf.readVarLong()));

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static Snapshot snapshot(ConfigSchema.Policy policy) {
        JsonObject entries = new JsonObject();
        for (var entry : policy.values().entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Boolean bool) entries.addProperty(entry.getKey(), bool);
            else if (value instanceof Number number) entries.addProperty(entry.getKey(), number);
            else if (value instanceof String string) entries.addProperty(entry.getKey(), string);
            else if (value instanceof List<?> list) {
                var array = new com.google.gson.JsonArray();
                for (Object element : list) array.add((String) element);
                entries.add(entry.getKey(), array);
            } else throw new IllegalStateException("Unsupported SERVER setting: " + entry.getKey());
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("protocolVersion", PROTOCOL_VERSION);
        payload.add("values", entries);
        Snapshot result = new Snapshot(policy.revision(), payload.toString());
        if (result.json().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalStateException("MCA SERVER configuration is too large to synchronize");
        return result;
    }

    public static boolean applyRemote(Object connection, Snapshot packet) {
        if (packet.json().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalArgumentException("Oversized SERVER configuration");
        return Config.SERVER_SPEC.applyRemote(connection, packet.revision(), readSnapshot(packet.json()));
    }

    private static Map<String, Object> readSnapshot(String json) {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setLenient(false);
            boolean versionRead = false;
            Map<String, Object> values = null;
            reader.beginObject();
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "protocolVersion" -> {
                        if (versionRead || reader.peek() != JsonToken.NUMBER
                                || !new BigDecimal(reader.nextString()).toString().equals(Integer.toString(PROTOCOL_VERSION)))
                            throw new IllegalArgumentException("Duplicate or unknown MCA SERVER config protocol");
                        versionRead = true;
                    }
                    case "values" -> {
                        if (values != null) throw new IllegalArgumentException("Duplicate SERVER settings");
                        values = readSettings(reader);
                    }
                    default -> throw new IllegalArgumentException("Unknown MCA SERVER snapshot field");
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("Trailing JSON content");
            if (!versionRead || values == null) throw new IllegalArgumentException("Incomplete MCA SERVER snapshot");
            return values;
        } catch (IOException | IllegalStateException | ArithmeticException ex) {
            throw new IllegalArgumentException("Malformed MCA SERVER snapshot", ex);
        }
    }

    private static Map<String, Object> readSettings(JsonReader reader) throws IOException {
        Map<String, Object> values = new LinkedHashMap<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            ConfigSchema.Entry<?> entry = Config.SERVER_SPEC.entry(name);
            if (entry == null || values.containsKey(name))
                throw new IllegalArgumentException("Unknown or duplicate SERVER setting: " + name);
            values.put(name, readValue(reader, entry.defaultValue()));
        }
        reader.endObject();
        return values;
    }

    private static Object readValue(JsonReader reader, Object original) throws IOException {
        JsonToken token = reader.peek();
        if (original instanceof List<?> && token == JsonToken.BEGIN_ARRAY) {
            List<String> list = new ArrayList<>();
            reader.beginArray();
            while (reader.hasNext()) {
                if (reader.peek() != JsonToken.STRING)
                    throw new IllegalArgumentException("Expected string list entry");
                list.add(reader.nextString());
            }
            reader.endArray();
            return list;
        }
        if (original instanceof Boolean && token == JsonToken.BOOLEAN) return reader.nextBoolean();
        if (original instanceof String && token == JsonToken.STRING) return reader.nextString();
        if (original instanceof Integer && token == JsonToken.NUMBER)
            return new BigDecimal(reader.nextString()).intValueExact();
        if (original instanceof Double && token == JsonToken.NUMBER) {
            double number = new BigDecimal(reader.nextString()).doubleValue();
            if (Double.isFinite(number)) return number;
        }
        throw new IllegalArgumentException("Mismatched SERVER value type");
    }
}
