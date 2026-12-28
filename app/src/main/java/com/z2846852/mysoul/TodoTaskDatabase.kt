package com.z2846852.mysoul

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

internal data class PlannedAction(val task:TodoTask, val day:String?, val pending:Boolean)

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
            put("title_text",t.title);put("note_text",t.note);put("status",t.status.name);put("changed",t.updatedAt ?: 0L);put("payload",TodoTaskList.json(t).toString())
        }
        private fun appendEvent(db:SQLiteDatabase,e:TodoResult) {
            db.insertOrThrow("events",null,ContentValues().apply {
                put("eid",e.id);put("task_id",e.task.id);put("payload",TodoTaskList.json(e.task).toString());put("sent",0)
            })
        }
    }
    private class Helper(val ctx:Context):SQLiteOpenHelper(ctx,"todo-actions.db",null,3) {
        override fun onCreate(db:SQLiteDatabase) {
            db.execSQL("CREATE TABLE tasks(seq INTEGER PRIMARY KEY AUTOINCREMENT,id TEXT NOT NULL UNIQUE,status TEXT NOT NULL,changed INTEGER NOT NULL,payload TEXT NOT NULL,title_text TEXT NOT NULL DEFAULT '',note_text TEXT NOT NULL DEFAULT '',plan_day TEXT)")
            db.execSQL("CREATE INDEX task_plan ON tasks(status,plan_day,seq)")
            db.execSQL("CREATE INDEX task_status_order ON tasks(status,changed DESC,seq DESC)")
            db.execSQL("CREATE TABLE events(seq INTEGER PRIMARY KEY AUTOINCREMENT,eid TEXT NOT NULL UNIQUE,task_id TEXT NOT NULL,payload TEXT NOT NULL,sent INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX outbox_order ON events(sent,seq)")
            db.execSQL("CREATE INDEX outbox_task ON events(task_id,sent)")
            createSyncBase(db)
            // SQLiteOpenHelper creates the tables, migrates and stamps the version in ONE transaction.
            // Keep the pre-upgrade preference intact as a recovery snapshot. Never use it after successful migration.
            val raw=ctx.getSharedPreferences("soul",Context.MODE_PRIVATE).getString("todo_local_tasks_v1",null) ?: return
            val old=TodoTaskList.read(raw)
            old.tasks.asReversed().forEach { appendTask(db,it) }
            old.pending.forEach { appendEvent(db,it) }
        }
        override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int) {
            require(old in 1..2 && new == 3)
            if(old == 1){
            db.execSQL("ALTER TABLE tasks ADD COLUMN title_text TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE tasks ADD COLUMN note_text TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE tasks ADD COLUMN plan_day TEXT")
            db.execSQL("CREATE INDEX task_plan ON tasks(status,plan_day,seq)")
            // No JSON1 requirement (API 26). Read a finite batch before modifying the same table.
            var after = 0L
            while(true) {
                val batch = db.rawQuery("SELECT seq,payload FROM tasks WHERE seq>? ORDER BY seq LIMIT 128", arrayOf(after.toString())).use { c ->
                    buildList { while(c.moveToNext()) add(c.getLong(0) to JSONObject(c.getString(1))) }
                }
                if(batch.isEmpty()) break
                batch.forEach { (seq, obj) ->
                    db.update("tasks", ContentValues().apply { put("title_text",obj.getString("title"));put("note_text",obj.getString("note")) },"seq=?",arrayOf(seq.toString()))
                }
                after = batch.last().first
            }
            }
            createSyncBase(db)
        }
        private fun createSyncBase(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE task_sync_base(id TEXT PRIMARY KEY NOT NULL,payload TEXT NOT NULL)")
        }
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
    /** Link-only handoff. Never export unrelated tasks, results, notes, or titles; include orphaned source cards. */
    fun legacyGraphLinks():org.json.JSONArray = db.rawQuery(
        "SELECT id,payload FROM tasks WHERE instr(payload,?)>0 ORDER BY id",arrayOf("\"cocoonSource\"")
    ).use { cur -> org.json.JSONArray().apply {
        while(cur.moveToNext()){
            val id=cur.getString(0)
            val value=JSONObject(cur.getString(1))
            if(!value.isNull("cocoonSource")){
                val source=value.getString("cocoonSource")
                require(id==TodoTaskList.cocoonId(source))
                put(JSONObject().put("card_id",source).put("task_id",id))
            }
        }
    } }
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
    fun day(id:String):String?=db.rawQuery("SELECT plan_day FROM tasks WHERE id=?",arrayOf(id)).use{if(it.moveToFirst()) it.getString(0) else null}
    private fun putDay(d:SQLiteDatabase,id:String,day:String?) {
        val v=ContentValues().apply { if(day==null) putNull("plan_day") else put("plan_day",ActionPlan.day(day)!!.toString()) }
        check(d.update("tasks",v,"id=? AND status='OPEN'",arrayOf(id))==1)
    }
    fun matching(lane:PlanLane?,status:TodoStatus?,term:String,today:java.time.LocalDate):Int {
        val (where,args)=ActionPlan.where(lane,status,term,today)
        return count("SELECT COUNT(*) FROM tasks WHERE "+where,args)
    }
    fun plannedPage(lane:PlanLane?,status:TodoStatus?,term:String,today:java.time.LocalDate,start:Int):List<PlannedAction> {
        require(start>=0)
        val (where,args)=ActionPlan.where(lane,status,term,today)
        val order=when(lane) {
            null -> "changed DESC,seq DESC"
            PlanLane.TODAY -> "plan_day DESC,seq DESC"
            PlanLane.UPCOMING -> "plan_day ASC,seq DESC"
            else -> "seq DESC"
        }
        return db.rawQuery("SELECT payload,plan_day,EXISTS(SELECT 1 FROM events WHERE events.task_id=tasks.id AND sent=0) FROM tasks WHERE "+where+
            " ORDER BY "+order+" LIMIT "+PAGE+" OFFSET "+start,args).use { c -> buildList {
                while(c.moveToNext()) add(PlannedAction(TodoTaskList.task(JSONObject(c.getString(0))),c.getString(1),c.getInt(2)!=0))
            } }
    }
    fun revisionsCount(taskId:String):Int=count("SELECT count(*) FROM events WHERE task_id=?",arrayOf(taskId))
    fun revisions(taskId:String,start:Int):List<TodoTask> {
        require(start>=0)
        return db.rawQuery("SELECT payload FROM events WHERE task_id=? ORDER BY seq DESC LIMIT "+PAGE+" OFFSET "+start,arrayOf(taskId)).use { c ->
            buildList { while(c.moveToNext()) add(TodoTaskList.task(JSONObject(c.getString(0)))) }
        }
    }
    fun pending(limit:Int):List<TodoResult> {
        require(limit in 1..100)
        return db.rawQuery("SELECT eid,payload FROM events WHERE sent=0 ORDER BY seq LIMIT "+limit,null).use { c->
            buildList { while(c.moveToNext()) add(TodoResult(c.getString(0),TodoTaskList.task(JSONObject(c.getString(1))))) }
        }
    }
    fun capture(title:String,day:String?=null)=transaction { d ->
        val t=TodoTaskList.capture(TodoState(),title,System.currentTimeMillis()).tasks.single()
        appendTask(d,t);if(day!=null)putDay(d,t.id,day)
    }
    private fun findLinked(d:SQLiteDatabase,source:String,kind:String):TodoTask?=
        ActionBridge.linkedIds(source,kind).firstNotNullOfOrNull { find(d,it) }

    fun findLinked(source:String,kind:String)=findLinked(db,source,kind)
    fun captureLinked(source:String,title:String,kind:String)=transaction { d ->
        findLinked(d,source,kind) ?: TodoTaskList.captureLinked(TodoState(),source,title,System.currentTimeMillis(),kind).tasks.single().also{ appendTask(d,it) }
    }
    fun captureCocoon(card:String,title:String)=transaction { d ->
        val existing=find(d,TodoTaskList.cocoonId(card)) ?: if(card.matches(Regex("[A-Za-z0-9_-]{1,100}"))) findLinked(d,"horizon:"+card,"node") else null
        existing ?: TodoTaskList.captureCocoon(TodoState(),card,title,System.currentTimeMillis()).tasks.single().also{appendTask(d,it)}
    }
    fun update(id:String,title:String,note:String,status:TodoStatus,expected:TodoTask?=null)=transaction { d ->
        updateInside(d,id,title,note,status,expected)
    }
    fun edit(id:String,title:String,note:String,status:TodoStatus,expected:TodoTask,oldDay:String?,newDay:String?)=transaction { d ->
        check(day(id)==oldDay){"行动已被修改"}
        updateInside(d,id,title,note,status,expected)
        if(status==TodoStatus.OPEN && oldDay!=newDay)putDay(d,id,newDay)
        requireNotNull(find(d,id))
    }
    private fun updateInside(d:SQLiteDatabase,id:String,title:String,note:String,status:TodoStatus,expected:TodoTask?) {
        val previous=requireNotNull(find(d,id))
        check(expected==null || expected==previous) { "行动已被修改" }
        val result=TodoTaskList.update(TodoState(listOf(previous)),id,title,note,status,System.currentTimeMillis())
        val next=result.tasks.single()
        if(next!=previous) {
            check(d.update("tasks",values(next).apply { if(next.status!=TodoStatus.OPEN)putNull("plan_day") },"id=?",arrayOf(id))==1)
            result.pending.forEach{appendEvent(d,it)}
        }
    }
    /** Baseline and current state are read together, independent of result-snapshot queue. */
    private fun syncSnapshot(d:SQLiteDatabase):TodoSyncSnapshot{
        val live=d.rawQuery("SELECT id,payload,plan_day FROM tasks",null).use{c->
            buildMap{while(c.moveToNext()){
                val id=c.getString(0);val r=TodoSyncRecord(TodoTaskList.task(JSONObject(c.getString(1))),c.getString(2))
                TodoSyncProtocol.validate(id,r);put(id,r)
            }}
        }
        val base=d.rawQuery("SELECT id,payload FROM task_sync_base",null).use{c->
            buildMap{while(c.moveToNext()){
                val (id,r)=TodoSyncProtocol.parseRow(JSONObject(c.getString(1)));check(id==c.getString(0));put(id,r)
            }}
        }
        return TodoSyncSnapshot(live,base)
    }
    fun syncSnapshot():TodoSyncSnapshot=transaction(::syncSnapshot)
    private fun remember(d:SQLiteDatabase,id:String,r:TodoSyncRecord){
        d.insertWithOnConflict("task_sync_base",null,ContentValues().apply{
            put("id",id);put("payload",TodoSyncProtocol.row(id,r).toString())
        },SQLiteDatabase.CONFLICT_REPLACE).also{check(it!=-1L)}
    }
    private fun applyCloud(d:SQLiteDatabase,id:String,r:TodoSyncRecord){
        TodoSyncProtocol.validate(id,r)
        val t=r.task
        if(t==null){d.delete("tasks","id=?",arrayOf(id));return}
        if(find(d,id)==null)appendTask(d,t)
        val v=values(t).apply{if(r.day==null)putNull("plan_day")else put("plan_day",r.day)}
        check(d.update("tasks",v,"id=?",arrayOf(id))==1)
        // A state import must never fabricate an action-result event or erase existing events.
    }
    fun acceptSync(before:TodoSyncSnapshot,merged:Map<String,TodoSyncRecord>)=transaction{d->
        val current=syncSnapshot(d)
        check(current.base==before.base){"同步基线已变化"}
        for((id,r) in merged){
            val expected=TodoSyncProtocol.local(before,id)
            val actual=TodoSyncProtocol.local(current,id)
            when{
                actual==expected || actual==r->{
                    if(actual!=r)applyCloud(d,id,r)
                    remember(d,id,r)
                }
                // An editor saved during network I/O. A previously uploaded value can be
                // acknowledged; a simultaneous cloud edit must remain a conflict next time.
                r==expected->remember(d,id,r)
            }
        }
    }
    fun resolveSyncConflict(conflict:TodoSyncConflict,useCloud:Boolean)=transaction{d->
        val current=syncSnapshot(d)
        check(current.base[conflict.id]==conflict.base &&
            TodoSyncProtocol.local(current,conflict.id)==conflict.local){"行动已被修改"}
        if(useCloud)applyCloud(d,conflict.id,conflict.cloud)
        remember(d,conflict.id,conflict.cloud)
    }
    fun acknowledge(id:String) {db.update("events",ContentValues().apply{put("sent",1)},"eid=? AND sent=0",arrayOf(id))}
    fun removeOpen(id:String,expected:TodoTask?=null)=transaction {d->
        val current=requireNotNull(find(d,id))
        check(expected==null || expected==current){"行动已被修改"}
        check(d.delete("tasks","id=? AND status='OPEN'",arrayOf(id))==1)
    }
}
