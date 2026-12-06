package net.conczin.mca.resources;

import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.resources.Identifier;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Shared eye validation and fallback rules for server and client catalogs. */
public final class EyeSelection {
    private static final Comparator<EyeDefinition> BY_ID = Comparator.comparing(
            entry -> entry.id().toString(),
            SkinListEntry::compareIdentifiers
    );

    private EyeSelection() {
    }

    private static boolean contains(Map<Identifier, EyeDefinition> definitions, Identifier eye, Gender gender) {
        EyeDefinition definition = definitions.get(eye);
        return definition != null && SkinSelection.matchesGender(definition.gender(), gender);
    }

    public static Identifier resolve(Map<Identifier, EyeDefinition> definitions, Identifier eye, Gender gender) {
        if (contains(definitions, eye, gender)) {
            return eye;
        }

        List<Identifier> candidates = idsForGender(definitions, gender);
        return candidates.isEmpty()
                ? EyeStyles.DEFAULT
                : candidates.get(Math.floorMod(eye.hashCode(), candidates.size()));
    }

    public static Identifier resolveManual(Map<Identifier, EyeDefinition> definitions, Identifier eye, Gender gender) {
        return definitions.containsKey(eye) ? eye : resolve(definitions, eye, gender);
    }

    public static List<Identifier> idsForGender(Map<Identifier, EyeDefinition> definitions, Gender gender) {
        return definitionsForGender(definitions, gender).stream()
                .map(EyeDefinition::id)
                .toList();
    }

    public static List<Identifier> idsForEditor(Map<Identifier, EyeDefinition> definitions, Gender filterGender) {
        return definitions.values().stream()
                .filter(entry -> SkinSelection.matchesEditorGender(entry.gender(), filterGender))
                .sorted(BY_ID)
                .map(EyeDefinition::id)
                .toList();
    }

    static List<EyeDefinition> definitionsForGender(Map<Identifier, EyeDefinition> definitions, Gender gender) {
        return definitions.values().stream()
                .filter(entry -> SkinSelection.matchesGender(entry.gender(), gender))
                .sorted(BY_ID)
                .toList();
    }
}
