package com.z2846852.mysoul

import android.content.Context
import android.util.Base64
import com.z2846852.mykit.GitHubClient
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Compare-and-swap the private ledger. Reads are bounded and never mutate either side. */
internal class HorizonCloud(context:Context,private val token:String){
    private val client=GitHubClient(context,CognitionRun.REPO)
    private val branch:String by lazy {
        require(token.isNotBlank()){"请先配置可读写私有 My Diary 的 GitHub 凭据"}
        CognitionRun.privateBranch(client.repositoryInfo(token))
    }
    private fun get(path:String, optional:Boolean=false):Pair<String,String>?{
        val ref=URLEncoder.encode(branch,"UTF-8")
        val row=try{client.getJson("/contents/$path?ref=$ref",token,1_000_000)}
        catch(e:GitHubClient.HttpError){if(optional&&e.status==404)return null else throw e}
        require(row.optString("path")==path&&row.optString("type")=="file"&&
            row.optString("encoding")=="base64"&&!row.has("target")&&!row.has("submodule_git_url"))
        val sha=row.getString("sha");require(sha.matches(Regex("[a-f0-9]{40}")))
        val bytes=Base64.decode(row.getString("content"),Base64.DEFAULT)
        require(bytes.size<=600_000){"茧房文件超过本版读取限制"}
        return sha to bytes.toString(Charsets.UTF_8)
    }
    fun catalog():String?=get(CATALOG,true)?.second?.also{HorizonFacts.parse(it)}
    data class Remote(val sha:String?,val events:List<HorizonEvent>)
    fun read():Remote{
        val row=get(HISTORY,true)
        return Remote(row?.first,row?.second?.let(HorizonHistory::decode).orEmpty())
    }
    fun upload(local:List<HorizonEvent>,remotePreviouslySeen:Boolean):Remote =
        HorizonLedger.upload(local,remotePreviouslySeen,::read,::put)
    private fun put(sha:String?,json:String):Int{
        val currentBranch=CognitionRun.privateBranch(client.repositoryInfo(token))
        require(currentBranch==branch){"私有仓库默认分支已变化，请重试"}
        val bytes=json.toByteArray(Charsets.UTF_8)
        require(bytes.size<=600_000){"历史体积超过本版限制，未上传"}
        val payload=JSONObject().put("message","data: append Cocoon reactions")
            .put("branch",branch).put("content",Base64.encodeToString(bytes,Base64.NO_WRAP))
        if(sha!=null)payload.put("sha",sha)
        val body=payload.toString().toByteArray(Charsets.UTF_8)
        val c=(URL(client.repositoryUrl+"/contents/"+HISTORY).openConnection() as HttpURLConnection).apply{
            requestMethod="PUT";instanceFollowRedirects=false;connectTimeout=15000;readTimeout=45000;doOutput=true
            setRequestProperty("Authorization","Bearer $token")
            setRequestProperty("User-Agent","MyThink")
            setRequestProperty("Accept","application/vnd.github+json")
            setRequestProperty("Content-Type","application/json; charset=utf-8")
            setRequestProperty("X-GitHub-Api-Version","2022-11-28")
            setFixedLengthStreamingMode(body.size)
        }
        return try{c.outputStream.use{it.write(body)};c.responseCode}finally{c.disconnect()}
    }
    companion object{
        const val CATALOG="data/cocoon/facts-v1.json"
        const val HISTORY="data/cocoon/reactions-v1.json"
    }
}


internal object HorizonLedger{
    fun upload(local:List<HorizonEvent>,seen:Boolean,read:()->HorizonCloud.Remote,
               write:(String?,String)->Int):HorizonCloud.Remote{
        repeat(3){
            val remote=read()
            require(remote.sha!=null||!seen){"远端历史文件已被移除，未重建也未覆盖本机记录"}
            val union=HorizonHistory.merge(remote.events,local)
            if(union==remote.events)return remote
            val status=write(remote.sha,HorizonHistory.encode(union))
            if(status==200||status==201)return read().also{fresh->
                require(fresh.events.toSet().containsAll(union)){"上传后核验失败，本机记录仍保留"}
            }
            if(status!=409&&status!=422)throw GitHubClient.HttpError(status,null)
        }
        error("远端正在变化，请重试；本机标记保留")
    }
}
