package net.conczin.mca;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommonConfigGameplayOptionsTest {
    @Test
    void gameplaySafetyOptionsDefaultEnabled() {
        assertTrue(Config.SERVER.archerArrowsIgnoreVillagers.getDefault());
        assertTrue(Config.SERVER.villagersInteractWithFenceGates.getDefault());
        assertFalse(Config.SERVER.villagersInteractWithAnyDoor.getDefault());
    }

    @Test
    void gameplaySafetyOptionsAcceptServerOverrides() {
        assertTrue(Config.SERVER.archerArrowsIgnoreVillagers.accepts(false));
        assertTrue(Config.SERVER.villagersInteractWithFenceGates.accepts(false));
        assertTrue(Config.SERVER.villagersInteractWithAnyDoor.accepts(true));
    }

    @Test
    void immersiveMelodiesDefaultsAndServerOverrides() {
        assertEquals(0.05, Config.SERVER.immersiveMelodiesChance.getDefault());
        assertEquals("*", Config.SERVER.immersiveMelodiesNamespace.getDefault());
        assertTrue(Config.SERVER.immersiveMelodiesChance.accepts(0.0));
        assertTrue(Config.SERVER.immersiveMelodiesChance.accepts(1.0));
        assertFalse(Config.SERVER.immersiveMelodiesChance.accepts(-0.1));
        assertFalse(Config.SERVER.immersiveMelodiesChance.accepts(1.1));
        assertTrue(Config.SERVER.immersiveMelodiesNamespace.accepts("minecraft"));
    }

    @Test
    void destinyDiscoveryDefaultsToAutomaticWithNoBlacklist() {
        assertTrue(Config.SERVER.autoDiscoverDestinyLocations.getDefault());
        assertEquals(List.of(), Config.SERVER.destinySpawnLocationBlacklist.getDefault());
        assertFalse(Config.SERVER.destinyOverworldOnly.getDefault());
        assertEquals(List.of(), Config.SERVER.destinyDimensionBlacklist.getDefault());
    }

    @Test
    void destinyDiscoveryAndBlacklistsAcceptServerOverrides() {
        assertTrue(Config.SERVER.autoDiscoverDestinyLocations.accepts(false));
        assertTrue(Config.SERVER.destinySpawnLocationBlacklist.accepts(List.of("ctov:*", "othermod:*large*")));
        assertTrue(Config.SERVER.destinyOverworldOnly.accepts(true));
        assertTrue(Config.SERVER.destinyDimensionBlacklist.accepts(List.of("minecraft:the_nether", "some_mod:*")));
    }

    @Test
    void publicSkinContributionsAreOptInAndDoNotChangeManagePermission() {
        assertFalse(Config.SERVER.allowEveryoneToAddContentGlobally.getDefault());
        assertEquals(3, Config.SERVER.addContentGloballyPermissionLevel.getDefault());
        assertTrue(Config.SERVER.allowEveryoneToAddContentGlobally.accepts(true));
        assertTrue(Config.SERVER.addContentGloballyPermissionLevel.accepts(4));

        boolean previousAllowEveryone = Config.SERVER.allowEveryoneToAddContentGlobally.get();
        int previousPermissionLevel = Config.SERVER.addContentGloballyPermissionLevel.get();
        try {
            Config.SERVER.allowEveryoneToAddContentGlobally.set(true);
            assertEquals(previousPermissionLevel, Config.SERVER.addContentGloballyPermissionLevel.get());
            Config.SERVER.addContentGloballyPermissionLevel.set(4);
            assertTrue(Config.SERVER.allowEveryoneToAddContentGlobally.get());
            assertEquals(4, Config.SERVER.addContentGloballyPermissionLevel.get());
        } finally {
            Config.SERVER.allowEveryoneToAddContentGlobally.set(previousAllowEveryone);
            Config.SERVER.addContentGloballyPermissionLevel.set(previousPermissionLevel);
        }
    }
}
