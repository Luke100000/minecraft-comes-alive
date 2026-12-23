package net.conczin.mca.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VillagerEditorAppearancePanelPolicyTest {
    @Test
    void appearancePanelStaysWithinTheRightHalfAtNarrowWidths() {
        for (int width : new int[]{188, 210, 240, 320, 350, 427, 800}) {
            int panelWidth = VillagerEditorAppearancePanelPolicy.panelWidth(width);
            assertTrue(width / 2 + panelWidth <= width, "Panel exceeds GUI width " + width);
        }
    }

    @Test
    void eyeColourSlidersFitBelowThePageTabsOnShortScreens() {
        for (int height : new int[]{180, 190, 200, 210, 220, 230, 240, 340}) {
            var rows = VillagerEditorAppearancePanelPolicy.eyeRows(height);
            int slidersTop = rows.top() + 6 * 20 + 4 * rows.rowGap() + 2 * rows.groupGap();
            int slidersBottom = slidersTop + 3 * rows.sliderHeight() + 2 * rows.sliderGap();
            int pageTabsBottom = Math.max(0, height / 2 - 105) + 20;
            assertTrue(rows.top() >= pageTabsBottom, "Eye tabs overlap main navigation at height " + height);
            assertTrue(rows.sliderHeight() >= 10, "Colour sliders must remain usable at height " + height);
            assertTrue(slidersBottom <= height, "Colour sliders exceed GUI height " + height);
        }
        var standard = VillagerEditorAppearancePanelPolicy.eyeRows(240);
        assertEquals(40, standard.top());
        assertEquals(2, standard.rowGap());
        assertEquals(4, standard.groupGap());
        assertEquals(15, standard.sliderHeight());
        assertEquals(5, standard.sliderGap());
    }
}
