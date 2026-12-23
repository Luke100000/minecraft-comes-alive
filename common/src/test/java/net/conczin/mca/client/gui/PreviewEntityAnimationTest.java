package net.conczin.mca.client.gui;

import net.minecraft.SharedConstants;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewEntityAnimationTest {
    @Test
    void unassignedPreviewEntitiesHaveIndependentClocksAndRestoreTheirPose() throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RemotePlayer first = detachedPlayer();
        RemotePlayer replacement = detachedPlayer();
        first.tickCount = 42;
        first.setYRot(15);

        assertThrows(IllegalStateException.class, first::getId);
        PreviewEntityAnimation.withPreviewTime(first, () -> {
            var snapshot = PreviewEntityAnimation.getActiveState(first);
            assertNotNull(snapshot);
            assertNotNull(PreviewEntityAnimation.getActiveGameTimeDeltaTicks());
            assertEquals(8, first.tickCount);
            PreviewEntityAnimation.withPreviewTime(replacement, () -> {
                assertNotNull(PreviewEntityAnimation.getActiveGameTimeDeltaTicks());
                assertNull(PreviewEntityAnimation.getActiveState(first));
                return null;
            });
            assertSame(snapshot, PreviewEntityAnimation.getActiveState(first));
            first.setYRot(90);
            return null;
        });

        assertEquals(42, first.tickCount);
        assertEquals(15, first.getYRot());
        assertNull(PreviewEntityAnimation.getActiveState(first));
        PreviewEntityAnimation.withPreviewTime(first, () -> {
            assertNull(PreviewEntityAnimation.getActiveGameTimeDeltaTicks());
            return null;
        });
        assertThrows(IllegalStateException.class, first::getId);
        assertThrows(IllegalStateException.class, replacement::getId);

        PreviewEntities.assignRenderId(first);
        PreviewEntities.assignRenderId(replacement);
        assertTrue(first.getId() < 0 && replacement.getId() < 0);
        assertNotEquals(first.getId(), replacement.getId());
        RemotePlayer sameId = detachedPlayer();
        sameId.setId(first.getId());
        PreviewEntityAnimation.withPreviewTime(sameId, () -> {
            assertNotNull(PreviewEntityAnimation.getActiveGameTimeDeltaTicks());
            return null;
        });
        first.setId(101);
        PreviewEntityAnimation.withPreviewTime(first, () -> {
            assertNull(PreviewEntityAnimation.getActiveGameTimeDeltaTicks());
            return null;
        });
    }

    private static RemotePlayer detachedPlayer() throws ReflectiveOperationException {
        // The animation helper uses local pose fields only. A headless test has no client level.
        var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var player = (RemotePlayer) ((Unsafe) unsafeField.get(null)).allocateInstance(RemotePlayer.class);
        var position = Entity.class.getDeclaredField("position");
        position.setAccessible(true);
        position.set(player, Vec3.ZERO);
        return player;
    }
}
