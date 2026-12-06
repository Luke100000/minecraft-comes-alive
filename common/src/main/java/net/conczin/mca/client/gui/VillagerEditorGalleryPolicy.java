package net.conczin.mca.client.gui;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

final class VillagerEditorGalleryPolicy {
    private static final int ROW_GAP = 2;
    private static final int CLASSIC_COLUMNS = 8;
    private static final float CELL_ASPECT_RATIO = 1.45F;
    private static final float MAX_CELL_ASPECT_RATIO = 1.6F;
    private static final int ROTATION_BUTTON_WIDTH = 24;
    private static final int ROTATION_GAP = 2;
    private static final int ROTATION_WIDTH = 3 * ROTATION_BUTTON_WIDTH + 2 * ROTATION_GAP;
    private static final int VIEW_BUTTON_WIDTH = 56;
    private static final int FOOTER_ROW_STEP = 22;

    enum View {
        AUTO, COMPACT, LARGE
    }

    private VillagerEditorGalleryPolicy() {
    }

    static boolean usesUnifiedGallery(String page) {
        return page.equals("clothing")
                || page.equals("hair")
                || page.equals("skin")
                || page.equals("eyes_catalog");
    }

    static GalleryLayout layout(int width, int height) {
        return layout(width, height, View.AUTO, 0);
    }

    static GalleryLayout layout(int width, int height, View view, int resultCount) {
        int outerMargin = 5;
        int searchY = outerMargin;
        int filterY = searchY + 22;
        int footerY = height - 20 - outerMargin;
        int previewControlsY = footerY - FOOTER_ROW_STEP;
        int galleryTop = filterY + 24;
        int galleryBottom = footerY + navigation(width, true).top() - 4;
        int availableWidth = Math.max(1, width - 24);
        int availableHeight = Math.max(1, galleryBottom - galleryTop);
        int maxSpacing = Math.max(1, Math.min(availableWidth, (int) (availableHeight / CELL_ASPECT_RATIO)));
        // Keep the familiar two staggered rows for a full Auto page.
        int classicSpacing = Math.min(availableWidth / (CLASSIC_COLUMNS + 1),
                (int) ((availableHeight - ROW_GAP) / (2 * CELL_ASPECT_RATIO)));
        int normalSpacing = Math.min(Math.max(43, classicSpacing), Math.max(1, Math.round(maxSpacing * 0.72F)));
        // A single row can use wider slots for broad villagers and turned poses.
        int largeSpacing = Math.max(1, Math.min(availableWidth, (int) (availableHeight / 1.13F)));
        int spacing = switch (view) {
            case COMPACT -> Math.max(1, (int) (normalSpacing / 1.22F));
            case LARGE -> largeSpacing;
            case AUTO -> resultCount > 0 && resultCount <= CLASSIC_COLUMNS
                    ? Math.max(normalSpacing, Math.min(largeSpacing, availableWidth / resultCount))
                    : normalSpacing;
        };
        boolean largePortraits = view == View.LARGE || view == View.AUTO && spacing > normalSpacing;
        int slotWidth = Math.max(1, spacing - 2);
        int minimumSlotHeight = Math.min(availableHeight, Math.round(spacing * CELL_ASPECT_RATIO));
        int rows = !largePortraits && availableHeight >= 2 * minimumSlotHeight + ROW_GAP ? 2 : 1;
        float cellAspect = Math.clamp((availableHeight - ROW_GAP) / (2.0F * normalSpacing),
                CELL_ASPECT_RATIO, MAX_CELL_ASPECT_RATIO);
        int rowHeight = (availableHeight - (rows - 1) * ROW_GAP) / rows;
        int slotHeight = Math.min(rowHeight, Math.round(spacing * cellAspect));
        int fittingColumns = Math.max(1, availableWidth / spacing);
        int maxColumns = view == View.COMPACT ? 12 : CLASSIC_COLUMNS;
        // Retain the classic staggered gallery, including the default 8+9 arrangement.
        int columns = Math.min(maxColumns, Math.max(1, fittingColumns - (rows == 2 ? 1 : 0)));
        int secondRowColumns = rows == 2 ? Math.min(columns + 1, fittingColumns) : 0;
        return new GalleryLayout(
                searchY,
                filterY,
                footerY,
                previewControlsY,
                columns,
                rows,
                columns + secondRowColumns,
                spacing,
                slotWidth,
                slotHeight,
                galleryTop,
                galleryBottom
        );
    }

    static SlotBounds slotBounds(GalleryLayout layout, int screenWidth, int indexOnPage, int visibleCount) {
        int count = Math.min(layout.itemsPerPage(), Math.max(0, visibleCount));
        if (indexOnPage < 0 || indexOnPage >= count) {
            return null;
        }

        // Keep short galleries together and distribute longer galleries evenly.
        // The full classic page still has eight portraits above nine.
        int occupiedRows = layout.rows() == 2 && count > Math.min(layout.columns(), CLASSIC_COLUMNS) ? 2 : 1;
        int firstRowCount = count / occupiedRows;
        int row = indexOnPage < firstRowCount ? 0 : 1;
        int column = indexOnPage - row * firstRowCount;
        int countInRow = row == 0 ? firstRowCount : count - firstRowCount;
        int availableHeight = layout.galleryBottom() - layout.galleryTop();
        int slotHeight = layout.slotHeight();
        int slotWidth = layout.slotWidth();
        int rowWidth = slotWidth + (countInRow - 1) * layout.spacing();
        int left = (screenWidth - rowWidth) / 2 + column * layout.spacing();
        int occupiedHeight = occupiedRows * slotHeight + (occupiedRows - 1) * ROW_GAP;
        int top = layout.galleryTop() + (availableHeight - occupiedHeight) / 2 + row * (slotHeight + ROW_GAP);
        return new SlotBounds(left, top, left + slotWidth, top + slotHeight);
    }

    static int hitIndex(GalleryLayout layout, int screenWidth, int visibleCount, double mouseX, double mouseY) {
        if (!layout.containsY(mouseY)) {
            return -1;
        }
        int count = Math.min(layout.itemsPerPage(), Math.max(0, visibleCount));
        for (int i = 0; i < count; i++) {
            if (slotBounds(layout, screenWidth, i, count).contains(mouseX, mouseY)) {
                return i;
            }
        }
        return -1;
    }

    static NavigationLayout navigation(int width, boolean hasLibrary) {
        int outerInset = width < 300 ? 8 : 12;
        int sideWidth = width < 264 ? 48 : width < 300 ? 56 : 64;
        int arrowWidth = 20;
        int pageWidth = width < 360 ? 58 : 72;
        int gap = width < 360 ? 2 : 4;
        // Restore the classic right-hand Library position where the viewport permits it.
        int libraryLeft = Math.min(width / 2 + 128, width - outerInset - sideWidth);
        int centerWidth = 2 * arrowWidth + pageWidth + 2 * gap;
        int clusterLeft = (width - centerWidth) / 2;
        int backLeft = width - libraryLeft - sideWidth;
        int pageLeft = clusterLeft + arrowWidth + gap;
        int nextLeft = pageLeft + pageWidth + gap;
        int previewLeft = (width - ROTATION_WIDTH) / 2;
        int backTop = 0;
        if (backLeft + sideWidth + gap > clusterLeft) {
            backTop = backLeft + sideWidth + gap <= previewLeft ? -FOOTER_ROW_STEP : -2 * FOOTER_ROW_STEP;
        }
        int libraryTop = hasLibrary && nextLeft + arrowWidth + gap > libraryLeft ? -2 * FOOTER_ROW_STEP : 0;
        int viewLeft = nextLeft + arrowWidth + gap;
        int viewTop = 0;
        int footerRight = hasLibrary && libraryTop == 0 ? libraryLeft : width - outerInset;
        if (viewLeft + VIEW_BUTTON_WIDTH + gap > footerRight) {
            int previewRight = hasLibrary ? libraryLeft + (sideWidth - 20) / 2 : width - outerInset;
            int rightLane = previewRight - ROTATION_GAP - VIEW_BUTTON_WIDTH;
            int leftLane = previewLeft - gap - VIEW_BUTTON_WIDTH;
            int leftLimit = backTop == -FOOTER_ROW_STEP ? backLeft + sideWidth + gap : outerInset;
            if (rightLane >= previewLeft + ROTATION_WIDTH + ROTATION_GAP) {
                viewLeft = Math.min(viewLeft, rightLane);
                viewTop = -FOOTER_ROW_STEP;
            } else if (leftLane >= leftLimit) {
                viewLeft = leftLane;
                viewTop = -FOOTER_ROW_STEP;
            } else {
                viewLeft = (width - VIEW_BUTTON_WIDTH) / 2;
                viewTop = -2 * FOOTER_ROW_STEP;
            }
        }
        return new NavigationLayout(
                width,
                new SlotBounds(backLeft, backTop, backLeft + sideWidth, backTop + 20),
                new SlotBounds(viewLeft, viewTop, viewLeft + VIEW_BUTTON_WIDTH, viewTop + 20),
                new SlotBounds(clusterLeft, 0, clusterLeft + arrowWidth, 20),
                new SlotBounds(pageLeft, 0, pageLeft + pageWidth, 20),
                new SlotBounds(nextLeft, 0, nextLeft + arrowWidth, 20),
                hasLibrary ? new SlotBounds(libraryLeft, libraryTop, libraryLeft + sideWidth, libraryTop + 20) : null
        );
    }

    static float fitPreviewScale(int cardWidth, int cardHeight, float modelHeight, float modelWidth) {
        // Scale is pixels per world unit, not the model's final height in pixels.
        return Math.min(Math.max(1, cardWidth - 2) / Math.max(0.01F, modelWidth),
                Math.max(1, cardHeight - 6) / Math.max(0.01F, modelHeight));
    }

    static <T> List<FilterOption<T>> filterOptions(List<T> filters, Predicate<T> hasItems, T allFilter) {
        return filters.stream()
                .map(filter -> new FilterOption<>(filter, Objects.equals(filter, allFilter) || hasItems.test(filter)))
                .toList();
    }

    record FilterOption<T>(T value, boolean available) {
    }

    record GalleryLayout(
            int searchY,
            int filterY,
            int footerY,
            int previewControlsY,
            int columns,
            int rows,
            int itemsPerPage,
            int spacing,
            int slotWidth,
            int slotHeight,
            int galleryTop,
            int galleryBottom
    ) {
        boolean containsY(double y) {
            return y >= galleryTop && y < galleryBottom;
        }
    }

    record SlotBounds(int left, int top, int right, int bottom) {
        boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }

    record NavigationLayout(int screenWidth, SlotBounds back, SlotBounds view,
                            SlotBounds previous, SlotBounds page, SlotBounds next, SlotBounds library) {
        int top() {
            int top = Math.min(-FOOTER_ROW_STEP, Math.min(back.top(), view.top()));
            return library == null ? top : Math.min(top, library.top());
        }

        int buttonWidth() {
            return ROTATION_BUTTON_WIDTH;
        }

        int gap() {
            return ROTATION_GAP;
        }

        int previewLeft() {
            return (screenWidth - ROTATION_WIDTH) / 2;
        }

        int clothingLockLeft(int lockWidth) {
            return (library.left() + library.right() - lockWidth) / 2;
        }
    }
}
