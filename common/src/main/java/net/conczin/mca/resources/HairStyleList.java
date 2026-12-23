package net.conczin.mca.resources;

import com.google.gson.JsonElement;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

public class HairStyleList extends SimpleJsonResourceReloadListener<JsonElement> {
    public static final Identifier ID = MCA.locate("skins/hair_styles");
    public final HashMap<String, HairStyle> styles = new HashMap<>();

    public HairStyleList() {
        super(ExtraCodecs.JSON, FileToIdConverter.json("skins/hair_styles"));
    }

    public static HairStyleList getInstance() {
        return MCA.getServer().map(ServerAppearanceCatalog::current).map(ServerAppearanceCatalog::hairStyles).orElse(null);
    }

    @Override
    protected void apply(Map<Identifier, JsonElement> data, ResourceManager manager, ProfilerFiller profiler) {
        styles.clear();

        data.forEach((id, file) -> AppearanceCatalogLoader.addHairStyles(styles, id, file));
    }

    public HashMap<String, HairStyle> getAllStyles(Map<String, Hair> extraHair) {
        HashMap<String, HairStyle> allStyles = new HashMap<>(styles);
        extraHair.values().forEach(hair -> allStyles.compute(hair.getIdentifier(), (identifier, explicit) -> resolveEffectiveStyle(hair, explicit)));
        return allStyles;
    }

    @Nullable
    public static HairStyle resolveEffectiveStyle(@Nullable Hair hair, @Nullable HairStyle explicit) {
        if (explicit != null) {
            return explicit;
        }
        return hair == null ? null : HairStyle.fromHair(hair);
    }

    public HairStyle get(String identifier) {
        return styles.get(identifier);
    }

    public List<HairStyle> getStyles(Gender gender) {
        return getStyles(gender, Map.of());
    }

    public List<HairStyle> getStyles(Gender gender, Map<String, Hair> extraHair) {
        return getAllStyles(extraHair).values().stream()
                .filter(style -> SkinSelection.matchesGender(style, gender))
                .sorted((a, b) -> SkinListEntry.compareIdentifiers(a.getIdentifier(), b.getIdentifier()))
                .toList();
    }

    public WeightedPool<String> getPool(Gender gender) {
        return getStyles(gender).stream()
                .filter(style -> !style.exclude())
                .collect(() -> new WeightedPool.Mutable<>("mca:missing"),
                        (list, entry) -> list.add(entry.getIdentifier(), entry.getChance()),
                        (a, b) -> a.entries.addAll(b.entries));
    }

    public HairStyle pick(Gender gender) {
        return get(getPool(gender).pickOne());
    }

    public HairStyle pickNext(Gender gender, String currentStyleId, int offset) {
        return get(getPool(gender).pickNext(currentStyleId, offset));
    }

    public Optional<String> findMatchingStyleId(Gender gender, Function<LayeredHair.Category, String> layerGetter) {
        return getStyles(gender).stream()
                .filter(style -> matches(style, layerGetter))
                .map(HairStyle::getIdentifier)
                .findFirst();
    }

    private static boolean matches(HairStyle style, Function<LayeredHair.Category, String> layerGetter) {
        for (LayeredHair.Category category : LayeredHair.Category.values()) {
            if (!layerGetter.apply(category).equals(style.layer(category))) {
                return false;
            }
        }
        return true;
    }
}
