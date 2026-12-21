package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumPhoneInventoryRefreshTest {
    @Test fun rapidManualTapsNeverEnqueueDuplicateCounts() {
        val refresh = AlbumPhoneInventoryRefresh()
        assertTrue(refresh.begin())
        repeat(5) { assertFalse(refresh.begin()) }
        assertTrue(refresh.active)
        assertFalse(refresh.complete())
        assertFalse(refresh.active)
        assertTrue(refresh.begin())
    }

    @Test fun lifecycleAndPermissionChangesRequestOnlyOneFreshReadAfterTheRunningOne() {
        val refresh = AlbumPhoneInventoryRefresh()
        assertTrue(refresh.begin())
        repeat(5) { assertFalse(refresh.begin(renewAfterActive = true)) }
        assertTrue(refresh.complete())
        assertFalse(refresh.active)
        assertTrue(refresh.begin())
        assertFalse(refresh.complete())
        assertFalse(refresh.active)
    }

    @Test fun completionOfUnavailableScopeDoesNotBlockLaterManualRefresh() {
        val refresh = AlbumPhoneInventoryRefresh()
        assertTrue(refresh.begin())
        assertFalse(refresh.complete())
        assertFalse(refresh.complete())
        assertTrue(refresh.begin())
        assertTrue(refresh.active)
    }
}
