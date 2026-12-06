package net.conczin.mca.client.gui;

final class VillagerEditorAppearancePanelPolicy {
    private static final int PANEL_WIDTH = 175;

    private VillagerEditorAppearancePanelPolicy() {
    }

    static int panelWidth(int screenWidth) {
        return Math.min(screenWidth - screenWidth / 2, PANEL_WIDTH);
    }

    static PanelLayout layout(int width) {
        return layout(width, 2, 4);
    }

    static PanelLayout layout(int width, int rowGap, int groupGap) {
        int tabGap = 2;
        int actionGap = 2;
        int cycleArrowWidth = 22;

        int tabWidth = Math.max(1, (width - tabGap * 3) / 4);
        int lastTabWidth = Math.max(1, width - tabWidth * 3 - tabGap * 3);
        int leftActionWidth = Math.max(1, (width - actionGap) / 2);
        int rightActionWidth = Math.max(1, width - actionGap - leftActionWidth);

        return new PanelLayout(
                tabGap,
                tabWidth,
                lastTabWidth,
                rowGap,
                groupGap,
                actionGap,
                leftActionWidth,
                rightActionWidth,
                cycleArrowWidth
        );
    }

    static EyeRows eyeRows(int screenHeight) {
        int top = Math.max(22, screenHeight / 2 - 80);
        int available = screenHeight - top - 4;
        // Six button rows and three colour sliders must fit below the page tabs.
        int gapBudget = Math.max(0, available - 6 * 20 - 3 * 15);
        int rowGap = Math.min(2, gapBudget / 8);
        int groupGap = Math.min(4, gapBudget / 4);
        int sliderSpace = available - 6 * 20 - 4 * rowGap - 2 * groupGap;
        int sliderHeight = Math.clamp(sliderSpace / 3, 1, 15);
        int sliderGap = Math.clamp((sliderSpace - 3 * sliderHeight) / 2, 0, 5);
        return new EyeRows(top, rowGap, groupGap, sliderHeight, sliderGap);
    }

    record EyeRows(int top, int rowGap, int groupGap, int sliderHeight, int sliderGap) {
    }

    record PanelLayout(
            int tabGap,
            int tabWidth,
            int lastTabWidth,
            int rowGap,
            int groupGap,
            int actionGap,
            int leftActionWidth,
            int rightActionWidth,
            int cycleArrowWidth
    ) {
    }
}
