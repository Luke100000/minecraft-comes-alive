package net.conczin.mca.fabric.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.config.ConfigSchema;
import net.conczin.mca.config.ConfigScope;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Offline, idempotent path migration before FCP's native tracker reads TOML files. */
public final class FabricLegacyTomlMigration {
    private FabricLegacyTomlMigration() {}

    private record LocatedValue(ConfigScope source, String path, String leaf, Object value, String comment) {}
    private record Destination(ConfigScope scope, ConfigSchema.Entry<?> entry) {}

    /** Dedicated servers must not read, parse, or rewrite physical-client configuration. */
    public static void migrate(Path configDirectory, boolean physicalClient) {
        if (!physicalClient) {
            migrateFiles(Map.of(
                    ConfigScope.COMMON, configDirectory.resolve(Config.COMMON_FILE_NAME),
                    ConfigScope.SERVER, configDirectory.resolve(Config.SERVER_FILE_NAME)));
        } else {
            migrateFiles(Map.of(
                    ConfigScope.COMMON, configDirectory.resolve(Config.COMMON_FILE_NAME),
                    ConfigScope.SERVER, configDirectory.resolve(Config.SERVER_FILE_NAME),
                    ConfigScope.CLIENT, configDirectory.resolve(Config.CLIENT_FILE_NAME)));
        }
    }

    /** FCP reads world overrides on SERVER_STARTING; relocate their old keys before that phase. */
    public static void migrateWorld(Path serverConfigDirectory) {
        migrateFiles(Map.of(ConfigScope.SERVER, serverConfigDirectory.resolve(Config.SERVER_FILE_NAME)));
    }

    private static void migrateFiles(Map<ConfigScope, Path> files) {
        Map<ConfigScope, CommentedConfig> documents = new EnumMap<>(ConfigScope.class);
        EnumSet<ConfigScope> unreadable = EnumSet.noneOf(ConfigScope.class);
        List<LocatedValue> legacyValues = new ArrayList<>();
        for (var file : files.entrySet()) {
            if (!Files.isRegularFile(file.getValue())) continue;
            try (Reader reader = Files.newBufferedReader(file.getValue())) {
                CommentedConfig parsed = new TomlParser().parse(reader);
                documents.put(file.getKey(), parsed);
                collectUnknown(file.getKey(), parsed, List.of(), legacyValues);
            } catch (Exception ex) {
                MCA.LOGGER.warn("Cannot migrate malformed MCA TOML {} (left unchanged; {})",
                        file.getValue(), ex.getClass().getSimpleName());
                unreadable.add(file.getKey());
            }
        }

        Path commonFile = files.get(ConfigScope.COMMON);
        Path pendingFile = commonFile == null ? null : commonFile.resolveSibling(commonFile.getFileName() + ".pending-mca-migration");
        CommentedConfig pending = readPending(pendingFile);
        List<LocatedValue> retained = new ArrayList<>();
        collectUnknown(ConfigScope.COMMON, pending, List.of(), retained);
        var sourcePaths = new HashSet<String>();
        for (LocatedValue old : legacyValues) {
            if (old.source() == ConfigScope.COMMON) sourcePaths.add(old.path());
        }
        for (LocatedValue old : retained) {
            if (!sourcePaths.contains(old.path())) legacyValues.add(old);
        }

        Map<String, List<Destination>> byLeaf = new java.util.HashMap<>();
        for (ConfigScope scope : ConfigScope.values()) {
            for (ConfigSchema.Entry<?> entry : Config.schema(scope).entries()) {
                String leaf = entry.path().getLast();
                byLeaf.computeIfAbsent(leaf, unused -> new ArrayList<>()).add(new Destination(scope, entry));
            }
        }

        EnumSet<ConfigScope> changed = EnumSet.noneOf(ConfigScope.class);
        List<String> completedPending = new ArrayList<>();
        boolean pendingChanged = false;
        for (LocatedValue old : legacyValues) {
            List<Destination> candidates = byLeaf.getOrDefault(old.leaf(), List.of());
            if (candidates.size() != 1) continue; // Ambiguous old leaf: preserve for manual review.
            Destination target = candidates.getFirst();
            if (!files.containsKey(target.scope())) continue;
            if (!isRecognizedLegacyPath(old, target)) continue;
            Object normalized = FabricTomlConfigBackend.normalize(target.entry(), old.value());
            if (!target.entry().value().accepts(normalized)) continue;

            if (unreadable.contains(target.scope())) {
                if (!Objects.equals(pending.getRaw(old.path()), old.value())) {
                    pending.set(old.path(), old.value());
                    if (old.comment() != null) pending.setComment(old.path(), old.comment());
                    pendingChanged = true;
                }
                continue;
            }

            CommentedConfig destination = documents.computeIfAbsent(target.scope(), key -> CommentedConfig.inMemory());
            Object canonical = destination.getRaw(target.entry().name());
            if (canonical == null) {
                destination.set(target.entry().name(), normalized);
                if (old.comment() != null) destination.setComment(target.entry().name(), old.comment());
                changed.add(target.scope());
            }
            // Canonical values win conflicts; remove the obsolete alias either way.
            CommentedConfig source = documents.get(old.source());
            if (source != null && source.remove(old.path()) != null) changed.add(old.source());
            if (old.source() == ConfigScope.COMMON && pending.contains(old.path())) {
                if (canonical == null || Objects.equals(FabricTomlConfigBackend.normalize(target.entry(), canonical), normalized)) {
                    completedPending.add(old.path());
                } else {
                    MCA.LOGGER.warn("Retaining legacy MCA setting '{}' in {}; destination already has a value", old.path(), pendingFile);
                }
            }
        }
        if (changed.isEmpty() && !pendingChanged && completedPending.isEmpty()) return;

        // Keep original bytes for every existing file that may be rewritten.
        try {
            // Keep blocked aliases before native loaders can correct the source file.
            if (pendingChanged) FabricTomlFile.write(pendingFile, pending);
            for (ConfigScope scope : changed) {
                Path path = files.get(scope);
                if (!Files.isRegularFile(path)) continue;
                Path backup = path.resolveSibling(path.getFileName() + ".pre-mca-migration.bak");
                if (Files.exists(backup)) {
                    for (int i = 1; ; i++) {
                        backup = path.resolveSibling(path.getFileName() + ".pre-mca-migration-" + i + ".bak");
                        if (!Files.exists(backup)) break;
                    }
                }
                Files.copy(path, backup);
            }
            // Cross-scope aliases only originate in COMMON. Persist both destinations
            // before removing those aliases from the source so a retry can recover.
            for (ConfigScope scope : List.of(ConfigScope.SERVER, ConfigScope.CLIENT, ConfigScope.COMMON)) {
                if (!changed.contains(scope)) continue;
                Path path = files.get(scope);
                CommentedConfig document = documents.get(scope);
                ConfigSchema schema = Config.schema(scope);
                // Combine both formats before creating the destination. Canonical and relocated TOML
                // win conflicts; JSON can fill only missing paths. An existing file is never imported into.
                var legacy = Files.notExists(path) ? Config.legacyValuesForImport(schema, path) : Map.<String, Object>of();
                legacy.forEach((name, value) -> {
                    if (!document.contains(name)) document.set(name, value);
                });
                FabricTomlFile.write(path, document);
                if (!legacy.isEmpty()) Config.markLegacyImported(schema);
            }
            if (!completedPending.isEmpty()) {
                for (String path : completedPending) pending.remove(path);
                List<LocatedValue> remaining = new ArrayList<>();
                collectUnknown(ConfigScope.COMMON, pending, List.of(), remaining);
                if (remaining.isEmpty()) Files.deleteIfExists(pendingFile);
                else FabricTomlFile.write(pendingFile, pending);
            }
        } catch (IOException ex) {
            // Native config correction would otherwise discard the remaining aliases.
            throw new UncheckedIOException("Cannot migrate MCA TOML. Check config file permissions and retry; existing backups retained.", ex);
        }
    }

    private static CommentedConfig readPending(Path path) {
        if (path == null || !Files.isRegularFile(path)) return CommentedConfig.inMemory();
        try (Reader reader = Files.newBufferedReader(path)) {
            return new TomlParser().parse(reader);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Cannot read retained MCA config migration data at " + path, ex);
        }
    }

    /** Recognize only historical MCA layouts; never reinterpret arbitrary user-defined tables. */
    private static boolean isRecognizedLegacyPath(LocatedValue old, Destination target) {
        if (old.source() == ConfigScope.SERVER && old.path().equals(old.leaf()))
            return target.scope() == ConfigScope.SERVER; // Earlier SERVER specs used flat root keys.
        if (old.source() == ConfigScope.SERVER && old.path().equals("player_customization." + old.leaf()))
            return target.scope() == ConfigScope.SERVER; // Former SERVER categories before the split.
        if (old.source() == ConfigScope.COMMON && old.path().equals("ai." + old.leaf()))
            return target.scope() == ConfigScope.SERVER || target.scope() == ConfigScope.CLIENT;
        return old.source() == ConfigScope.COMMON && old.path().equals("tts." + old.leaf())
                && target.scope() == ConfigScope.CLIENT;
    }

    private static void collectUnknown(ConfigScope scope, CommentedConfig document,
                                       List<String> parents, List<LocatedValue> result) {
        for (var entry : document.valueMap().entrySet()) {
            List<String> path = new ArrayList<>(parents);
            path.add(entry.getKey());
            if (entry.getValue() instanceof CommentedConfig nested) {
                collectUnknown(scope, nested, path, result);
            } else if (!Config.schema(scope).paths().contains(String.join(".", path))) {
                result.add(new LocatedValue(scope, String.join(".", path), entry.getKey(),
                        entry.getValue(), document.getComment(entry.getKey())));
            }
        }
    }

}
