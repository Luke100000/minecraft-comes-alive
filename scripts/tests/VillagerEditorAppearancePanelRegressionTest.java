package net.conczin.mca.client.gui;

public final class VillagerEditorAppearancePanelRegressionTest {
    private VillagerEditorAppearancePanelRegressionTest() {
    }

    public static void main(String[] args) {
        assertEquals(175, VillagerEditorAppearancePanelPolicy.panelWidth(427), "compact editor keeps the base appearance width");
        assertEquals(175, VillagerEditorAppearancePanelPolicy.panelWidth(853), "appearance controls keep the base width on widescreen displays");
        assertEquals(175, VillagerEditorAppearancePanelPolicy.panelWidth(1200), "appearance controls keep the base width on large displays");
        assertEquals(120, VillagerEditorAppearancePanelPolicy.panelWidth(240), "appearance controls fit the right half on narrow displays");

        int panelWidth = VillagerEditorAppearancePanelPolicy.panelWidth(853);
        VillagerEditorAppearancePanelPolicy.PanelLayout layout = VillagerEditorAppearancePanelPolicy.layout(panelWidth);

        int tabsWidth = layout.tabWidth() * 3 + layout.lastTabWidth();
        assertEquals(panelWidth, tabsWidth, "adjacent appearance tabs fill the editor column");

        int actionsWidth = layout.leftActionWidth() + layout.rightActionWidth();
        assertEquals(panelWidth, actionsWidth, "adjacent appearance actions fill the editor column");

        int cycleCenterWidth = panelWidth - layout.cycleArrowWidth() * 2;
        assertTrue(cycleCenterWidth >= 120, "current selection keeps enough room for its label");
        assertTrue(layout.groupGap() > layout.rowGap(), "customization is separated from selection controls");
        assertEquals(48, VillagerEditorAppearancePanelPolicy.colorPickerSize(200, 146, 85),
                "the Body page can open when the picker has less than its minimum space");
    }

    private static void assertEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
