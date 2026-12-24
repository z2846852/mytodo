package com.z2846852.mysoul

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import com.z2846852.mykit.GitHubClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal const val DIARY_REPO="z2846852/mydiary"

/** Current books and trash are one atomic transaction; legacy files are only migration inputs. */
internal class DiaryStore(context:Context) {
    private val root=File(context.filesDir,"diary-v1")
    private val state=AtomicFile(File(root,"state-v2.json"))
    private val snapshots=File(root,"snapshots")
    data class Book(val name:String,val sha:String,val baseline:String,val draft:String){
        val pending get()=baseline!=draft
    }
    data class Trash(val id:String,val book:String,val volume:String,val title:String,val block:String,val wholeVolume:Boolean,val time:Long)
    data class Snapshot(val id:String,val book:String,val time:Long,val reason:String,val draft:String)
    private data class State(val books:List<Book>,val trash:List<Trash>,val jots:List<DiaryJot> = emptyList())
    private fun bookJson(b:Book)=JSONObject().put("name",b.name).put("sha",b.sha).put("baseline",b.baseline).put("draft",b.draft)
    private fun parseBook(j:JSONObject,name:String=j.getString("name"))=Book(name,j.getString("sha"),j.getString("baseline"),j.getString("draft"))
    private fun trashJson(t:Trash)=JSONObject().put("id",t.id).put("book",t.book).put("volume",t.volume).put("title",t.title).put("block",t.block).put("wholeVolume",t.wholeVolume).put("time",t.time)
    private fun parseTrash(j:JSONObject)=Trash(j.getString("id"),j.getString("book"),j.getString("volume"),j.getString("title"),j.getString("block"),j.getBoolean("wholeVolume"),j.getLong("time"))
    private fun exists(f:AtomicFile)=f.baseFile.exists()||File(f.baseFile.path+".bak").exists()
    private fun readJson(f:AtomicFile)=JSONObject(f.readFully().toString(Charsets.UTF_8))
    private fun put(f:AtomicFile,j:JSONObject){
        check(f.baseFile.parentFile?.let{it.isDirectory||it.mkdirs()}==true)
        val out=f.startWrite()
        try{out.write(j.toString().toByteArray(Charsets.UTF_8));f.finishWrite(out)}catch(e:Exception){f.failWrite(out);throw e}
    }
    private var cached:State?=null
    private fun load():State=cached?:loadDisk().also{cached=it}
    private fun loadDisk():State{
        if(exists(state)){
            val j=readJson(state);val b=j.getJSONArray("books");val t=j.getJSONArray("trash")
            val n=j.optJSONArray("jots")?:JSONArray()
            return State((0 until b.length()).map{parseBook(b.getJSONObject(it))},(0 until t.length()).map{parseTrash(t.getJSONObject(it))},
                (0 until n.length()).map{DiaryJot.fromJson(n.getJSONObject(it))})
        }
        val books=DiaryFormat.books.mapNotNull{name->
            val f=AtomicFile(File(root,name+".json"))
            if(exists(f))parseBook(readJson(f),name) else null
        }
        return State(books,emptyList())
    }
    private fun save(s:State){
        val b=JSONArray();s.books.forEach{b.put(bookJson(it))}
        val t=JSONArray();s.trash.forEach{t.put(trashJson(it))}
        val n=JSONArray();s.jots.forEach{n.put(it.json())}
        put(state,JSONObject().put("books",b).put("trash",t).put("jots",n))
        cached=s
    }
    @Synchronized fun read(name:String):Book?{require(name in DiaryFormat.books);return load().books.firstOrNull{it.name==name}}
    @Synchronized fun books()=load().books
    @Synchronized fun jots()=load().jots.sortedWith(compareByDescending<DiaryJot>{it.date}.thenByDescending{it.created})
    @Synchronized fun acceptRemoteJots(remote:List<DiaryJot>){
        val s=load();val merged=DiaryJotInbox.merge(s.jots,remote)
        if(merged!=s.jots)save(s.copy(jots=merged))
    }
    @Synchronized fun addJot(date:java.time.LocalDate,text:String){
        require(text.isNotBlank()&&text.length<=DiaryJot.MAX_CHARS){"请填入 1 到 20,000 字"}
        val s=load()
        val jot=DiaryJot(java.util.UUID.randomUUID().toString(),date,System.currentTimeMillis(),text)
        save(s.copy(jots=s.jots+jot))
    }
    @Synchronized fun trash()=load().trash.sortedByDescending{it.time}
    @Synchronized fun snapshots(name:String):List<Snapshot>{
        require(name in DiaryFormat.books)
        return File(snapshots,name).listFiles().orEmpty().filter{it.name.endsWith(".json")}.sortedByDescending{it.name}.mapNotNull{f->
            runCatching{val j=readJson(AtomicFile(f));Snapshot(f.name,name,j.getLong("time"),j.getString("reason"),j.getString("draft"))}.getOrNull()
        }
    }
    @Synchronized fun checkpoint(book:Book,reason:String,force:Boolean=true){
        val dir=File(snapshots,book.name)
        val newest=dir.listFiles().orEmpty().filter{it.name.endsWith(".json")}.maxByOrNull{it.name}
        val now=System.currentTimeMillis()
        if(!force&&newest!=null&&now-(newest.name.substringBefore('-').toLongOrNull()?:0L)<60_000)return
        val recent=newest?.let{readJson(AtomicFile(it))}
        if(recent?.optString("draft")==book.draft)return
        val id=now.toString()+"-"+java.util.UUID.randomUUID()+".json"
        put(AtomicFile(File(dir,id)),JSONObject().put("time",now).put("reason",reason).put("draft",book.draft))
        // Recycle bin is independent and never pruned. Retain the latest 30 ordinary snapshots per book.
        dir.listFiles().orEmpty().filter{it.name.endsWith(".json")}.sortedByDescending{it.name}.drop(30).forEach{AtomicFile(it).delete()}
    }
    @Synchronized fun edit(name:String,expected:String,next:String,reason:String="自动保存",force:Boolean=false):Book{
        val old=read(name)?:error("日记尚未下载")
        check(old.draft==expected){"本地日记已变化，请重新打开章节"}
        return editTogether(listOf(old to next),reason,force).single()
    }
    @Synchronized fun editTogether(changes:List<Pair<Book,String>>,reason:String,force:Boolean=true):List<Book>{
        val s=load()
        require(changes.map{it.first.name}.distinct().size==changes.size)
        check(changes.all{(old,_)->s.books.firstOrNull{it.name==old.name}==old}){"本地日记已变化，请重试"}
        val results=changes.map{(old,next)->if(old.draft!=next){checkpoint(old,reason,force);old.copy(draft=next)}else old}
        if(changes.any{it.first.draft!=it.second})save(s.copy(books=s.books.map{b->results.firstOrNull{it.name==b.name}?:b}))
        return results
    }
    @Synchronized fun deleteToTrash(book:Book,section:DiaryFormat.Section?,volume:Int){
        val s=load();check(s.books.firstOrNull{it.name==book.name}==book){"本地日记已变化"}
        val p=DiaryFormat.parse(book.draft)
        val vol=p.volumes.first{it.id==volume}
        val sections=p.sections.filter{it.volume==volume}
        val block=if(section!=null){require(section.chapter&&section in sections);book.draft.substring(section.start,section.end)}
            else book.draft.substring(sections.first().start,sections.last().end)
        val next=if(section!=null)DiaryFormat.deleteChapter(book.draft,section)else DiaryFormat.deleteVolume(book.draft,volume)
        checkpoint(book,"删除前")
        val item=Trash(java.util.UUID.randomUUID().toString(),book.name,vol.title,section?.title?:vol.title,block,section==null,System.currentTimeMillis())
        save(s.copy(books=s.books.map{if(it.name==book.name)it.copy(draft=next)else it},trash=s.trash+item))
    }
    @Synchronized fun restoreTrash(item:Trash,target:Book,volume:Int){
        val s=load();check(item in s.trash&&s.books.firstOrNull{it.name==target.name}==target){"回收站或日记已变化"}
        val next=DiaryFormat.restoreBlock(target.draft,volume,item.block,item.wholeVolume)
        checkpoint(target,"恢复回收站前")
        save(s.copy(books=s.books.map{if(it.name==target.name)it.copy(draft=next)else it},trash=s.trash.filter{it.id!=item.id}))
    }
    @Synchronized fun accept(expected:Book?,next:Book){acceptTogether(listOf(expected to next))}
    @Synchronized fun acceptTogether(changes:List<Pair<Book?,Book>>,syncedJots:Set<String> = emptySet()){
        val s=load()
        check(changes.all{(old,next)->s.books.firstOrNull{it.name==next.name}==old}){"本地日记已变化，保留草稿，请重试"}
        changes.forEach{(old,next)->if(old!=null&&old.draft!=next.draft)checkpoint(old,"远端同步前")}
        val names=changes.map{it.second.name}.toSet()
        save(s.copy(books=s.books.filter{it.name !in names}+changes.map{it.second},
            jots=s.jots.map{if(it.id in syncedJots)it.copy(synced=true)else it}))
    }
}

internal enum class DiaryPullDecision { DOWNLOAD, KEEP, CONFLICT }
internal fun diaryPullDecision(local:DiaryStore.Book?, remoteSha:String, remoteText:String):DiaryPullDecision =
    when {
        local==null -> DiaryPullDecision.DOWNLOAD
        local.sha==remoteSha -> DiaryPullDecision.KEEP
        !local.pending || local.draft==remoteText -> DiaryPullDecision.DOWNLOAD
        else -> DiaryPullDecision.CONFLICT
    }

internal class DiaryRemote(context:Context,private val token:String, private val txtCache: TxtShelfCache.Session? = null) : TxtSource {
    private val client=GitHubClient(context,DIARY_REPO)
    data class RemoteBook(val sha:String,val text:String)
    data class Outcome(val uploaded:Int,val loaded:Int,val errors:List<String>,val jots:Int=0,val financeUpdated:Boolean=false)
    private fun checkPrivate():String{
        require(token.isNotBlank()){"请配置日记仓库 PAT"}
        val info=client.repositoryInfo(token)
        check(info.optString("full_name").equals(DIARY_REPO,true)&&info.optLong("id")==1480750895L&&info.optBoolean("private")&&info.optString("visibility","private")=="private"){
            "仅允许同步指定的私有日记仓库"
        }
        return info.optString("default_branch").also{check(it.isNotBlank()){"日记仓库无默认分支"}}
    }
    private fun path(name:String):String{
        require(name in DiaryFormat.books)
        return "/contents/"+URLEncoder.encode(name+".txt","UTF-8")
    }
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private fun sha(bytes:ByteArray):String{
        val d=MessageDigest.getInstance("SHA-1")
        d.update(("blob "+bytes.size+"\u0000").toByteArray(Charsets.UTF_8))
        return d.digest(bytes).joinToString(""){ "%02x".format(it.toInt() and 255) }
    }
    private companion object {
        const val MAX_GIT_FILE_BYTES=100*1024*1024
    }
    private class MissingFile:java.io.IOException("日记文件不存在")
    private fun readApi(endpoint:String,accept:String,maxBytes:Int):ByteArray {
        val c=(URL(client.repositoryUrl+endpoint).openConnection() as HttpURLConnection).apply{
            instanceFollowRedirects=false;connectTimeout=15000;readTimeout=90000
            setRequestProperty("Authorization","Bearer "+token)
            setRequestProperty("Accept",accept)
            setRequestProperty("X-GitHub-Api-Version","2022-11-28")
        }
        try{
            val code=c.responseCode
            if(code==404)throw MissingFile()
            check(code==200){"读取日记失败 HTTP "+code}
            return c.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream()
                val buf=ByteArray(8192)
                while(true){
                    val n=input.read(buf)
                    if(n<0)break
                    check(out.size().toLong()+n<=maxBytes.toLong()){"远端响应长度超出预期"}
                    out.write(buf,0,n)
                }
                out.toByteArray()
            }
        }finally{c.disconnect()}
    }
    private fun remote(name:String,branch:String):RemoteBook = remoteFile(path(name),branch)?:error("日记文件不存在")
    private fun remoteFile(filePath:String,branch:String,optional:Boolean=false,maxBytes:Int=MAX_GIT_FILE_BYTES,
                           expectedPath:String?=null):RemoteBook?{
        // Object media type also returns metadata for files above 1 MiB, where
        // GitHub omits inline Base64 content. Fetch raw bytes from the immutable blob SHA.
        val metadata=try{readApi(filePath+"?ref="+enc(branch),"application/vnd.github.object+json",4_000_000)}
            catch(e:MissingFile){if(optional)return null else throw e}
        val j=JSONObject(metadata.toString(Charsets.UTF_8))
        check(j.optString("type")=="file"){"不支持的日记文件格式"}
        if (expectedPath != null) {
            check(j.optString("path") == expectedPath && !j.has("target") && !j.has("submodule_git_url"))
        }
        val id=j.getString("sha")
        check(id.matches(Regex("[0-9a-f]{40}"))){"无效的远端文件 SHA"}
        val size=j.getLong("size")
        check(size in 0L..maxBytes.toLong()){"远端文件超过 GitHub 单文件上限"}
        val bytes=if(j.optString("encoding")=="base64") Base64.decode(j.getString("content"),Base64.DEFAULT)
            else readApi("/git/blobs/"+id,"application/vnd.github.raw+json",size.toInt())
        check(bytes.size.toLong()==size){"远端文件长度校验失败"}
        check(sha(bytes)==id){"远端文件校验失败"}
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        check(text.toByteArray(Charsets.UTF_8).contentEquals(bytes)){"原始编码无法无损往返"}
        return RemoteBook(id,text)
    }
    // 纠正线索只读。沿用私有仓库核验、大文件按 SHA 下载及原始字节校验。
    fun corrections(): String? {
        val path = "data/knowledge/atlas/corrections.json"
        return remoteFile("/contents/$path", checkPrivate(), optional = true,
            maxBytes = HorizonCorrections.MAX_BYTES, expectedPath = path)?.text
    }
    // Read-only: txt/ is not a diary book and never enters DiaryStore or its upload queue.
    private fun txtFile(path:String, revision:String):String {
        val endpoint="/contents/"+path.split('/').joinToString("/") { enc(it) }
        return remoteFile(endpoint,checkedSha(revision),optional=true,maxBytes=TxtLibrary.MAX_BYTES)?.text
            ?: throw TxtMissing()
    }
    override fun peekCachedShelf():TxtShelf? = txtCache?.peek()
    override fun cachedShelf():TxtShelf? = txtCache?.read()
    override fun loadShelf():TxtShelf {
        val branch=checkPrivate()
        val head=checkedSha(jsonRequest("GET","/git/ref/heads/"+enc(branch)).getJSONObject("object").getString("sha"))
        val raw=txtFile(TxtLibrary.INDEX,head)
        return TxtLibrary.parse(head,raw).also { txtCache?.write(it,raw) }
    }
    override fun loadChapter(shelf:TxtShelf,chapter:TxtChapter):String =
        readTxt(shelf,TxtLibrary.pathFor(shelf,chapter))

    override fun loadOutline(shelf:TxtShelf,book:TxtBook):String =
        readTxt(shelf,TxtLibrary.outlinePathFor(shelf,book))

    private fun readTxt(shelf:TxtShelf,path:String):String {
        checkPrivate()
        return TxtLibrary.text(txtFile(path,shelf.revision))
    }
    /** Read original inbox and its receipts from the same immutable private commit. */
    private fun jotReceipts(head:String)=remoteFile("/contents/"+enc("碎碎念归档.json"),head,optional=true)?.text.orEmpty()
    fun pullJots(store:DiaryStore){
        val branch=checkPrivate()
        val head=checkedSha(jsonRequest("GET","/git/ref/heads/"+enc(branch)).getJSONObject("object").getString("sha"))
        val inbox=remoteFile("/contents/"+enc("碎碎念.txt"),head,optional=true)?.text.orEmpty()
        store.acceptRemoteJots(DiaryJotInbox.parse(inbox,jotReceipts(head)))
    }
    /** Read historical content at an immutable commit, not the current branch. */
    fun historicalBook(name:String,commit:String):String{
        checkPrivate();require(commit.matches(Regex("[0-9a-f]{40}")))
        return remote(name,commit).text
    }
    private fun jsonRequest(method:String,endpoint:String,body:JSONObject?=null):JSONObject{
        val c=(URL(client.repositoryUrl+endpoint).openConnection() as HttpURLConnection).apply{
            requestMethod=method;instanceFollowRedirects=false;connectTimeout=15000;readTimeout=90000
            setRequestProperty("Authorization","Bearer "+token)
            setRequestProperty("Accept","application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version","2022-11-28")
            if(body!=null){doOutput=true;setRequestProperty("Content-Type","application/json; charset=utf-8")}
        }
        try{
            if(body!=null)c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
            val code=c.responseCode
            check(code in 200..299){"Git 同步失败 HTTP "+code+"；草稿保留"}
            return JSONObject(c.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()})
        }finally{c.disconnect()}
    }
    private fun checkedSha(s:String):String=s.also{check(it.matches(Regex("[0-9a-f]{40}"))){"无效 Git SHA"}}
    private fun validateUpload(book:DiaryStore.Book):ByteArray{
        check(!book.draft.contains(token)&&!Regex("(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})").containsMatchIn(book.draft)){"检测到疑似 GitHub 凭据，已阻止上传"}
        check(DiaryFormat.isStructured(book.draft)){"旧格式草稿保留；请先解决结构迁移冲突"}
        return book.draft.toByteArray(Charsets.UTF_8).also{check(it.size<=MAX_GIT_FILE_BYTES){"超过 GitHub 单文件上限"}}
    }
    data class PullConflict(val expected:DiaryStore.Book,val incoming:RemoteBook,val plan:DiaryPullMerge.Plan)
    data class PullOutcome(val loaded:Int,val merged:Int,val conflicts:List<PullConflict>)
    /** Download from a single Git snapshot without performing any remote writes. */
    fun pullBooks(store:DiaryStore):PullOutcome{
        val branch=checkPrivate()
        val head=checkedSha(jsonRequest("GET","/git/ref/heads/"+enc(branch)).getJSONObject("object").getString("sha"))
        val changes=mutableListOf<Pair<DiaryStore.Book?,DiaryStore.Book>>()
        val conflicts=mutableListOf<PullConflict>()
        var merged=0
        for(name in DiaryFormat.books){
            val local=store.read(name)
            val incoming=remote(name,head)
            when(diaryPullDecision(local,incoming.sha,incoming.text)){
                DiaryPullDecision.DOWNLOAD->changes.add(local to DiaryStore.Book(name,incoming.sha,incoming.text,incoming.text))
                DiaryPullDecision.CONFLICT->{
                    val draft=requireNotNull(local)
                    val plan=DiaryPullMerge.plan(draft.baseline,draft.draft,incoming.text)
                    if(plan.conflicts.isEmpty()){
                        val next=plan.render(emptyList())
                        check(DiaryFormat.isStructured(next)){"《"+name+"》合并后结构无效，本机草稿保留"}
                        changes.add(draft to DiaryStore.Book(name,incoming.sha,incoming.text,next));merged++
                    }else conflicts.add(PullConflict(draft,incoming,plan))
                }
                DiaryPullDecision.KEEP->Unit
            }
        }
        if(changes.isNotEmpty())store.acceptTogether(changes)
        return PullOutcome(changes.size,merged,conflicts)
    }
    /** Apply reviewed hunks locally only, after re-checking the same upstream book. */
    fun applyPullConflicts(store:DiaryStore,decisions:List<Pair<PullConflict,List<DiaryPullMerge.Choice>>>){
        val branch=checkPrivate()
        val head=checkedSha(jsonRequest("GET","/git/ref/heads/"+enc(branch)).getJSONObject("object").getString("sha"))
        val changes=decisions.map{(conflict,choices)->
            val original=conflict.expected
            check(remote(original.name,head).sha==conflict.incoming.sha){"远端日记已变化，请重新下拉"}
            val next=conflict.plan.render(choices)
            check(DiaryFormat.isStructured(next)){"合并后章节结构无效，草稿保留"}
            original to DiaryStore.Book(original.name,conflict.incoming.sha,conflict.incoming.text,next)
        }
        store.acceptTogether(changes)
    }
    /** One non-force Git ref update for every changed book, including cross-book moves. */
    fun sync(store:DiaryStore,includeJots:Boolean=true,onlyJots:Boolean=false,refreshFinance:Boolean=false):Outcome {
        val branch=checkPrivate()
        val ref="/git/ref/heads/"+enc(branch)
        val updateRef="/git/refs/heads/"+enc(branch)
        val head=checkedSha(jsonRequest("GET",ref).getJSONObject("object").getString("sha"))
        val changes=mutableListOf<Pair<DiaryStore.Book?,DiaryStore.Book>>()
        val writes=mutableListOf<DiaryStore.Book>()
        var loaded=0;var recovered=0
        var financeText:String?=null
        for(name in if(onlyJots)emptyList() else DiaryFormat.books){
            val local=store.read(name)
            val remote=remote(name,head)
            if(name=="杂记"&&(refreshFinance||local?.pending==true)){
                financeText=if(local?.pending==true)local.draft else remote.text
            }
            when{
                local==null->{changes.add(null to DiaryStore.Book(name,remote.sha,remote.text,remote.text));loaded++}
                !local.pending->{if(local.sha!=remote.sha){changes.add(local to DiaryStore.Book(name,remote.sha,remote.text,remote.text));loaded++}}
                remote.text==local.draft->{changes.add(local to DiaryStore.Book(name,remote.sha,remote.text,remote.text));recovered++}
                local.sha!=remote.sha->error(name+"：远端与本地均有修改，整批同步停止；草稿保留")
                else->writes.add(local)
            }
        }
        val pendingJots=if(includeJots)store.jots().filterNot{it.synced}.sortedBy{it.created} else emptyList()
        val jotsRemote=if(!includeJots)null else remoteFile("/contents/"+enc("碎碎念.txt"),head,optional=true)
        val jotsCurrent=jotsRemote?.text.orEmpty()
        val jotsNext=DiaryJotInbox.append(jotsCurrent,pendingJots)
        val remoteJots=if(includeJots)DiaryJotInbox.parse(jotsNext,jotReceipts(head)) else emptyList()
        if(includeJots)DiaryJotInbox.merge(store.jots(),remoteJots) // verify UUIDs before any write
        val writeJots=jotsNext!=jotsCurrent
        val summaryPath=FinanceLedger.SUMMARY_PATH
        val summary=financeText?.let(FinanceLedger::summary)
        val writeSummary=summary!=null&&remoteFile("/contents/"+enc(summaryPath),head,optional=true)?.text!=summary
        if(writes.isNotEmpty()||writeJots||writeSummary){
            val tree=JSONArray()
            val parentTree=checkedSha(jsonRequest("GET","/git/commits/"+head).getJSONObject("tree").getString("sha"))
            for(book in writes){
                val bytes=validateUpload(book)
                val blob=checkedSha(jsonRequest("POST","/git/blobs",JSONObject().put("encoding","base64").put("content",Base64.encodeToString(bytes,Base64.NO_WRAP))).getString("sha"))
                check(blob==sha(bytes)){"上传 blob 校验失败"}
                tree.put(JSONObject().put("path",book.name+".txt").put("mode","100644").put("type","blob").put("sha",blob))
                changes.add(book to book.copy(sha=blob,baseline=book.draft))
            }
            if(writeSummary){
                val next=checkNotNull(summary)
                check(!next.contains(token)&&!Regex("(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})").containsMatchIn(next)){"余额表含疑似凭据，未上传"}
                val bytes=next.toByteArray(Charsets.UTF_8)
                val blob=checkedSha(jsonRequest("POST","/git/blobs",JSONObject().put("encoding","base64")
                    .put("content",Base64.encodeToString(bytes,Base64.NO_WRAP))).getString("sha"))
                check(blob==sha(bytes)){"财务余额表上传校验失败"}
                tree.put(JSONObject().put("path",summaryPath).put("mode","100644").put("type","blob").put("sha",blob))
            }
            if(writeJots){
                val bytes=jotsNext.toByteArray(Charsets.UTF_8)
                check(bytes.size<=MAX_GIT_FILE_BYTES){"碎碎念超过 GitHub 单文件上限，本机记录保留"}
                check(!jotsNext.contains(token)&&!Regex("(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})").containsMatchIn(jotsNext)){"碎碎念含疑似 GitHub 凭据，未上传"}
                val blob=checkedSha(jsonRequest("POST","/git/blobs",JSONObject().put("encoding","base64")
                    .put("content",Base64.encodeToString(bytes,Base64.NO_WRAP))).getString("sha"))
                check(blob==sha(bytes)){"碎碎念上传校验失败"}
                tree.put(JSONObject().put("path","碎碎念.txt").put("mode","100644").put("type","blob").put("sha",blob))
            }
            val treeSha=checkedSha(jsonRequest("POST","/git/trees",JSONObject().put("base_tree",parentTree).put("tree",tree)).getString("sha"))
            val commit=checkedSha(jsonRequest("POST","/git/commits",JSONObject().put("message","diary: update "+(writes.map{it.name}+(if(writeJots)listOf("碎碎念") else emptyList())+(if(writeSummary)listOf("财务余额") else emptyList())).joinToString("、")).put("tree",treeSha).put("parents",JSONArray().put(head))).getString("sha"))
            check(jsonRequest("GET",ref).getJSONObject("object").getString("sha")==head){"远端分支已更新，草稿保留"}
            val result=jsonRequest("PATCH",updateRef,JSONObject().put("sha",commit).put("force",false))
            check(result.getJSONObject("object").getString("sha")==commit){"Git 提交回执校验失败"}
        }
        if(changes.isNotEmpty()||pendingJots.isNotEmpty())store.acceptTogether(changes,pendingJots.map{it.id}.toSet())
        if(includeJots)store.acceptRemoteJots(remoteJots)
        return Outcome(writes.size+recovered,loaded,emptyList(),pendingJots.size,writeSummary)
    }
    fun history(page:Int):JSONArray {
        val branch=checkPrivate()
        val c=client.open(client.repositoryUrl+"/commits?sha="+enc(branch)+"&per_page=20&page="+page,token)
        try{return JSONArray(c.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()})}finally{c.disconnect()}
    }
    fun patch(sha:String):String{
        checkPrivate()
        require(sha.matches(Regex("[0-9a-f]{40}")))
        val j=client.getJson("/commits/"+sha,token,8_000_000)
        val files=j.optJSONArray("files")?:return "GitHub 未返回文件差异，请打开原提交"
        return buildString{
            for(i in 0 until files.length()){
                val f=files.getJSONObject(i)
                val name=f.optString("filename")
                if(name !in DiaryFormat.books.map{it+".txt"})continue
                append(name+"  +"+f.optInt("additions")+" / -"+f.optInt("deletions")+"\n")
                append(f.optString("patch").ifBlank{"GitHub 未提供完整补丁，请打开原提交"})
                append("\n\n")
            }
        }.ifBlank{"此提交没有三本日记的文件差异"}
    }
}
