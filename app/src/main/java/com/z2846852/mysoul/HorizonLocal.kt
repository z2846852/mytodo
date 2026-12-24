package com.z2846852.mysoul

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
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
        val raw = prefs.getString("facts_catalog_v1", null) ?: return emptyList()
        val saved = HorizonFacts.parse(raw)
        if (prefs.getBoolean("facts_catalog_verified_remote_v2", false)) return saved
        val old = context.assets.open("cocoon/legacy-demo-sha256.txt").bufferedReader(Charsets.US_ASCII)
            .useLines { it.toSet() }
        return HorizonFacts.visible(saved, false, old)
    }
    fun saveCatalog(raw:String){
        HorizonFacts.parse(raw)
        require(prefs.edit().putString("facts_catalog_v1",raw)
            .putBoolean("facts_catalog_verified_remote_v2", true).commit()){"无法保存下载的卡片"}
    }

    private companion object {
        val correctionLock = Any()
        var revision = 0L
    }

    // 大文件单独保存，避免每次记录标记时都重写整份对话。
    private fun correctionFile() = AtomicFile(File(context.noBackupFilesDir, "atlas-corrections-v1.json"))
    data class Snapshot(val data: HorizonCorrections?, val revision: Long)

    fun corrections(): Snapshot = synchronized(correctionLock) {
        val file = correctionFile()
        val input = try { file.openRead() } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            return@synchronized Snapshot(null, revision)
        }
        val raw = input.use {
            require(it.channel.size() <= HorizonCorrections.MAX_BYTES)
            it.readBytes().decodeToString(throwOnInvalidSequence = true)
        }
        Snapshot(HorizonCorrections.parse(raw), revision)
    }

    fun saveCorrections(raw: String, previous: Snapshot): HorizonCorrections {
        val next = HorizonCorrections.parse(raw)
        previous.data?.let { old ->
            require(next.retains(old))
            if (old.retains(next)) return old
        }
        synchronized(correctionLock) {
            check(previous.revision == revision)
            val file = correctionFile()
            val out = file.startWrite()
            try {
                out.write(raw.toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
                revision++
            } catch (failure: Throwable) {
                file.failWrite(out)
                throw failure
            }
        }
        return next
    }
}
