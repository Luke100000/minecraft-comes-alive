package net.conczin.mca.client.resources;

import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.BuiltInAppearanceCatalog;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.EyeSelection;
import net.conczin.mca.resources.EyeStyles;
import net.conczin.mca.resources.data.skin.*;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class ClientAppearanceCatalog {
    private static final BuiltInAppearanceCatalog.Catalog BUILT_IN = BuiltInAppearanceCatalog.get();
    private static final BuiltInAppearanceCatalog.Catalog EMPTY =
            new BuiltInAppearanceCatalog.Catalog(Map.of(), Map.of(), Map.of(), Map.of());
    private static final EyeDefinition BUNDLED_FALLBACK_EYE =
            new EyeDefinition(EyeStyles.DEFAULT, Gender.NEUTRAL, 1.0F, Map.of());
    private static final Set<Identifier> WARNED_MISSING_EYES = new HashSet<>();

    private static Map<String, Clothing> clothing = BUILT_IN.clothing();
    private static Map<String, BodySkin> bodySkins = BUILT_IN.bodySkins();
    private static Map<String, LayeredHair> layeredHair = BUILT_IN.layeredHair();
    private static Map<String, HairStyle> hairStyles = BUILT_IN.hairStyles();
    private static Map<String, Hair> hair = Map.of();
    private static Map<Identifier, EyeDefinition> eyes = Map.of();
    private static boolean serverSnapshotReady;

    private ClientAppearanceCatalog() {
    }

    public static void installServerSnapshot(
            Map<String, Clothing> serverClothing,
            Map<String, BodySkin> serverBodySkins,
            Map<String, LayeredHair> serverLayeredHair,
            Map<String, HairStyle> serverHairStyles,
            Map<String, Hair> serverHair,
            Map<Identifier, EyeDefinition> serverEyes
    ) {
        clothing = Map.copyOf(serverClothing);
        bodySkins = Map.copyOf(serverBodySkins);
        layeredHair = Map.copyOf(serverLayeredHair);
        hairStyles = Map.copyOf(serverHairStyles);
        hair = Map.copyOf(serverHair);
        eyes = Map.copyOf(serverEyes);
        serverSnapshotReady = true;
    }

    public static void clear() {
        discardServerSnapshot(BUILT_IN);
    }

    public static void serverUnavailable() {
        discardServerSnapshot(EMPTY);
    }

    private static void discardServerSnapshot(BuiltInAppearanceCatalog.Catalog catalog) {
        clothing = catalog.clothing();
        bodySkins = catalog.bodySkins();
        layeredHair = catalog.layeredHair();
        hairStyles = catalog.hairStyles();
        hair = Map.of();
        eyes = Map.of();
        serverSnapshotReady = false;
        WARNED_MISSING_EYES.clear();
    }

    public static boolean applyClothingUpdate(String identifier, Optional<Clothing> value) {
        if (!serverSnapshotReady || !validEntry(identifier, value)) {
            return false;
        }
        Clothing next = value.orElse(null);
        if (sameMetadata(clothing.get(identifier), next)) {
            return false;
        }
        clothing = withEntry(clothing, identifier, next);
        return true;
    }

    public static boolean applyHairUpdate(String identifier, Optional<Hair> newHair, Optional<HairStyle> newStyle) {
        if (!serverSnapshotReady || !validEntry(identifier, newHair) || !validEntry(identifier, newStyle)) {
            return false;
        }
        Hair nextHair = newHair.orElse(null);
        HairStyle nextStyle = newStyle.orElse(null);
        boolean hairUnchanged = sameMetadata(hair.get(identifier), nextHair);
        boolean styleUnchanged = sameStyle(hairStyles.get(identifier), nextStyle);
        if (!hairUnchanged) {
            hair = withEntry(hair, identifier, nextHair);
        }
        if (!styleUnchanged) {
            hairStyles = withEntry(hairStyles, identifier, nextStyle);
        }
        return !hairUnchanged || !styleUnchanged;
    }

    private static <T> Map<String, T> withEntry(Map<String, T> entries, String identifier, T value) {
        Map<String, T> changed = new HashMap<>(entries);
        if (value == null) {
            changed.remove(identifier);
        } else {
            changed.put(identifier, value);
        }
        return Map.copyOf(changed);
    }

    private static boolean sameMetadata(SkinListEntry previous, SkinListEntry next) {
        return previous == next || previous != null && next != null && previous.toJson().equals(next.toJson());
    }

    private static boolean sameStyle(HairStyle previous, HairStyle next) {
        if (previous == next) {
            return true;
        }
        if (previous == null || next == null || previous.getGender() != next.getGender()
                || Float.compare(previous.getChance(), next.getChance()) != 0 || previous.exclude() != next.exclude()) {
            return false;
        }
        for (LayeredHair.Category layer : LayeredHair.Category.values()) {
            if (!Objects.equals(previous.layer(layer), next.layer(layer))) {
                return false;
            }
        }
        return true;
    }

    private static boolean validEntry(String identifier, Optional<? extends SkinListEntry> value) {
        if (identifier == null || Identifier.tryParse(identifier) == null || value == null) {
            return false;
        }
        return value.isEmpty() || identifier.equals(value.get().getIdentifier());
    }

    public static Map<String, Clothing> clothing() {
        return clothing;
    }

    public static Map<String, Hair> hair() {
        return hair;
    }

    public static Map<String, BodySkin> bodySkins() {
        return bodySkins;
    }

    public static Map<String, LayeredHair> layeredHair() {
        return layeredHair;
    }

    public static Map<String, HairStyle> hairStyles() {
        return hairStyles;
    }

    public static List<Identifier> eyeIdsForEditor(Gender filterGender) {
        return EyeSelection.idsForEditor(eyes, filterGender);
    }

    public static List<Identifier> eyeIdsForQuickSelector(Gender gender, boolean genderSpecific) {
        return genderSpecific ? EyeSelection.idsForGender(eyes, gender) : eyeIdsForEditor(Gender.UNASSIGNED);
    }

    public static Identifier resolveEye(Identifier eye, Gender gender) {
        return EyeSelection.resolveManual(eyes, eye, gender);
    }

    static Identifier resolveEyeForRendering(Identifier eye, Gender gender,
                                                   Predicate<Identifier> available,
                                                   Consumer<Identifier> warnMissing) {
        if (!available.test(eye)) {
            warnMissingEye(eye, warnMissing);
            return EyeStyles.DEFAULT;
        }
        Identifier selected = resolveEye(eye, gender);
        if (!selected.equals(eye) && !available.test(selected)) {
            warnMissingEye(selected, warnMissing);
            return EyeStyles.DEFAULT;
        }
        return selected;
    }

    private static void warnMissingEye(Identifier eye, Consumer<Identifier> warnMissing) {
        if (serverSnapshotReady && warnMissing != null && WARNED_MISSING_EYES.add(eye)) {
            warnMissing.accept(eye);
        }
    }

    static boolean containsEye(Identifier id) {
        return eyes.containsKey(id);
    }

    public static EyeDefinition eyeDefinition(Identifier id) {
        return EyeStyles.DEFAULT.equals(id) ? eyes.getOrDefault(id, BUNDLED_FALLBACK_EYE) : eyes.get(id);
    }

}
