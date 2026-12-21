package com.z2846852.mysoul

import android.content.SharedPreferences
import org.json.JSONObject
import java.security.MessageDigest

internal object ResearchRecords {
    enum class State(val label:String,val lit:Boolean){
        UNEXPLORED("尚未探索",false), WANT("想要尝试",false), EXPERIENCED("已体验 · 价值未评估",true),
        CONTINUE("已体验 · 值得继续",true), STOP("已体验 · 无需继续",true),
        FAILED("实验失败",true), REJECT("明确不感兴趣",false), UNKNOWN("暂时无法判断",false)
    }
    enum class Scope(val label:String){ RESEARCH("长期研究"), MISC("杂项"), DELETED("已删除") }
    data class Key(val id:Int,val title:String,val category:String){
        val stable:String get()=MessageDigest.getInstance("SHA-256").digest(
            org.json.JSONArray(listOf(id,title,category)).toString().toByteArray(Charsets.UTF_8)
        ).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    data class Policy(val state:State?=null,val scope:Scope=Scope.RESEARCH,val note:String?=null)
    data class Row(val key:Key,val policy:Policy,val state:State,val note:String,val experiments:List<ExperimentRecord>){
        val meaningful get()=state!=State.UNEXPLORED||note.isNotBlank()||experiments.isNotEmpty()
    }
    private const val PREF="research_records_v1"
    fun policies(prefs:SharedPreferences):Map<Key,Policy>{
        val raw=JSONObject(prefs.getString(PREF,"{}")?:"{}")
        return raw.keys().asSequence().associate{hash->
            val j=raw.getJSONObject(hash)
            val key=Key(j.getInt("id"),j.getString("title"),j.getString("category"))
            require(hash==key.stable)
            key to Policy(j.optString("state").takeIf{it.isNotBlank()}?.let(State::valueOf),
                Scope.valueOf(j.getString("scope")),if(j.has("note"))j.getString("note") else null)
        }
    }
    fun save(prefs:SharedPreferences,changes:Map<Key,Policy>){
        val all=policies(prefs)+changes
        val raw=JSONObject()
        all.forEach{(key,p)->raw.put(key.stable,JSONObject().put("id",key.id).put("title",key.title)
            .put("category",key.category).put("scope",p.scope.name).apply{
                p.state?.let{put("state",it.name)};p.note?.let{put("note",it)}
            })}
        check(prefs.edit().putString(PREF,raw.toString()).commit()){"研究记录保存失败"}
    }
    fun rows(catalog:List<WelfareCatalog.Option>,selected:Set<Int>,notes:Map<Int,String>,
             policies:Map<Key,Policy>,experiments:List<ExperimentRecord>):List<Row>{
        val current=catalog.associateBy{Key(it.id,it.title,it.category)}
        val groups=experiments.groupBy{Key(it.starId,it.title,it.category)}
        return (current.keys+policies.keys+groups.keys).distinct().map{key->
            val p=policies[key]?:Policy()
            val actual=current[key]
            val state=p.state?:if(actual!=null&&key.id in selected)State.EXPERIENCED else State.UNEXPLORED
            val note=p.note?:if(actual!=null)notes[key.id].orEmpty() else ""
            Row(key,p,state,note,groups[key].orEmpty())
        }.sortedWith(compareBy<Row>{it.key.category}.thenBy{it.key.id}.thenBy{it.key.title})
    }
    private fun inline(value:String)=value.trim().replace(Regex("[\\r\\n]+")," ").replace("<","&lt;").replace(">","&gt;")
    fun markdown(rows:List<Row>,scope:Scope):String{
        require(scope!=Scope.DELETED)
        val valid=rows.filter{it.policy.scope==scope&&it.meaningful}
        return buildString{
            append("# ").append(scope.label).append("\n\n")
            append("仅记录用户表达的状态与观察；未探索不代表不感兴趣，失败不代表无价值。\n\n")
            for(r in valid){
                append("## ").append(inline(r.key.title)).append("\n")
                append("- 分类：").append(inline(r.key.category)).append("\n")
                append("- 状态：").append(r.state.label).append("\n")
                if(r.note.isNotBlank())append("- 用户备注：").append(inline(r.note)).append("\n")
                val observations=r.experiments.distinct().takeLast(5)
                for(e in observations){
                    append("- 实验：").append(inline(e.summary())).append("\n")
                    listOf("假设" to e.hypothesis,"成本" to e.cost,"实际结果" to e.outcome,"反馈" to e.feedback,
                        "下一步" to e.next,"关联认知" to e.cognition).forEach{(label,value)->
                        if(value.isNotBlank())append("  - ").append(label).append("：").append(inline(value)).append("\n")
                    }
                }
                if(r.experiments.distinct().size>5)append("- 更早实验见原始归档（未计入本摘要）。\n")
                append("\n")
            }
        }
    }
}
