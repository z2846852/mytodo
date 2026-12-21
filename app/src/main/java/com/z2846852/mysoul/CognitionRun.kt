package com.z2846852.mysoul

import org.json.JSONObject

internal data class CognitionItem(val id:String,val category:String,val question:String,val answer:String,val certainty:String,val evidence:List<String>,val change:String)
internal data class CognitionRun(val questionnaireVersion:Int,val answerVersion:Int,val runId:String,val date:String,val coverage:String,val items:List<CognitionItem>){
    companion object {
        const val REPO=DIARY_REPO
        const val PATH="data/cognition/current.json"

        fun privateBranch(info:JSONObject):String {
            require(info.optString("full_name").equals(REPO,true) &&
                info.optBoolean("private") && info.optString("visibility","private")=="private"){
                "仅允许从指定的私有 mydiary 读取认知问卷"
            }
            return info.optString("default_branch").also{require(it.isNotBlank()){"认知仓库无默认分支"}}
        }
        fun parse(raw:String):CognitionRun {
            require(raw.toByteArray(Charsets.UTF_8).size<=512_000){"问卷过大"}
            val j=JSONObject(raw)
            require(j.getInt("schema_version")==1)
            val q=j.getInt("questionnaire_version");val a=j.getInt("answer_version")
            require(q>0&&a>0)
            val entries=j.getJSONArray("items")
            require(entries.length() in 2..200)
            val items=(0 until entries.length()).map { i ->
                val x=entries.getJSONObject(i)
                val id=x.getString("id");require(id=="META"||id.matches(Regex("Q[0-9]{3,6}")))
                val certainty=x.getString("certainty");require(certainty in setOf("FACT","INFERENCE","UNKNOWN"))
                val change=x.getString("change");require(change in setOf("INITIAL","CHANGED","UNCHANGED","EVIDENCE"))
                val ev=x.getJSONArray("evidence")
                val evidence=(0 until ev.length()).map{ev.getString(it)};require(evidence.isNotEmpty()&&evidence.all{it.isNotBlank()})
                val category=x.getString("category");val question=x.getString("question");val answer=x.getString("answer")
                require(category.isNotBlank()&&question.isNotBlank()&&answer.isNotBlank())
                CognitionItem(id,category,question,answer,certainty,evidence,change)
            }
            require(items.map{it.id}.distinct().size==items.size&&items.count{it.id=="META"}==1)
            return CognitionRun(q,a,j.getString("run_id"),j.getString("date"),j.getString("coverage"),items)
        }
    }
    fun filtered(category:String,query:String,changesOnly:Boolean):List<CognitionItem> =
        items.filter{ (category.isBlank()||it.category==category)&&(!changesOnly||it.change in setOf("CHANGED","EVIDENCE","INITIAL"))&&
            (query.isBlank()||listOf(it.id,it.question,it.answer,it.category).any{s->s.contains(query,true)}) }
    fun count(certainty:String)=items.count{it.certainty==certainty}
}
