package net.conczin.mca.client.gui;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

final class VillagerEditorGalleryPolicy {
    private static final int ROW_GAP = 4;

    private VillagerEditorGalleryPolicy() {
    }

    static boolean usesUnifiedGallery(String page) {
        return page.equals("clothing")
                || page.equals("hair")
                || page.equals("skin")
                || page.equals("eyes_catalog");
    }

    static GalleryLayout layout(int width, int height) {
        int searchY = Math.max(8, (height - 450) / 2 + 8);
        int filterY = searchY + 22;
        int previewControlsY = height - 58;
        int footerY = height - 34;
        int columns = width >= 384 ? 8 : width >= 360 ? 7 : width >= 312 ? 6 : width >= 264 ? 5 : 4;
        int galleryTop = filterY + 24;
        int galleryBottom = previewControlsY - 4;
        int availableHeight = Math.max(1, galleryBottom - galleryTop);
        int rows = availableHeight >= 2 * 44 + ROW_GAP ? 2 : 1;
        // Match the dev gallery's eight-plus-nine layout when space permits,
        // while keeping the second row centered and the hitboxes disjoint.
        int secondRowColumns = rows == 1 ? 0
                : width - 24 >= (columns + 1) * 40 ? columns + 1 : columns;
        int spacing = Math.max(1, Math.min(40, (width - 24) / Math.max(columns, secondRowColumns)));
        int slotWidth = Math.max(1, spacing - 4);
        int slotHeight = Math.min(80, (availableHeight - (rows - 1) * ROW_GAP) / rows);
        slotHeight = Math.max(1, slotHeight);
        int occupiedHeight = rows * slotHeight + (rows - 1) * ROW_GAP;
        int rowTop = galleryTop + (availableHeight - occupiedHeight) / 2;

        return new GalleryLayout(
                searchY,
                filterY,
                rowTop,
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

        int row = indexOnPage < layout.columns() ? 0 : 1;
        int column = indexOnPage - row * layout.columns();
        int countInRow = row == 0 ? Math.min(layout.columns(), count) : count - layout.columns();
        int centerX = (int) Math.round(screenWidth / 2.0
                + (column - (countInRow - 1) / 2.0) * layout.spacing());
        int left = centerX - layout.slotWidth() / 2;
        int top = layout.rowTop() + row * (layout.slotHeight() + ROW_GAP);
        return new SlotBounds(left, top, left + layout.slotWidth(), top + layout.slotHeight());
    }

    static int hitIndex(GalleryLayout layout, int screenWidth, int visibleCount, double mouseX, double mouseY) {
        int count = Math.min(layout.itemsPerPage(), Math.max(0, visibleCount));
        for (int i = 0; i < count; i++) {
            if (slotBounds(layout, screenWidth, i, count).contains(mouseX, mouseY)) {
                return i;
            }
        }
        return -1;
    }

    static NavigationLayout navigation(int width) {
        int outerInset = width < 300 ? 8 : 12;
        int sideWidth = width < 264 ? 48 : width < 300 ? 56 : 64;
        int arrowWidth = 20;
        int pageWidth = width < 264 ? 76 : width < 300 ? 80 : 76;
        int gap = width < 300 ? 2 : 4;
        int centerWidth = 2 * arrowWidth + pageWidth + 2 * gap;
        int clusterLeft = (width - centerWidth) / 2;
        int pageLeft = clusterLeft + arrowWidth + gap;
        int nextLeft = pageLeft + pageWidth + gap;
        sideWidth = Math.min(sideWidth, Math.max(1, clusterLeft - outerInset));
        int sideGap = Math.min(gap, Math.max(0, clusterLeft - sideWidth - outerInset));
        int backLeft = clusterLeft - sideGap - sideWidth;
        int libraryLeft = width - backLeft - sideWidth;
        return new NavigationLayout(
                new SlotBounds(backLeft, 0, backLeft + sideWidth, 20),
                new SlotBounds(clusterLeft, 0, clusterLeft + arrowWidth, 20),
                new SlotBounds(pageLeft, 0, pageLeft + pageWidth, 20),
                new SlotBounds(nextLeft, 0, nextLeft + arrowWidth, 20),
                new SlotBounds(libraryLeft, 0, libraryLeft + sideWidth, 20)
        );
    }

    static float fitPreviewScale(int cardWidth, int cardHeight, float modelHeight, float modelWidth, float zoom) {
        // Scale is pixels per world unit, not the model's final height in pixels.
        // Leave room for the selection underline and clamp zoom to the slot's projected bounds.
        float fit = Math.min(Math.max(1, cardWidth - 4) / Math.max(0.01F, modelWidth),
                Math.max(1, cardHeight - 6) / Math.max(0.01F, modelHeight));
        return fit * Math.min(1.0F, 0.95F * zoom);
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
            int rowTop,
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
    }

    record SlotBounds(int left, int top, int right, int bottom) {
        boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }

    record NavigationLayout(SlotBounds back, SlotBounds previous, SlotBounds page, SlotBounds next, SlotBounds library) {
        int buttonWidth() {
            return 24;
        }

        int gap() {
            return 2;
        }

        int previewLeft() {
            int rowWidth = 5 * buttonWidth() + 4 * gap();
            return (previous.left() + next.right() - rowWidth) / 2;
        }

        int clothingLockLeft(int lockWidth) {
            return (library.left() + library.right() - lockWidth) / 2;
        }
    }
}
