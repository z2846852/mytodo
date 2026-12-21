package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

internal enum class HorizonKind(val label:String,val description:String,val prompt:String){
    FACT("外部事实","用可查证的新事实打破旧判断，也可记录已有但没看见的资源。","来源、日期，以及它挑战了什么判断"),
    TRIAL("还没做过","把盲区变成能试一次的新行动，不把建议当成待办。","最小的一步，以及用什么结果判断值不值得继续"),
    SCENARIO("可能发生","先记决策和假设，之后拿真实结果复盘。","什么条件下可能发生、观察什么、何时回看")
}

internal data class HorizonNote(val id:String,val kind:HorizonKind,val title:String,val detail:String)

internal object HorizonNotes{
    fun encode(notes:List<HorizonNote>):String=JSONArray().apply{
        notes.forEach{n->put(JSONObject().put("id",n.id).put("kind",n.kind.name)
            .put("title",n.title).put("detail",n.detail))}
    }.toString()

    fun decode(raw:String):List<HorizonNote>{
        val arr=JSONArray(raw)
        return (0 until arr.length()).map{i->
            val row=arr.getJSONObject(i)
            HorizonNote(row.getString("id"),HorizonKind.valueOf(row.getString("kind")),
                row.getString("title"),row.getString("detail"))
        }.also{notes->require(notes.map{it.id}.distinct().size==notes.size)}
    }

    fun upsert(old:List<HorizonNote>,note:HorizonNote):List<HorizonNote>{
        require(note.id.isNotBlank()&&note.title.isNotBlank()&&note.detail.isNotBlank())
        return if(old.any{it.id==note.id})old.map{if(it.id==note.id)note else it} else listOf(note)+old
    }
}

/** Private synced cards and exact display-only signatures of former demos. */
internal object HorizonFacts {
    data class Entry(val id:String,val keyword:String,val title:String,val detail:String,val source:String,val extraSource:String?=null,val topic:String="金钱与制度"){
        fun asNote()=HorizonNote(id,HorizonKind.FACT,title,detail)
    }
    fun visible(cached: List<Entry>, verifiedRemote: Boolean, legacyDemoHashes: Set<String>): List<Entry> =
        if (verifiedRemote) cached else cached.filterNot { fingerprint(it) in legacyDemoHashes }

    fun fingerprint(entry: Entry): String {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        for (field in listOf(entry.id, entry.keyword, entry.title, entry.detail, entry.source,
            entry.extraSource.orEmpty(), entry.topic)) {
            val bytes = field.toByteArray(Charsets.UTF_8)
            hash.update((bytes.size.toString() + ":").toByteArray(Charsets.US_ASCII))
            hash.update(bytes)
        }
        return hash.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 255) }
    }
    fun parse(text:String):List<Entry>{
        val doc=JSONObject(text);require(doc.getInt("schema")==1)
        val rows=doc.getJSONArray("facts");require(rows.length() <= 500)
        fun url(input:String):String {
            val uri=java.net.URI(input)
            require(uri.scheme=="https"&&!uri.host.isNullOrBlank()&&uri.userInfo==null)
            return input
        }
        return List(rows.length()){i->
            val x=rows.getJSONObject(i)
            Entry(x.getString("id"),x.getString("keyword"),x.getString("title"),x.getString("detail"),
                url(x.getString("source")),x.optString("extraSource").takeIf{it.isNotBlank()}?.let(::url),x.getString("topic")).also{
                require(it.id.matches(Regex("fact-[a-z0-9-]{1,80}"))&&it.keyword.length in 1..8&&
                    it.title.length in 1..120&&it.detail.length in 1..2000&&it.topic.length in 1..20)
            }
        }.also{list->require(list.map{it.id}.distinct().size==list.size)}
    }
}

internal data class HorizonMarks(val known:Boolean=false,val tried:Boolean=false){
    fun encode()=(if(known)1 else 0)+(if(tried)2 else 0)
    companion object{
        fun decode(value:Int)=HorizonMarks(value and 1!=0,value and 2!=0)
    }
}
