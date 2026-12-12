package net.conczin.mca.server.world.data;

import net.conczin.mca.datafix.McaDataFixers;
import net.conczin.mca.resources.EyeStyles;
import net.minecraft.core.RegistryAccess;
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

    @Test
    void playerReopenPreservesLegacyAndExplicitClosedEyes() {
        var legacy = new CompoundTag();
        legacy.putInt(McaDataFixers.DATA_VERSION_KEY, 2);
        legacy.putFloat("GeneFace", 0.95F);
        legacy.putInt("EyeColor", -1);
        legacy.putInt("EyeHeight", -1);
        var explicit = currentAppearance();
        explicit.putString("EyeTexture", EyeStyles.CLOSED_EYES.toString());
        explicit.putInt("EyeHeight", 1);

        for (var appearance : new CompoundTag[]{legacy, explicit}) {
            UUID id = UUID.randomUUID();
            var stored = new CompoundTag();
            stored.put("entityData", appearance);
            var owner = new PlayerSaveData(null, id, stored);
            var reloaded = new PlayerSaveData(null, id, owner.save(new CompoundTag(), RegistryAccess.EMPTY)).getEntityData();
            assertEquals(EyeStyles.CLOSED_EYES.toString(), reloaded.getString("EyeTexture"));
            assertEquals(appearance.getInt("EyeHeight"), reloaded.getInt("EyeHeight"));
        }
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
