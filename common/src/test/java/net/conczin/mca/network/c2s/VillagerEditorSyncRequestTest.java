package net.conczin.mca.network.c2s;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VillagerEditorSyncRequestTest {
    @Test
    void anExplicitCustomNameResetClearsTheOldNameWithoutChangingOtherData() {
        CompoundTag stored = new CompoundTag();
        stored.putString("CustomName", "\"Arturo\"");
        stored.putInt("DespawnDelay", 42);
        CompoundTag appearance = new CompoundTag();
        appearance.putBoolean("Slim", true);
        stored.put("MCAData", appearance);
        CompoundTag outgoing = new CompoundTag();
        outgoing.putString("CustomName", "");

        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(stored,
                VillagerEditorSyncRequest.createEditorPatch(outgoing));

        assertFalse(merged.contains("CustomName"));
        assertEquals(42, merged.getIntOr("DespawnDelay", 0));
        assertEquals(appearance, merged.getCompound("MCAData").orElseThrow());
        assertEquals("\"Arturo\"", stored.getString("CustomName").orElseThrow());
    }

    @Test
    void aPatchWithoutNameDoesNotClearTheSavedName() {
        CompoundTag stored = new CompoundTag();
        stored.putString("CustomName", "\"Arturo\"");
        CompoundTag outgoing = new CompoundTag();
        outgoing.putBoolean("Slim", true);

        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(stored,
                VillagerEditorSyncRequest.createEditorPatch(outgoing));

        assertEquals("\"Arturo\"", merged.getString("CustomName").orElseThrow());
    }

    @Test
    void editorPatchPreservesSlimAppearanceFlag() {
        CompoundTag source = new CompoundTag();
        source.putBoolean("Slim", true);
        source.putBoolean("NotAnEditorField", true);

        CompoundTag patch = VillagerEditorSyncRequest.createEditorPatch(source);

        assertTrue(patch.getCompound("MCAData").orElseThrow().getBooleanOr("Slim", false));
        assertFalse(patch.contains("NotAnEditorField"));
        assertFalse(patch.getCompound("MCAData").orElseThrow().contains("NotAnEditorField"));
    }

    @Test
    void disablingSlimReplacesSavedFlagWithoutChangingOtherServerData() {
        CompoundTag serverData = new CompoundTag();
        CompoundTag storedAppearance = new CompoundTag();
        storedAppearance.putBoolean("Slim", true);
        serverData.put("MCAData", storedAppearance);
        serverData.putInt("DespawnDelay", 42);
        CompoundTag source = new CompoundTag();
        CompoundTag editedAppearance = new CompoundTag();
        editedAppearance.putBoolean("Slim", false);
        source.put("MCAData", editedAppearance);
        source.putInt("DespawnDelay", 0);

        CompoundTag merged = VillagerEditorSyncRequest.mergeAllowedEditorPatch(serverData,
                VillagerEditorSyncRequest.createEditorPatch(source));

        CompoundTag mergedAppearance = merged.getCompound("MCAData").orElseThrow();
        assertTrue(mergedAppearance.contains("Slim"));
        assertFalse(mergedAppearance.getBooleanOr("Slim", true));
        assertEquals(42, merged.getIntOr("DespawnDelay", -1));
        assertTrue(storedAppearance.getBooleanOr("Slim", false), "Merging must not mutate stored source data");
    }
}
