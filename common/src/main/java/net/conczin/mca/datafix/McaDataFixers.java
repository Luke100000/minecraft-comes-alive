package net.conczin.mca.datafix;

import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.serialization.Dynamic;
import net.conczin.mca.datafix.fixes.EyeGeneticsFix;
import net.conczin.mca.datafix.fixes.FamilyEyeGeneticsFix;
import net.conczin.mca.datafix.fixes.MourningSiteMemoryFix;
import net.conczin.mca.datafix.fixes.NoAgingAgeLockFix;
import net.conczin.mca.datafix.fixes.PersonalityAndTraitsFix;
import net.conczin.mca.datafix.fixes.SharedHairFix;
import net.conczin.mca.entity.ai.EyeGenetics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;

/**
 * MCA-owned DataFixerUpper pipeline for persisted MCA entity data.
 *
 * <p>Minecraft's own {@code DataVersion} cannot distinguish two MCA releases
 * targeting the same Minecraft version, so MCA data carries an independent
 * version and is upgraded before tracked values are decoded.</p>
 */
public final class McaDataFixers {
    public static final String DATA_VERSION_KEY = "MCADataVersion";
    public static final String AGE_LOCKED_MIGRATION_KEY = "AgeLocked";
    public static final int CURRENT_VERSION = 5;
    public static final DSL.TypeReference MCA_DATA = () -> "mca:data";

    private static final String LEGACY_MCA_DATA_KEY = "MCAData";
    private static final DataFixer FIXER = createFixer();

    private McaDataFixers() {
    }

    /**
     * Upgrades MCA entity data to the current version.
     *
     * <p>Both legacy flat payloads and the current nested {@code MCAData}
     * representation are handled. The storage shape is preserved here; this
     * fixer only upgrades MCA payload contents. Current payloads are returned
     * unchanged, while payloads from a future MCA version are copied without
     * modification.</p>
     */
    public static CompoundTag update(CompoundTag input) {
        if (getVersion(input) > CURRENT_VERSION) {
            return input.copy();
        }

        CompoundTag updated = updatePayload(input);
        CompoundTag nested = updated.getCompound(LEGACY_MCA_DATA_KEY).orElse(null);
        if (nested == null) {
            return updated;
        }

        CompoundTag migratedNested = updatePayload(nested);
        if (migratedNested == nested) {
            return updated;
        }

        if (updated == input) {
            updated = input.copy();
        }
        updated.put(LEGACY_MCA_DATA_KEY, migratedNested);
        return updated;
    }

    /**
     * Marks newly written data as current without overwriting a future version.
     */
    public static void stampCurrentVersion(CompoundTag output) {
        if (getVersion(output) > CURRENT_VERSION) {
            return;
        }

        stampPayload(output);
        CompoundTag nested = output.getCompound(LEGACY_MCA_DATA_KEY).orElse(null);
        if (nested != null) {
            stampPayload(nested);
            output.put(LEGACY_MCA_DATA_KEY, nested);
        }
    }

    private static CompoundTag updatePayload(CompoundTag input) {
        int sourceVersion = getVersion(input);
        if (sourceVersion >= CURRENT_VERSION) {
            return input;
        }

        CompoundTag copy = input.copy();
        if (sourceVersion < 4 && copy.getCompound(LEGACY_MCA_DATA_KEY).isEmpty()
                && copy.getCompoundOrEmpty(EyeGenetics.KEY).isEmpty()) {
            copy.remove(EyeGenetics.KEY);
            CompoundTag captured = new CompoundTag();
            captured.putInt("Format", EyeGenetics.FORMAT);
            CompoundTag legacy = EyeGenetics.captureLegacyNatural(input);
            if (!legacy.isEmpty()) captured.put("LegacyNatural", legacy);
            copy.put(FamilyEyeGeneticsFix.CAPTURE_KEY, captured);
        }
        Dynamic<Tag> result = FIXER.update(
                MCA_DATA,
                new Dynamic<>(NbtOps.INSTANCE, copy),
                sourceVersion,
                CURRENT_VERSION
        );
        CompoundTag migrated = result.getValue() instanceof CompoundTag compound ? compound : copy;
        migrated.putInt(DATA_VERSION_KEY, CURRENT_VERSION);
        return migrated;
    }

    private static int getVersion(CompoundTag input) {
        return input.getInt(DATA_VERSION_KEY).orElse(0);
    }

    private static void stampPayload(CompoundTag output) {
        if (getVersion(output) <= CURRENT_VERSION) {
            output.putInt(DATA_VERSION_KEY, CURRENT_VERSION);
        }
    }

    private static DataFixer createFixer() {
        DataFixerBuilder builder = new DataFixerBuilder(CURRENT_VERSION);
        builder.addSchema(0, McaDataSchema::new);
        Schema versionOne = builder.addSchema(1, Schema::new);
        builder.addFixer(new PersonalityAndTraitsFix(versionOne));
        Schema versionTwo = builder.addSchema(2, Schema::new);
        builder.addFixer(new NoAgingAgeLockFix(versionTwo));
        builder.addFixer(new MourningSiteMemoryFix(versionTwo));
        // Reapply the idempotent mourning fix for version-2 saves from either branch.
        Schema versionThree = builder.addSchema(3, Schema::new);
        builder.addFixer(new MourningSiteMemoryFix(versionThree));
        builder.addFixer(new EyeGeneticsFix(versionThree));
        Schema versionFour = builder.addSchema(4, Schema::new);
        builder.addFixer(new FamilyEyeGeneticsFix(versionFour));
        Schema versionFive = builder.addSchema(5, Schema::new);
        builder.addFixer(new SharedHairFix(versionFive));
        return builder.build().fixer();
    }
}
