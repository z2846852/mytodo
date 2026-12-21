package com.z2846852.mysoul

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns

internal object AlbumTrial {
    const val MAX_PHOTOS = 5
    const val SCOPE = "selected_trial"
    /** A trial must never replace a running, waiting, paused, or blocked backup. */
    fun mayStart(state: String?) = state == null || state == "finished"
    fun acceptsSelection(rows: List<*>) = rows.size in 1..MAX_PHOTOS && rows.none { it == null } &&
        rows.distinct().size == rows.size

    fun item(uri: String, original: String, mime: String, index: Int): IngestMedia {
        require(uri.startsWith("content://") && mime.startsWith("image/"))
        val name = IngestBytes.name(original, mime, "trial-" + (index + 1))
        require(name.isNotBlank())
        return IngestMedia(IngestBytes.sha(("trial:" + uri).toByteArray(Charsets.UTF_8)).take(32), uri, name,
            IngestBytes.source("手动试传", original.ifBlank { name }), true, 0L)
    }
}

/** Persist access only to the items the user explicitly picked, for resumable transfer. */
internal class IngestTrialAccess(context: Context) {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("album_ingest_trial_access", Context.MODE_PRIVATE)

    fun <T> prepare(photos: List<Uri>, save: (List<IngestMedia>) -> T): T {
        require(AlbumTrial.acceptsSelection(photos))
        val owned = prefs.getStringSet("owned", emptySet()).orEmpty().toSet()
        val granted = resolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri }
        val acquired = linkedSetOf<Uri>()
        val result: T
        try {
            val rows = photos.mapIndexed { i, uri ->
                require(uri.scheme == "content" && !uri.authority.isNullOrEmpty())
                if (uri !in granted) {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    acquired.add(uri)
                }
                val mime = resolver.getType(uri).orEmpty()
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0).orEmpty() else ""
                }.orEmpty()
                AlbumTrial.item(uri.toString(), name, mime, i)
            }
            result = save(rows)
        } catch (e: Exception) {
            acquired.forEach(::release)
            throw e
        }
        // Other features may already own a grant. Only release grants taken by trial backup.
        val retained = photos.mapTo(hashSetOf()) { it.toString() }
        prefs.edit().putStringSet("owned", (owned intersect retained) + acquired.map { it.toString() }).apply()
        (owned - retained).forEach { release(Uri.parse(it)) }
        return result
    }

    fun clear() {
        val owned = prefs.getStringSet("owned", emptySet()).orEmpty().toSet()
        prefs.edit().remove("owned").apply()
        owned.forEach { release(Uri.parse(it)) }
    }

    private fun release(uri: Uri) {
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
