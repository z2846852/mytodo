package com.z2846852.mysoul

import org.json.JSONObject

/** An observation is independent of a star's current selection. Keep the original definition. */
internal data class ExperimentRecord(
    val starId:Int,val title:String,val category:String,val phase:String,
    val hypothesis:String,val cost:String,val outcome:String,val feedback:String,val next:String,
    val cognition:String
){
    fun valid():Boolean = starId>0 && title.isNotBlank() && category.isNotBlank() &&
        phase in phases && (if(phase=="PLAN") hypothesis.isNotBlank() else outcome.isNotBlank()) &&
        listOf(title,category,hypothesis,cost,outcome,feedback,next,cognition).all{it.length<=1500}
    fun sameStar(id:Int,name:String,group:String)=starId==id&&title==name&&category==group
    fun payload():JSONObject {
        require(valid())
        return JSONObject().put("star_id",starId).put("topic",title).put("category",category)
            .put("phase",phase).put("hypothesis",hypothesis).put("cost",cost).put("outcome",outcome)
            .put("feedback",feedback).put("next",next).put("cognition",cognition)
    }
    fun summary():String=phaseLabel(phase)+" · "+(if(phase=="PLAN") hypothesis else outcome)
    fun detail():String=listOf("分类" to category,"阶段" to phaseLabel(phase),"假设" to hypothesis,
        "时间 / 金钱成本" to cost,"实际结果" to outcome,"外部反馈 / 证据" to feedback,
        "下一步" to next,"关联认知 / 问卷题号" to cognition).joinToString("\n\n"){(k,v)->"$k："+v.ifBlank{"未记录"}}
    companion object{
        val phases=listOf("PLAN","SUCCESS","FAILURE","INCONCLUSIVE")
        fun phaseLabel(phase:String)=when(phase){"PLAN"->"待验证";"SUCCESS"->"支持假设";"FAILURE"->"不支持假设";else->"尚无结论"}
        fun parse(p:JSONObject)=ExperimentRecord(p.getInt("star_id"),p.getString("topic"),p.getString("category"),
            p.getString("phase"),p.optString("hypothesis"),p.optString("cost"),p.optString("outcome"),
            p.optString("feedback"),p.optString("next"),p.optString("cognition")).also{require(it.valid())}
    }
}
