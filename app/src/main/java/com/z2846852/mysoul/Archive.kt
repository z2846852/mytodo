package com.z2846852.mysoul

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

/** Append-only local outbox. Each event has an immutable GitHub path; a retry never overwrites. */
class Archive(context:Context){
    private val root=File(context.filesDir,"archive/data/events")
    private val receipt=context.getSharedPreferences("archive_receipts",Context.MODE_PRIVATE)
    @Synchronized fun save(kind:String,payload:JSONObject,id:String=UUID.randomUUID().toString(),originalTime:String=""){
        require(ArchivePath.syncableKind(kind)&&ArchivePath.validId(id))
        val time=runCatching{Instant.parse(originalTime)}.getOrElse{Instant.now()}.toString()
        val file=File(root,"$kind/${time.take(10)}/$id.json")
        if(file.exists())return
        val data=JSONObject().put("schema_version",1).put("id",id).put("kind",kind)
            .put("captured_at",time).put("payload",payload).toString(2).toByteArray(Charsets.UTF_8)
        require(data.size<=8_000_000){"单条采集数据过大"}
        require(file.parentFile?.mkdirs()==true||file.parentFile?.isDirectory==true)
        val atomic=AtomicFile(file)
        val stream=atomic.startWrite()
        try{stream.write(data);atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
    }
    @Synchronized private fun files()=root.walkTopDown().filter{it.isFile&&it.extension=="json"}.sortedBy{it.path}.toList()
    private fun activeFiles()=files().filter{ArchivePath.syncablePath(path(it))}
    // Only obsolete generated API caches are removed; personal records and historic download
    // observations are retained. No remote file or account setting is touched.
    @Synchronized fun purgeLegacyApiCaches(){
        files().filter{file->
            val p=path(file)
            ArchivePath.validPath(p)&&ArchivePath.disposableKind(p.split('/')[2])
        }.forEach{AtomicFile(it).delete()}
    }
    fun count()=activeFiles().size
    fun counts():Map<String,Int> = activeFiles().groupingBy{it.relativeTo(root).invariantSeparatorsPath.substringBefore('/')}.eachCount()
    fun pending(repo:String):Int=activeFiles().count{file->
        val path="data/events/"+file.relativeTo(root).invariantSeparatorsPath
        !receipt.getBoolean(repo.lowercase(java.util.Locale.ROOT)+"/"+path,false)
    }
    @Synchronized fun entries(kind:String):List<JSONObject>{
        require(ArchivePath.validKind(kind))
        return files().filter{it.relativeTo(root).invariantSeparatorsPath.startsWith("$kind/")}
            .map{JSONObject(AtomicFile(it).readFully().toString(Charsets.UTF_8))}
            .sortedWith(compareBy<JSONObject>{it.optString("captured_at")}.thenBy{it.optString("id")})
    }
    data class Record(val path:String,val kind:String,val size:Long,val sent:Boolean,val error:String?,val title:String,val capturedAt:String,val description:String)
    data class Result(val done:Int,val failed:Int,val remaining:Int,val stopped:String?)
    private fun key(repo:String,path:String)=repo.lowercase(java.util.Locale.ROOT)+"/"+path
    private fun path(file:File)="data/events/"+file.relativeTo(root).invariantSeparatorsPath
    private fun data(file:File)=JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
    fun details(repo:String):List<Record> = activeFiles().map{file->
        val p=path(file);val k=key(repo,p);val kind=p.split('/')[2]
        val sent=receipt.getBoolean(k,false);val failure=receipt.getString("error/"+k,null)
        try{
            val event=data(file);val payload=event.getJSONObject("payload")
            val title=payload.optString("topic")
            val description=if(kind=="experiment") ExperimentRecord.parse(payload).summary().take(180) else payload.optString("belief").take(180)
            Record(p,kind,file.length(),sent,failure,title,event.optString("captured_at"),description)
        }catch(e:Exception){Record(p,kind,file.length(),sent,failure?:"本地记录读取失败",file.name,"","无法解析本地 JSON")}
    }.sortedByDescending{it.capturedAt}
    fun preview(p:String):String{
        require(ArchivePath.syncablePath(p))
        val event=data(File(root,p.removePrefix("data/events/")))
        val payload=event.getJSONObject("payload")
        val utc=event.optString("captured_at")
        val time=runCatching{Instant.parse(utc).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))}.getOrDefault(utc)
        return when(event.optString("kind")){
            "belief" -> "主题："+payload.optString("topic")+"\n\n观点：\n"+payload.optString("belief")+"\n\n修改原因 / 证据：\n"+payload.optString("reason").ifBlank{"未填写"}+"\n\n记录时间："+time
            "experiment" -> ExperimentRecord.parse(payload).detail()+"\n\n记录时间："+time
            else -> "不支持的记录类型"
        }
    }
    private val syncLock=Any()
    fun sync(repo:String,source:Source,onProgress:(Int,Int,Int,String)->Unit={_,_,_,_->}):Result=synchronized(syncLock){
        require(ArchivePath.validRepo(repo))
        val pendingFiles=activeFiles().filter{!receipt.getBoolean(key(repo,path(it)),false)}
        var done=0;var failed=0;var stopped:String?=null
        if(pendingFiles.isEmpty())return@synchronized Result(0,0,0,null)
        onProgress(0,0,pendingFiles.size,"检查目标仓库")
        val branch=try{source.checkArchiveTarget(repo)}catch(e:Exception){
            return@synchronized Result(0,0,pending(repo),e.message?:"目标仓库检查失败")
        }
        for(file in pendingFiles){
            val p=path(file);val k=key(repo,p)
            onProgress(done,failed,pendingFiles.size,p)
            try{
                require(ArchivePath.syncablePath(p))
                source.uploadArchive(repo,p,AtomicFile(file).readFully(),branch)
                check(receipt.edit().putBoolean(k,true).remove("error/"+k).commit()){"同步回执保存失败，可重试"}
                done++
            }catch(e:Exception){
                failed++
                val message=(e.message?:e.javaClass.simpleName).take(1800)
                receipt.edit().putString("error/"+k,message).commit()
                val stop=when(e){
                    is SyncHttpError -> SyncDiagnostic.shouldStop(e.status,e.limited)
                    is com.z2846852.mykit.GitHubClient.HttpError -> SyncDiagnostic.shouldStop(e.status,!e.retryAfter.isNullOrBlank())
                    is java.io.IOException -> true
                    else -> false
                }
                if(stop){stopped=message;break}
            }
        }
        Result(done,failed,pending(repo),stopped)
    }
}
