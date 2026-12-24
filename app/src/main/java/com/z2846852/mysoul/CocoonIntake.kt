package com.z2846852.mysoul
import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Original evidence transfer, not AI-generated facts. Same content => same immutable filename.
 * Only this private repo's ID/name/visibility is allowed. No credential, preference dump or unrelated notes. */
internal object CocoonIntake {
    const val PATH = "data/cocoon/graph-intake-v1"
    const val KIND = "cocoon.graph-intake"
    const val MAX = 8_000_000
    private const val ROOT = "https://api.github.com/repos/z2846852/mydiary"
    fun digest(raw: String) = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    fun pack(app: String, notes: String, events: String, confirmed: String, seen: Boolean, catalog: JSONArray,
             marks: JSONObject, links: JSONArray = JSONArray(), original:JSONObject?=null): String {
        require(app in setOf("com.z2846852.mytodo","com.z2846852.mythink","private-diary"))
        val body = JSONObject().put("source_app", app)
            .put("notes", JSONArray(notes)).put("reactions", JSONObject(events))
            .put("confirmed_reactions", JSONObject(confirmed)).put("remote_history_seen", seen)
            .put("catalog", catalog).put("legacy_marks", marks).put("linked_actions", links)
            .put("private_catalog_ref", "data/cocoon/facts-v1.json").put("private_history_ref", "data/cocoon/reactions-v1.json")
        if(original!=null)body.put("raw_source",original)
        val raw=body.toString()
        return JSONObject().put("schema",1).put("kind",KIND).put("sha256",digest(raw)).put("payload_json",raw).toString()
    }
    data class Payload(val sha:String,val source:String,val body:JSONObject,val raw:String)
    fun parse(raw:String):Payload {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX)
        val j=JSONObject(raw);require(j.getInt("schema")==1 && j.getString("kind")==KIND)
        val payload=j.getString("payload_json");val sha=j.getString("sha256");require(digest(payload)==sha)
        val b=JSONObject(payload);val source=b.getString("source_app")
        require(source in setOf("com.z2846852.mytodo","com.z2846852.mythink","private-diary"))
        HorizonNotes.decode(b.getJSONArray("notes").toString())
        HorizonHistory.decode(b.getJSONObject("reactions").toString())
        HorizonHistory.decode(b.getJSONObject("confirmed_reactions").toString())
        require(b.getJSONArray("catalog").length()<=500)
        val facts=b.getJSONArray("catalog")
        if(facts.length()>0) HorizonFacts.parse(JSONObject().put("schema",1).put("facts",facts).toString())
        b.getJSONObject("legacy_marks");b.getJSONArray("linked_actions")
        return Payload(sha,source,b,raw)
    }
    fun facts(entries:List<HorizonFacts.Entry>)=JSONArray().apply {
        entries.sortedBy{it.id}.forEach{e->put(JSONObject().put("id",e.id).put("keyword",e.keyword)
            .put("title",e.title).put("detail",e.detail).put("source",e.source)
            .put("extraSource",e.extraSource.orEmpty()).put("topic",e.topic))}
    }
    fun capture(context:Context,source:String,entries:List<HorizonFacts.Entry>,links:JSONArray=JSONArray()):String {
        val p=context.getSharedPreferences("horizon_notes",Context.MODE_PRIVATE)
        val state=HorizonLocal(context).state()
        val notes=HorizonNotes.decode(p.getString("notes",null)?:"[]")
        // These are the only source keys eligible for archival; never serialize all preferences.
        val original=JSONObject()
        for(k in listOf("notes","reaction_state_v1","facts_catalog_v1"))p.getString(k,null)?.let{original.put(k,it)}
        if(p.contains("facts_catalog_verified_remote_v2"))original.put("facts_catalog_verified_remote_v2",p.getBoolean("facts_catalog_verified_remote_v2",false))
        val legacy=JSONObject()
        p.all.toSortedMap().forEach{(k,v)->if(k.startsWith("marks:")&&v is Int)legacy.put(k,v)}
        return pack(source,HorizonNotes.encode(notes),HorizonHistory.encode(state.events),
            HorizonHistory.encode(state.confirmed),state.remoteSeen,facts(entries),legacy,links,original)
    }
    private fun dir(c:Context)=File(c.noBackupFilesDir,"cocoon-graph-intake-v1").apply{mkdirs()}
    fun captureTodo(c:Context):Payload = retain(c,capture(c,ActionBridge.TODO,HorizonLocal(c).catalog(),TodoTaskStore(c).legacyGraphLinks()))
    fun openSnapshot(c:Context,sha:String):android.os.ParcelFileDescriptor {
        require(sha.matches(Regex("[0-9a-f]{64}")))
        val file=File(dir(c),sha+".json")
        require(file.isFile && file.length()<=MAX)
        val p=parse(String(AtomicFile(file).readFully(),Charsets.UTF_8))
        require(p.sha==sha && p.source==ActionBridge.TODO && hasData(p))
        return android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    }
    @Synchronized fun retain(c:Context,raw:String):Payload {
        val item=parse(raw);val f=AtomicFile(File(dir(c),item.sha+".json"))
        if(f.baseFile.exists()){
            require(parse(String(f.readFully(),Charsets.UTF_8)).sha==item.sha)
            return item
        }
        val out=f.startWrite()
        try{out.write(raw.toByteArray(Charsets.UTF_8));f.finishWrite(out)}catch(e:Exception){f.failWrite(out);throw e}
        return item
    }
    fun held(c:Context)=dir(c).listFiles().orEmpty().filter{it.name.matches(Regex("[0-9a-f]{64}\\.json"))}
        .sortedBy{it.name}.asSequence().map{f->parse(String(AtomicFile(f).readFully(),Charsets.UTF_8))}
    fun hasData(p:Payload)=p.body.getJSONArray("notes").length()>0||p.body.getJSONArray("catalog").length()>0||
        p.body.getJSONObject("reactions").getJSONArray("events").length()>0||p.body.getJSONObject("legacy_marks").length()>0||p.body.getJSONArray("linked_actions").length()>0
    class PrivateRepo(private val token:String){
        private fun req(path:String,raw:Boolean=false,body:JSONObject?=null,optional:Boolean=false):String?{
            require(token.isNotBlank())
            val c=(URL(ROOT+path).openConnection() as HttpURLConnection).apply{
                instanceFollowRedirects=false;connectTimeout=15000;readTimeout=40000
                setRequestProperty("Authorization","Bearer "+token)
                setRequestProperty("Accept",if(raw)"application/vnd.github.raw+json" else "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version","2022-11-28")
                setRequestProperty("User-Agent","MyApps-Graph-Intake")
                if(body!=null){requestMethod="PUT";doOutput=true;setRequestProperty("Content-Type","application/json; charset=utf-8")}
            }
            try{
                if(body!=null)c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
                val status=c.responseCode;if(optional&&status==404)return null
                check(status in 200..299){"私有资料同步失败（HTTP "+status+"）"}
                return c.inputStream.use{ins->
                    val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
                    while(true){val n=ins.read(buf);if(n<0)break;require(out.size()+n<=MAX);out.write(buf,0,n)}
                    String(out.toByteArray(),Charsets.UTF_8)
                }
            }finally{c.disconnect()}
        }
        private val branch by lazy {
            val v=JSONObject(req("")!!)
            check(v.optString("full_name").equals("z2846852/mydiary",true)&&v.optLong("id")==1480750895L&&
                v.optBoolean("private")&&v.optString("visibility","private")=="private"){"不是已确认的私有日记仓库，未传输"}
            v.getString("default_branch").also{require(it.isNotBlank())}
        }
        private fun ref()="?ref="+URLEncoder.encode(branch,"UTF-8")
        private fun content(path:String,optional:Boolean=true)=req("/contents/"+path+ref(),raw=true,optional=optional)
        fun upload(p:Payload){
            val path=PATH+"/"+p.sha+".json"
            val old=content(path)
            if(old!=null){require(parse(old).sha==p.sha);return}
            val body=JSONObject().put("message","data: retain original Cocoon evidence for graph")
                .put("branch",branch).put("content",android.util.Base64.encodeToString(p.raw.toByteArray(Charsets.UTF_8),android.util.Base64.NO_WRAP))
            try{req("/contents/"+path,body=body)}catch(e:Exception){if(content(path)?.let(::parse)?.sha!=p.sha)throw e}
            check(content(path)?.let(::parse)?.sha==p.sha){"迁移副本未通过回读验证"}
        }
        fun download(c:Context){
            val rows=req("/contents/"+PATH+ref(),optional=true)?.let(::JSONArray)?:return
            for(i in 0 until rows.length()){
                val x=rows.getJSONObject(i);val n=x.getString("name")
                if(x.optString("type")!="file"||!n.matches(Regex("[0-9a-f]{64}\\.json"))||x.optString("path")!=PATH+"/"+n)continue
                val expected=n.removeSuffix(".json")
                if(File(dir(c),n).exists())continue
                val raw=content(PATH+"/"+n,false)!!
                require(parse(raw).sha==expected);retain(c,raw)
            }
        }
        fun oldSources():String {
            val f=content("data/cocoon/facts-v1.json")?.let(HorizonFacts::parse).orEmpty()
            val r=content("data/cocoon/reactions-v1.json")?.let(HorizonHistory::decode).orEmpty()
            return pack("private-diary","[]",HorizonHistory.encode(r),HorizonHistory.encode(r),true,facts(f),JSONObject())
        }
    }
}
