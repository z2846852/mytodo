package com.z2846852.mysoul

import android.content.Context
import com.z2846852.mykit.GitHubClient
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/** Conditional writes only to the authenticated, fixed private diary repository. */
internal class TodoTaskCloud(context:Context,private val token:String){
    private val client=GitHubClient(context,DIARY_REPO)
    private fun branch()=TodoHistoryLedger.privateBranch(client.repositoryInfo(token))
    private val fixed by lazy{branch()}
    private data class State(val sha:String?,val records:Map<String,TodoSyncRecord>)
    private fun read(enabled:()->Boolean):State{
        require(enabled() && branch()==fixed && enabled())
        val ref=URLEncoder.encode(fixed,"UTF-8")
        val row=try{
            client.getJson("/contents/"+TodoSyncProtocol.PATH+"?ref="+ref,token,2_000_000)
        }catch(e:GitHubClient.HttpError){if(e.status==404 && enabled())return State(null,emptyMap());throw e}
        require(enabled())
        require(row.getString("path")==TodoSyncProtocol.PATH && row.getString("type")=="file" &&
            row.getString("encoding")=="base64" && !row.has("target") && !row.has("submodule_git_url"))
        val sha=row.getString("sha");require(sha.matches(Regex("[a-f0-9]{40}")))
        val bytes=Base64.getDecoder().decode(row.getString("content").replace("\n","").replace("\r",""))
        require(bytes.size in 1..TodoSyncProtocol.MAX_BYTES && row.getInt("size")==bytes.size)
        val raw=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        return State(sha,TodoSyncProtocol.read(raw))
    }
    private fun write(previous:State,records:Map<String,TodoSyncRecord>,enabled:()->Boolean){
        require(enabled() && branch()==fixed && enabled())
        val raw=TodoSyncProtocol.write(records)
        val payload=JSONObject().put("message","data: sync private task state")
            .put("branch",fixed).put("content",Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8)))
            .apply{previous.sha?.let{put("sha",it)}}.toString().toByteArray(Charsets.UTF_8)
        val conn=(URL(client.repositoryUrl+"/contents/"+TodoSyncProtocol.PATH).openConnection() as HttpURLConnection).apply{
            requestMethod="PUT";instanceFollowRedirects=false;connectTimeout=12000;readTimeout=22000;doOutput=true
            setRequestProperty("Authorization","Bearer "+token)
            setRequestProperty("User-Agent","My Todo")
            setRequestProperty("Accept","application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version","2022-11-28")
            setRequestProperty("Content-Type","application/json; charset=utf-8")
            setFixedLengthStreamingMode(payload.size)
        }
        try{
            require(enabled())
            conn.outputStream.use{it.write(payload)}
            if(conn.responseCode !in listOf(200,201))throw IOException("清单版本已变化或网络写入失败，请重试")
        }finally{conn.disconnect()}
        // Canonical semantic readback; concurrent edits invalidate acknowledgement rather than losing either copy.
        require(read(enabled).records==records){"云端已变化，请重试"}
    }
    fun sync(store:TodoTaskStore,enabled:()->Boolean):List<TodoSyncConflict> = synchronized(TodoTaskCloud::class.java){
        require(enabled())
        val snap=store.syncSnapshot()
        val remote=read(enabled)
        require(enabled())
        val plan=TodoSyncProtocol.merge(snap,remote.records)
        if(plan.conflicts.isNotEmpty())return@synchronized plan.conflicts
        if(plan.records!=remote.records)write(remote,plan.records,enabled)
        require(enabled())
        store.acceptSync(snap,plan.records)
        emptyList()
    }
}
