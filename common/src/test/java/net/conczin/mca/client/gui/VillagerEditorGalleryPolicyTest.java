package net.conczin.mca.client.gui;

import org.junit.jupiter.api.Test;

import static net.conczin.mca.client.gui.VillagerEditorGalleryPolicy.View.*;
import static org.junit.jupiter.api.Assertions.*;

class VillagerEditorGalleryPolicyTest {
    @Test
    void autoFitsWidePortraitsIntoTheAvailableHeightForTwoResults() {
        var layout = VillagerEditorGalleryPolicy.layout(427, 247, AUTO, 2);
        var left = VillagerEditorGalleryPolicy.slotBounds(layout, 427, 0, 2);
        var right = VillagerEditorGalleryPolicy.slotBounds(layout, 427, 1, 2);
        float scale = VillagerEditorGalleryPolicy.fitPreviewScale(
                left.right() - left.left(), left.bottom() - left.top(), 2.2F, 1.7F);

        assertTrue(2.2F * scale >= 130.0F, "Wide portraits should fill most of the 145-pixel gallery");
        assertTrue(right.left() - left.right() <= 4);
        assertTrue(Math.abs(427 - left.left() - right.right()) <= 1);
    }

    @Test
    void narrowFooterLeavesRoomForPortraitsWhenOneControlFitsByRotation() {
        var layout = VillagerEditorGalleryPolicy.layout(264, 230);
        assertEquals(22, layout.footerY() - layout.previewControlsY());
        assertEquals(4, layout.previewControlsY() - layout.galleryBottom());
    }

    @Test
    void galleryCapacityAdaptsToUsableWidthAndHeight() {
        assertCapacity(400, 230, 7, 2, 15);
        assertCapacity(360, 230, 6, 2, 13);
        assertCapacity(320, 230, 5, 2, 11);
        assertCapacity(240, 230, 4, 2, 9);
        assertCapacity(400, 190, 8, 1, 8);
        assertCapacity(400, 340, 7, 2, 15);
        assertCapacity(400, 500, 7, 2, 15);
    }

    @Test
    void galleryRowsStayBetweenFiltersAndPreviewControls() {
        for (int height : new int[]{190, 230, 280, 328, 500}) {
            VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, height);
            assertTrue(layout.searchY() + 18 + 4 <= layout.filterY());
            assertTrue(layout.filterY() + 20 + 4 <= layout.galleryTop());
            assertTrue(layout.galleryBottom() + 4 <= layout.previewControlsY());
            assertTrue(layout.previewControlsY() + 20 <= layout.footerY());
            assertEquals(layout.searchY(), height - layout.footerY() - 20, "Header and footer should have equal outer margins");
            assertTrue(layout.slotHeight() >= 40);
        }
    }

    @Test
    void partialRowsAreCentredAndOnlyOccupiedSlotsAreClickable() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, 340);
        for (int visible : new int[]{layout.itemsPerPage(), layout.itemsPerPage() - 1, 9, 1}) {
            for (int index = 0; index < visible; index++) {
                VillagerEditorGalleryPolicy.SlotBounds bounds =
                        VillagerEditorGalleryPolicy.slotBounds(layout, 400, index, visible);
                assertNotNull(bounds);
                assertTrue(bounds.left() >= 0 && bounds.right() <= 400);
                assertTrue(bounds.top() >= layout.galleryTop() && bounds.bottom() <= layout.galleryBottom());
                assertEquals(index, VillagerEditorGalleryPolicy.hitIndex(layout, 400, visible,
                        (bounds.left() + bounds.right()) / 2.0,
                        (bounds.top() + bounds.bottom()) / 2.0));
                for (int previous = 0; previous < index; previous++) {
                    VillagerEditorGalleryPolicy.SlotBounds other =
                            VillagerEditorGalleryPolicy.slotBounds(layout, 400, previous, visible);
                    assertTrue(bounds.left() >= other.right() || other.left() >= bounds.right()
                                    || bounds.top() >= other.bottom() || other.top() >= bounds.bottom(),
                            "Portrait hitboxes must not overlap");
                }
            }
        }
        VillagerEditorGalleryPolicy.SlotBounds ninth =
                VillagerEditorGalleryPolicy.slotBounds(layout, 400, 8, 9);
        VillagerEditorGalleryPolicy.SlotBounds fifth =
                VillagerEditorGalleryPolicy.slotBounds(layout, 400, 4, 9);
        assertTrue(Math.abs(400 - fifth.left() - ninth.right()) <= 1);
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 9, 30,
                (ninth.top() + ninth.bottom()) / 2.0));
        assertNull(VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 0));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 0, 200, 100));
    }

    @Test
    void fullGalleryHasTwoStaggeredRowsWithEightAndNinePortraits() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(440, 340);
        var first = VillagerEditorGalleryPolicy.slotBounds(layout, 440, 0, 17);
        var eighth = VillagerEditorGalleryPolicy.slotBounds(layout, 440, 7, 17);
        var ninth = VillagerEditorGalleryPolicy.slotBounds(layout, 440, 8, 17);
        var seventeenth = VillagerEditorGalleryPolicy.slotBounds(layout, 440, 16, 17);
        assertEquals(first.top(), eighth.top());
        assertEquals(ninth.top(), seventeenth.top());
        assertTrue(ninth.top() > first.bottom());
        assertTrue(Math.abs(440 - (first.left() + first.right() + eighth.left() + eighth.right()) / 2) <= 1);
        assertTrue(Math.abs(440 - (ninth.left() + ninth.right() + seventeenth.left() + seventeenth.right()) / 2) <= 1);
        assertNull(VillagerEditorGalleryPolicy.slotBounds(layout, 440, 17, 18));
        assertTrue(VillagerEditorGalleryPolicy.layout(400, 340, LARGE, 0).itemsPerPage() < 17);
    }

    @Test
    void mouseCoordinatesDetermineSelectionWithoutStaleHoverOrControlClicks() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, 230);
        VillagerEditorGalleryPolicy.SlotBounds first =
                VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 16);
        VillagerEditorGalleryPolicy.SlotBounds second =
                VillagerEditorGalleryPolicy.slotBounds(layout, 400, 1, 16);
        double y = (first.top() + first.bottom()) / 2.0;
        assertEquals(0, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 16, first.left() + 2, y));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 16,
                (first.right() + second.left()) / 2.0, y));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 16, 399, y));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 16, 200, layout.filterY() + 10));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 16, 200, layout.footerY() + 10));
    }

    @Test
    void viewFitsAlongsideTheExistingNavigation() {
        int[] widths = {600, 427, 401, 400, 360, 320, 319, 264, 240, 218, 216, 210, 208, 200, 188};
        int[] originalLibraryPositions = {428, 341, 325, 324, 284, 244, 243, 200, 184, 162, 160, 154, 152, 144, 132};
        for (int index = 0; index < widths.length; index++) {
            int width = widths[index];
            VillagerEditorGalleryPolicy.NavigationLayout navigation = VillagerEditorGalleryPolicy.navigation(width, true);
            var layout = VillagerEditorGalleryPolicy.layout(width, 230);
            int previewTop = layout.previewControlsY() - layout.footerY();
            int rotationRight = navigation.previewLeft() + 3 * navigation.buttonWidth() + 2 * navigation.gap();
            int lockLeft = navigation.clothingLockLeft(20);
            var rotation = new VillagerEditorGalleryPolicy.SlotBounds(navigation.previewLeft(), previewTop,
                    rotationRight, previewTop + 20);
            var lock = new VillagerEditorGalleryPolicy.SlotBounds(lockLeft, previewTop, lockLeft + 20, previewTop + 20);
            var controls = new VillagerEditorGalleryPolicy.SlotBounds[]{navigation.back(), navigation.previous(),
                    navigation.page(), navigation.next(), navigation.library(), navigation.view(),
                    rotation, lock};
            for (int i = 0; i < controls.length; i++) {
                var bounds = controls[i];
                assertTrue(bounds.left() >= 0 && bounds.right() <= width && bounds.left() < bounds.right());
                assertTrue(layout.footerY() + bounds.top() > layout.galleryBottom() && bounds.bottom() <= 20);
                for (int j = 0; j < i; j++) {
                    var other = controls[j];
                    assertTrue(bounds.right() <= other.left() || other.right() <= bounds.left()
                            || bounds.bottom() <= other.top() || other.bottom() <= bounds.top(),
                            "Controls must not overlap at width " + width);
                }
            }
            assertEquals(originalLibraryPositions[index], navigation.library().left());
            if (width == 427) {
                assertEquals(navigation.next().top(), navigation.view().top());
                assertTrue(navigation.view().left() - navigation.next().right() <= 4);
            }
        }
    }

    @Test
    void paginationRemainsCentredWhenSizeControlsArePresent() {
        for (int width : new int[]{240, 264, 320, 360, 400, 401, 600, 800}) {
            for (boolean hasLibrary : new boolean[]{false, true}) {
                var navigation = VillagerEditorGalleryPolicy.navigation(width, hasLibrary);
                assertTrue(Math.abs(navigation.previous().left() + navigation.next().right() - width) <= 1,
                        "Pagination must be centred at GUI width " + width);
                assertTrue(Math.abs(navigation.page().left() + navigation.page().right() - width) <= 1);
            }
        }
    }

    @Test
    void rotationControlsAreCentredIndependentlyOfOtherWidgets() {
        for (int width : new int[]{600, 401, 400, 320, 264, 240}) {
            for (boolean hasLibrary : new boolean[]{false, true}) {
                var navigation = VillagerEditorGalleryPolicy.navigation(width, hasLibrary);
                int rotationWidth = 3 * navigation.buttonWidth() + 2 * navigation.gap();
                assertEquals((width - rotationWidth) / 2, navigation.previewLeft());
            }
        }
    }

    @Test
    void footerWithoutLibraryKeepsPaginationCentredWithViewBesideItWhereItFits() {
        for (int width : new int[]{400, 320, 264, 240}) {
            var navigation = VillagerEditorGalleryPolicy.navigation(width, false);
            var withLibrary = VillagerEditorGalleryPolicy.navigation(width, true);
            assertNull(navigation.library());
            assertEquals(withLibrary.previous(), navigation.previous());
            assertEquals(withLibrary.page(), navigation.page());
            assertEquals(withLibrary.next(), navigation.next());
            if (width >= 320) {
                assertEquals(navigation.next().top(), navigation.view().top());
                assertTrue(navigation.view().left() - navigation.next().right() <= 4);
            }
        }
    }

    @Test
    void clothingLockStaysAboveLibraryAndClearOfRotationControls() {
        for (int width : new int[]{400, 320, 264, 240}) {
            var navigation = VillagerEditorGalleryPolicy.navigation(width, true);
            int lockLeft = navigation.clothingLockLeft(20);
            assertEquals(navigation.library().left() + navigation.library().right(), 2 * lockLeft + 20,
                    "The lock must be centred over Library");
            int rotationRight = navigation.previewLeft() + 3 * navigation.buttonWidth() + 2 * navigation.gap();
            assertTrue(lockLeft >= rotationRight + 2,
                    "The lock must remain separate from the preview controls");
        }
    }

    @Test
    void standardGalleryFitsAReadablePortraitAtDefaultGridSize() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, 230);
        float scale = VillagerEditorGalleryPolicy.fitPreviewScale(layout.slotWidth(), layout.slotHeight(), 2.3F, 1.35F);
        assertTrue(2.0F * scale >= 40.0F, "Adult portraits should remain readable at the default grid size");
        assertTrue(2.3F * scale <= layout.slotHeight() - 4);
        assertTrue(1.35F * scale <= layout.slotWidth() - 2);
    }

    @Test
    void smallestGridKeepsTenResultsReadableInTwoBalancedRows() {
        for (int width : new int[]{396, 600}) {
            var layout = VillagerEditorGalleryPolicy.layout(width, 232, COMPACT, 10);
            var first = VillagerEditorGalleryPolicy.slotBounds(layout, width, 0, 10);
            var fifth = VillagerEditorGalleryPolicy.slotBounds(layout, width, 4, 10);
            var sixth = VillagerEditorGalleryPolicy.slotBounds(layout, width, 5, 10);
            var tenth = VillagerEditorGalleryPolicy.slotBounds(layout, width, 9, 10);
            assertEquals(first.top(), fifth.top());
            assertTrue(sixth.top() > fifth.bottom(), "Ten previews should use both rows when there is room");
            assertEquals(sixth.top(), tenth.top());
            assertTrue(Math.abs(width - first.left() - fifth.right()) <= 1);
            assertTrue(Math.abs(width - sixth.left() - tenth.right()) <= 1);
            float scale = VillagerEditorGalleryPolicy.fitPreviewScale(
                    first.right() - first.left(), first.bottom() - first.top(), 2.3F, 1.35F);
            assertTrue(2.0F * scale >= 38.0F, "Even the smallest grid must display readable adult previews");
        }
    }

    @Test
    void everyViewKeepsPortraitsInsideTheGalleryAndClickable() {
        for (int width : new int[]{240, 400, 600}) {
            for (int height : new int[]{190, 230, 340}) {
                for (var view : VillagerEditorGalleryPolicy.View.values()) {
                    var layout = VillagerEditorGalleryPolicy.layout(width, height, view, 40);
                    for (int i = 0; i < layout.itemsPerPage(); i++) {
                        var bounds = VillagerEditorGalleryPolicy.slotBounds(layout, width, i, layout.itemsPerPage());
                        assertTrue(bounds.left() >= 0 && bounds.right() <= width);
                        assertTrue(bounds.top() >= layout.galleryTop() && bounds.bottom() <= layout.galleryBottom());
                        assertEquals(i, VillagerEditorGalleryPolicy.hitIndex(layout, width, layout.itemsPerPage(),
                                (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0));
                    }
                }
            }
        }
    }

    @Test
    void automaticGridEnlargesSparseCataloguesWithoutSplittingThemAcrossPages() {
        var sparse = VillagerEditorGalleryPolicy.layout(400, 230, AUTO, 2);
        assertEquals(1, sparse.rows());
        assertTrue(sparse.itemsPerPage() >= 2);
        var medium = VillagerEditorGalleryPolicy.layout(400, 230, AUTO, 6);
        assertTrue(medium.itemsPerPage() >= 6);
        assertTrue(medium.spacing() > 43 && medium.spacing() < sparse.spacing());
        var large = VillagerEditorGalleryPolicy.layout(400, 230, AUTO, 40);
        assertEquals(43, large.spacing());
        assertTrue(VillagerEditorGalleryPolicy.layout(400, 230, COMPACT, 2).spacing() < large.spacing());
        assertEquals(43, VillagerEditorGalleryPolicy.layout(400, 230, AUTO, 0).spacing());
    }

    @Test
    void normalGridUsesSpareHeightForLargerModelsWithoutLosingItsSecondRow() {
        var layout = VillagerEditorGalleryPolicy.layout(430, 250);
        assertEquals(17, layout.itemsPerPage());
        assertEquals(2, layout.rows());
        float scale = VillagerEditorGalleryPolicy.fitPreviewScale(
                layout.slotWidth(), layout.slotHeight(), 2.1F, 1.25F);
        assertTrue(2.0F * scale >= 58.0F, "A full-size adult portrait should use the available row height");
    }

    @Test
    void tallWindowsKeepNormalRowsCompact() {
        var layout = VillagerEditorGalleryPolicy.layout(600, 340);
        var first = VillagerEditorGalleryPolicy.slotBounds(layout, 600, 0, 17);
        var ninth = VillagerEditorGalleryPolicy.slotBounds(layout, 600, 8, 17);
        assertTrue(ninth.top() - first.bottom() <= 2, "The gap must remain small as portraits grow");
        assertEquals(17, layout.itemsPerPage());
        var smaller = VillagerEditorGalleryPolicy.layout(430, 250);
        float smallerScale = VillagerEditorGalleryPolicy.fitPreviewScale(smaller.slotWidth(), smaller.slotHeight(), 2.3F, 1.35F);
        float largerScale = VillagerEditorGalleryPolicy.fitPreviewScale(layout.slotWidth(), layout.slotHeight(), 2.3F, 1.35F);
        assertTrue(largerScale > smallerScale * 1.3F, "Larger windows should enlarge the classic gallery without losing portraits");
    }
    @Test
    void sparseResultsAreVerticallyCentred() {
        var layout = VillagerEditorGalleryPolicy.layout(400, 230);
        var slot = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 2);
        assertEquals((layout.galleryTop() + layout.galleryBottom()) / 2,
                (slot.top() + slot.bottom() + 1) / 2);
        assertEquals(0, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 2,
                (slot.left() + slot.right()) / 2.0, (slot.top() + slot.bottom()) / 2.0));
    }

    @Test
    void twoResultsStartCloseTogetherAndCanUseLargerCells() {
        var layout = VillagerEditorGalleryPolicy.layout(400, 230);
        var first = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 2);
        var second = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 1, 2);
        assertTrue(second.left() - first.left() <= 48, "Two results in the standard layout should remain close together");
        assertTrue(first.right() <= second.left());
        var zoomed = VillagerEditorGalleryPolicy.layout(400, 230, LARGE, 40);
        var zoomedFirst = VillagerEditorGalleryPolicy.slotBounds(zoomed, 400, 0, 2);
        var zoomedSecond = VillagerEditorGalleryPolicy.slotBounds(zoomed, 400, 1, 2);
        assertTrue(zoomedFirst.right() <= zoomedSecond.left());
        assertTrue(zoomedFirst.bottom() - zoomedFirst.top() >= 100);
        assertTrue(zoomedFirst.right() - zoomedFirst.left() >= 72);
        assertEquals(0, VillagerEditorGalleryPolicy.hitIndex(zoomed, 400, 2,
                (zoomedFirst.left() + zoomedFirst.right()) / 2.0,
                (zoomedFirst.top() + zoomedFirst.bottom()) / 2.0));
        assertEquals(1, VillagerEditorGalleryPolicy.hitIndex(zoomed, 400, 2,
                (zoomedSecond.left() + zoomedSecond.right()) / 2.0,
                (zoomedSecond.top() + zoomedSecond.bottom()) / 2.0));
        assertTrue(zoomed.itemsPerPage() < layout.itemsPerPage(), "A full gallery should show fewer portraits at the largest size");
        assertTrue(VillagerEditorGalleryPolicy.layout(600, 340, LARGE, 40).slotHeight() > zoomed.slotHeight());
    }

    @Test
    void sparsePortraitsStayTogetherInEveryView() {
        for (var view : VillagerEditorGalleryPolicy.View.values()) {
            var zoomed = VillagerEditorGalleryPolicy.layout(600, 340, view, 2);
            var left = VillagerEditorGalleryPolicy.slotBounds(zoomed, 600, 0, 2);
            var right = VillagerEditorGalleryPolicy.slotBounds(zoomed, 600, 1, 2);
            assertTrue(right.left() - left.right() <= 4,
                    "Extra viewport space must not widen the gap faster than the portraits grow");
        }
    }

    @Test
    void viewChangesTheNumberAndSizeOfPortraitsOnAFullPage() {
        var compact = VillagerEditorGalleryPolicy.layout(427, 247, COMPACT, 40);
        var auto = VillagerEditorGalleryPolicy.layout(427, 247, AUTO, 40);
        var large = VillagerEditorGalleryPolicy.layout(427, 247, LARGE, 40);

        assertEquals(17, auto.itemsPerPage());
        assertTrue(compact.itemsPerPage() > auto.itemsPerPage());
        assertTrue(large.itemsPerPage() < auto.itemsPerPage());
        assertTrue(large.slotHeight() > auto.slotHeight() && auto.slotHeight() > compact.slotHeight());
    }

    @Test
    void largeViewUsesSpareHeightForBroadVillagers() {
        var layout = VillagerEditorGalleryPolicy.layout(427, 247, LARGE, 40);
        float scale = VillagerEditorGalleryPolicy.fitPreviewScale(layout.slotWidth(), layout.slotHeight(), 2.2F, 1.95F);

        assertTrue(2.2F * scale >= 130, "A broad villager should use most of the 145-pixel gallery height");
        assertTrue(1.95F * scale <= layout.slotWidth());
    }

    @Test
    void movingOverTheRightRotationButtonLeavesTheGallery() {
        var layout = VillagerEditorGalleryPolicy.layout(427, 247, AUTO, 2);
        var navigation = VillagerEditorGalleryPolicy.navigation(427, false);
        int mouseX = navigation.previewLeft() + 2 * (navigation.buttonWidth() + navigation.gap()) + 5;

        assertTrue(layout.containsY(layout.galleryBottom() - 1));
        assertFalse(layout.containsY(layout.galleryBottom()));
        assertFalse(layout.containsY(layout.previewControlsY() + 5));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 427, 2, mouseX, layout.previewControlsY() + 5));
    }

    private static void assertCapacity(int width, int height, int columns, int rows, int capacity) {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(width, height);
        assertEquals(columns, layout.columns());
        assertEquals(rows, layout.rows());
        assertEquals(capacity, layout.itemsPerPage());
    }
}
