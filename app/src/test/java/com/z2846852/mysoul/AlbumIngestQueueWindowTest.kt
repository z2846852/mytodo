package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumIngestQueueWindowTest {
    @Test fun completedAndFailedItemsLeavePendingCount() {
        assertEquals(8, AlbumIngestQueueWindow.pending(12, 2, 1, 1))
        assertEquals(0, AlbumIngestQueueWindow.pending(12, 8, 3, 1))
    }

    @Test fun virtualRowsCoverWholeQueueWithoutLoadingAllItems() {
        assertEquals(0, AlbumIngestQueueWindow.rows(0))
        assertEquals(1, AlbumIngestQueueWindow.rows(1))
        assertEquals(1, AlbumIngestQueueWindow.rows(4))
        assertEquals(2, AlbumIngestQueueWindow.rows(5))
        val count = 70001
        assertEquals(17501, AlbumIngestQueueWindow.rows(count))
        val last = AlbumIngestQueueWindow.rows(count) - 1
        val start = AlbumIngestQueueWindow.firstItem(last)
        assertTrue(AlbumIngestQueueWindow.covers(start, count, last, 1))
        assertFalse(AlbumIngestQueueWindow.covers(0, count, last, 1))
        assertTrue(AlbumIngestQueueWindow.PAGE_ITEMS < count)
    }

    @Test fun pagePrefetchIsBoundedAndCrossesWindows() {
        assertEquals(0, AlbumIngestQueueWindow.firstItem(4))
        assertEquals(96, AlbumIngestQueueWindow.firstItem(32))
        assertTrue(AlbumIngestQueueWindow.covers(96, 1000, 32, 6))
        assertFalse(AlbumIngestQueueWindow.covers(96, 1000, 54, 6))
    }
}
