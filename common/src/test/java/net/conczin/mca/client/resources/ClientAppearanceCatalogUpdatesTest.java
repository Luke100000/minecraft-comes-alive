package net.conczin.mca.client.resources;

import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.resources.EyeDefinition;
import net.conczin.mca.resources.EyeStyles;
import net.conczin.mca.resources.data.skin.Clothing;
import net.conczin.mca.resources.data.skin.Hair;
import net.conczin.mca.resources.data.skin.HairStyle;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ClientAppearanceCatalogUpdatesTest {
    @AfterEach
    void reset() { ClientAppearanceCatalog.clear(); }

    @Test
    void crossGenderSelectionIsPresentInTheFullEditorCatalog() {
        var neutral = Identifier.parse("mca:skins/face/normal/0.png");
        var male = Identifier.parse("mca:skins/face/normal/male/1.png");
        var female = Identifier.parse("mca:skins/face/normal/female/2.png");
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(
                neutral, new EyeDefinition(neutral, Gender.NEUTRAL, 1, Map.of()),
                male, new EyeDefinition(male, Gender.MALE, 1, Map.of()),
                female, new EyeDefinition(female, Gender.FEMALE, 1, Map.of())));

        var selected = ClientAppearanceCatalog.resolveEye(male, Gender.FEMALE);
        assertEquals(male, selected);
        var allEyes = ClientAppearanceCatalog.eyeIdsForEditor(Gender.UNASSIGNED);
        assertEquals(List.of(neutral, male, female), allEyes);
        assertEquals(1, allEyes.indexOf(selected));
        assertEquals(List.of(female), ClientAppearanceCatalog.eyeIdsForEditor(Gender.FEMALE));
        assertEquals(List.of(neutral, female), ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.FEMALE, true));
        assertEquals(List.of(neutral, male), ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.MALE, true));
        assertEquals(List.of(neutral, male, female), ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.FEMALE, false));
    }

    @Test
    void genderSpecificQuickSelectorDoesNotOfferIncompatibleEyesWhenNoCompatibleStyleExists() {
        var male = Identifier.parse("mca:skins/face/normal/male/1.png");
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(
                male, new EyeDefinition(male, Gender.MALE, 1, Map.of())));

        assertTrue(ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.FEMALE, true).isEmpty());
        assertEquals(List.of(male), ClientAppearanceCatalog.eyeIdsForQuickSelector(Gender.FEMALE, false));
    }

    @Test
    void missingPackArtworkUsesBundledEyesAndWarnsOncePerConnection() {
        var custom = Identifier.parse("pack:skins/face/custom.png");
        var definition = new EyeDefinition(custom, Gender.NEUTRAL, 1.0F, Map.of());
        var warnings = new ArrayList<Identifier>();
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(custom, definition));

        for (int frame = 0; frame < 2; frame++) {
            assertEquals(EyeStyles.DEFAULT, ClientAppearanceCatalog.resolveEyeForRendering(
                    custom, Gender.MALE, EyeStyles.DEFAULT::equals, warnings::add));
        }
        assertEquals(List.of(custom), warnings);
        assertEquals(Gender.NEUTRAL, ClientAppearanceCatalog.eyeDefinition(EyeStyles.DEFAULT).gender());
        assertEquals(custom, ClientAppearanceCatalog.resolveEyeForRendering(custom, Gender.MALE, id -> true, warnings::add));
        assertEquals(List.of(custom), ClientAppearanceCatalog.eyeIdsForEditor(Gender.UNASSIGNED));

        ClientAppearanceCatalog.clear();
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(custom, definition));
        ClientAppearanceCatalog.resolveEyeForRendering(custom, Gender.MALE, EyeStyles.DEFAULT::equals, warnings::add);
        assertEquals(List.of(custom, custom), warnings);
    }

    @Test
    void deltaRequiresSnapshotAndNeverResurrectsClientDefaults() {
        String id = "immersive_library:42";
        Clothing entry = new Clothing(id, null, 0, false, Gender.NEUTRAL);
        ClientAppearanceCatalog.clear();
        assertFalse(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.of(entry)));
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        assertTrue(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.of(entry)));
        assertSame(entry, ClientAppearanceCatalog.clothing().get(id));
        assertFalse(ClientAppearanceCatalog.applyClothingUpdate(id,
                Optional.of(new Clothing(id, null, 0, false, Gender.NEUTRAL))));
        assertTrue(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.empty()));
        assertFalse(ClientAppearanceCatalog.clothing().containsKey(id));
        assertFalse(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.empty()));
        assertFalse(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.of(new Clothing("immersive_library:43", null, 0, false, Gender.FEMALE))));
        assertFalse(ClientAppearanceCatalog.clothing().containsKey(id));
    }

    @Test
    void unavailableCatalogClearsChoicesAndRejectsDeltasUntilAFreshSnapshot() {
        String id = "immersive_library:42";
        var clothing = new Clothing(id, null, 0, false, Gender.NEUTRAL);
        var oldEye = Identifier.parse("pack:skins/face/normal/0.png");
        ClientAppearanceCatalog.installServerSnapshot(Map.of(id, clothing), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(oldEye, new EyeDefinition(oldEye, Gender.FEMALE, 1, Map.of())));

        ClientAppearanceCatalog.serverUnavailable();
        assertTrue(ClientAppearanceCatalog.clothing().isEmpty());
        assertTrue(ClientAppearanceCatalog.eyeIdsForEditor(Gender.UNASSIGNED).isEmpty());
        assertFalse(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.of(clothing)));
        assertFalse(ClientAppearanceCatalog.applyHairUpdate(id, Optional.of(new Hair(id)), Optional.empty()));

        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(id, new Hair(id)), Map.of());
        assertTrue(ClientAppearanceCatalog.hair().containsKey(id));
        assertFalse(ClientAppearanceCatalog.clothing().containsKey(id));
        assertTrue(ClientAppearanceCatalog.applyClothingUpdate(id, Optional.of(clothing)));
    }

    @Test
    void hairAndExplicitStyleApplyTogetherAndValidateBothIds() {
        String id = "immersive_library:17";
        Hair hair = new Hair(id, Gender.FEMALE, .5f);
        HairStyle style = HairStyle.singleLayer(id, Gender.NEUTRAL, 1f);
        ClientAppearanceCatalog.installServerSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        assertTrue(ClientAppearanceCatalog.applyHairUpdate(id, Optional.of(hair), Optional.of(style)));
        assertSame(hair, ClientAppearanceCatalog.hair().get(id));
        assertSame(style, ClientAppearanceCatalog.hairStyles().get(id));
        assertFalse(ClientAppearanceCatalog.applyHairUpdate(id, Optional.empty(), Optional.of(HairStyle.singleLayer("wrong:id", Gender.MALE, 1f))));
        assertSame(hair, ClientAppearanceCatalog.hair().get(id));
        assertFalse(ClientAppearanceCatalog.applyHairUpdate(id, Optional.of(new Hair(id, Gender.FEMALE, .5f)),
                Optional.of(HairStyle.singleLayer(id, Gender.NEUTRAL, 1f))));
        HairStyle changedStyle = new HairStyle(id, Gender.NEUTRAL, 1f, "pack:base", "", "", "", "");
        assertTrue(ClientAppearanceCatalog.applyHairUpdate(id, Optional.of(hair), Optional.of(changedStyle)));
        assertSame(changedStyle, ClientAppearanceCatalog.hairStyles().get(id));
        assertTrue(ClientAppearanceCatalog.applyHairUpdate(id, Optional.empty(), Optional.empty()));
        assertFalse(ClientAppearanceCatalog.hair().containsKey(id));
        assertFalse(ClientAppearanceCatalog.hairStyles().containsKey(id));
    }
}
