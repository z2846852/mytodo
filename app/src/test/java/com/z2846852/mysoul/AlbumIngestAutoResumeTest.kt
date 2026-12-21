package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumIngestAutoResumeTest {
    private val current = AutoBackupCheckpoint("batch", "paired", "3", "running", "")
    private fun can(b: AutoBackupCheckpoint? = current, api: Int = 34, enabled: Boolean = true,
                    peer: String? = "paired", suppress: String? = null, grant: Boolean = true,
                    visible: Boolean = true, idle: Boolean = true, wifi: Boolean = true, stopped: Boolean = false) =
        AlbumIngestAutoResumePolicy.mayLaunch(api, b, enabled, peer, suppress, grant, visible, idle, wifi, stopped)

    @Test fun reopenResumesOnlySamePreviouslyAuthorizedFullBatch() {
        assertTrue(can())
        assertTrue(can(current.copy(state = "waiting", reason = "INGEST_RESTARTING")))
        assertTrue(can(current.copy(state = "blocked", reason = "WINDOWS_UNAVAILABLE")))
        assertFalse(can(null))
        assertFalse(can(enabled = false))
        assertFalse(can(peer = null))
        assertFalse(can(peer = "different"))
        for (scope in listOf("1", "2", "4", "5", "6", "trial"))
            assertFalse(can(current.copy(scope = scope)))
        for (state in listOf("finished", "paused", "unknown"))
            assertFalse(can(current.copy(state = state, reason = "WINDOWS_UNAVAILABLE")))
        for (reason in listOf("PIN_ERROR", "AUTH_FAILED", "PAIR_CHANGED", "AUTO_REVOKED", "NO_SPACE",
            "PHONE_NO_SPACE", "ORIGINAL_PERMISSION", "PROTOCOL_MISMATCH"))
            assertFalse(can(current.copy(state = "blocked", reason = reason)))
    }

    @Test fun noAutomaticBridgeAfterPauseRevocationCellularOrTaskManagerStop() {
        assertFalse(can(api = 33))
        assertFalse(can(suppress = "batch"))
        assertFalse(can(grant = false))
        assertFalse(can(visible = false))
        assertFalse(can(idle = false))
        assertFalse(can(wifi = false))
        assertFalse(can(stopped = true))
        assertTrue(AlbumIngestAutoResumePolicy.userStopped(20, 10))
        assertTrue(AlbumIngestAutoResumePolicy.userStopped(20, 20))
        assertFalse(AlbumIngestAutoResumePolicy.userStopped(20, 21))
        assertFalse(AlbumIngestAutoResumePolicy.userStopped(null, 20))
    }
}
