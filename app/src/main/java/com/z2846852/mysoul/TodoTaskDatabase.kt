package com.z2846852.mysoul

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

internal data class TodoCounts(val open:Int,val history:Int,val pending:Int)

/** Tasks and immutable result snapshots are independent rows. Result creation and the state change commit together. */
internal class TodoTaskStore(context:Context) {
    companion object {
        const val PAGE = 40
        private var helper:Helper? = null
        @Synchronized private fun helper(c:Context):Helper = helper ?: Helper(c.applicationContext).also { helper=it }
        private fun appendTask(db:SQLiteDatabase,t:TodoTask) {
            db.insertOrThrow("tasks",null,values(t).apply { put("id",t.id) })
        }
        private fun values(t:TodoTask)=ContentValues().apply {
            put("status",t.status.name);put("changed",t.updatedAt ?: 0L);put("payload",TodoTaskList.json(t).toString())
        }
        private fun appendEvent(db:SQLiteDatabase,e:TodoResult) {
            db.insertOrThrow("events",null,ContentValues().apply {
                put("eid",e.id);put("task_id",e.task.id);put("payload",TodoTaskList.json(e.task).toString());put("sent",0)
            })
        }
    }
    private class Helper(val ctx:Context):SQLiteOpenHelper(ctx,"todo-actions.db",null,1) {
        override fun onCreate(db:SQLiteDatabase) {
            db.execSQL("CREATE TABLE tasks(seq INTEGER PRIMARY KEY AUTOINCREMENT,id TEXT NOT NULL UNIQUE,status TEXT NOT NULL,changed INTEGER NOT NULL,payload TEXT NOT NULL)")
            db.execSQL("CREATE INDEX task_status_order ON tasks(status,changed DESC,seq DESC)")
            db.execSQL("CREATE TABLE events(seq INTEGER PRIMARY KEY AUTOINCREMENT,eid TEXT NOT NULL UNIQUE,task_id TEXT NOT NULL,payload TEXT NOT NULL,sent INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX outbox_order ON events(sent,seq)")
            db.execSQL("CREATE INDEX outbox_task ON events(task_id,sent)")
            // SQLiteOpenHelper creates the tables, migrates and stamps the version in ONE transaction.
            // Keep the pre-upgrade preference intact as a recovery snapshot. Never use it after successful migration.
            val raw=ctx.getSharedPreferences("soul",Context.MODE_PRIVATE).getString("todo_local_tasks_v1",null) ?: return
            val old=TodoTaskList.read(raw)
            old.tasks.asReversed().forEach { appendTask(db,it) }
            old.pending.forEach { appendEvent(db,it) }
        }
        override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int) { error("Unsupported action database upgrade: "+old+" -> "+new) }
    }
    private val helper=helper(context)
    private val db get()=helper.writableDatabase
    private fun <T> transaction(block:(SQLiteDatabase)->T):T {
        val d=db;d.beginTransaction()
        try {val result=block(d);d.setTransactionSuccessful();return result}finally{d.endTransaction()}
    }
    private fun count(sql:String,args:Array<String>?=null)=db.rawQuery(sql,args).use { it.moveToFirst();it.getInt(0) }
    fun counts()=db.rawQuery("SELECT (SELECT COUNT(*) FROM tasks WHERE status='OPEN'),(SELECT COUNT(*) FROM tasks WHERE status!='OPEN'),(SELECT COUNT(*) FROM events WHERE sent=0)",null).use {
        it.moveToFirst();TodoCounts(it.getInt(0),it.getInt(1),it.getInt(2))
    }
    private fun find(d:SQLiteDatabase,id:String):TodoTask? =
        d.rawQuery("SELECT payload FROM tasks WHERE id=?",arrayOf(id)).use { if(it.moveToFirst()) TodoTaskList.task(JSONObject(it.getString(0))) else null }
    fun find(id:String)=find(db,id)
    fun historyCount(filter:TodoStatus?)=if(filter==null) count("SELECT COUNT(*) FROM tasks WHERE status!='OPEN'") else count("SELECT COUNT(*) FROM tasks WHERE status=?",arrayOf(filter.name))
    // One indexed existence check per visible row; never scan all pending events to display a page.
    fun page(open:Boolean,filter:TodoStatus?,start:Int):List<Pair<TodoTask,Boolean>> {
        require(start>=0 && (filter==null || filter!=TodoStatus.OPEN))
        val where=if(open) "status='OPEN'" else if(filter==null) "status!='OPEN'" else "status=?"
        val args=if(!open && filter!=null) arrayOf(filter.name) else null
        val order=if(open) "seq DESC" else "changed DESC,seq DESC"
        return db.rawQuery("SELECT payload,EXISTS(SELECT 1 FROM events WHERE events.task_id=tasks.id AND sent=0) FROM tasks WHERE "+where+" ORDER BY "+order+" LIMIT "+PAGE+" OFFSET "+start,args).use { c ->
            buildList { while(c.moveToNext()) add(TodoTaskList.task(JSONObject(c.getString(0))) to (c.getInt(1)!=0)) }
        }
    }
    fun pending(limit:Int):List<TodoResult> {
        require(limit in 1..100)
        return db.rawQuery("SELECT eid,payload FROM events WHERE sent=0 ORDER BY seq LIMIT "+limit,null).use { c->
            buildList { while(c.moveToNext()) add(TodoResult(c.getString(0),TodoTaskList.task(JSONObject(c.getString(1))))) }
        }
    }
    fun capture(title:String)=transaction { d -> appendTask(d,TodoTaskList.capture(TodoState(),title,System.currentTimeMillis()).tasks.single()) }
    private fun createSource(id:String,create:()->TodoTask)=transaction { d ->
        find(d,id) ?: create().also{appendTask(d,it)}
    }
    fun captureLinked(source:String,title:String,kind:String)=createSource(ActionBridge.taskId(source,kind)){
        TodoTaskList.captureLinked(TodoState(),source,title,System.currentTimeMillis(),kind).tasks.single()
    }
    fun captureCocoon(card:String,title:String)=createSource(TodoTaskList.cocoonId(card)){
        TodoTaskList.captureCocoon(TodoState(),card,title,System.currentTimeMillis()).tasks.single()
    }
    fun update(id:String,title:String,note:String,status:TodoStatus,expected:TodoTask?=null)=transaction { d ->
        val previous=requireNotNull(find(d,id))
        check(expected==null || expected==previous) { "行动已被修改" }
        val result=TodoTaskList.update(TodoState(listOf(previous)),id,title,note,status,System.currentTimeMillis())
        val next=result.tasks.single()
        if(next!=previous) {
            check(d.update("tasks",values(next),"id=?",arrayOf(id))==1)
            result.pending.forEach{appendEvent(d,it)}
        }
    }
    fun acknowledge(id:String) {db.update("events",ContentValues().apply{put("sent",1)},"eid=? AND sent=0",arrayOf(id))}
    fun removeOpen(id:String) {check(db.delete("tasks","id=? AND status='OPEN'",arrayOf(id))==1)}
}
