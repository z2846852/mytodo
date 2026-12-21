package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Raw feedback, not automatically a DR or AR. Preserve unknown fields. */
internal object FeedbackInbox {
    const val PATH="data/requirements/inbox.json"
    val empty get()=JSONObject().put("schema_version",1).put("items",JSONArray()).toString(2)+"\n"
    fun document(text:String):JSONObject=JSONObject(text).also{root->
        require(root.getInt("schema_version")==1){"反馈文件版本不支持"}
        val seen=hashSetOf<String>()
        val a=root.getJSONArray("items")
        for(i in 0 until a.length()){
            val row=a.getJSONObject(i)
            val id=row.getString("id")
            require(id.matches(Regex("FB-[0-9a-fA-F-]{36}"))&&seen.add(id)){"反馈 ID 无效或重复"}
            require(row.getString("text").isNotBlank()&&row.getString("status").isNotBlank()){"反馈内容或状态无效"}
        }
    }
    fun rows(text:String):List<JSONObject>{
        val a=document(text).getJSONArray("items")
        return (0 until a.length()).map{a.getJSONObject(it)}
    }
    private fun serialize(root:JSONObject,rows:List<JSONObject>):String{
        val a=JSONArray();rows.forEach{a.put(it)}
        return root.put("items",a).toString(2)+"\n"
    }
    fun add(text:String,raw:String):String{
        val value=raw.trim();require(value.isNotEmpty()&&value.length<=60000){"反馈不能为空或超过 60000 字符"}
        val row=JSONObject().put("id","FB-"+UUID.randomUUID()).put("text",value).put("status","NEW")
        return serialize(document(text),rows(text)+row)
    }
    fun edit(text:String,id:String,raw:String):String{
        val value=raw.trim();require(value.isNotEmpty()&&value.length<=60000)
        val rows=rows(text);require(rows.any{it.getString("id")==id})
        return serialize(document(text),rows.map{if(it.getString("id")==id)it.put("text",value) else it})
    }
    fun delete(text:String,id:String):String{
        val rows=rows(text);require(rows.any{it.getString("id")==id})
        return serialize(document(text),rows.filterNot{it.getString("id")==id})
    }
    fun diff(before:String,after:String):List<String>{
        val a=rows(before).associateBy{it.getString("id")};val b=rows(after).associateBy{it.getString("id")}
        return (a.keys+b.keys).mapNotNull{id->
            val old=a[id];val next=b[id]
            when{
                old==null->"+ "+next!!.getString("text")
                next==null->"- "+old.getString("text")
                old.toString()==next.toString()->null
                else->"~ "+old.getString("text")+"\n→ "+next.getString("text")+
                    if(old.getString("status")!=next.getString("status"))"\n状态："+old.getString("status")+" → "+next.getString("status") else ""
            }
        }
    }
    /** Three-way merge by stable ID; concurrent edits to the same entry are explicit conflicts. */
    fun merge(base:String,local:String,remote:String):String{
        val a=rows(base).associateBy{it.getString("id")};val b=rows(local).associateBy{it.getString("id")};val c=rows(remote).associateBy{it.getString("id")}
        val result=(c.keys+b.keys+a.keys).mapNotNull{id->
            val old=a[id];val l=b[id];val r=c[id]
            when{
                l?.toString()==old?.toString()->r
                r?.toString()==old?.toString()||l?.toString()==r?.toString()->l
                else->error("反馈冲突："+id+"；本地草稿保留")
            }
        }
        return serialize(document(remote),result)
    }
}
