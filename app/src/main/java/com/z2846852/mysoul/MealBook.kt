package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class MealTaste(val label:String){ NONE("未评价"), LIKE("喜欢"), DISLIKE("不喜欢") }

internal data class MealCard(
    val dish:String, val ingredients:String="", val note:String="",
    val cooked:Boolean=false, val taste:MealTaste=MealTaste.NONE
)

internal data class MealEdit(
    val id:String,val cardId:String,val revision:Int,val at:Long,val card:MealCard
)

internal object MealBook {
    const val PATH="data/meals/recipes-v1.json"
    const val MAX_BYTES=400_000
    private const val MAX_EDITS=1800
    private val uuid=Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    private val key=compareBy<MealEdit>({it.revision},{it.at},{it.id})

    fun clean(card:MealCard):MealCard{
        val result=card.copy(dish=card.dish.trim(),ingredients=card.ingredients.trim(),note=card.note.trim())
        require(result.dish.length in 1..80){"菜名需在 1 到 80 字之间"}
        require(result.ingredients.length<=300&&result.note.length<=1200){"食材或备注过长"}
        return result
    }

    fun edit(existing:List<MealEdit>,cardId:String?,card:MealCard,at:Long=System.currentTimeMillis()):List<MealEdit>{
        val previous=cardId?.let{id->existing.filter{it.cardId==id}.maxByOrNull{it.revision}}
        require(cardId==null||previous!=null){"这道菜已不存在"}
        val normalized=clean(card)
        if(cardId!=null&&latest(existing).firstOrNull{it.cardId==cardId}?.card==normalized)return existing
        require((previous?.revision?:0)<Int.MAX_VALUE)
        return merge(existing,listOf(MealEdit(UUID.randomUUID().toString(),cardId?:UUID.randomUUID().toString(),
            (previous?.revision?:0)+1,at,normalized))).also{encode(it)}
    }

    fun latest(edits:List<MealEdit>):List<MealEdit> = edits.groupBy{it.cardId}.values
        .map{it.maxWithOrNull(key)!!}.sortedWith(compareByDescending<MealEdit>{it.at}.thenBy{it.card.dish})

    fun merge(vararg inputs:List<MealEdit>):List<MealEdit>{
        val map=linkedMapOf<String,MealEdit>()
        for(input in inputs)for(e in input){
            require(e.id.matches(uuid)&&e.cardId.matches(uuid)&&e.revision>0&&e.at>=0){"餐桌记录格式异常"}
            require(clean(e.card)==e.card){"餐桌记录格式异常"}
            val old=map[e.id]
            require(old==null||old==e){"同一餐桌编辑编号出现不同内容，本机记录未覆盖"}
            map[e.id]=e
        }
        require(map.size<=MAX_EDITS){"餐桌历史达到本版上限，原记录保留"}
        return map.values.sortedBy{it.id}
    }

    fun encode(edits:List<MealEdit>):String{
        val rows=JSONArray()
        for(e in merge(edits))with(e.card){
            rows.put(JSONObject().put("id",e.id).put("cardId",e.cardId).put("revision",e.revision).put("at",e.at)
                .put("dish",dish).put("ingredients",ingredients).put("note",note).put("cooked",cooked).put("taste",taste.name))
        }
        return JSONObject().put("schema",1).put("edits",rows).toString().also{
            require(it.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"餐桌历史达到本版大小限制，原记录保留"}
        }
    }

    fun decode(raw:String):List<MealEdit>{
        require(raw.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"餐桌历史达到本版大小限制"}
        val root=JSONObject(raw)
        require(root.getInt("schema")==1){"餐桌文件版本不兼容"}
        val rows=root.getJSONArray("edits")
        require(rows.length()<=MAX_EDITS)
        return merge((0 until rows.length()).map{i->
            val j=rows.getJSONObject(i)
            val card=MealCard(j.getString("dish"),j.getString("ingredients"),j.getString("note"),j.getBoolean("cooked"),
                MealTaste.valueOf(j.getString("taste")))
            MealEdit(j.getString("id"),j.getString("cardId"),j.getInt("revision"),j.getLong("at"),card)
        })
    }

    fun prompt(selected:List<MealEdit>):String=buildString{
        appendLine("参考下面我主动选中的菜卡，结合我现有食材，给 3 个不重复、好做的点子。")
        appendLine("区分没试过和试过但不喜欢；不要把点子当作我吃过，也别重复推荐我不喜欢的做法。")
        for(e in selected){
            val c=e.card
            appendLine("• ${c.dish}｜${if(c.cooked)"做过" else "想试"}｜${c.taste.label}")
            if(c.ingredients.isNotBlank())appendLine("  食材：${c.ingredients}")
            if(c.note.isNotBlank())appendLine("  我的备注：${c.note}")
        }
    }.trimEnd()
}
