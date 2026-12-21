package com.z2846852.mysoul

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.UUID

/** Separate from the ordinary gallery journal. Only aliases refer to a local MediaStore item.
 * Byte-identical copies share one decision and one delivery state. */
internal class PhoneReviewDb(context: Context) : SQLiteOpenHelper(context,
    File(context.noBackupFilesDir, "phone-reviews.db").absolutePath, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE decisions(id TEXT PRIMARY KEY, size INTEGER NOT NULL,
            category TEXT NOT NULL, tags TEXT NOT NULL, version TEXT NOT NULL, pending INTEGER NOT NULL)""")
        db.execSQL("CREATE TABLE aliases(media_key TEXT PRIMARY KEY, id TEXT NOT NULL)")
        db.execSQL("CREATE INDEX content_aliases ON aliases(id)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unsupported review database")

    fun marks(): Map<String, PhoneMark> = readableDatabase.rawQuery(
        """SELECT a.media_key,d.id,d.size,d.category,d.tags,d.version,d.pending
           FROM aliases a JOIN decisions d ON d.id=a.id ORDER BY d.rowid""", null
    ).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val tags = cursor.getString(4).split(',').filter(String::isNotEmpty).toSet()
                require(PhoneReview.names.keys.containsAll(tags))
                val choice = ReviewChoice(ReviewGroup.parse(cursor.getString(3)), tags)
                put(cursor.getString(0), PhoneMark(PhonePhoto(cursor.getString(1), cursor.getLong(2)),
                    choice, cursor.getString(5), cursor.getInt(6) == 1))
            }
        }
    }

    private fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun save(selected: Map<String, PhonePhoto>, before: Map<String, PhoneMark>, change: ReviewBatchChange) {
        require(selected.isNotEmpty() && !change.empty)
        val batch = System.currentTimeMillis().toString() + "-" + UUID.randomUUID()
        transaction { db ->
            for (photo in selected.values.distinctBy { it.id }) {
                val previous = before[photo.id]
                val actual = db.rawQuery("SELECT version FROM decisions WHERE id=?", arrayOf(photo.id))
                    .use { if (it.moveToFirst()) it.getString(0) else null }
                check(actual == previous?.version) { "复核记录已变化" }
                val choice = change.applyTo(previous?.choice ?: ReviewChoice(null, emptySet()))
                require(choice.group != null && PhoneReview.names.keys.containsAll(choice.labels))
                require(photo.size in 1..PhoneReview.MAX_SIZE && photo.id.matches(Regex("[0-9a-f]{64}")))
                db.execSQL("INSERT OR REPLACE INTO decisions(id,size,category,tags,version,pending) VALUES(?,?,?,?,?,1)",
                    arrayOf(photo.id, photo.size, choice.group.key, choice.labels.sorted().joinToString(","),
                        batch))
            }
            for ((key, photo) in selected) {
                db.execSQL("INSERT OR REPLACE INTO aliases(media_key,id) VALUES(?,?)", arrayOf(key, photo.id))
            }
            db.execSQL("DELETE FROM decisions WHERE NOT EXISTS (SELECT 1 FROM aliases WHERE aliases.id=decisions.id)")
        }
    }

    /** An old transfer receipt must not mark a later edit as delivered. */
    fun received(rows: List<PhoneMark>) = transaction { db ->
        rows.forEach { row ->
            db.execSQL("UPDATE decisions SET pending=0 WHERE id=? AND version=?", arrayOf(row.photo.id, row.version))
        }
    }

    // Withdraw a local decision only. The desktop keeps any already-received copy.
    fun withdraw(rows: List<PhoneMark>) = transaction { db ->
        rows.forEach { row ->
            val deleted = db.delete("decisions", "id=? AND version=?", arrayOf(row.photo.id, row.version))
            check(deleted == 1)
            db.delete("aliases", "id=?", arrayOf(row.photo.id))
        }
    }
}
