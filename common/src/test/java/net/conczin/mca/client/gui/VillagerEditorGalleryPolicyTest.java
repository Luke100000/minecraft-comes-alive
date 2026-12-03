package net.conczin.mca.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillagerEditorGalleryPolicyTest {
    @Test
    void galleryCapacityAdaptsToUsableWidthAndHeight() {
        assertCapacity(400, 230, 8, 2, 17);
        assertCapacity(360, 230, 7, 2, 15);
        assertCapacity(320, 230, 6, 2, 13);
        assertCapacity(240, 230, 4, 2, 9);
        assertCapacity(400, 190, 8, 1, 8);
        assertCapacity(400, 340, 8, 2, 17);
        assertCapacity(400, 500, 8, 2, 17);
    }

    @Test
    void galleryRowsStayBetweenFiltersAndPreviewControls() {
        for (int height : new int[]{190, 230, 280, 328, 500}) {
            VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, height);
            assertTrue(layout.searchY() + 18 + 4 <= layout.filterY());
            assertTrue(layout.filterY() + 20 + 4 <= layout.galleryTop());
            assertTrue(layout.galleryBottom() + 4 <= layout.previewControlsY());
            assertTrue(layout.previewControlsY() + 20 <= layout.footerY());
            assertTrue(layout.footerY() + 20 <= height);
            assertTrue(layout.slotHeight() >= 40);
        }
    }

    @Test
    void partialRowsAreCentredAndOnlyOccupiedSlotsAreClickable() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, 340);
        for (int visible : new int[]{17, 16, 9, 1}) {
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
        assertEquals(200, (ninth.left() + ninth.right()) / 2);
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 9, 30,
                (ninth.top() + ninth.bottom()) / 2.0));
        assertNull(VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 0));
        assertEquals(-1, VillagerEditorGalleryPolicy.hitIndex(layout, 400, 0, 200, 100));
    }

    @Test
    void fullGalleryHasTwoStaggeredRowsWithEightAndNinePortraits() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, 340);
        var first = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 17);
        var eighth = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 7, 17);
        var ninth = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 8, 17);
        var seventeenth = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 16, 17);
        assertEquals(first.top(), eighth.top());
        assertEquals(ninth.top(), seventeenth.top());
        assertTrue(ninth.top() > first.bottom());
        assertEquals(60, (first.left() + first.right()) / 2);
        assertEquals(40, (ninth.left() + ninth.right()) / 2);
        assertEquals(360, (seventeenth.left() + seventeenth.right()) / 2);
        assertNull(VillagerEditorGalleryPolicy.slotBounds(layout, 400, 17, 18));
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
    void navigationFitsWithAStableCentredPageCluster() {
        for (int width : new int[]{400, 320, 264, 240}) {
            VillagerEditorGalleryPolicy.NavigationLayout navigation = VillagerEditorGalleryPolicy.navigation(width);
            VillagerEditorGalleryPolicy.SlotBounds[] ordered = {
                    navigation.back(), navigation.previous(), navigation.page(), navigation.next(), navigation.library()
            };
            for (int i = 0; i < ordered.length; i++) {
                assertTrue(ordered[i].left() >= 0 && ordered[i].right() <= width);
                if (i > 0) assertTrue(ordered[i - 1].right() <= ordered[i].left());
            }
            assertEquals(width, navigation.previous().left() + navigation.next().right());
            assertEquals(width, navigation.back().left() + navigation.library().right());
            assertTrue(navigation.previous().left() - navigation.back().right() <= 8);
            assertTrue(navigation.library().left() - navigation.next().right() <= 8);
        }
    }

    @Test
    void previewControlsStayCentredIndependentlyOfPagination() {
        for (int width : new int[]{400, 320, 264, 240}) {
            VillagerEditorGalleryPolicy.NavigationLayout navigation = VillagerEditorGalleryPolicy.navigation(width);
            assertEquals((width - 128) / 2, navigation.previewLeft(),
                    "Five 24-pixel controls with 2-pixel gaps must form a centred group");
            assertEquals(24, navigation.buttonWidth());
            assertEquals(2, navigation.gap());
            int lockLeft = navigation.clothingLockLeft(20);
            assertEquals(navigation.library().left() + navigation.library().right(), 2 * lockLeft + 20,
                    "The lock must be centred over Library");
            assertTrue(lockLeft >= navigation.previewLeft() + 128 + 2,
                    "The lock must remain separate from the preview controls");
        }
    }

    @Test
    void standardGalleryFitsAReadablePortraitAtNormalZoom() {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(400, 230);
        float scale = VillagerEditorGalleryPolicy.fitPreviewScale(layout.slotWidth(), layout.slotHeight(), 2.3F, 1.35F, 1.0F);
        assertTrue(2.0F * scale >= 40.0F, "Adult portraits should remain readable at normal zoom");
        assertTrue(2.3F * scale <= layout.slotHeight() - 4);
        assertTrue(1.35F * scale <= layout.slotWidth() - 4);
    }

    @Test
    void everyZoomStepScalesThePortraitProportionallyWithinItsFixedSlot() {
        var layout = VillagerEditorGalleryPolicy.layout(400, 230);
        float normalScale = VillagerEditorGalleryPolicy.fitPreviewScale(layout.slotWidth(), layout.slotHeight(), 2.3F, 1.35F, 1.0F);
        for (float zoom : new float[]{0.7F, 0.8F, 0.9F, 1.1F, 1.2F, 1.3F, 1.4F}) {
            float scale = VillagerEditorGalleryPolicy.fitPreviewScale(layout.slotWidth(), layout.slotHeight(), 2.3F, 1.35F, zoom);
            assertEquals(normalScale * zoom, scale, 0.001F);
        }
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
    void twoResultsHaveRoomToZoomWithoutColliding() {
        var layout = VillagerEditorGalleryPolicy.layout(400, 230);
        var first = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 0, 2);
        var second = VillagerEditorGalleryPolicy.slotBounds(layout, 400, 1, 2);
        assertTrue(first.right() - first.left() >= 72, "Two results have room for previews twice the normal slot width");
        assertTrue(first.bottom() - first.top() >= 100, "A single row can use the spare gallery height");
        assertTrue(first.right() <= second.left());
        assertTrue(VillagerEditorGalleryPolicy.maxZoom(layout, 400, 2) >= 2.0F);
        assertEquals(1.4F, VillagerEditorGalleryPolicy.maxZoom(layout, 400, 17), 0.001F);
        assertTrue(VillagerEditorGalleryPolicy.maxZoom(VillagerEditorGalleryPolicy.layout(600, 340), 600, 2)
                > VillagerEditorGalleryPolicy.maxZoom(layout, 400, 2));
    }

    private static void assertCapacity(int width, int height, int columns, int rows, int capacity) {
        VillagerEditorGalleryPolicy.GalleryLayout layout = VillagerEditorGalleryPolicy.layout(width, height);
        assertEquals(columns, layout.columns());
        assertEquals(rows, layout.rows());
        assertEquals(capacity, layout.itemsPerPage());
    }
}
