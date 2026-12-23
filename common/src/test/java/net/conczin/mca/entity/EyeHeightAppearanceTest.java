package net.conczin.mca.entity;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EyeHeightAppearanceTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void validChoicesRoundTripThroughAppearanceData() {
        CompoundTag saved = new CompoundTag();
        for (int height : new int[]{-1, 0, 1}) {
            VillagerLike.EYE_HEIGHT.save(saved, height, RegistryAccess.EMPTY);
            assertEquals(height, saved.getInt("EyeHeight").orElseThrow());
            assertEquals(height, VillagerLike.EYE_HEIGHT.load(saved, RegistryAccess.EMPTY));
        }
    }

    @Test
    void legacyAndMalformedAppearanceDataUseNormalHeight() {
        CompoundTag saved = new CompoundTag();
        assertEquals(0, VillagerLike.EYE_HEIGHT.load(saved, RegistryAccess.EMPTY));
        saved.putFloat("EyeHeight", -1.0F);
        assertEquals(0, VillagerLike.EYE_HEIGHT.load(saved, RegistryAccess.EMPTY));
        saved.putString("EyeHeight", "lower");
        assertEquals(0, VillagerLike.EYE_HEIGHT.load(saved, RegistryAccess.EMPTY));
        saved.putInt("EyeHeight", 2);
        assertEquals(0, VillagerLike.EYE_HEIGHT.load(saved, RegistryAccess.EMPTY));
    }
}
