package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumViewerCursorTest {
    @Test fun noSkippedOrRepeatedPhotosAcrossTwoNetworkBoundaries() {
        val cursor = AlbumViewerCursor(0)
        var available = 60
        for (photo in 1..120) {
            val moved = cursor.step(1, available, available < 121)
            if (!moved) {
                assertEquals(available, photo)
                assertTrue(cursor.waiting)
                assertFalse(cursor.step(1, available, true))
                available = minOf(available + 60, 121)
                assertTrue(cursor.appended(available))
                assertFalse(cursor.appended(available))
            }
            assertEquals(photo, cursor.position)
        }
        assertFalse(cursor.step(1, available, false))
        assertEquals(120, cursor.position)
        assertFalse(cursor.waiting)
    }

    @Test fun steppingBackCancelsTheQueuedSwipe() {
        val cursor = AlbumViewerCursor(59)
        assertFalse(cursor.step(1, 60, true))
        assertTrue(cursor.step(-1, 60, true))
        assertFalse(cursor.appended(120))
        assertEquals(58, cursor.position)
    }

    @Test fun failedPageCanRetryAndLastPageMayBeEmpty() {
        val cursor = AlbumViewerCursor(59)
        assertFalse(cursor.step(1, 60, true))
        cursor.failed()
        assertFalse(cursor.waiting)
        assertFalse(cursor.step(1, 60, true))
        assertTrue(cursor.appended(61))
        assertFalse(cursor.step(1, 61, true))
        assertFalse(cursor.appended(61))
        assertFalse(cursor.waiting)
        assertEquals(60, cursor.position)
    }

    @Test fun prefetchDoesNotChangeTheCurrentPicture() {
        val cursor = AlbumViewerCursor(54)
        assertFalse(cursor.nearEnd(60))
        assertTrue(cursor.step(1, 60, true))
        assertTrue(cursor.nearEnd(60))
        assertFalse(cursor.appended(120))
        assertEquals(55, cursor.position)
        assertFalse(AlbumViewerCursor(0).step(-1, 60, true))
    }
}
