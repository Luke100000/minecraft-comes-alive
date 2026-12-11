package net.conczin.mca;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.conczin.mca.config.ConfigBackend;
import net.conczin.mca.config.ConfigSchema;
import net.conczin.mca.config.ConfigScope;
import net.conczin.mca.config.ConfigValue;
import net.conczin.mca.entity.EquipmentSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.conczin.mca.server.DestinyLocationResolver;
import net.minecraft.world.entity.MobSpawnType;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

public final class Config {
    public static final String COMMON_FILE_NAME = "mca-common.toml";
    public static final String SERVER_FILE_NAME = "mca-server.toml";
    public static final String CLIENT_FILE_NAME = "mca-client.toml";
    public static final String LEGACY_FILE_NAME = "mca.json";
    private static final int DEV_1_21_1_LEGACY_VERSION = 2;

    private static final Gson GSON = new Gson();
    private static final Path CONFIG_DIRECTORY = MCA.platformHelper.getConfigDirectory().toAbsolutePath().normalize();
    private static final LegacyJson LEGACY = LegacyJson.load(CONFIG_DIRECTORY.resolve(LEGACY_FILE_NAME));
    private static final EnumSet<ConfigScope> PENDING_LEGACY_IMPORTS = pendingLegacyImports();

    public static final CommonConfig COMMON;
    public static final ConfigSchema COMMON_SPEC;
    public static final ServerConfig SERVER;
    public static final ConfigSchema SERVER_SPEC;
    public static final ClientConfig CLIENT;
    public static final ConfigSchema CLIENT_SPEC;
    private static volatile ConfigBackend backend;
    private static volatile Consumer<MinecraftServer> policyUpdates = server -> {};

    static {
        ConfigSchema.Builder common = ConfigSchema.builder(ConfigScope.COMMON);
        COMMON = new CommonConfig(common);
        COMMON_SPEC = common.build();

        ConfigSchema.Builder server = ConfigSchema.builder(ConfigScope.SERVER);
        SERVER = new ServerConfig(server);
        SERVER_SPEC = server.build();

        ConfigSchema.Builder client = ConfigSchema.builder(ConfigScope.CLIENT);
        CLIENT = new ClientConfig(client);
        CLIENT_SPEC = client.build();
    }

    private Config() {
    }

    public static boolean saveCommon(Runnable edits) {
        return persistEdits(List.of(ConfigScope.COMMON), edits);
    }

    public static boolean saveServer(MinecraftServer server, Runnable edits) {
        if (!persistEdits(List.of(ConfigScope.SERVER), edits)) return false;
        refreshWorldPolicy(server);
        return true;
    }

    /**
     * Persist credentials and host preferences before publishing a server policy that uses them.
     * Roll back already attempted writes on a reported failure; a filesystem that rejects recovery is logged.
     */
    public static boolean saveProvider(MinecraftServer server, boolean hostPreferences, Runnable edits) {
        var order = hostPreferences ? List.of(ConfigScope.COMMON, ConfigScope.CLIENT, ConfigScope.SERVER)
                : List.of(ConfigScope.COMMON, ConfigScope.SERVER);
        if (!persistEdits(order, edits)) return false;
        refreshWorldPolicy(server);
        return true;
    }

    private static boolean persistEdits(List<ConfigScope> order, Runnable edits) {
        var previous = new java.util.EnumMap<ConfigScope, Map<String, Object>>(ConfigScope.class);
        order.forEach(scope -> previous.put(scope, schema(scope).savedValues()));
        var attempted = new ArrayList<ConfigScope>();
        try {
            edits.run();
            for (var scope : order) {
                attempted.add(scope);
                save(scope);
            }
        } catch (RuntimeException error) {
            previous.forEach((scope, values) -> schema(scope).restoreSavedValues(values));
            for (var scope : attempted.reversed()) {
                try { save(scope); }
                catch (RuntimeException rollbackError) {
                    MCA.LOGGER.error("Could not restore prior {} MCA settings; review config files before restart ({})",
                            scope, rollbackError.getClass().getSimpleName());
                }
            }
            MCA.LOGGER.error("Failed to persist MCA {} settings ({})", order, error.getClass().getSimpleName());
            return false;
        }
        return true;
    }

    public static void onWorldPolicyUpdate(Consumer<MinecraftServer> listener) {
        policyUpdates = Objects.requireNonNull(listener);
    }

    public static void refreshWorldPolicy(MinecraftServer server) {
        if (SERVER_SPEC.refreshWorld(server)) {
            DestinyLocationResolver.refreshCachedDestinations(server, SERVER);
            policyUpdates.accept(server);
        }
    }

    public static boolean saveClient(Runnable edits) {
        return persistEdits(List.of(ConfigScope.CLIENT), edits);
    }

    public static void setBackend(ConfigBackend activeBackend) {
        backend = Objects.requireNonNull(activeBackend);
    }

    private static void save(ConfigScope scope) {
        ConfigBackend activeBackend = backend;
        if (activeBackend != null) activeBackend.save(scope);
    }

    public static String fileName(ConfigScope scope) {
        return switch (scope) {
            case COMMON -> COMMON_FILE_NAME;
            case SERVER -> SERVER_FILE_NAME;
            case CLIENT -> CLIENT_FILE_NAME;
        };
    }

    public static ConfigSchema schema(ConfigScope scope) {
        return switch (scope) {
            case COMMON -> COMMON_SPEC;
            case SERVER -> SERVER_SPEC;
            case CLIENT -> CLIENT_SPEC;
        };
    }

    public static Map<UUID, String> legacyInworldAIResourceNames() {
        if (!LEGACY.has("inworldAIResourceNames")) {
            return Map.of();
        }
        return decodeMap(
                LEGACY.mapValue("inworldAIResourceNames", List.of()),
                UUID.class,
                String.class,
                "inworldAIResourceNames");
    }

    /** Valid legacy values, without modifying any live config. Backends can merge them before creating a TOML file. */
    public static synchronized Map<String, Object> legacyValuesForImport(ConfigSchema spec, Path destination) {
        if (!shouldImportLegacy(spec, destination)) return Map.of();

        Map<String, Object> values = new LinkedHashMap<>();
        for (ConfigSchema.Entry<?> entry : spec.entries()) {
            ConfigValue<?> configValue = entry.value();
            List<String> path = configValue.getPath();
            String name = path.get(path.size() - 1);
            // The old JSON stores a single completed-map-upgrade marker for both scopes.
            if (name.equals("defaultMapsVersion") && !LEGACY.has(name)) name = "configDefaultsVersion";
            if (!LEGACY.has(name)) {
                continue;
            }

            Object migratedValue = LEGACY.value(name, configValue.getDefault());
            if (!configValue.accepts(migratedValue)) {
                MCA.LOGGER.warn("Ignoring invalid legacy MCA config field '{}'", name);
                continue;
            }

            values.put(entry.name(), migratedValue);
        }
        return values;
    }

    public enum FileLoad {
        // A native tracker may already have written defaults before notifying MCA of a new file.
        NATIVE_TRACKER,
        NEW_STANDALONE_FILE,
        EXISTING_STANDALONE_FILE
    }

    /** Finish a valid on-disk load without letting a loader mark an unsaved migration complete. */
    public static void finishFileLoad(ConfigSchema spec, Path path, FileLoad load,
                                      Runnable write, Runnable restore) {
        boolean migrated = load != FileLoad.EXISTING_STANDALONE_FILE && migrateLegacy(spec, path);
        boolean upgraded = upgradeDefaultMaps(spec);
        if (!migrated && !upgraded && load != FileLoad.NEW_STANDALONE_FILE) return;

        try {
            write.run();
        } catch (RuntimeException error) {
            restore.run();
            MCA.LOGGER.error("Could not persist MCA {} config at {} ({})",
                    spec.scope(), path, error.getClass().getSimpleName());
            return;
        }
        if (migrated) markLegacyImported(spec);
    }

    /**
     * One-time upstream default-map additions for already existing native TOML files.
     * The version field prevents subsequent user deletions from being re-added.
     * Run only for a real loaded config file, never for a pathless SERVER snapshot.
     */
    public static boolean upgradeDefaultMaps(ConfigSchema spec) {
        if (spec == SERVER_SPEC) {
            return upgradeMap(SERVER.defaultMapsVersion, SERVER.professionConversionsMap, "professionConversionsMap");
        }
        if (spec == CLIENT_SPEC) {
            return upgradeMap(CLIENT.defaultMapsVersion, CLIENT.playerRendererBlacklist, "playerRendererBlacklist");
        }
        return false;
    }

    private static boolean upgradeMap(ConfigValue<Integer> version, ConfigValue<List<? extends String>> entries, String name) {
        if (version.getSaved() != 0) return false;
        entries.setSaved(encodeMap(mergeDefaultMap(entries.getDefault(), entries.getSaved(), name)));
        entries.invalidateBackendCache();
        version.setSaved(1);
        return true;
    }

    static Map<String, String> mergeDefaultMap(List<? extends String> defaults,
                                                List<? extends String> current, String name) {
        Map<String, String> merged = new LinkedHashMap<>(decodeMap(defaults, String.class, String.class, name));
        merged.putAll(decodeMap(current, String.class, String.class, name));
        return merged;
    }

    public static synchronized boolean migrateLegacy(ConfigSchema spec, Path loadedConfigPath) {
        var values = legacyValuesForImport(spec, loadedConfigPath);
        values.forEach((name, value) -> setConfigValue(spec.entry(name).value(), value));
        return !values.isEmpty();
    }

    /** Called only after the backend has durably saved a successfully imported config. */
    public static synchronized void markLegacyImported(ConfigSchema spec) {
        ConfigScope scope = spec.scope();
        if (schema(scope) == spec) PENDING_LEGACY_IMPORTS.remove(scope);
    }

    private static boolean shouldImportLegacy(ConfigSchema spec, Path loadedConfigPath) {
        ConfigScope scope = spec.scope();
        // Legacy JSON is installation-wide. Never restore it into a world override or any other file.
        return schema(scope) == spec && PENDING_LEGACY_IMPORTS.contains(scope)
                && loadedConfigPath.toAbsolutePath().normalize().equals(CONFIG_DIRECTORY.resolve(fileName(scope)));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void setConfigValue(ConfigValue configValue, Object value) {
        configValue.setSaved(value);
        configValue.invalidateBackendCache();
    }

    static boolean isMapEntry(Object value, Class<?> keyType, Class<?> valueType) {
        EncodedMapEntry entry = parseMapEntry(value);
        if (entry == null) {
            return false;
        }
        return canDecodeScalar(entry.key(), keyType) && canDecodeScalar(entry.value(), valueType);
    }

    static boolean isResourceLocation(Object value) {
        return value instanceof String text && !text.isBlank() && ResourceLocation.tryParse(text) != null;
    }

    static boolean isRegistrySelector(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            return false;
        }
        String resourceLocation = text.charAt(0) == '#' ? text.substring(1) : text;
        return !resourceLocation.isBlank() && ResourceLocation.tryParse(resourceLocation) != null;
    }

    static <T> boolean isLoadSafeRegistryId(Object value, ResourceKey<? extends Registry<T>> registryKey) {
        if (!(value instanceof String text) || text.isBlank()) {
            return false;
        }
        ResourceLocation id = ResourceLocation.tryParse(text);
        if (id == null) {
            return false;
        }
        if (!"minecraft".equals(id.getNamespace()) || !isBootstrapReady()) {
            return true;
        }
        Registry<T> registry = builtInRegistry(registryKey);
        return registry != null && registry.containsKey(id);
    }

    static <T> boolean isLoadSafeRegistrySelector(Object value, ResourceKey<? extends Registry<T>> registryKey) {
        if (!(value instanceof String text) || text.isBlank()) {
            return false;
        }
        if (text.charAt(0) == '#') {
            return isRegistrySelector(text);
        }
        return isLoadSafeRegistryId(text, registryKey);
    }

    static boolean isDestinySelector(Object value) {
        return "somewhere".equals(value) || isRegistrySelector(value);
    }

    static boolean isSpawnReason(Object value) {
        if (!(value instanceof String reason) || reason.isBlank()) {
            return false;
        }
        try {
            MobSpawnType.valueOf(reason.toUpperCase(Locale.ROOT));
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    static boolean isMapEntryWithResourceLocationKey(Object value, boolean allowTag, Class<?> valueType) {
        EncodedMapEntry entry = parseMapEntry(value);
        if (entry == null) {
            return false;
        }
        boolean validKey = allowTag ? isRegistrySelector(entry.key()) : isResourceLocation(entry.key());
        return validKey && canDecodeScalar(entry.value(), valueType);
    }

    static <T> boolean isMapEntryWithLoadSafeRegistryKey(
            Object value,
            ResourceKey<? extends Registry<T>> registryKey,
            boolean allowTag,
            Class<?> valueType
    ) {
        EncodedMapEntry entry = parseMapEntry(value);
        if (entry == null) {
            return false;
        }
        boolean validKey = allowTag
                ? isLoadSafeRegistrySelector(entry.key(), registryKey)
                : isLoadSafeRegistryId(entry.key(), registryKey);
        return validKey && canDecodeScalar(entry.value(), valueType);
    }

    static boolean isProfessionConversionEntry(Object value) {
        EncodedMapEntry entry = parseMapEntry(value);
        if (entry == null) {
            return false;
        }
        boolean validSource = "default".equals(entry.key())
                || isLoadSafeRegistryId(entry.key(), Registries.VILLAGER_PROFESSION);
        return validSource && isLoadSafeRegistryId(entry.value(), Registries.VILLAGER_PROFESSION);
    }

    private static boolean isBootstrapReady() {
        try {
            Bootstrap.checkBootstrapCalled(() -> "MCA config registry validation");
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> Registry<T> builtInRegistry(ResourceKey<? extends Registry<T>> registryKey) {
        return (Registry<T>) BuiltInRegistries.REGISTRY.get(registryKey.location());
    }

    private static EncodedMapEntry parseMapEntry(Object value) {
        if (!(value instanceof String entry)) {
            return null;
        }
        int separator = entry.indexOf('=');
        if (separator <= 0) {
            return null;
        }
        return new EncodedMapEntry(
                entry.substring(0, separator).trim(),
                entry.substring(separator + 1).trim()
        );
    }

    private static boolean canDecodeScalar(String value, Class<?> type) {
        try {
            decodeScalar(value, type);
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    static List<String> encodeMap(Map<?, ?> values) {
        List<Map.Entry<?, ?>> entries = new ArrayList<>(values.entrySet());
        entries.sort(Comparator.comparing(entry -> Objects.toString(entry.getKey())));

        List<String> encoded = new ArrayList<>(entries.size());
        for (Map.Entry<?, ?> entry : entries) {
            encoded.add(entry.getKey() + "=" + encodeScalar(entry.getValue()));
        }
        return encoded;
    }

    static <K, V> Map<K, V> decodeMap(List<? extends String> values, Class<K> keyType, Class<V> valueType, String fieldName) {
        Map<K, V> decoded = new LinkedHashMap<>();
        for (String entry : values) {
            int separator = entry.indexOf('=');
            if (separator <= 0) {
                MCA.LOGGER.warn("Skipping malformed map entry '{}' in MCA config value {}", entry, fieldName);
                continue;
            }
            try {
                K key = keyType.cast(decodeScalar(entry.substring(0, separator).trim(), keyType));
                V value = valueType.cast(decodeScalar(entry.substring(separator + 1).trim(), valueType));
                decoded.put(key, value);
            } catch (RuntimeException exception) {
                MCA.LOGGER.warn("Skipping invalid map entry '{}' in MCA config value {}", entry, fieldName, exception);
            }
        }
        return decoded;
    }

    static boolean isValidTaxEntry(Object value) {
        EncodedMapEntry entry = parseMapEntry(value);
        if (entry == null || !isLoadSafeRegistryId(entry.key(), Registries.ITEM)) {
            return false;
        }
        try {
            float amount = Float.parseFloat(entry.value());
            return Float.isFinite(amount) && amount > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    static final class DecodedMapCache<K, V> {
        private final Class<K> keyType;
        private final Class<V> valueType;
        private final String fieldName;
        // Snapshot the contents: native config reloads usually replace the list, but other
        // callers may modify the existing list in place without changing its identity.
        private List<String> source;
        private Map<K, V> decoded = Map.of();

        DecodedMapCache(Class<K> keyType, Class<V> valueType, String fieldName) {
            this.keyType = keyType;
            this.valueType = valueType;
            this.fieldName = fieldName;
        }

        synchronized Map<K, V> get(List<? extends String> values) {
            if (source == null || !values.equals(source)) {
                decoded = Collections.unmodifiableMap(decodeMap(values, keyType, valueType, fieldName));
                source = List.copyOf(values);
            }
            return decoded;
        }
    }

    private static String encodeScalar(Object value) {
        if (value instanceof String || value instanceof Number || value instanceof Boolean || value instanceof UUID) {
            return value.toString();
        }
        if (value instanceof EquipmentSet) {
            return GSON.toJson(value);
        }
        throw new IllegalArgumentException("Unsupported MCA config map value type: " + value.getClass().getName());
    }

    private static Object decodeScalar(String value, Class<?> type) {
        if (type == String.class) {
            return value;
        }
        if (type == UUID.class) {
            return UUID.fromString(value);
        }
        if (type == Integer.class) {
            return Integer.valueOf(value);
        }
        if (type == Float.class) {
            return Float.valueOf(value);
        }
        if (type == Boolean.class) {
            if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                throw new IllegalArgumentException("Not a boolean: " + value);
            }
            return Boolean.valueOf(value);
        }
        if (type == EquipmentSet.class) {
            EquipmentSet equipment = GSON.fromJson(value, EquipmentSet.class);
            if (equipment == null) {
                throw new IllegalArgumentException("Not an equipment set: " + value);
            }
            return equipment;
        }
        throw new IllegalArgumentException("Unsupported MCA config map type: " + type.getName());
    }

    private static EnumSet<ConfigScope> pendingLegacyImports() {
        var pending = EnumSet.noneOf(ConfigScope.class);
        if (LEGACY.present()) {
            for (ConfigScope scope : ConfigScope.values()) {
                if (Files.notExists(CONFIG_DIRECTORY.resolve(fileName(scope)))) pending.add(scope);
            }
        }
        return pending;
    }

    private record EncodedMapEntry(String key, String value) {
    }

    private record LegacyJson(JsonObject root, boolean present) {
        static LegacyJson load(Path path) {
            if (Files.notExists(path)) {
                return new LegacyJson(new JsonObject(), false);
            }
            try (Reader reader = Files.newBufferedReader(path)) {
                JsonElement element = JsonParser.parseReader(reader);
                if (!element.isJsonObject()) {
                    throw new IllegalArgumentException("Legacy config root is not a JSON object");
                }
                JsonObject root = element.getAsJsonObject();
                JsonElement version = root.get("version");
                if (version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                        || version.getAsBigDecimal().compareTo(java.math.BigDecimal.valueOf(DEV_1_21_1_LEGACY_VERSION)) != 0) {
                    MCA.LOGGER.info("Ignoring MCA config {} because it is not a dev/1.21.1 schema version {} file.", path, DEV_1_21_1_LEGACY_VERSION);
                    return new LegacyJson(new JsonObject(), false);
                }
                MCA.LOGGER.info("Found legacy MCA config {}. Missing TOML configs will import its values.", path);
                return new LegacyJson(root, true);
            } catch (IOException | RuntimeException exception) {
                MCA.LOGGER.error("Unable to import legacy MCA config {}. The file is preserved and defaults will be used ({})",
                        path, exception.getClass().getSimpleName());
                return new LegacyJson(new JsonObject(), false);
            }
        }

        boolean booleanValue(String name, boolean fallback) {
            return readPrimitive(name, fallback, JsonPrimitive::isBoolean,
                    JsonPrimitive::getAsBoolean);
        }

        boolean has(String name) {
            JsonElement element = root.get(name);
            return element != null && !element.isJsonNull();
        }

        Object value(String name, Object fallback) {
            if (fallback instanceof Boolean value) {
                return booleanValue(name, value);
            }
            if (fallback instanceof Integer value) {
                return intValue(name, value);
            }
            if (fallback instanceof Double value) {
                return doubleValue(name, value);
            }
            if (fallback instanceof String value) {
                return stringValue(name, value);
            }
            if (fallback instanceof List<?> values) {
                List<String> strings = values.stream().map(Objects::toString).toList();
                JsonElement element = root.get(name);
                return element != null && element.isJsonObject()
                        ? mapValue(name, strings)
                        : listValue(name, strings);
            }
            throw new IllegalArgumentException("Unsupported MCA legacy config type for '" + name + "': " + fallback.getClass().getName());
        }

        int intValue(String name, int fallback) {
            return readPrimitive(name, fallback, JsonPrimitive::isNumber,
                    value -> value.getAsBigDecimal().intValueExact());
        }

        double doubleValue(String name, double fallback) {
            return readPrimitive(name, fallback, JsonPrimitive::isNumber,
                    JsonPrimitive::getAsDouble);
        }

        String stringValue(String name, String fallback) {
            return readPrimitive(name, fallback, JsonPrimitive::isString,
                    JsonPrimitive::getAsString);
        }

        List<String> listValue(String name, List<String> fallback) {
            JsonElement element = root.get(name);
            if (element == null || element.isJsonNull()) {
                return fallback;
            }
            try {
                if (!element.isJsonArray()) {
                    throw new IllegalArgumentException("Expected a JSON array");
                }
                List<String> values = new ArrayList<>();
                for (JsonElement item : element.getAsJsonArray()) {
                    values.add(item.getAsString());
                }
                return values;
            } catch (RuntimeException exception) {
                warnField(name, exception);
                return fallback;
            }
        }

        List<String> mapValue(String name, List<String> fallback) {
            JsonElement element = root.get(name);
            if (element == null || element.isJsonNull()) {
                return fallback;
            }
            try {
                if (!element.isJsonObject()) {
                    throw new IllegalArgumentException("Expected a JSON object");
                }
                return encodeJsonMap(element.getAsJsonObject());
            } catch (RuntimeException exception) {
                warnField(name, exception);
                return fallback;
            }
        }

        private <T> T readPrimitive(String name, T fallback,
                                    java.util.function.Predicate<JsonPrimitive> type,
                                    java.util.function.Function<JsonPrimitive, T> converter) {
            JsonElement element = root.get(name);
            if (element == null || element.isJsonNull()) {
                return fallback;
            }
            try {
                if (!element.isJsonPrimitive() || !type.test(element.getAsJsonPrimitive())) {
                    throw new IllegalArgumentException("Invalid legacy scalar type");
                }
                return converter.apply(element.getAsJsonPrimitive());
            } catch (RuntimeException exception) {
                warnField(name, exception);
                return fallback;
            }
        }

        private void warnField(String name, RuntimeException exception) {
            MCA.LOGGER.warn("Unable to import legacy MCA config field '{}'; using the native config default ({})",
                    name, exception.getClass().getSimpleName());
        }

        private static List<String> encodeJsonMap(JsonObject object) {
            return object.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(entry -> entry.getKey() + "=" + encodeJsonScalar(entry.getValue()))
                    .toList();
        }

        private static String encodeJsonScalar(JsonElement value) {
            if (value.isJsonPrimitive()) {
                if (value.getAsJsonPrimitive().isString()) {
                    return value.getAsString();
                }
                return value.toString();
            }
            return GSON.toJson(value);
        }

    }
}
