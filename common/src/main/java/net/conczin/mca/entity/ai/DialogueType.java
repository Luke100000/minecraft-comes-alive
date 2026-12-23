package net.conczin.mca.entity.ai;

import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.entity.ai.relationship.Personality;
import net.minecraft.locale.Language;
import net.minecraft.util.RandomSource;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum DialogueType {
    ADULT(null),
    ADULTP(ADULT),
    UNASSIGNED(ADULT),
    BABY(UNASSIGNED),
    CHILD(ADULT),
    CHILDP(CHILD),
    TODDLER(CHILD),
    TODDLERP(CHILDP),
    SPOUSE(ADULT),
    TEEN(ADULT),
    TEENP(TEEN),
    ENGAGED(ADULT);

    private static final RandomSource random = RandomSource.create();
    private static final DialogueType[] VALUES = values();
    public static final Map<String, DialogueType> MAP = Arrays.stream(VALUES).collect(Collectors.toMap(DialogueType::name, Function.identity()));
    public final DialogueType fallback;

    DialogueType(DialogueType fallback) {
        this.fallback = fallback;
    }

    public static DialogueType fromAge(AgeState state) {
        for (DialogueType t : values()) {
            if (t.name().equals(state.name())) {
                return t;
            }
        }
        return UNASSIGNED;
    }

    public static DialogueType byId(int id) {
        if (id < 0 || id >= VALUES.length) {
            return UNASSIGNED;
        }
        return VALUES[id];
    }

    private static Optional<String> getPrefixedPhrase(DialogueType type, String prefix, String key) {
        //first, test every dialogue type
        DialogueType t = type;
        while (t != null) {
            String s = prefix + "." + t.name().toLowerCase(Locale.ENGLISH) + "." + key;
            if (Language.getInstance().has(s)) {
                return Optional.of(s);
            }
            t = t.fallback;
        }

        //then test without type
        String s = prefix + "." + key;
        if (Language.getInstance().has(s)) {
            return Optional.of(s);
        }

        return Optional.empty();
    }

    public static String applyFallback(String key, BooleanSupplier useExpandedPersonalityTranslations) {
        if (!key.contains("#")) {
            return key;
        }

        //extract flags
        Map<String, String> flags = new HashMap<>();
        for (String s : key.split("\\.")) {
            if (s.startsWith("#")) {
                flags.put(s.substring(1, 2), s.substring(2));
                key = key.replace(s + ".", "");
            }
        }

        //check for type
        DialogueType type = null;
        if (flags.containsKey("T")) {
            type = DialogueType.MAP.get(flags.get("T"));
        }
        if (type == null) {
            return key;
        }

        //first try professions
        //children can't have profession, this is already checked in the Messenger
        if (flags.containsKey("P") && random.nextBoolean()) {
            Optional<String> p = getPrefixedPhrase(type, flags.get("P"), key);
            if (p.isPresent()) {
                return p.get();
            }
        }

        //then try personality
        if (flags.containsKey("E") && useExpandedPersonalityTranslations.getAsBoolean()) {
            String personality = Personality.getDialoguePrefix(flags.get("E"));
            if (!(type.isPlayerChild() && personality.equals(Personality.FLIRTY.getDialoguePrefix()))) {
                Optional<String> p = getPrefixedPhrase(type, personality, key);
                //generic personality lines must not hide lines written for this age or relationship
                if (p.isPresent() && !(p.get().equals(personality + "." + key) && hasTypedPhrase(type, flags.get("G"), key))) {
                    return p.get();
                }
            }
        }

        //then try gender
        if (flags.containsKey("G")) {
            Optional<String> p = getPrefixedPhrase(type, flags.get("G"), key);
            if (p.isPresent()) {
                return p.get();
            }
        }

        //try all types
        DialogueType t = type;
        while (t != null) {
            String s = t.name().toLowerCase(Locale.ENGLISH) + "." + key;
            if (Language.getInstance().has(s)) {
                return s;
            }
            t = t.fallback;
        }

        return key;
    }

    private static boolean hasTypedPhrase(DialogueType type, String gender, String key) {
        //every type falls back to ADULT, which the generic lines are written for
        for (DialogueType t = type; t != ADULT; t = t.fallback) {
            String s = t.name().toLowerCase(Locale.ENGLISH) + "." + key;
            if (Language.getInstance().has(s) || Language.getInstance().has(gender + "." + s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return Returns the player-child variant
     */
    public DialogueType toChild() {
        return switch (this) {
            case TODDLER -> TODDLERP;
            case CHILD -> CHILDP;
            case TEEN -> TEENP;
            case ADULT -> ADULTP;
            default -> UNASSIGNED;
        };
    }

    private boolean isPlayerChild() {
        return this == TODDLERP || this == CHILDP || this == TEENP || this == ADULTP;
    }
}
