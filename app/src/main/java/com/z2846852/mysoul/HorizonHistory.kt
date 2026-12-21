package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

internal enum class HorizonAxis(val label:String){KNOWLEDGE("熟悉度"), BELIEF("判断"), ACTION("行动")}
internal enum class HorizonReaction(val axis:HorizonAxis,val label:String){
    KNOWN(HorizonAxis.KNOWLEDGE,"早就知道"), NEW(HorizonAxis.KNOWLEDGE,"刚知道"),
    OLD_KNOWN(HorizonAxis.KNOWLEDGE,"旧版：已知道"), KNOWLEDGE_CLEAR(HorizonAxis.KNOWLEDGE,"未标"),
    DISAGREE(HorizonAxis.BELIEF,"不相信"), UNSURE(HorizonAxis.BELIEF,"想核实"),
    BELIEVE(HorizonAxis.BELIEF,"我认同"), BELIEF_CLEAR(HorizonAxis.BELIEF,"未标"),
    PLAN(HorizonAxis.ACTION,"打算试试"), TRIED(HorizonAxis.ACTION,"已经尝试"),
    PASS(HorizonAxis.ACTION,"暂时不试"), ACTION_CLEAR(HorizonAxis.ACTION,"未标");

    fun visible()=!name.endsWith("_CLEAR")
    companion object{
        fun choices(axis:HorizonAxis,legacy:Boolean=false)=entries.filter{
            it.axis==axis&&(legacy||it!=OLD_KNOWN)
        }
    }
}

internal data class HorizonEvent(val id:String,val card:String,val value:HorizonReaction,val time:Long)

internal object HorizonHistory{
    const val MAX=5000
    private val uuid=Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    private val cardId=Regex("[a-zA-Z0-9_-]{1,100}")
    private val order=compareBy<HorizonEvent>({it.time},{it.id})
    fun merge(vararg groups:List<HorizonEvent>):List<HorizonEvent>{
        val unique=linkedMapOf<String,HorizonEvent>()
        for(group in groups)for(e in group){
            require(uuid.matches(e.id)&&cardId.matches(e.card)&&e.time>=0){"茧房反应记录格式无效"}
            val existing=unique.putIfAbsent(e.id,e)
            require(existing==null||existing==e){"同一反应 ID 内容冲突，未覆盖任何记录"}
            require(unique.size<=MAX){"茧房反应超过本版容量，原记录保留"}
        }
        return unique.values.sortedWith(order)
    }
    fun latest(events:List<HorizonEvent>):Map<String,Map<HorizonAxis,HorizonEvent>> =
        merge(events).groupBy{it.card}.mapValues{(_,rows)->rows.associateBy{it.value.axis}}

    fun encode(events:List<HorizonEvent>)=JSONObject().put("schema",1).put("events",JSONArray(
        merge(events).map{JSONObject().put("id",it.id).put("card",it.card).put("value",it.value.name).put("time_ms",it.time)}
    )).toString()

    fun decode(text:String):List<HorizonEvent>{
        val doc=JSONObject(text);require(doc.getInt("schema")==1){"不支持的茧房历史格式"}
        val arr=doc.getJSONArray("events");require(arr.length()<=MAX){"茧房反应超过本版容量"}
        return merge(List(arr.length()){i->
            val row=arr.getJSONObject(i)
            HorizonEvent(row.getString("id"),row.getString("card"),HorizonReaction.valueOf(row.getString("value")),row.getLong("time_ms"))
        })
    }

    fun legacy(card:String,marks:HorizonMarks):List<HorizonEvent> = listOfNotNull(
        HorizonReaction.OLD_KNOWN.takeIf{marks.known},HorizonReaction.TRIED.takeIf{marks.tried}
    ).map{v->HorizonEvent(java.util.UUID.nameUUIDFromBytes("legacy:${card}:${v.name}".toByteArray(Charsets.UTF_8)).toString(),card,v,0L)}
}
