package net.conczin.mca.server.world.data;

import net.conczin.mca.datafix.McaDataFixers;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlayerEyeHeightSaveTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void loadedLegacyAppearanceContainsTheNormalHeightEchoedByEditors() {
        CompoundTag appearance = currentAppearance();
        assertEquals(IntTag.valueOf(0), loadAppearance(appearance).get("EyeHeight"));
        appearance.putString("EyeHeight", "higher");
        assertEquals(IntTag.valueOf(0), loadAppearance(appearance).get("EyeHeight"));
        appearance.putFloat("EyeHeight", 1.0F);
        assertEquals(IntTag.valueOf(0), loadAppearance(appearance).get("EyeHeight"));
        appearance.putInt("EyeHeight", 2);
        assertEquals(IntTag.valueOf(0), loadAppearance(appearance).get("EyeHeight"));
        appearance.putInt("EyeHeight", -1);
        assertEquals(IntTag.valueOf(-1), loadAppearance(appearance).get("EyeHeight"));
    }

    @Test
    void futureVersionAppearanceIsPreserved() {
        CompoundTag appearance = currentAppearance();
        appearance.putInt(McaDataFixers.DATA_VERSION_KEY, McaDataFixers.CURRENT_VERSION + 1);
        appearance.putString("EyeHeight", "future-format");
        assertEquals(appearance, loadAppearance(appearance));
    }

    private static CompoundTag currentAppearance() {
        CompoundTag appearance = new CompoundTag();
        McaDataFixers.stampCurrentVersion(appearance);
        return appearance;
    }

    private static CompoundTag loadAppearance(CompoundTag appearance) {
        CompoundTag saved = new CompoundTag();
        saved.put("entityData", appearance);
        // Loading an existing appearance with an empty inbox does not require a world.
        return new PlayerSaveData(null, UUID.randomUUID(), saved).getEntityData();
    }
}
