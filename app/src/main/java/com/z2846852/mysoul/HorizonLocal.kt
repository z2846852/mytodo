package com.z2846852.mysoul

import android.content.Context
import org.json.JSONObject

/** Persist the local outbox and last verified remote snapshot atomically in one preference. */
internal class HorizonLocal(private val context:Context){
    private val prefs=context.getSharedPreferences("horizon_notes",Context.MODE_PRIVATE)
    data class State(val events:List<HorizonEvent>,val confirmed:List<HorizonEvent>,val remoteSeen:Boolean)
    fun state():State{
        val text=prefs.getString("reaction_state_v1",null)
        if(text!=null){
            val j=JSONObject(text)
            val confirmed=HorizonHistory.decode(j.getJSONObject("confirmed").toString())
            return State(HorizonHistory.merge(HorizonHistory.decode(j.getJSONObject("local").toString()),confirmed),
                confirmed,j.getBoolean("seen"))
        }
        val events=prefs.all.entries.flatMap{(k,v)->
            if(k.startsWith("marks:")&&v is Int)HorizonHistory.legacy(k.removePrefix("marks:"),HorizonMarks.decode(v))
            else emptyList()
        }
        return State(HorizonHistory.merge(events),emptyList(),false)
    }
    fun persist(s:State){
        val next=JSONObject().put("local",JSONObject(HorizonHistory.encode(s.events)))
            .put("confirmed",JSONObject(HorizonHistory.encode(s.confirmed))).put("seen",s.remoteSeen)
        require(prefs.edit().putString("reaction_state_v1",next.toString()).commit()){"无法保存本机茧房记录"}
    }
    fun catalog():List<HorizonFacts.Entry>{
        val saved=prefs.getString("facts_catalog_v1",null)?.let{runCatching{HorizonFacts.parse(it)}.getOrNull()}
        return saved?:runCatching{
            context.assets.open("cocoon/facts-v1.json").bufferedReader(Charsets.UTF_8).use{HorizonFacts.parse(it.readText())}
        }.getOrElse{HorizonFacts.entries}
    }
    fun saveCatalog(raw:String){
        HorizonFacts.parse(raw)
        require(prefs.edit().putString("facts_catalog_v1",raw).commit()){"无法保存下载的卡片"}
    }
}
