package com.z2846852.mysoul

import java.time.LocalDate
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject

internal data class DiaryJotTarget(val book:String,val file:String,val volume:String,val date:LocalDate,val title:String){
    fun json()=JSONObject().put("book",book).put("file",file).put("volume",volume).put("date",date.toString()).put("title",title)
    companion object{
        fun fromJson(j:JSONObject):DiaryJotTarget {
            val b=j.getString("book")
            val f=j.getString("file")
            require(b in DiaryFormat.books && f==b+".txt"){"无效归档目标"}
            return DiaryJotTarget(b,f,j.getString("volume"),LocalDate.parse(j.getString("date")),j.getString("title"))
        }
        fun list(a:JSONArray?)=if(a==null)emptyList() else (0 until a.length()).map{fromJson(a.getJSONObject(it))}
    }
}
internal data class DiaryJot(val id:String,val date:LocalDate,val created:Long,val text:String,
    val filed:Boolean=false,val synced:Boolean=false,val type:String="",val targets:List<DiaryJotTarget> = emptyList()){
    fun json()=JSONObject().put("id",id).put("date",date.toString()).put("created",created)
        .put("text",text).put("filed",filed).put("synced",synced).put("type",type)
        .put("targets",JSONArray(targets.map{it.json()}))
    companion object{
        const val MAX_CHARS=20_000
        fun fromJson(j:JSONObject)=DiaryJot(j.getString("id"),LocalDate.parse(j.getString("date")),
            j.getLong("created"),j.getString("text"),j.optBoolean("filed"),j.optBoolean("synced"),
            j.optString("type"),DiaryJotTarget.list(j.optJSONArray("targets")))
    }
}
internal object DiaryJotInbox{
    const val INTRO="# 碎碎念\n\n按 README 整理；原话保留。\n"
    private const val UUID="[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"
    private val idPattern=Regex(UUID)
    private val heading=Regex("(?m)^【碎碎念｜([0-9]{4}-[0-9]{2}-[0-9]{2})｜("+UUID+")｜(待整理|已归档|旧版已归档)】\\r?$")
    private val reserved=Regex("""(?m)^(\\*)(?=【碎碎念(?:｜|结束｜))""")
    fun parse(inbox:String,receipts:String):List<DiaryJot>{
        val rows=if(receipts.isBlank()) emptyMap() else {
            val root=JSONObject(receipts)
            require(root.getInt("schema")==1){"不支持的归档索引版本"}
            val arr=root.getJSONArray("records")
            val all=(0 until arr.length()).map{arr.getJSONObject(it)}
            require(all.map{it.getString("id")}.distinct().size==all.size){"归档索引 UUID 重复"}
            all.associateBy{it.getString("id")}
        }
        val found=heading.findAll(inbox).toList()
        require(found.map{it.groupValues[2]}.distinct().size==found.size){"碎碎念 UUID 重复"}
        return found.mapIndexed{i,h->
            val id=h.groupValues[2]
            val day=LocalDate.parse(h.groupValues[1])
            val start=h.range.last+1
            require(inbox.getOrNull(start)=='\n'){"碎碎念缺少正文"}
            val end=Regex("(?m)^【碎碎念结束｜"+id+"】\\r?$").find(inbox,start+1)
                ?:error("碎碎念结束标记缺失")
            require(end.range.first<(found.getOrNull(i+1)?.range?.first?:inbox.length)){"碎碎念正文不完整"}
            val raw=inbox.substring(start+1,end.range.first).let{if(it.endsWith("\r\n"))it.dropLast(2) else it.removeSuffix("\n")}
            val original=reserved.replace(raw){m->m.value.dropLast(1)}
            val filed=h.groupValues[3]!="待整理"
            val receipt=rows[id]?.takeIf{filed}
            if(receipt!=null)require(receipt.getString("date")==day.toString()){"归档日期不一致"}
            DiaryJot(id,day,day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),original,filed,true,
                receipt?.optString("type").orEmpty(),DiaryJotTarget.list(receipt?.optJSONArray("targets")))
        }
    }
    fun merge(local:List<DiaryJot>,remote:List<DiaryJot>):List<DiaryJot>{
        val byId=local.associateBy{it.id}.toMutableMap()
        for(r in remote){
            val old=byId[r.id]
            require(old==null||old.date==r.date&&old.text==r.text){"碎碎念 UUID 内容冲突，保留本地"}
            byId[r.id]=if(old==null)r else r.copy(created=old.created)
        }
        return byId.values.sortedWith(compareByDescending<DiaryJot>{it.date}.thenByDescending{it.created})
    }
    fun financeTargets(jots:List<DiaryJot>)=jots.filter{it.filed&&it.type=="财务"}.flatMap{it.targets}.filter{it.book=="杂记"}
    fun append(old:String,jots:List<DiaryJot>):String{
        val seen=heading.findAll(old).map{it.groupValues[2]}.toMutableSet()
        val new=jots.filter{require(idPattern.matches(it.id));seen.add(it.id)}
        if(new.isEmpty())return old
        return buildString{
            append(if(old.isEmpty())INTRO else old)
            if(last()!='\n')append('\n')
            for(j in new){
                val status=if(j.filed)"旧版已归档" else "待整理"
                append("\n【碎碎念｜${j.date}｜${j.id}｜${status}】\n")
                append(reserved.replace(j.text){it.value+"\\"})
                append("\n【碎碎念结束｜${j.id}】\n")
            }
        }
    }
}
