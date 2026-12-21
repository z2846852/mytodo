package com.z2846852.mysoul

import android.content.Context
import android.util.Base64
import com.z2846852.mykit.GitHubClient
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A bounded, independent ledger; never edits the three diary books. */
internal class MealSync(context:Context,private val token:String){
    private val client=GitHubClient(context,CognitionRun.REPO)
    private val branch by lazy{
        require(token.isNotBlank()){"请先配置可读写私有 My Diary 的凭据"}
        CognitionRun.privateBranch(client.repositoryInfo(token))
    }
    fun read():MealUpload.Remote{
        val ref=URLEncoder.encode(branch,"UTF-8")
        val row=try{client.getJson("/contents/${MealBook.PATH}?ref=$ref",token,700_000)}
        catch(e:GitHubClient.HttpError){if(e.status==404)return MealUpload.Remote(null,emptyList());throw e}
        require(row.optString("path")==MealBook.PATH&&row.optString("type")=="file"&&
            row.optString("encoding")=="base64"&&!row.has("target")&&!row.has("submodule_git_url"))
        val sha=row.getString("sha")
        require(sha.matches(Regex("[a-f0-9]{40}")))
        val bytes=Base64.decode(row.getString("content"),Base64.DEFAULT)
        require(bytes.size in 1..MealBook.MAX_BYTES)
        return MealUpload.Remote(sha,MealBook.decode(bytes.toString(Charsets.UTF_8)))
    }
    fun upload(edits:List<MealEdit>,seen:Boolean)=MealUpload.write(edits,seen,::read,::put)
    private fun put(expected:String?,raw:String):Int{
        require(CognitionRun.privateBranch(client.repositoryInfo(token))==branch){"私有仓库默认分支变化，请重试"}
        val bytes=raw.toByteArray(Charsets.UTF_8)
        require(bytes.size<=MealBook.MAX_BYTES)
        val json=JSONObject().put("message","data: sync meal notebook").put("branch",branch)
            .put("content",Base64.encodeToString(bytes,Base64.NO_WRAP))
        if(expected!=null)json.put("sha",expected)
        val data=json.toString().toByteArray(Charsets.UTF_8)
        val c=(URL(client.repositoryUrl+"/contents/"+MealBook.PATH).openConnection() as HttpURLConnection).apply{
            requestMethod="PUT";instanceFollowRedirects=false;connectTimeout=15000;readTimeout=25000;doOutput=true
            setRequestProperty("Authorization","Bearer $token");setRequestProperty("User-Agent","MyThink")
            setRequestProperty("Accept","application/vnd.github+json");setRequestProperty("Content-Type","application/json")
            setRequestProperty("X-GitHub-Api-Version","2022-11-28");setFixedLengthStreamingMode(data.size)
        }
        return try{c.outputStream.use{it.write(data)};c.responseCode}finally{c.disconnect()}
    }
}

internal object MealUpload {
    data class Remote(val sha:String?,val edits:List<MealEdit>)
    fun write(local:List<MealEdit>,seen:Boolean,read:()->Remote,put:(String?,String)->Int):Remote{
        repeat(3){
            val remote=read()
            require(remote.sha!=null||!seen){"远端记录已被移除，未自动重建；本机记录保留"}
            val merged=MealBook.merge(local,remote.edits)
            if(merged==remote.edits)return remote
            val status=put(remote.sha,MealBook.encode(merged))
            if(status in listOf(200,201))return read().also{
                require(it.sha!=null&&it.edits.toSet().containsAll(merged)){"同步后核验失败；本机记录保留"}
            }
            if(status!=409&&status!=422)throw GitHubClient.HttpError(status,null)
        }
        error("远端正在修改，请稍后同步；本机记录保留")
    }
}
