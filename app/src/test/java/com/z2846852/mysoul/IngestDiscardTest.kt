package com.z2846852.mysoul

import android.database.sqlite.SQLiteException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Calls the production transaction and snapshot on native SQLite in an isolated test sandbox. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class IngestDiscardTest {
    @Test fun discardIsTrialOnlyAndAtomicEvenWhenItemDeletionFails() {
        val store = IngestStore.open(RuntimeEnvironment.getApplication())
        val db = store.writableDatabase
        fun addBatch(id: String, scope: String, status: String, offset: Long) {
            db.execSQL("INSERT INTO batch(id,peer,scope,scanned,state) VALUES(?,?,?,1,?)",
                arrayOf(id,"fixture-peer",scope,status))
            db.execSQL("INSERT INTO item(id,batch,uri,name,source,image,modified,state,reason,offset) VALUES(?,?,'content://qa/fixture','fixture.png','fixture',1,0,'pending','',?)",
                arrayOf(id+"-item",id,offset))
        }
        fun offsets(id: String) = db.rawQuery("SELECT offset FROM item WHERE batch=? ORDER BY id", arrayOf(id)).use {
            buildList { while(it.moveToNext()) add(it.getLong(0)) }
        }
        addBatch("full", "3", "paused", 16983L)
        addBatch("trial", AlbumTrial.SCOPE, "finished", 0L)
        val full = requireNotNull(store.snapshot("full"))
        val trial = requireNotNull(store.snapshot("trial"))
        assertThrows(IllegalStateException::class.java) { store.discardTrial("full") }
        assertEquals(full,store.snapshot("full"))
        assertEquals(listOf(16983L),offsets("full"))
        // Failure in the second write must roll back the first; never leave orphaned item rows.
        db.execSQL("CREATE TRIGGER qa_abort BEFORE DELETE ON item BEGIN SELECT RAISE(ABORT,'synthetic abort'); END")
        assertThrows(SQLiteException::class.java) { store.discardTrial("trial") }
        assertEquals(trial,store.snapshot("trial"))
        assertEquals(listOf(0L),offsets("trial"))
        db.execSQL("DROP TRIGGER qa_abort")
        store.discardTrial("trial")
        assertNull(store.snapshot("trial"))
        assertTrue(offsets("trial").isEmpty())
        assertEquals(full,store.snapshot("full"))
        assertEquals(listOf(16983L),offsets("full"))
    }
}
