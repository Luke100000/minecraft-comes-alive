package net.conczin.mca.resources;

import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.ResourceLocationException;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.*;

public final class EyeCatalog extends SimplePreparableReloadListener<Map<ResourceLocation, List<EyeDefinition>>> {
    public static final ResourceLocation ID = MCA.locate("skins/eyes");
    private static final EyeCatalog EMPTY = new EyeCatalog();
    private Map<ResourceLocation, EyeDefinition> loadedDefinitions = Map.of();
    private Map<ResourceLocation, EyeDefinition> definitions = Map.of();

    public static EyeCatalog getInstance() {
        return MCA.getServer().map(ServerAppearanceCatalog::current).map(ServerAppearanceCatalog::eyes).orElse(EMPTY);
    }

    @Override
    protected Map<ResourceLocation, List<EyeDefinition>> prepare(ResourceManager manager, ProfilerFiller profiler) {
        return SkinListJson.textureCollections(manager, ID.getPath(), AppearanceCatalogLoader::parseEyes);
    }

    @Override
    protected synchronized void apply(Map<ResourceLocation, List<EyeDefinition>> collections, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, EyeDefinition> loaded = new HashMap<>();
        for (List<EyeDefinition> entries : collections.values()) {
            entries.forEach(definition -> loaded.put(definition.id(), definition));
        }
        loadedDefinitions = Map.copyOf(loaded);
        definitions = null;
    }

    private static Map<ResourceLocation, EyeDefinition> selectEnabledDefinitions(Map<ResourceLocation, EyeDefinition> loaded) {
        Set<ResourceLocation> disabled = new HashSet<>();
        for (String identifier : Config.SERVER.disabledEyeTextures.get()) {
            try {
                disabled.add(ResourceLocation.parse(identifier));
            } catch (ResourceLocationException exception) {
                MCA.LOGGER.warn("Invalid disabled eye texture identifier {}", identifier, exception);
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
        return EyeSelection.resolve(effectiveDefinitions(), eye, gender);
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
        return effectiveDefinitions().containsKey(eye);
    }

    private List<EyeDefinition> candidates(Gender gender) {
        return EyeSelection.definitionsForGender(effectiveDefinitions(), gender);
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

    public synchronized Map<ResourceLocation, EyeDefinition> effectiveDefinitions() {
        // Initial resource loading can precede the world's SERVER config.
        if (definitions == null) {
            definitions = selectEnabledDefinitions(loadedDefinitions);
        }
        return definitions;
    }

}
