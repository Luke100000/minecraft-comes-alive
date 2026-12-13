package net.conczin.mca.network.c2s;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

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
                    edit.getString("EyeTexture"));
        }
    }

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void eyeHeightCanBeEditedWithoutChangingServerEyeGenetics() {
        CompoundTag server = new CompoundTag();
        server.putInt("EyeHeight", 1);
        CompoundTag dna = new CompoundTag();
        dna.putInt("Format", 99);
        server.put("EyeGenetics", dna);
        CompoundTag patch = new CompoundTag();
        patch.putInt("EyeHeight", -1);
        patch.put("EyeGenetics", new CompoundTag());
        assertEquals(-1, VillagerEditorSyncRequest.createEditorPatch(patch).getInt("EyeHeight"));
        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch);
        assertEquals(-1, merged.getInt("EyeHeight"));
        assertEquals(dna, merged.getCompound("EyeGenetics"));
    }

    @Test void invalidEyeHeightEditsRetainTheExistingChoice() {
        CompoundTag server = new CompoundTag();
        server.putInt("EyeHeight", 1);
        CompoundTag patch = new CompoundTag();
        patch.putInt("EyeHeight", 2);
        assertEquals(1, VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch).getInt("EyeHeight"));
        patch.putString("EyeHeight", "higher");
        assertEquals(1, VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch).getInt("EyeHeight"));
        patch.putFloat("EyeHeight", -0.5f);
        assertEquals(1, VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch).getInt("EyeHeight"));
    }

    @Test void staleScalarEchoAndClientDnaCannotReplaceServerEyes() {
        CompoundTag server = new CompoundTag(); server.putFloat("GeneEyeColor", 0.6F);
        CompoundTag dna = new CompoundTag(); dna.putInt("Format", 99); server.put("EyeGenetics", dna);
        CompoundTag patch = new CompoundTag(); patch.putFloat("GeneEyeColor", 0.1F); patch.put("EyeGenetics", new CompoundTag());
        patch.putInt("EyeColor", -1); patch.putFloat("GeneSize", 0.9F);
        var merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(server, patch);
        assertEquals(0.6F, merged.getFloat("GeneEyeColor"));
        assertEquals(dna, merged.getCompound("EyeGenetics"));
        assertEquals(-1, merged.getInt("EyeColor")); assertEquals(0.9F, merged.getFloat("GeneSize"));
        var outgoing = VillagerEditorSyncRequest.createEditorPatch(patch);
        assertFalse(outgoing.contains("GeneEyeColor")); assertFalse(outgoing.contains("EyeGenetics"));
    }
}
