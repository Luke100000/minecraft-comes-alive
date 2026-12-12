package net.conczin.mca.network.c2s;

import net.conczin.mca.resources.data.skin.Clothing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AddCustomClothingMessageTest {
    @Test
    void globalSkinIdsMustMatchClientIntegerContentIds() {
        assertTrue(AddCustomClothingMessage.isValidLibraryId("immersive_library:0"));
        assertTrue(AddCustomClothingMessage.isValidLibraryId("immersive_library:2147483647"));

        assertFalse(AddCustomClothingMessage.isValidLibraryId("immersive_library:2147483648"));
        assertFalse(AddCustomClothingMessage.isValidLibraryId("immersive_library:99999999999999999999"));
        assertFalse(AddCustomClothingMessage.isValidLibraryId("immersive_library:00012"));
        assertFalse(AddCustomClothingMessage.isValidLibraryId("immersive_library:-1"));
        assertFalse(AddCustomClothingMessage.isValidLibraryId("immersive_library:invalid"));
        assertFalse(AddCustomClothingMessage.isValidLibraryId("other_library:12"));
    }

    @Test
    void contributionsRejectNonFiniteOrNegativeSelectionWeights() {
        for (String chance : new String[]{"1e1000", "-1e1000", "-1", "\"NaN\""}) {
            assertThrows(RuntimeException.class, () -> AddCustomClothingMessage.parseEntry(
                    "immersive_library:12", true, "{\"chance\":" + chance + "}"));
        }
    }

    @Test
    void clothingContributionsAcceptValidMetadataAndRejectInvalidMetadata() {
        Clothing valid = (Clothing) AddCustomClothingMessage.parseEntry("immersive_library:12", false,
                "{\"gender\":2,\"chance\":0.5,\"temperature\":-2,\"profession\":\"example:farmer\"}");
        assertEquals(0.5f, valid.getChance());
        assertEquals(-2, valid.temperature);
        assertEquals("example:farmer", valid.profession);

        assertThrows(RuntimeException.class, () -> AddCustomClothingMessage.parseEntry(
                "immersive_library:12", false, "{\"gender\":99,\"profession\":null}"));
        assertThrows(RuntimeException.class, () -> AddCustomClothingMessage.parseEntry(
                "immersive_library:12", false, "{\"gender\":4294967297,\"profession\":null}"));
        assertThrows(RuntimeException.class, () -> AddCustomClothingMessage.parseEntry(
                "immersive_library:12", false, "{\"temperature\":3,\"profession\":null}"));
        assertThrows(RuntimeException.class, () -> AddCustomClothingMessage.parseEntry(
                "immersive_library:12", false, "{\"temperature\":1.5,\"profession\":null}"));
        assertThrows(RuntimeException.class, () -> AddCustomClothingMessage.parseEntry(
                "immersive_library:12", false, "{\"profession\":\"" + "a".repeat(129) + "\"}"));
    }
}
