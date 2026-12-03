package net.conczin.mca.network;

import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.ClothingList;
import net.conczin.mca.resources.HairStyleList;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.HairStyle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AppearanceCatalogEffectiveEntryTest {
    @Test
    void resolvesClothingOverrideAndFallback() {
        String id = "immersive_library:42";
        Clothing datapack = new Clothing(id, null, 0, false, Gender.NEUTRAL);
        Clothing custom = new Clothing(id, "minecraft:farmer", 2, true, Gender.FEMALE);
        assertSame(custom, ClothingList.resolveEffective(custom, datapack));
        assertSame(custom, ClothingList.resolveEffective(custom, null));
        assertSame(datapack, ClothingList.resolveEffective(null, datapack));
        assertNull(ClothingList.resolveEffective(null, null));
    }

    @Test
    void explicitHairStylesWinOverDerivedOnes() {
        String id = "immersive_library:7";
        Hair custom = new Hair(id, Gender.FEMALE, .5f);
        HairStyle explicit = HairStyle.singleLayer(id, Gender.NEUTRAL, 1f);
        assertSame(explicit, HairStyleList.resolveEffectiveStyle(custom, explicit));
        HairStyle derived = HairStyleList.resolveEffectiveStyle(custom, null);
        assertNotNull(derived);
        assertEquals(Gender.FEMALE, derived.getGender());
        assertSame(explicit, HairStyleList.resolveEffectiveStyle(null, explicit));
        assertNull(HairStyleList.resolveEffectiveStyle(null, null));
    }
}
