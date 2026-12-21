package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

/** Versioned monthly snapshots. The three fixed question IDs are never recycled. */
internal object MonthlyReview {
    const val REPO = "z2846852/mydiary"
    const val ROOT = "data/cognition/monthly-review"
    private val fixed = listOf(
        "F1" to "能力增量：过去一个月，我本人真正增加了什么能力？有哪些可验证的证据？",
        "F2" to "现实收益：过去一个月开发的工具与投入的时间，实际带来了什么收益？",
        "F3" to "机会成本：如果不做这些事情，我的时间还有什么更有价值的用途？"
    )
    fun due(today: LocalDate, day: Int): YearMonth {
        require(day in 1..28)
        return YearMonth.from(today).minusMonths(if(today.dayOfMonth >= day) 1 else 2)
    }
    fun path(month: YearMonth, kind: String): String {
        require(kind in setOf("request","self","independent","comparison"))
        return ROOT + "/" + month + "/" + kind + ".json"
    }
    fun isPath(path: String): Boolean = runCatching {
        val p=path.removePrefix(ROOT+"/").split("/")
        p.size==2 && path==path(YearMonth.parse(p[0]),p[1].removeSuffix(".json"))
    }.getOrDefault(false)
    fun questions(previous: JSONObject? = null): JSONArray {
        val out=JSONArray()
        fixed.forEach{(id,q)->out.put(JSONObject().put("id",id).put("question",q))}
        val next=previous?.optJSONArray("next_questions")
        if(next!=null) for(i in 0 until minOf(3,next.length())){
            val q=next.optString(i).trim()
            if(q.isNotEmpty())out.put(JSONObject().put("id","D"+(i+1)).put("question",q))
        }
        return out
    }
    fun request(month:YearMonth, previous:JSONObject? = null)=JSONObject()
        .put("schema_version",1).put("month",month.toString()).put("questions",questions(previous))
    fun state(request:JSONObject)=JSONObject().put("request",request).put("answers",JSONObject())
    fun ids(request:JSONObject):List<String>{
        val q=request.getJSONArray("questions")
        return (0 until q.length()).map{q.getJSONObject(it).getString("id")}
    }
    fun allAnswered(request:JSONObject, answers:JSONObject)=ids(request).all{answers.optString(it).isNotBlank()}
    fun self(request:JSONObject,answers:JSONObject):JSONObject{
        require(allAnswered(request,answers)){"请回答全部问题"}
        val filtered=JSONObject()
        ids(request).forEach{filtered.put(it,answers.getString(it).trim())}
        return JSONObject().put("schema_version",1).put("month",request.getString("month")).put("answers",filtered)
    }
    private fun envelope(request:JSONObject,result:JSONObject){
        require(result.getInt("schema_version")==1 && result.getString("month")==request.getString("month")){"复盘月份或格式不匹配"}
    }
    fun validateIndependent(request:JSONObject,result:JSONObject){
        envelope(request,result)
        val rows=result.getJSONObject("answers")
        require(rows.length()==ids(request).size)
        ids(request).forEach{id->
            val r=rows.getJSONObject(id)
            require(r.getString("answer").isNotBlank())
            require(r.getString("certainty") in setOf("FACT","INFERENCE","UNKNOWN"))
            val evidence=r.getJSONArray("evidence")
            if(r.getString("certainty")!="UNKNOWN")require(evidence.length()>0)
            for(i in 0 until evidence.length())require(evidence.getString(i).isNotBlank())
        }
    }
    fun validateComparison(request:JSONObject,result:JSONObject){
        envelope(request,result)
        val rows=result.getJSONObject("differences")
        require(rows.length()==ids(request).size)
        ids(request).forEach{require(rows.getString(it).isNotBlank())}
        val next=result.getJSONArray("next_questions")
        require(next.length() in 1..3)
        for(i in 0 until next.length())require(next.getString(i).isNotBlank())
        require(result.getString("action").isNotBlank() && result.getString("verification").isNotBlank())
    }
    fun complete(state:JSONObject)=state.optBoolean("submitted") &&
        state.optJSONObject("independent")!=null && state.optJSONObject("comparison")!=null
    fun prompt(month:YearMonth):String = "请执行 My Think 月度认知复盘 "+month+
        "。先阅读 https://github.com/z2846852/mythink/blob/main/docs/MONTHLY_REVIEW.md 的协议。"+
        "私有仓库 z2846852/mydiary，目录 "+ROOT+"/"+month+
        "。第一阶段只读 request.json 和该月份原始证据，不读取 self.json、旧 AI 结论或本人答案；"+
        "独立分析每道题，提交 independent.json 并核实写入成功。"+
        "第二阶段才读取 self.json，对比两份独立答案，提交 comparison.json（证据差异、1–3 道下月问题、行动和验证标准）。"+
        "不可覆盖已有结果、不可将缺失证据编造为事实；如会话已见过本人答案，应改用新的独立会话完成第一阶段。"+
        "全部写入私有仓库，完成后告诉我回 My Think 刷新结果。"
}
