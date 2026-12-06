package net.conczin.mca.resources;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.ResourceLocationException;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.*;

public final class EyeCatalog {
    public static final ResourceLocation ID = MCA.locate("skins/eyes");
    private static final Map<ResourceManager, LoadedCatalog> CATALOGS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final EyeCatalog EMPTY = new EyeCatalog(Map.of());
    private final Map<ResourceLocation, EyeDefinition> definitions;

    private EyeCatalog(Map<ResourceLocation, EyeDefinition> definitions) {
        this.definitions = definitions;
    }

    public static EyeCatalog getInstance() {
        return MCA.getServer().map(server -> forResources(server.getResourceManager())).orElse(EMPTY);
    }

    public static EyeCatalog forResources(ResourceManager manager) {
        // A newly created world can open with a different manager than the one used for its datapack reload.
        return CATALOGS.computeIfAbsent(manager, resources -> fromCollections(readCollections(resources))).effective();
    }

    public static PreparableReloadListener reloadListener() {
        return new SimplePreparableReloadListener<Map<ResourceLocation, List<EyeDefinition>>>() {
            @Override
            protected Map<ResourceLocation, List<EyeDefinition>> prepare(ResourceManager manager, ProfilerFiller profiler) {
                return readCollections(manager);
            }

            @Override
            protected void apply(Map<ResourceLocation, List<EyeDefinition>> data, ResourceManager manager, ProfilerFiller profiler) {
                // An uncommitted reload must never replace the running manager's catalog.
                CATALOGS.put(manager, fromCollections(data));
            }
        };
    }

    private static Map<ResourceLocation, List<EyeDefinition>> readCollections(ResourceManager manager) {
        return SkinListJson.textureCollections(manager, ID.getPath(), AppearanceCatalogLoader::parseEyes);
    }

    private static LoadedCatalog fromCollections(Map<ResourceLocation, List<EyeDefinition>> collections) {
        Map<ResourceLocation, EyeDefinition> loaded = new HashMap<>();
        for (List<EyeDefinition> entries : collections.values()) {
            entries.forEach(definition -> loaded.put(definition.id(), definition));
        }
        return new LoadedCatalog(Map.copyOf(loaded));
    }

    private static final class LoadedCatalog {
        private final Map<ResourceLocation, EyeDefinition> definitions;
        private EyeCatalog effective;

        private LoadedCatalog(Map<ResourceLocation, EyeDefinition> definitions) {
            this.definitions = definitions;
        }

        private synchronized EyeCatalog effective() {
            // Initial datapack loading can precede the world's SERVER config.
            if (effective == null) {
                effective = new EyeCatalog(selectEnabledDefinitions(definitions));
            }
            return effective;
        }
    }

    private static Map<ResourceLocation, EyeDefinition> selectEnabledDefinitions(Map<ResourceLocation, EyeDefinition> loaded) {
        Set<ResourceLocation> disabled = new HashSet<>();
        List<? extends String> configured = Config.SERVER.disabledEyeTextures.get();
        if (configured != null) {
            for (String identifier : configured) {
                try {
                    disabled.add(ResourceLocation.parse(identifier));
                } catch (ResourceLocationException exception) {
                    MCA.LOGGER.warn("Invalid disabled eye texture identifier {}", identifier, exception);
                }
            }
        }

        List<EyeDefinition> entries = loaded.values().stream()
                .sorted((a, b) -> SkinListEntry.compareIdentifiers(a.id().toString(), b.id().toString()))
                .toList();
        List<EyeDefinition> selected = new ArrayList<>(entries);
        selected.removeIf(entry -> disabled.contains(entry.id()));
        ensureGenderFallback(selected, entries, Gender.MALE);
        ensureGenderFallback(selected, entries, Gender.FEMALE);

        Map<ResourceLocation, EyeDefinition> effective = new HashMap<>();
        selected.forEach(definition -> effective.put(definition.id(), definition));
        return Map.copyOf(effective);
    }

    public ResourceLocation resolve(ResourceLocation eye, Gender gender) {
        return EyeSelection.resolve(definitions, eye, gender);
    }

    public ResourceLocation pick(Gender gender) {
        List<EyeDefinition> candidates = candidates(gender);
        if (candidates.isEmpty()) {
            return EyeStyles.DEFAULT;
        }

        WeightedPool.Mutable<ResourceLocation> pool = new WeightedPool.Mutable<>(EyeStyles.DEFAULT);
        candidates.forEach(entry -> pool.add(entry.id(), entry.chance()));
        return pool.pickOne();
    }

    public boolean contains(ResourceLocation eye) {
        return definitions.containsKey(eye);
    }

    private List<EyeDefinition> candidates(Gender gender) {
        return EyeSelection.definitionsForGender(definitions, gender);
    }

    private static void ensureGenderFallback(List<EyeDefinition> selected, List<EyeDefinition> all, Gender gender) {
        if (selected.stream().anyMatch(entry -> SkinSelection.matchesGender(entry.gender(), gender))) {
            return;
        }

        EyeDefinition fallback = all.stream()
                .filter(entry -> SkinSelection.matchesGender(entry.gender(), gender))
                .findFirst()
                .orElseGet(EyeCatalog::defaultDefinition);
        selected.removeIf(entry -> entry.id().equals(fallback.id()));
        selected.add(fallback);
        MCA.LOGGER.warn("No enabled eye texture is compatible with {}; keeping {} as a fallback", gender, fallback.id());
    }

    private static EyeDefinition defaultDefinition() {
        return new EyeDefinition(EyeStyles.DEFAULT, Gender.NEUTRAL, 1.0F, Map.of());
    }

    public Map<ResourceLocation, EyeDefinition> effectiveDefinitions() {
        return definitions;
    }

}
