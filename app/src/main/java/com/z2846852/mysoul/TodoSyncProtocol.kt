package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

/** Private current-state protocol, distinct from immutable action-results. A null task is a durable deletion. */
internal data class TodoSyncRecord(val task:TodoTask?, val day:String? = null)
internal data class TodoSyncSnapshot(val local:Map<String,TodoSyncRecord>,val base:Map<String,TodoSyncRecord>)
internal data class TodoSyncConflict(val id:String,val local:TodoSyncRecord?,val cloud:TodoSyncRecord,val base:TodoSyncRecord?)
internal data class TodoSyncMerge(val records:Map<String,TodoSyncRecord>,val conflicts:List<TodoSyncConflict>)

internal object TodoSyncProtocol {
    const val PATH="data/mytodo/tasks/v1/state.json"
    const val OPT_IN="todo_task_sync_opt_in_v1"
    const val MAX_BYTES=900_000
    const val MAX_RECORDS=5000
    val deleted=TodoSyncRecord(null)
    fun validate(id:String,r:TodoSyncRecord) {
        require(ArchivePath.validId(id))
        if(r.task==null){require(r.day==null);return}
        require(r.task.id==id)
        TodoTaskList.write(TodoState(listOf(r.task)))
        require(r.day==null || (r.task.status==TodoStatus.OPEN && ActionPlan.day(r.day).toString()==r.day))
    }
    fun row(id:String,r:TodoSyncRecord):JSONObject {
        validate(id,r)
        return JSONObject().put("id",id).apply {
            if(r.task==null)put("deleted",true)
            else {put("task",TodoTaskList.json(r.task));put("plan_day",r.day?:JSONObject.NULL)}
        }
    }
    fun parseRow(o:JSONObject):Pair<String,TodoSyncRecord>{
        val id=o.getString("id")
        val r=if(o.optBoolean("deleted",false)){
            require(o.keys().asSequence().toSet()==setOf("id","deleted") && o.get("deleted")==true)
            deleted
        }else {
            require(o.keys().asSequence().toSet()==setOf("id","task","plan_day"))
            val task=o.getJSONObject("task")
            val required=setOf("id","title","status","note","createdAt","updatedAt","resolvedAt")
            val keys=task.keys().asSequence().toSet()
            require(keys.containsAll(required) && (keys-required).all{it in setOf("thinkSource","sourceKind","cocoonSource")})
            TodoSyncRecord(TodoTaskList.task(task), if(o.isNull("plan_day"))null else o.getString("plan_day"))
        }
        validate(id,r)
        return id to r
    }
    fun read(raw:String):Map<String,TodoSyncRecord>{
        require(raw.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)
        val j=JSONObject(raw)
        require(j.getInt("schema")==1 && j.getString("type")=="mytodo_task_state" && j.get("include_in_diary_analysis")==false)
        require(j.keys().asSequence().toSet()==setOf("schema","type","include_in_diary_analysis","records"))
        val array=j.getJSONArray("records")
        require(array.length()<=MAX_RECORDS)
        return linkedMapOf<String,TodoSyncRecord>().apply{
            repeat(array.length()){i->val (id,r)=parseRow(array.getJSONObject(i));require(put(id,r)==null)}
        }
    }
    fun write(records:Map<String,TodoSyncRecord>):String{
        require(records.size<=MAX_RECORDS)
        val array=JSONArray()
        records.toSortedMap().forEach{(id,r)->array.put(row(id,r))}
        return JSONObject().put("schema",1).put("type","mytodo_task_state")
            .put("include_in_diary_analysis",false).put("records",array).toString()
            .also{require(it.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)}
    }
    /** Absence on this device is a deletion only for a previously acknowledged ID. */
    fun local(s:TodoSyncSnapshot,id:String):TodoSyncRecord?=s.local[id] ?: if(s.base.containsKey(id))deleted else null

    fun merge(s:TodoSyncSnapshot,cloud:Map<String,TodoSyncRecord>):TodoSyncMerge{
        // The remote document must retain all previously seen IDs, including tombstones.
        require(cloud.keys.containsAll(s.base.keys)){"云端清单不完整，未同步"}
        val merged=linkedMapOf<String,TodoSyncRecord>()
        val conflicts=mutableListOf<TodoSyncConflict>()
        for(id in (s.local.keys+s.base.keys+cloud.keys).sorted()){
            val b=s.base[id];val l=local(s,id);val r=cloud[id]
            val result=when{
                l==r->l
                l==b->r
                r==b->l
                else->{conflicts.add(TodoSyncConflict(id,l,requireNotNull(r),b));null}
            }
            if(result!=null)merged[id]=result
        }
        return TodoSyncMerge(merged,conflicts)
    }
}
