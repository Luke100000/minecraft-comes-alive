package net.conczin.mca.datafix;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.conczin.mca.entity.ai.EyeGenetics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McaDataFixersTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void legacyMourningSiteDefaultsToOverworld() {
        BlockPos grave = new BlockPos(12, 64, -7);
        CompoundTag mourningSite = new CompoundTag();
        mourningSite.put("value", BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, grave).result().orElseThrow());
        mourningSite.putLong("ttl", 123L);

        CompoundTag untouchedMemory = new CompoundTag();
        untouchedMemory.putString("marker", "keep-me");

        CompoundTag memories = new CompoundTag();
        memories.put("mca:mourning_site", mourningSite);
        memories.put("minecraft:home", untouchedMemory);

        CompoundTag brain = new CompoundTag();
        brain.put("memories", memories);

        CompoundTag input = new CompoundTag();
        input.putInt(McaDataFixers.DATA_VERSION_KEY, 1);
        input.put("Brain", brain);

        CompoundTag migrated = McaDataFixers.update(input);

        assertEquals(McaDataFixers.CURRENT_VERSION, migrated.getInt(McaDataFixers.DATA_VERSION_KEY).orElseThrow());
        CompoundTag migratedMemories = migrated.getCompound("Brain").orElseThrow()
                .getCompound("memories").orElseThrow();
        CompoundTag migratedSite = migratedMemories.getCompound("mca:mourning_site").orElseThrow();
        GlobalPos globalPos = GlobalPos.CODEC
                .parse(NbtOps.INSTANCE, migratedSite.get("value"))
                .result()
                .orElseThrow();

        assertEquals(Level.OVERWORLD, globalPos.dimension());
        assertEquals(grave, globalPos.pos());
        assertEquals(123L, migratedSite.getLong("ttl").orElseThrow());
        assertEquals(untouchedMemory, migratedMemories.getCompound("minecraft:home").orElseThrow());
    }

    @Test
    void alreadyGlobalMourningSiteIsNotWrappedAgain() {
        GlobalPos grave = GlobalPos.of(Level.NETHER, new BlockPos(4, 70, 9));
        CompoundTag mourningSite = new CompoundTag();
        mourningSite.put("value", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, grave).result().orElseThrow());

        CompoundTag memories = new CompoundTag();
        memories.put("mca:mourning_site", mourningSite);

        CompoundTag brain = new CompoundTag();
        brain.put("memories", memories);

        CompoundTag input = new CompoundTag();
        input.putInt(McaDataFixers.DATA_VERSION_KEY, 1);
        input.put("Brain", brain);

        CompoundTag migrated = McaDataFixers.update(input);
        GlobalPos migratedPos = GlobalPos.CODEC
                .parse(NbtOps.INSTANCE, migrated.getCompound("Brain").orElseThrow()
                        .getCompound("memories").orElseThrow()
                        .getCompound("mca:mourning_site").orElseThrow()
                        .get("value"))
                .result()
                .orElseThrow();

        assertEquals(grave, migratedPos);
    }

    @Test
    void malformedMourningSiteIsDroppedWithoutTouchingOtherMemories() {
        CompoundTag mourningSite = new CompoundTag();
        mourningSite.putString("value", "not-a-position");

        CompoundTag untouchedMemory = new CompoundTag();
        untouchedMemory.putString("marker", "keep-me");

        CompoundTag memories = new CompoundTag();
        memories.put("mca:mourning_site", mourningSite);
        memories.put("minecraft:home", untouchedMemory);

        CompoundTag brain = new CompoundTag();
        brain.put("memories", memories);

        CompoundTag input = new CompoundTag();
        input.putInt(McaDataFixers.DATA_VERSION_KEY, 1);
        input.put("Brain", brain);

        CompoundTag migrated = McaDataFixers.update(input);
        CompoundTag migratedMemories = migrated.getCompound("Brain").orElseThrow()
                .getCompound("memories").orElseThrow();

        assertFalse(migratedMemories.contains("mca:mourning_site"));
        assertEquals(untouchedMemory, migratedMemories.getCompound("minecraft:home").orElseThrow());
    }

    @Test
    void nestedPayloadKeepsIndependentVersionAndNativeUnlockedState() {
        CompoundTag input = new CompoundTag();
        input.putInt(McaDataFixers.DATA_VERSION_KEY, 1);
        input.putBoolean("AgeLocked", false);
        CompoundTag nested = new CompoundTag();
        nested.putInt(McaDataFixers.DATA_VERSION_KEY, 3);
        nested.putFloat("GeneEyeColor", 0.75F);
        nested.putInt("EyeColor", 0xFF112233);
        nested.putInt("EyeHeight", -1);
        input.put("MCAData", nested);
        CompoundTag before = input.copy();

        CompoundTag migrated = McaDataFixers.update(input);
        CompoundTag appearance = migrated.getCompound("MCAData").orElseThrow();
        assertEquals(McaDataFixers.CURRENT_VERSION, migrated.getInt(McaDataFixers.DATA_VERSION_KEY).orElseThrow());
        assertEquals(McaDataFixers.CURRENT_VERSION, appearance.getInt(McaDataFixers.DATA_VERSION_KEY).orElseThrow());
        assertFalse(migrated.getBoolean("AgeLocked").orElseThrow());
        assertFalse(migrated.contains(EyeGenetics.KEY));
        assertFalse(migrated.contains("GeneEyeColor"));
        assertEquals(0xFF112233, appearance.getInt("EyeColor").orElseThrow());
        assertEquals(-1, appearance.getInt("EyeHeight").orElseThrow());
        assertEquals(0.75F, appearance.getCompound(EyeGenetics.KEY).orElseThrow()
                .getCompound("LegacyNatural").orElseThrow().getFloat("Scalar").orElseThrow());
        assertEquals(before, input);
        assertEquals(migrated, McaDataFixers.update(migrated));
    }

    @Test
    void nestedFuturePayloadIsOpaqueEvenWhenOuterVersionNeedsMigration() {
        CompoundTag future = new CompoundTag();
        future.putInt(McaDataFixers.DATA_VERSION_KEY, McaDataFixers.CURRENT_VERSION + 1);
        future.putString("EyeHeight", "future-format");
        future.putString(EyeGenetics.KEY, "opaque");
        CompoundTag input = new CompoundTag();
        input.putInt(McaDataFixers.DATA_VERSION_KEY, 2);
        input.put("MCAData", future);

        CompoundTag migrated = McaDataFixers.update(input);
        assertEquals(McaDataFixers.CURRENT_VERSION, migrated.getInt(McaDataFixers.DATA_VERSION_KEY).orElseThrow());
        assertEquals(future, migrated.getCompound("MCAData").orElseThrow());
        assertFalse(migrated.contains(EyeGenetics.KEY));
        McaDataFixers.stampCurrentVersion(migrated);
        assertEquals(future, migrated.getCompound("MCAData").orElseThrow());
        assertEquals(migrated, McaDataFixers.update(migrated));
    }

    @Test
    void legacyNoAgingTraitMigratesButExplicitUnlockedStateSurvives() {
        CompoundTag traits = new CompoundTag();
        traits.putBoolean("mca:no_aging", true);
        CompoundTag legacy = new CompoundTag();
        legacy.put("Traits", traits);
        assertTrue(McaDataFixers.update(legacy).getBoolean("AgeLocked").orElseThrow());

        legacy.putBoolean("AgeLocked", false);
        assertFalse(McaDataFixers.update(legacy).getBoolean("AgeLocked").orElseThrow());
    }
    @Test
    void sharedHairMovesAllLegacyIdsInFlatAndNestedSavesWithoutChangingUnknownOrFutureData() {
        for (String legacy : new String[]{"male/5", "female/7", "male/19", "female/19", "custom/91"}) {
            String id = "mca:skins/hair/" + legacy + ".png";
            String expected = legacy.startsWith("custom/") ? id
                    : "mca:skins/hair/neutral/" + (legacy.endsWith("/19") ? 19 : 7) + ".png";
            CompoundTag old = new CompoundTag();
            old.putInt(McaDataFixers.DATA_VERSION_KEY, 4);
            for (String key : new String[]{"Hair", "HairStyle", "HairBase"}) old.putString(key, id);
            CompoundTag nested = new CompoundTag();
            nested.put("MCAData", old.copy());
            for (CompoundTag payload : new CompoundTag[]{old, nested}) {
                CompoundTag before = payload.copy();
                CompoundTag migrated = McaDataFixers.update(payload);
                CompoundTag appearance = migrated.getCompound("MCAData").orElse(migrated);
                for (String key : new String[]{"Hair", "HairStyle", "HairBase"}) {
                    assertEquals(expected, appearance.getString(key).orElseThrow(), key + ": " + id);
                }
                assertEquals(5, appearance.getInt(McaDataFixers.DATA_VERSION_KEY).orElseThrow());
                assertEquals(before, payload);
                assertEquals(migrated, McaDataFixers.update(migrated));
            }
            CompoundTag future = old.copy();
            future.putInt(McaDataFixers.DATA_VERSION_KEY, McaDataFixers.CURRENT_VERSION + 1);
            CompoundTag before = future.copy();
            assertEquals(before, McaDataFixers.update(future));
            nested.put("MCAData", future);
            assertEquals(before, McaDataFixers.update(nested).getCompound("MCAData").orElseThrow());
        }
    }
}
