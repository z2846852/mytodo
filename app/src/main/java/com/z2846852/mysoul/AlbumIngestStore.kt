package com.z2846852.mysoul

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.UUID

internal data class IngestBatch(val id: String, val peer: String, val scope: String, val scanned: Boolean,
    val state: String, val reason: String, val report: String, val total: Int, val sent: Int,
    val duplicate: Int, val failed: Int, val offset: Long, val size: Long,
    val photos: IngestNoticeCounts, val videos: IngestNoticeCounts,
    val fingerprinted: Int = 0, val preparedPending: Int = 0, val folderFiltered: Boolean = false, val heldVideos: Int = 0) {
    val live get() = state in listOf("queued", "scanning", "connecting", "running", "waiting")
}

internal class IngestStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "phone_album_ingest_v1.db", null, 2) {
    companion object {
        @Volatile private var instance: IngestStore? = null
        fun open(context: Context) = instance ?: synchronized(this) {
            instance ?: IngestStore(context.applicationContext).also {
                it.setWriteAheadLoggingEnabled(true); instance = it
            }
        }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE batch (id TEXT PRIMARY KEY, peer TEXT NOT NULL, scope TEXT NOT NULL,
            scanned INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL, reason TEXT NOT NULL DEFAULT '',
            report TEXT NOT NULL DEFAULT '', folder_filtered INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("""CREATE TABLE item (id TEXT PRIMARY KEY, batch TEXT NOT NULL, uri TEXT NOT NULL,
            name TEXT NOT NULL, source TEXT NOT NULL, image INTEGER NOT NULL, modified INTEGER NOT NULL,
            state TEXT NOT NULL, reason TEXT NOT NULL, offset INTEGER NOT NULL DEFAULT 0,
            bytes INTEGER, sha TEXT, md5 TEXT, folder_key TEXT)""")
        db.execSQL("CREATE INDEX item_queue ON item(batch,state)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE batch ADD COLUMN folder_filtered INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE item ADD COLUMN folder_key TEXT")
        }
    }

    fun new(peer: String, scope: String, expectedBatch: String?, folders: Set<String>,
            collect: ((IngestMedia) -> Unit) -> String): String {
        require(scope != AlbumTrial.SCOPE)
        return replaceBatch(peer, scope, expectedBatch, emptyList(), folders, collect)
    }

    fun newTrial(peer: String, expectedBatch: String?, photos: List<IngestMedia>): String {
        require(photos.size in 1..AlbumTrial.MAX_PHOTOS && photos.all { it.image && it.name.isNotEmpty() })
        return replaceBatch(peer, AlbumTrial.SCOPE, expectedBatch, photos)
    }

    private fun replaceBatch(peer: String, scope: String, expectedBatch: String?, trial: List<IngestMedia>,
                             folders: Set<String> = emptySet(),
                             collect: (((IngestMedia) -> Unit) -> String)? = null): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        writableDatabase.transaction {
            // Two independent lanes share the schema, not a checkpoint. Only replace the current lane.
            val lane = if (trial.isNotEmpty()) "scope=?" else "scope<>?"
            val prior = rawQuery("SELECT id,state FROM batch WHERE $lane LIMIT 1", arrayOf(AlbumTrial.SCOPE)).use { c ->
                if (c.moveToFirst()) c.getString(0) to c.getString(1) else null
            }
            check(prior?.first == expectedBatch)
            if (trial.isNotEmpty()) check(AlbumTrial.mayStart(prior?.second))
            prior?.first?.let { previous ->
                delete("item", "batch=?", arrayOf(previous))
                delete("batch", "id=?", arrayOf(previous))
            }
            insertOrThrow("batch", null, values {
                put("id", id); put("peer", peer); put("scope", scope); put("state", "queued")
                if (trial.isNotEmpty() || collect != null) put("scanned", 1)
                if (collect != null) put("folder_filtered", 1)
            })
            for (row in trial) insertOrThrow("item", null, values {
                put("id", row.id); put("batch", id); put("uri", row.uri); put("name", row.name)
                put("source", row.source); put("image", 1); put("modified", row.modified)
                put("state", "pending"); put("reason", "")
            })
            if (collect != null) {
                var queued = 0
                val actualScope = compileStatement("""INSERT OR IGNORE INTO item
                    (id,batch,uri,name,source,image,modified,state,reason,folder_key)
                    VALUES(?,?,?,?,?,?,?,?,?,?)""").use { s ->
                    collect { row ->
                        val folder = row.folderKey
                        run {
                            s.bindString(1, IngestBytes.sha((id + ":" + row.id).toByteArray(Charsets.UTF_8)).take(32))
                            s.bindString(2, id); s.bindString(3, row.uri); s.bindString(4, row.name)
                            s.bindString(5, row.source); s.bindLong(6, if (row.image) 1 else 0)
                            s.bindLong(7, row.modified)
                            s.bindString(8, when { !AlbumVideoSelection.includes(row.image, folder, folders) -> "video_held"; row.name.isEmpty() -> "failed"; else -> "pending" })
                            s.bindString(9, if (row.name.isEmpty()) "UNSUPPORTED_FORMAT" else "")
                            val checkpointFolder = AlbumVideoSelection.checkpointFolder(row.image, folder)
                            if (checkpointFolder == null) s.bindNull(10) else s.bindString(10, checkpointFolder)
                            if (s.executeInsert() != -1L && AlbumVideoSelection.includes(row.image, folder, folders)) queued++
                        }
                    }
                }
                if (actualScope != scope) throw IngestSource("MEDIA_PERMISSION")
                if (queued == 0) throw IngestSource("NO_SELECTED_FOLDERS")
            }
        }
        return id
    }
    fun discardTrial(id: String) = writableDatabase.transaction {
        check(delete("batch", "id=? AND scope=?", arrayOf(id, AlbumTrial.SCOPE)) == 1)
        delete("item", "batch=?", arrayOf(id))
    }

    fun autoCheckpoint(): AutoBackupCheckpoint? = readableDatabase.rawQuery(
        "SELECT id,peer,scope,state,reason FROM batch WHERE scope=? LIMIT 1",
        arrayOf(AlbumIngestAutoResumePolicy.FULL_SCOPE)).use { c ->
        if (!c.moveToFirst()) null else AutoBackupCheckpoint(c.getString(0), c.getString(1),
            c.getString(2), c.getString(3), c.getString(4))
    }

    fun retryAutoCheckpoint(batch: AutoBackupCheckpoint): Boolean {
        if (!AlbumIngestAutoResumePolicy.retryableBlock(batch.state, batch.reason)) return false
        return writableDatabase.update("batch", values { put("state", "waiting") },
            "id=? AND peer=? AND scope=? AND state='blocked' AND reason=?",
            arrayOf(batch.id, batch.peer, batch.scope, batch.reason)) == 1
    }

    fun snapshot(trial: Boolean): IngestBatch? =
        snapshotWhere(if (trial) "b.scope=?" else "b.scope<>?", AlbumTrial.SCOPE)
    fun snapshot(id: String): IngestBatch? = snapshotWhere("b.id=?", id)

    private fun snapshotWhere(match: String, value: String): IngestBatch? = readableDatabase.rawQuery("""SELECT b.id,b.peer,b.scope,b.scanned,b.state,
        b.reason,b.report,count(i.id),count(CASE WHEN i.state='uploaded' THEN 1 END),
        count(CASE WHEN i.state='duplicate' THEN 1 END),count(CASE WHEN i.state='failed' THEN 1 END),
        coalesce(sum(CASE WHEN i.state='pending' THEN i.offset ELSE 0 END),0),
        coalesce(sum(CASE WHEN i.state='pending' THEN i.bytes ELSE 0 END),0),
        count(CASE WHEN i.image=1 THEN 1 END),
        count(CASE WHEN i.image=1 AND i.state='uploaded' THEN 1 END),
        count(CASE WHEN i.image=1 AND i.state='duplicate' THEN 1 END),
        count(CASE WHEN i.image=1 AND i.state='failed' THEN 1 END),
        count(CASE WHEN i.bytes IS NOT NULL THEN 1 END),
        count(CASE WHEN i.state='pending' AND i.bytes IS NOT NULL THEN 1 END), b.folder_filtered,
        (SELECT count(*) FROM item h WHERE h.batch=b.id AND h.state='video_held')
        FROM batch b LEFT JOIN item i ON i.batch=b.id AND i.state<>'video_held' WHERE $match GROUP BY b.id LIMIT 1""", arrayOf(value)).use { c ->
        if (!c.moveToFirst()) null else IngestBatch(c.getString(0), c.getString(1), c.getString(2), c.getInt(3) != 0,
            c.getString(4), c.getString(5), c.getString(6), c.getInt(7), c.getInt(8), c.getInt(9), c.getInt(10),
            c.getLong(11), c.getLong(12),
            IngestNoticeCounts(c.getInt(13), c.getInt(14), c.getInt(15), c.getInt(16)),
            IngestNoticeCounts(c.getInt(7) - c.getInt(13), c.getInt(8) - c.getInt(14),
                c.getInt(9) - c.getInt(15), c.getInt(10) - c.getInt(16)), c.getInt(17), c.getInt(18), c.getInt(19) != 0, c.getInt(20))
    }
    fun scan(id: String, collect: ((IngestMedia) -> Unit) -> String) {
        writableDatabase.transaction {
            // On interruption the whole original snapshot rolls back, not just its last page.
            val scope = compileStatement("""INSERT OR IGNORE INTO item(id,batch,uri,name,source,image,modified,state,reason)
                VALUES(?,?,?,?,?,?,?,?,?)""").use { s ->
                collect { row ->
                    // Item IDs are globally unique in the v1 DB even if a trial URI matches a full row.
                    s.bindString(1, IngestBytes.sha((id + ":" + row.id).toByteArray(Charsets.UTF_8)).take(32)); s.bindString(2, id); s.bindString(3, row.uri)
                    s.bindString(4, row.name); s.bindString(5, row.source)
                    s.bindLong(6, if (row.image) 1 else 0); s.bindLong(7, row.modified)
                    s.bindString(8, if (row.name.isEmpty()) "failed" else "pending")
                    s.bindString(9, if (row.name.isEmpty()) "UNSUPPORTED_FORMAT" else "")
                    s.executeInsert()
                }
            }
            check(update("batch", values { put("scanned", 1); put("scope", scope) }, "id=?", arrayOf(id)) == 1)
        }
    }
    // Never delete a held item: its acknowledged bytes and fingerprint are its resume checkpoint.
    fun applyVideoSelection(id: String, selected: Set<String>, resolve: (String) -> String?, check: () -> Unit) {
        val rows = readableDatabase.rawQuery(
            "SELECT id,uri,folder_key,state,name FROM item WHERE batch=? AND image=0 AND state IN ('pending','video_held')",
            arrayOf(id)).use { c ->
            buildList {
                while (c.moveToNext()) add((0..4).map { c.getString(it) })
            }
        }
        writableDatabase.transaction {
            rows.forEach { row ->
                check()
                val key = row[2] ?: if (selected.isNotEmpty()) resolve(row[1]!!) else null
                val next = AlbumVideoSelection.reconcile(row[3]!!, key, selected, !row[4].isNullOrEmpty())
                if (row[3] != next || row[2] != key) update("item", values {
                    put("state", next)
                    if (next == "failed") put("reason", "UNSUPPORTED_FORMAT")
                    if (key != null) put("folder_key", key)
                }, "id=? AND state=?", arrayOf(row[0]!!, row[3]!!))
            }
            update("batch", values { put("folder_filtered", 1) }, "id=?", arrayOf(id))
        }
    }

    fun state(id: String, state: String, reason: String = "", report: String? = null) {
        val match = if (state in listOf("paused", "queued")) "id=?" else "id=? AND state!='paused'"
        writableDatabase.update("batch", values {
            put("state", state); put("reason", reason); if (report != null) put("report", report)
        }, match, arrayOf(id))
    }
    fun retry(id: String) = writableDatabase.transaction {
        update("item", values { put("state", "pending"); put("reason", "") },
            "batch=? AND state='failed' AND reason IN ('READ_FAILED','SOURCE_GONE','MEDIA_PERMISSION')", arrayOf(id))
        update("batch", values { put("state", "queued"); put("reason", "") }, "id=?", arrayOf(id))
    }
    fun next(batch: String): IngestMedia? = pendingPage(batch, 1).firstOrNull()
    fun pendingPage(batch: String, limit: Int, excluded: List<String> = emptyList()): List<IngestMedia> {
        require(excluded.size <= IngestPreflight.MAX_ITEMS)
        val skip = if (excluded.isEmpty()) "" else " AND id NOT IN (" + excluded.joinToString(",") { "?" } + ")"
        return readableDatabase.rawQuery("""SELECT id,uri,name,source,image,
            modified,bytes,sha,md5,folder_key FROM item WHERE batch=? AND state='pending'$skip ORDER BY rowid LIMIT ?""",
            (listOf(batch) + excluded + limit.coerceIn(1, IngestPreflight.MAX_ITEMS).toString()).toTypedArray()).use { c ->
            buildList {
                while (c.moveToNext()) add(IngestMedia(c.getString(0), c.getString(1), c.getString(2),
                    c.getString(3), c.getInt(4) != 0, c.getLong(5),
                    if (c.isNull(6)) null else IngestHash(c.getLong(6), c.getString(7), c.getString(8)), c.getString(9)))
            }
        }
    }
    // Gallery-only projection; no fingerprint, original bytes, or upload state mutation.
    // The same rowid order as pendingPage keeps the thumbnails in real queue order.
    fun pendingPreviewPage(batch: String, offset: Int, limit: Int): List<IngestQueueTile> =
        readableDatabase.rawQuery("""SELECT rowid,uri,image FROM item
            WHERE batch=? AND state='pending' ORDER BY rowid LIMIT ? OFFSET ?""",
            arrayOf(batch, limit.coerceIn(1, AlbumIngestQueueWindow.PAGE_ITEMS).toString(),
                offset.coerceAtLeast(0).toString())).use { c ->
            buildList {
                while (c.moveToNext()) add(IngestQueueTile(c.getLong(0), c.getString(1), c.getInt(2) != 0))
            }
        }

    // Preserve the user's approximate browsing row when earlier entries finish.
    fun pendingPreviewRank(batch: String, rowId: Long): Int =
        readableDatabase.rawQuery("""SELECT count(*) FROM item
            WHERE batch=? AND state='pending' AND rowid < ?""",
            arrayOf(batch, rowId.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun applyConfirmed(batch: String, confirmed: List<Pair<String, IngestReceipt>>) {
        if (confirmed.isEmpty()) return
        require(confirmed.all { it.second.done })
        writableDatabase.transaction {
            compileStatement(
                "UPDATE item SET state=?,offset=? WHERE batch=? AND id=? AND state='pending'").use { q ->
                for ((id, receipt) in confirmed) {
                    q.bindString(1, receipt.status); q.bindLong(2, receipt.offset)
                    q.bindString(3, batch); q.bindString(4, id)
                    check(q.executeUpdateDelete() == 1)
                }
            }
        }
    }
    fun digest(batch: String, id: String, h: IngestHash) = item(batch, id, values {
        put("bytes", h.count); put("sha", h.sha); put("md5", h.md5)
    })
    fun progress(batch: String, id: String, offset: Long) = item(batch, id, values { put("offset", offset) })
    fun settled(batch: String, id: String, state: String, error: String = "") =
        item(batch, id, values { put("state", state); put("reason", error) })
    fun failures(batch: String): List<IngestFailure> = readableDatabase.rawQuery(
        "SELECT id,source,reason FROM item WHERE batch=? AND state='failed' ORDER BY rowid LIMIT 5000",
        arrayOf(batch)).use { c ->
        buildList { while (c.moveToNext()) add(IngestFailure(c.getString(0), c.getString(1), c.getString(2))) }
    }
    private fun item(batch: String, id: String, v: ContentValues) =
        writableDatabase.update("item", v, "batch=? AND id=?", arrayOf(batch,id))
    private inline fun SQLiteDatabase.transaction(run: SQLiteDatabase.() -> Unit) {
        beginTransactionNonExclusive()
        try { run(); setTransactionSuccessful() } finally { endTransaction() }
    }
    private inline fun values(run: ContentValues.() -> Unit) = ContentValues().apply(run)
}

internal class IngestMediaSource(private val context: Context) {
    data class Scope(val images: Boolean, val videos: Boolean, val selected: Boolean) {
        val available get() = images || videos || selected
        val code get() = (if (images) 1 else 0) + (if (videos) 2 else 0) +
            (if (selected && !(images && videos)) 4 else 0)
        val label get() = label(code.toString())
        companion object {
            fun label(code: String) = when (code) {
                "3" -> "全部已授权照片和视频"; "1" -> "仅照片"; "2" -> "仅视频"
                AlbumTrial.SCOPE -> "仅手动试传照片（不超过 5 张）"
                "4" -> "仅已选照片和视频"; "5" -> "全部照片、仅已选视频"; "6" -> "全部视频、仅已选照片"
                else -> "未授权照片或视频"
            }
        }
    }
    private fun allowed(name: String) = context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    fun originals() = Build.VERSION.SDK_INT < 29 || allowed(Manifest.permission.ACCESS_MEDIA_LOCATION)
    fun scope() = if (Build.VERSION.SDK_INT >= 33) Scope(allowed(Manifest.permission.READ_MEDIA_IMAGES),
        allowed(Manifest.permission.READ_MEDIA_VIDEO),
        Build.VERSION.SDK_INT >= 34 && allowed(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    else allowed(Manifest.permission.READ_EXTERNAL_STORAGE).let { Scope(it, it, false) }

    data class Inventory(val scope: Int, val photos: Int, val videos: Int)
    private fun collections() = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.getExternalVolumeNames(context).sorted().mapIndexed { i, volume ->
                Triple(MediaStore.Images.Media.getContentUri(volume), MediaStore.Video.Media.getContentUri(volume),
                    if (volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) "" else "外置存储" + (i + 1) + "/")
            }
        } else listOf(Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ""))
    fun count(): Inventory {
        val current = scope()
        if (!current.available) throw IngestSource("MEDIA_PERMISSION")
        val sources = collections()
        if (sources.isEmpty()) throw IngestSource("SCAN_FAILED")
        fun count(uri: Uri) = context.contentResolver.query(uri,
            arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count }
            ?: throw IngestSource("SCAN_FAILED")
        var photos = 0
        var videos = 0
        for ((img, vid, _) in sources) {
            if (current.images || current.selected) photos += count(img)
            if (current.videos || current.selected) videos += count(vid)
        }
        if (scope().code != current.code) throw IngestSource("MEDIA_PERMISSION")
        return Inventory(current.code, photos, videos)
    }

    fun scan(check: () -> Unit, emit: (IngestMedia) -> Unit): String = scanScoped(check, true, true, emit)

    fun scanForBackup(check: () -> Unit, videos: Boolean, emit: (IngestMedia) -> Unit): String =
        scanScoped(check, true, videos, emit)

    private fun scanScoped(check: () -> Unit, includePhotos: Boolean, includeVideos: Boolean, emit: (IngestMedia) -> Unit): String {
        val current = scope()
        if (!current.available) throw IngestSource("MEDIA_PERMISSION")
        val collections = collections()
        if (collections.isEmpty()) throw IngestSource("SCAN_FAILED")
        for ((img, vid, prefix) in collections) {
            check()
            if (includePhotos && (current.images || current.selected)) rows(img, prefix, true, check, emit)
            if (includeVideos && (current.videos || current.selected)) rows(vid, prefix, false, check, emit)
        }
        if (scope().code != current.code) throw IngestSource("MEDIA_PERMISSION")
        return current.code.toString()
    }

    fun folderInventory(check: () -> Unit): AlbumFolderInventory {
        val groups = linkedMapOf<String, LongArray>()
        val previews = mutableMapOf<String, String>()
        var unknown = 0
        val scope = scanScoped(check, false, true) { row ->
            val key = row.folderKey
            if (key == null || row.name.isEmpty()) unknown++
            else {
                val a = groups.getOrPut(key) { LongArray(3) }
                previews.putIfAbsent(key, row.uri)
                a[0]++
                if (row.estimatedBytes == null) a[2]++ else a[1] += row.estimatedBytes
            }
        }.toInt()
        return AlbumFolderInventory(scope, groups.map { (key, a) ->
            AlbumFolderSize(key, a[0].toInt(), a[1], a[2].toInt(), previews[key])
        }.sortedBy { AlbumFolderKey.label(it.key) }, unknown)
    }

    fun currentVideoFolder(raw: String): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val uri = Uri.parse(raw)
        if (uri.authority != MediaStore.AUTHORITY) return null
        return try {
            val path = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            AlbumFolderKey.of(uri.pathSegments.firstOrNull(), path)
        } catch (_: RuntimeException) { null }
    }

    // Legacy/hand-picked batches have no folder key. Scoped rows are revalidated against
    // MediaStore before fingerprint upload and before every content stream is opened.
    fun verifyFolder(row: IngestMedia) {
        if (row.image) return
        val expected = row.folderKey ?: return
        if (Build.VERSION.SDK_INT < 29) throw IngestSource("SOURCE_FOLDER_CHANGED")
        val uri = Uri.parse(row.uri)
        val path = try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: SecurityException) { throw IngestSource("MEDIA_PERMISSION") }
        catch (_: RuntimeException) { throw IngestSource("SOURCE_FOLDER_CHANGED") }
        if (AlbumFolderKey.of(uri.pathSegments.firstOrNull(), path) != expected)
            throw IngestSource("SOURCE_FOLDER_CHANGED")
    }

    private fun rows(collection: Uri, prefix: String, image: Boolean, check: () -> Unit, emit: (IngestMedia) -> Unit) {
        val folder = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else "bucket_display_name"
        val fields = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, folder,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.SIZE)
        context.contentResolver.query(collection, fields, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                check()
                val backup = "media-" + c.getLong(0)
                val original = c.getString(1).orEmpty().ifBlank { backup }
                val uri = ContentUris.withAppendedId(collection, c.getLong(0)).toString()
                val modified = (c.getLong(4).takeIf { it in 1L..4102444799L } ?: 0L) * 1000L
                emit(IngestMedia(IngestBytes.sha(uri.toByteArray(Charsets.UTF_8)).take(32), uri,
                    IngestBytes.name(original, c.getString(3).orEmpty(), backup),
                    IngestBytes.source(prefix + c.getString(2).orEmpty(), original), image, modified,
                    folderKey = if (!image && Build.VERSION.SDK_INT >= 29)
                        AlbumFolderKey.of(collection.pathSegments.firstOrNull(), c.getString(2)) else null,
                    estimatedBytes = if (c.isNull(5)) null else c.getLong(5).takeIf { it >= 0L }))
            }
        } ?: throw IngestSource("SCAN_FAILED")
    }
    fun stream(row: IngestMedia, trial: Boolean): InputStream = try {
        if (!trial && !scope().available) throw IngestSource("MEDIA_PERMISSION")
        if (!trial && row.image && !originals()) throw IngestSource("ORIGINAL_PERMISSION")
        if (!trial) verifyFolder(row)
        val uri = Uri.parse(row.uri)
        if (trial && (!row.image || uri.scheme != "content")) throw IngestSource("MEDIA_PERMISSION")
        context.contentResolver.openInputStream(if (!trial && Build.VERSION.SDK_INT >= 29 && row.image)
            MediaStore.setRequireOriginal(uri) else uri) ?: throw IngestSource("SOURCE_GONE")
    } catch (e: IngestSource) { throw e }
    catch (_: SecurityException) { throw IngestSource("MEDIA_PERMISSION") }
    catch (_: FileNotFoundException) { throw IngestSource("SOURCE_GONE") }
    catch (_: IOException) { throw IngestSource("READ_FAILED") }
    catch (_: UnsupportedOperationException) { throw IngestSource("READ_FAILED") }
}
