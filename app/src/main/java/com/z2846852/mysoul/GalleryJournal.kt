package com.z2846852.mysoul

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Private local outbox. No network, file deletion or GitHub sync in this stage. */
internal class GalleryJournal(context:Context):SQLiteOpenHelper(context,"gallery-journal.db",null,1) {
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE marks(media_key TEXT PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE batches(seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE NOT NULL, action TEXT NOT NULL, created INTEGER NOT NULL, undo_of TEXT UNIQUE)")
        db.execSQL("CREATE TABLE changes(batch_id TEXT NOT NULL, media_key TEXT NOT NULL, before_json TEXT NOT NULL, after_json TEXT NOT NULL, PRIMARY KEY(batch_id,media_key))")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){error("No gallery migration available")}
    private fun encode(m:GalleryMark)=JSONObject().put("state",m.state.name).put("favorite",m.favorite).put("hidden",m.hidden).put("tags",JSONArray(m.tags.sorted())).toString()
    private fun decode(s:String):GalleryMark{
        val j=JSONObject(s);val a=j.getJSONArray("tags")
        return GalleryMark(GalleryState.valueOf(j.getString("state")),j.getBoolean("favorite"),j.getBoolean("hidden"),(0 until a.length()).map{a.getString(it)}.toSet())
    }
    private fun get(db:SQLiteDatabase,key:String)=db.rawQuery("SELECT payload FROM marks WHERE media_key=?",arrayOf(key)).use{if(it.moveToFirst())decode(it.getString(0))else GalleryMark()}
    private fun put(db:SQLiteDatabase,key:String,mark:GalleryMark){
        db.insertWithOnConflict("marks",null,ContentValues().apply{put("media_key",key);put("payload",encode(mark))},SQLiteDatabase.CONFLICT_REPLACE).also{check(it!=-1L)}
    }
    fun marks():Map<String,GalleryMark> = readableDatabase.rawQuery("SELECT media_key,payload FROM marks",null).use{c->
        buildMap{while(c.moveToNext())put(c.getString(0),decode(c.getString(1)))}
    }
    private fun newBatch(db:SQLiteDatabase,id:String,action:String,undoOf:String?=null){
        db.insertOrThrow("batches",null,ContentValues().apply{put("id",id);put("action",action);put("created",System.currentTimeMillis());if(undoOf!=null)put("undo_of",undoOf)})
    }
    private fun change(db:SQLiteDatabase,id:String,key:String,before:GalleryMark,after:GalleryMark){
        db.insertOrThrow("changes",null,ContentValues().apply{put("batch_id",id);put("media_key",key);put("before_json",encode(before));put("after_json",encode(after))})
        put(db,key,after)
    }
    fun apply(keys:Collection<String>,action:String,value:String=""):Int{
        val db=writableDatabase;db.beginTransaction()
        try{
            val rows=keys.distinct().mapNotNull{key->val before=get(db,key);val after=GalleryActions.apply(before,action,value);if(before==after)null else Triple(key,before,after)}
            if(rows.isNotEmpty()){
                val id=UUID.randomUUID().toString();newBatch(db,id,action)
                rows.forEach{(key,before,after)->change(db,id,key,before,after)}
            }
            db.setTransactionSuccessful();return rows.size
        }finally{db.endTransaction()}
    }
    /** Undo the last still-live user batch. Inverse is itself journaled.
     * Refuse if current state no longer matches recorded after-state. */
    class UndoConflict:IllegalStateException("整理记录已变化，不能安全撤销")
    fun undo(validate:(List<String>)->Unit):Int{
        val db=writableDatabase;db.beginTransaction()
        try{
            val target=db.rawQuery("SELECT id FROM batches b WHERE undo_of IS NULL AND NOT EXISTS (SELECT 1 FROM batches u WHERE u.undo_of=b.id) ORDER BY seq DESC LIMIT 1",null).use{if(it.moveToFirst())it.getString(0)else null}
            if(target==null){db.setTransactionSuccessful();return 0}
            val rows=db.rawQuery("SELECT media_key,before_json,after_json FROM changes WHERE batch_id=?",arrayOf(target)).use{c->
                buildList{while(c.moveToNext())add(Triple(c.getString(0),decode(c.getString(1)),decode(c.getString(2))))}
            }
            if(rows.any{get(db,it.first)!=it.third})throw UndoConflict()
            validate(rows.map{it.first})
            val id=UUID.randomUUID().toString();newBatch(db,id,"undo",target)
            rows.forEach{(key,before,after)->change(db,id,key,after,before)}
            db.setTransactionSuccessful();return rows.size
        }finally{db.endTransaction()}
    }
    data class History(val action:String,val time:Long,val count:Int,val state:String,val unavailable:Int)
    fun history(currentKeys:Set<String>):List<History> {
        val db=readableDatabase
        return db.rawQuery("""SELECT b.id,b.action,b.created,b.undo_of,
            EXISTS(SELECT 1 FROM batches u WHERE u.undo_of=b.id)
            FROM batches b ORDER BY b.seq DESC LIMIT 100""",null).use{c->
            buildList{
                while(c.moveToNext()){
                    val keys=db.rawQuery("SELECT media_key FROM changes WHERE batch_id=?",arrayOf(c.getString(0))).use{rows->
                        buildList{while(rows.moveToNext())add(rows.getString(0))}
                    }
                    val state=when{
                        !c.isNull(3)->"撤销记录"
                        c.getInt(4)!=0->"已撤销"
                        else->"本机整理"
                    }
                    add(History(c.getString(1),c.getLong(2),keys.size,state,keys.count{it !in currentKeys}))
                }
            }
        }
    }
}
