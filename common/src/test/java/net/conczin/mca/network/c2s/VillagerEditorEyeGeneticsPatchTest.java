package net.conczin.mca.network.c2s;

import net.conczin.mca.datafix.McaDataFixers;
import net.conczin.mca.entity.PlayerDimensions;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.util.NbtHelper;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillagerEditorEyeGeneticsPatchTest {
    @Test
    void rejectingAnEyeEditKeepsAnUnavailableSavedStyle() {
        CompoundTag saved = new CompoundTag();
        saved.putString("EyeTexture", "pack:skins/face/absent.png");
        String replacement = "mca:skins/face/normal/0.png";
        for (String attempt : new String[]{"", "pack:skins/face/unknown.png", replacement}) {
            CompoundTag edit = saved.copy();
            edit.putString("EyeTexture", attempt);
            VillagerEditorSyncRequest.sanitizeEyeSelection(edit, saved, replacement::equals);
            assertEquals(replacement.equals(attempt) ? replacement : "pack:skins/face/absent.png",
                    edit.getString("EyeTexture").orElseThrow());
        }
    }

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void eyeHeightCanBeEditedWithoutChangingServerEyeGenetics() {
        CompoundTag server = new CompoundTag();
        mca(server).putInt("EyeHeight", 1);
        CompoundTag dna = new CompoundTag();
        dna.putInt("Format", 99);
        mca(server).put("EyeGenetics", dna);
        CompoundTag patch = new CompoundTag();
        mca(patch).putInt("EyeHeight", -1);
        mca(patch).put("EyeGenetics", new CompoundTag());
        assertEquals(-1, mca(VillagerEditorSyncRequest.createEditorPatch(patch)).getInt("EyeHeight").orElseThrow());
        CompoundTag merged = mca(VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch));
        assertEquals(-1, merged.getInt("EyeHeight").orElseThrow());
        assertEquals(dna, merged.getCompound("EyeGenetics").orElseThrow());
    }

    @Test
    void invalidEyeHeightEditsRetainTheExistingChoice() {
        CompoundTag server = new CompoundTag();
        mca(server).putInt("EyeHeight", 1);
        CompoundTag patch = new CompoundTag();
        mca(patch).putInt("EyeHeight", 2);
        assertEquals(1, mca(VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch)).getInt("EyeHeight").orElseThrow());
        mca(patch).putString("EyeHeight", "higher");
        assertEquals(1, mca(VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch)).getInt("EyeHeight").orElseThrow());
        mca(patch).putFloat("EyeHeight", -0.5f);
        assertEquals(1, mca(VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch)).getInt("EyeHeight").orElseThrow());
    }

    @Test
    void staleScalarEchoAndClientDnaCannotReplaceServerEyes() {
        CompoundTag server = new CompoundTag();
        mca(server).putFloat("GeneEyeColor", 0.6F);
        CompoundTag dna = new CompoundTag();
        dna.putInt("Format", 99);
        mca(server).put("EyeGenetics", dna);
        CompoundTag patch = new CompoundTag();
        mca(patch).putFloat("GeneEyeColor", 0.1F);
        mca(patch).put("EyeGenetics", new CompoundTag());
        mca(patch).putInt("EyeColor", -1);
        mca(patch).putFloat("GeneSize", 0.9F);
        var merged = mca(VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch));
        assertEquals(0.6F, merged.getFloat("GeneEyeColor").orElseThrow());
        assertEquals(dna, merged.getCompound("EyeGenetics").orElseThrow());
        assertEquals(-1, merged.getInt("EyeColor").orElseThrow());
        assertEquals(0.9F, merged.getFloat("GeneSize").orElseThrow());
        var outgoing = mca(VillagerEditorSyncRequest.createEditorPatch(patch));
        assertFalse(outgoing.contains("GeneEyeColor"));
        assertFalse(outgoing.contains("EyeGenetics"));
    }

    @Test
    void creatingNestedAppearanceRetainsLegacyServerEyes() {
        CompoundTag server = new CompoundTag();
        server.putFloat("GeneEyeColor", 0.6F);
        CompoundTag dna = new CompoundTag();
        dna.putInt("Format", 99);
        server.put("EyeGenetics", dna);
        CompoundTag patch = new CompoundTag();
        mca(patch).putInt("EyeHeight", -1);

        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch);
        CompoundTag appearance = merged.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow();
        assertEquals(-1, appearance.getInt("EyeHeight").orElseThrow());
        assertEquals(dna, appearance.getCompound("EyeGenetics").orElseThrow());
        assertEquals(0.6F, appearance.getFloat("GeneEyeColor").orElseThrow());
        assertFalse(merged.contains("EyeGenetics"));
        assertEquals(dna, server.getCompound("EyeGenetics").orElseThrow());
    }

    @Test
    void sparseLegacyEditRetainsBodyAndVanillaState() {
        CompoundTag server = new CompoundTag();
        McaDataFixers.stampCurrentVersion(server);
        server.putInt("Age", -1200);
        server.putBoolean("AgeLocked", false);
        server.putString("CustomName", "Villager");
        server.putFloat("GeneSize", 0.85F);
        server.putFloat("GeneWidth", 0.75F);
        server.putInt("HairDye", 0xE02030);
        server.putString("Personality", "mca:friendly");
        CompoundTag traits = new CompoundTag();
        traits.putBoolean(Traits.DWARFISM.getId().toString(), true);
        server.put("Traits", traits);
        CompoundTag patch = new CompoundTag();
        mca(patch).putInt("EyeHeight", 1);

        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch);
        CompoundTag appearance = merged.getCompound(VillagerEntityMCA.MCA_DATA_KEY).orElseThrow();
        assertEquals(1, appearance.getInt("EyeHeight").orElseThrow());
        assertEquals(PlayerDimensions.fromEntityData(server), PlayerDimensions.fromEntityData(merged));
        assertEquals(traits, appearance.getCompound("Traits").orElseThrow());
        assertEquals(0xE02030, appearance.getInt("HairDye").orElseThrow());
        assertEquals("mca:friendly", appearance.getString("Personality").orElseThrow());
        assertEquals(McaDataFixers.CURRENT_VERSION, appearance.getInt(McaDataFixers.DATA_VERSION_KEY).orElseThrow());
        assertEquals(-1200, merged.getInt("Age").orElseThrow());
        assertFalse(merged.getBoolean("AgeLocked").orElseThrow());
        assertEquals("Villager", merged.getString("CustomName").orElseThrow());
        assertFalse(appearance.contains("AgeLocked"));
    }

    @Test
    void existingNestedAppearanceRemainsAuthoritative() {
        CompoundTag server = new CompoundTag();
        server.putFloat("GeneWidth", 0.1F);
        mca(server).putFloat("GeneWidth", 0.8F);
        CompoundTag patch = new CompoundTag();
        mca(patch).putInt("EyeHeight", 1);

        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch);
        assertEquals(0.8F, mca(merged).getFloat("GeneWidth").orElseThrow());
    }

    @Test
    void futureOuterAndNestedAppearanceRejectEdits() {
        CompoundTag patch = new CompoundTag();
        patch.putString("CustomName", "edited");
        mca(patch).putInt("EyeHeight", 1);
        CompoundTag futureOuter = new CompoundTag();
        futureOuter.putInt(McaDataFixers.DATA_VERSION_KEY, McaDataFixers.CURRENT_VERSION + 1);
        futureOuter.putString("EyeHeight", "future height");
        CompoundTag futureNested = new CompoundTag();
        futureNested.put(VillagerEntityMCA.MCA_DATA_KEY, futureOuter.copy());

        assertEquals(futureOuter, VillagerEditorSyncRequest.mergeAllowedEditorPatch(futureOuter, patch));
        assertEquals(futureNested, VillagerEditorSyncRequest.mergeAllowedEditorPatch(futureNested, patch));
    }

    private static CompoundTag mca(CompoundTag data) {
        return NbtHelper.getOrCreateCompound(data, VillagerEntityMCA.MCA_DATA_KEY);
    }
}
