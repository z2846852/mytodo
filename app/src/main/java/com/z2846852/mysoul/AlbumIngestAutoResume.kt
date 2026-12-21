package com.z2846852.mysoul

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** Resume authorization never creates a batch, changes a grant, or carries over to a new pairing. */
internal object AlbumIngestAutoResumePolicy {
    const val FULL_SCOPE = "3"
    private val transientBlocks = setOf("WIFI_REQUIRED", "PC_OFF_WIFI", "WIFI_ROUTE_DENIED",
        "WINDOWS_UNAVAILABLE", "INGEST_RESTARTING", "SYSTEM_WAIT", "SCHEDULE_FAILED",
        "SERVICE_NOT_STARTED", "SERVICE_TIME_LIMIT", "TEMP_BACKUP_LIMIT", "INGEST_BUSY",
        "INDEX_BUILDING", "INDEX_FAILED")

    fun retryableBlock(state: String, reason: String) = state == "blocked" && reason in transientBlocks
    fun resumable(scope: String, state: String, reason: String) =
        scope == FULL_SCOPE && (state in setOf("queued", "scanning", "connecting", "running", "waiting") ||
            retryableBlock(state, reason))

    fun mayLaunch(api: Int, candidate: AutoBackupCheckpoint?, enabled: Boolean, currentPeer: String?,
                  suppressedBatch: String?, fullGrant: Boolean, visible: Boolean, idle: Boolean,
                  onLocalWifi: Boolean, userStopped: Boolean) =
        api >= 34 && candidate != null && enabled && candidate.peer == currentPeer &&
            candidate.id != suppressedBatch && fullGrant && visible && idle && onLocalWifi && !userStopped &&
            resumable(candidate.scope, candidate.state, candidate.reason)

    fun userStopped(lastUserExitMs: Long?, armedMs: Long) = lastUserExitMs != null && lastUserExitMs >= armedMs
}

internal data class AutoBackupCheckpoint(val id: String, val peer: String, val scope: String,
                                         val state: String, val reason: String)

internal object AlbumIngestAutoResume {
    private fun prefs(c: Context) = c.getSharedPreferences("album_auto_resume_v1", Context.MODE_PRIVATE)
    internal fun binding(pair: AlbumPair): String =
        java.util.Base64.getEncoder().withoutPadding().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(listOf(pair.id, pair.pin, pair.token).joinToString("\n").toByteArray(Charsets.UTF_8)))

    fun enabled(c: Context, pair: AlbumPair?): Boolean = pair != null && allows(c, binding(pair))
    fun allows(c: Context, bound: String?): Boolean =
        Build.VERSION.SDK_INT >= 34 && bound != null && prefs(c).getString("binding", null) == bound

    fun set(c: Context, pair: AlbumPair, enabled: Boolean): Boolean {
        val edit = prefs(c).edit()
        if (enabled) edit.putString("binding", binding(pair)).putLong("armed_ms", System.currentTimeMillis())
        else edit.remove("binding").remove("armed_ms")
        // Revocation is recorded before a pending automatic job is cancelled.
        return edit.commit()
    }

    fun suppress(c: Context, id: String) { prefs(c).edit().putString("suppressed_batch", id).commit() }
    fun suppressedBatch(c: Context): String? = prefs(c).getString("suppressed_batch", null)
    fun userContinued(c: Context) {
        prefs(c).edit().remove("suppressed_batch").putLong("manual_ms", System.currentTimeMillis()).commit()
    }
    fun userStopped(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val configured = prefs(c)
        val armed = maxOf(configured.getLong("armed_ms", Long.MAX_VALUE),
            configured.getLong("manual_ms", 0L))
        // Task Manager's Stop may kill the process without calling onStopJob().
        // Do not silently re-arm if the platform reports an explicit user stop.
        return runCatching {
            val exits = c.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(c.packageName, 0, 16)
            val exit = exits.firstOrNull {
                it.reason == ApplicationExitInfo.REASON_USER_REQUESTED ||
                    it.reason == ApplicationExitInfo.REASON_USER_STOPPED
            }
            AlbumIngestAutoResumePolicy.userStopped(exit?.timestamp, armed)
        }.getOrDefault(true)
    }

    fun fullGrant(c: Context) = IngestMediaSource(c).let {
        it.scope().code.toString() == AlbumIngestAutoResumePolicy.FULL_SCOPE && it.originals()
    }
}
