package com.z2846852.mysoul

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant

/**
 * Deliberately limited to user-authored Todo data and non-secret video rules. The
 * Android permission grants, PAT, Windows pair/endpoint, and active backup batch
 * are never read or accepted by this importer. There are no network calls.
 */
internal object TodoMigration {
    const val SCHEMA = "mythink-to-mytodo/v1"
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_ROWS = 5_000
    internal const val WELFARE_CATALOG = "todo_imported_welfare_catalog_v1"
    internal const val WELFARE_PENDING = "todo_imported_welfare_unsynced_v1"

    data class Experiment(val id: String, val at: String, val record: ExperimentRecord)
    data class Baseline(val selected: Set<Int>, val notes: Map<Int,String>, val exists: Boolean, val branch: String)
    data class Welfare(val selected: Set<Int>, val notes: Map<Int, String>, val catalog: List<WelfareSync.Item>?,
                       val baseline: Baseline? = null)
    data class Data(
        val notes: List<HorizonNote> = emptyList(),
        val events: List<HorizonEvent> = emptyList(),
        val horizonConfirmed: List<HorizonEvent> = emptyList(),
        val horizonRemoteSeen: Boolean = false,
        val horizonCatalog: List<HorizonFacts.Entry>? = null,
        val welfare: Welfare? = null,
        val research: Map<ResearchRecords.Key, ResearchRecords.Policy> = emptyMap(),
        val experiments: List<Experiment> = emptyList(),
        val rules: Map<String, AlbumFolderRule> = emptyMap()
    )
    data class Result(val notes: Int, val reactions: Int, val wishes: Int, val research: Int,
                      val experiments: Int, val rules: Int, val catalog: Int) {
        fun summary(): String = "已核对导入：茧房笔记 $notes、反应 $reactions、事实卡 $catalog、心愿 $wishes、研究 $research、实验 $experiments、视频规则 $rules。仅本机保存，未上传。"
    }

    fun readJson(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            require(total <= MAX_BYTES) { "迁移文件超过大小限制" }
            output.write(buf, 0, n)
        }
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(output.toByteArray()))
            .toString().removePrefix("\uFEFF")
    }

    private fun JSONObject.keysSet(): Set<String> = keys().asSequence().toSet()
    private fun JSONObject.shape(required: Set<String>, optional: Set<String> = emptySet()) {
        val names = keysSet()
        require(names.containsAll(required) && names.all { it in required || it in optional }) {
            "迁移文件字段异常；仅支持 My Think 的迁移导出"
        }
    }
    private fun JSONObject.string(key: String): String = get(key) as? String ?: errorShape()
    private fun checkedInt(value: Any): Int {
        require(value is Int || value is Long) { "迁移文件数值格式无效" }
        return (value as Number).toLong().also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()
    }
    private fun checkedLong(value: Any): Long {
        require(value is Int || value is Long) { "迁移文件数值格式无效" }
        return (value as Number).toLong()
    }
    private fun errorShape(): Nothing = throw IllegalArgumentException("迁移文件格式无效")
    private fun <T> JSONArray.rows(max: Int = MAX_ROWS, block: (Int) -> T): List<T> {
        require(length() <= max) { "迁移记录超过数量限制" }
        return List(length(), block)
    }
    private fun <T> JSONObject.optional(key: String, block: JSONObject.() -> T): T? =
        if (has(key)) getJSONObject(key).block() else null

    fun decode(raw: String): Data {
        require(raw.length <= MAX_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "迁移文件超过大小限制" }
        // Cap recursive descent before either platform JSON parser sees the document.
        var depth = 0
        var quoted = false
        var escaped = false
        for (ch in raw) {
            if (quoted) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') quoted = false
            } else when (ch) {
                '"' -> quoted = true
                '{', '[' -> { depth++; require(depth <= 12) { "迁移文件结构异常" } }
                '}', ']' -> { depth--; require(depth >= 0) { "迁移文件结构异常" } }
                '\'', '\\' -> errorShape()
            }
        }
        require(!quoted && depth == 0) { "迁移文件结构异常" }
        return try {
            val tokener = JSONTokener(raw)
            val doc = tokener.nextValue() as? JSONObject ?: errorShape()
            require(tokener.nextClean() == '\u0000') { "迁移文件包含额外内容" }
            doc.shape(setOf("schema"), setOf("horizon","welfare","research","experiments","videoRules"))
            require(doc.string("schema") == SCHEMA) { "不支持的 My Think 迁移版本" }
            val h = doc.optional("horizon") {
                shape(emptySet(), setOf("notes","events","catalog","confirmed","remoteSeen"))
                val notes = if (has("notes")) decodeNotes(getJSONArray("notes")) else emptyList()
                val events = optional("events", ::decodeEvents) ?: emptyList()
                val confirmed = optional("confirmed", ::decodeEvents).orEmpty()
                val seen = if (has("remoteSeen")) get("remoteSeen") as? Boolean ?: errorShape() else false
                val byId = events.associateBy { it.id }
                require(confirmed.all { it == byId[it.id] } && (confirmed.isEmpty() || seen)) {
                    "茧房回执和记录无法对上"
                }
                val catalog = optional("catalog", ::decodeHorizonCatalog)
                Data(notes = notes, events = events, horizonCatalog = catalog, horizonConfirmed=confirmed, horizonRemoteSeen=seen)
            } ?: Data()
            h.copy(
                welfare = doc.optional("welfare", ::decodeWelfare),
                research = doc.optional("research", ::decodeResearch).orEmpty(),
                experiments = if (doc.has("experiments")) decodeExperiments(doc.getJSONArray("experiments")) else emptyList(),
                rules = doc.optional("videoRules", ::decodeRules).orEmpty())
        } catch (_: org.json.JSONException) {
            errorShape()
        }
    }

    private fun decodeNotes(array: JSONArray): List<HorizonNote> {
        val notes = array.rows {
            val r = array.getJSONObject(it)
            r.shape(setOf("id","kind","title","detail"))
            HorizonNote(r.string("id"), HorizonKind.valueOf(r.string("kind")),
                r.string("title"), r.string("detail")).also { n ->
                require(n.id.matches(Regex("[a-zA-Z0-9_-]{1,100}")) && !n.id.startsWith("fact-") &&
                    n.title.isNotBlank() && n.title.length <= 120 &&
                    n.detail.isNotBlank() && n.detail.length <= 2000) { "茧房笔记格式无效" }
            }
        }
        require(notes.distinctBy { it.id }.size == notes.size) { "茧房笔记 ID 重复" }
        return notes
    }

    private fun decodeEvents(value: JSONObject): List<HorizonEvent> {
        value.shape(setOf("schema","events"))
        require(checkedInt(value.get("schema")) == 1)
        val a = value.getJSONArray("events")
        return HorizonHistory.merge(a.rows(HorizonHistory.MAX) {
            val r = a.getJSONObject(it)
            r.shape(setOf("id","card","value","time_ms"))
            HorizonEvent(r.string("id"), r.string("card"), HorizonReaction.valueOf(r.string("value")),
                checkedLong(r.get("time_ms")))
        })
    }

    private fun decodeHorizonCatalog(value: JSONObject): List<HorizonFacts.Entry> {
        value.shape(setOf("schema","facts"))
        require(checkedInt(value.get("schema")) == 1)
        val a = value.getJSONArray("facts")
        a.rows(500) { a.getJSONObject(it).apply {
            val required = setOf("id","keyword","title","detail","source","topic")
            shape(required, setOf("extraSource"))
            required.forEach { k -> string(k) }
            if (has("extraSource")) string("extraSource")
        } }
        return HorizonFacts.parse(value.toString())
    }

    private fun encodeHorizonCatalog(rows: List<HorizonFacts.Entry>) = JSONObject().put("schema", 1)
        .put("facts", JSONArray(rows.map {
            JSONObject().put("id", it.id).put("keyword", it.keyword).put("title", it.title)
                .put("detail", it.detail).put("source", it.source).put("topic", it.topic)
                .apply { it.extraSource?.let { s -> put("extraSource", s) } }
        })).toString()

    private fun decodeWelfare(doc: JSONObject): Welfare {
        doc.shape(setOf("selected","notes"), setOf("catalog","pendingSync","base","baseExists","baseBranch"))
        if (doc.has("pendingSync")) require(doc.get("pendingSync") is Boolean)
        val state = decodeWelfareState(doc)
        val hasBase = listOf("base","baseExists","baseBranch").count(doc::has)
        require(hasBase == 0 || hasBase == 3) { "心愿同步回执不完整" }
        val baseline = if (hasBase == 3) {
            val raw = doc.getJSONObject("base")
            raw.shape(setOf("selected","notes"))
            val base = decodeWelfareState(raw)
            val exists = doc.get("baseExists") as? Boolean ?: errorShape()
            Baseline(base.selected,base.notes,exists,validatedBranch(doc.string("baseBranch"))).also {
                require(exists || (it.selected.isEmpty() && it.notes.isEmpty())) { "心愿同步回执格式无效" }
            }
        } else null
        val catalog = if (doc.has("catalog")) decodeWelfareCatalog(doc.getJSONArray("catalog")) else null
        require((state.selected.isEmpty() && state.notes.isEmpty() && baseline == null) || catalog != null) {
            "心愿缺少项目身份，未导入"
        }
        return Welfare(state.selected,state.notes,catalog,baseline)
    }

    private fun validatedBranch(branch: String): String {
        require(branch.matches(Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,254}")) &&
            !branch.contains("..") && !branch.endsWith('.') && branch.split('/').all {
                it.isNotEmpty() && !it.startsWith('.') && !it.endsWith(".lock")
            }) { "心愿同步分支格式无效" }
        return branch
    }

    private fun decodeWelfareState(doc: JSONObject): WelfareSync.State {
        val a = doc.getJSONArray("selected")
        val picked = a.rows(100) { checkedInt(a.get(it)).also { id -> require(id in 1..100) } }
        require(picked.distinct().size == picked.size) { "心愿编号重复" }
        val raw = doc.getJSONObject("notes")
        val notes = raw.keysSet().associate { key ->
            val id = key.toIntOrNull() ?: errorShape()
            require(id in 1..100 && id.toString() == key)
            id to raw.string(key).also { require(it.isNotBlank() && it.length <= 500) }
        }
        return WelfareSync.State(picked.toSet(), notes)
    }

    internal fun decodeWelfareCatalog(catalog: JSONArray): List<WelfareSync.Item> {
        val items = catalog.rows(100) {
            val row = catalog.getJSONObject(it)
            row.shape(setOf("id","category","title","keyword"))
            WelfareSync.Item(checkedInt(row.get("id")), row.string("category"), row.string("title"), row.string("keyword"))
        }.sortedBy { it.id }
        require(items.map { it.id } == (1..100).toList() &&
            items.groupingBy { it.category }.eachCount().let { it.size == 10 && it.values.all { n -> n == 10 } } &&
            items.all { it.category.length in 1..32 && it.category.trim() == it.category &&
                it.title.length in 1..160 && it.title.trim() == it.title && (it.keyword?.length ?: 0) in 1..8 }) {
            "心愿项目目录格式无效"
        }
        return items
    }

    private fun encodeWelfareCatalog(catalog: List<WelfareSync.Item>) = JSONArray(catalog.map {
        JSONObject().put("id", it.id).put("category", it.category).put("title", it.title).put("keyword", it.keyword)
    }).toString()

    private fun decodeResearch(doc: JSONObject): Map<ResearchRecords.Key, ResearchRecords.Policy> {
        val keys = doc.keysSet()
        require(keys.size <= MAX_ROWS)
        return keys.associate { hash ->
            val row = doc.getJSONObject(hash)
            row.shape(setOf("id","title","category","scope"), setOf("state","note"))
            val key = ResearchRecords.Key(checkedInt(row.get("id")), row.string("title"), row.string("category"))
            require(key.id > 0 && key.title.length in 1..1500 && key.category.length in 1..1500 &&
                hash == key.stable) { "研究资料身份未对上" }
            key to ResearchRecords.Policy(if (row.has("state")) ResearchRecords.State.valueOf(row.string("state")) else null,
                ResearchRecords.Scope.valueOf(row.string("scope")),
                if (row.has("note")) row.string("note").also { require(it.length <= 8_000) } else null)
        }
    }

    private fun decodeExperiments(array: JSONArray): List<Experiment> {
        val rows = array.rows {
            val r = array.getJSONObject(it)
            r.shape(setOf("schema_version","kind","id","captured_at","payload"))
            val id = r.string("id")
            val time = r.string("captured_at")
            require(checkedInt(r.get("schema_version")) == 1 && r.string("kind") == "experiment" &&
                ArchivePath.validId(id) && runCatching { Instant.parse(time).toString() == time }.getOrDefault(false) &&
                time.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T.+Z"))) { "实验归档格式无效" }
            val p = r.getJSONObject("payload")
            val required = setOf("star_id","topic","category","phase")
            val optional = setOf("hypothesis","cost","outcome","feedback","next","cognition")
            p.shape(required, optional)
            checkedInt(p.get("star_id"))
            (p.keysSet() - "star_id").forEach { key -> p.string(key) }
            Experiment(id, time, ExperimentRecord.parse(p))
        }
        return mergeRows(emptyList(), rows, Experiment::id, "实验")
    }

    private fun decodeRules(doc: JSONObject): Map<String, AlbumFolderRule> {
        val keys = doc.keysSet()
        require(keys.size <= MAX_ROWS)
        return keys.associateWith { key ->
            require(key.length <= 1024 && AlbumFolderKey.of(key.substringBefore('/'), key.substringAfter('/', "")) == key) {
                "视频目录规则路径无效"
            }
            AlbumFolderRule.valueOf(doc.string(key))
        }.filterValues { it != AlbumFolderRule.Ask }
    }

    private fun <K,V> mergeMaps(existing: Map<K,V>, next: Map<K,V>, label: String): Map<K,V> {
        require(next.all { (k,v) -> k !in existing || existing[k] == v }) {
            label + "与本机记录冲突，未覆盖"
        }
        return existing + next
    }
    private fun <T,K> mergeRows(old: List<T>, next: List<T>, key: (T) -> K, label: String): List<T> {
        val rows = linkedMapOf<K,T>()
        for (row in old + next) {
            val prior = rows.putIfAbsent(key(row), row)
            require(prior == null || prior == row) { label + "与本机记录冲突，未覆盖" }
            require(rows.size <= MAX_ROWS) { label + "超过本版数量限制" }
        }
        return rows.values.toList()
    }
    fun merge(old: Data, next: Data): Data {
        require(old.welfare == null || next.welfare == null || old.welfare == next.welfare) {
            "Todo 已有不同的心愿设置，未覆盖；先保留两边的数据"
        }
        require(old.horizonCatalog == null || next.horizonCatalog == null || old.horizonCatalog == next.horizonCatalog) {
            "Todo 已有不同的茧房事实卡目录，未覆盖"
        }
        return Data(
            notes = mergeRows(old.notes,next.notes,HorizonNote::id,"茧房笔记"),
            events = HorizonHistory.merge(old.events,next.events),
            horizonConfirmed = HorizonHistory.merge(old.horizonConfirmed,next.horizonConfirmed),
            horizonRemoteSeen = old.horizonRemoteSeen || next.horizonRemoteSeen,
            horizonCatalog = old.horizonCatalog ?: next.horizonCatalog, welfare = old.welfare ?: next.welfare,
            research = mergeMaps(old.research,next.research,"研究资料"),
            experiments = mergeRows(old.experiments,next.experiments,Experiment::id,"实验"),
            rules = mergeMaps(old.rules,next.rules,"视频规则"))
    }

    /**
     * Validate all sections and conflicts before writing any of them. Existing
     * records are not removed. If storage fails midway, the original export
     * and Think remain available; applying the same export is idempotent.
     */
    @Synchronized fun importFrom(context: Context, raw: String): Result {
        val next = decode(raw)
        val c = context.applicationContext
        val horizonPrefs = c.getSharedPreferences("horizon_notes", Context.MODE_PRIVATE)
        val soulPrefs = c.getSharedPreferences("soul", Context.MODE_PRIVATE)
        val rulePrefs = c.getSharedPreferences("local_album_backup_folder_rules", Context.MODE_PRIVATE)
        val horizon = HorizonLocal(c)
        val archive = Archive(c)
        val currentHorizon = horizon.state()
        val currentNotes = HorizonNotes.decode(horizonPrefs.getString("notes","[]") ?: "[]")
        val currentCatalog = horizonPrefs.getString("facts_catalog_v1",null)?.let(HorizonFacts::parse)
        val currentWelfare = if (next.welfare != null &&
            (soulPrefs.contains(WelfareSyncJobs.SELECTED) || soulPrefs.contains(WelfareSyncJobs.NOTES) ||
            soulPrefs.contains(WELFARE_CATALOG) || soulPrefs.contains(WelfareSync.CACHE_KEY))) {
            val base = soulPrefs.getString(WelfareSync.CACHE_KEY,null)?.let { raw ->
                val saved = JSONObject(raw)
                val doc = saved.getJSONObject("document")
                val state = decodeWelfareState(JSONObject().put("selected",doc.optJSONArray("selected") ?: JSONArray())
                    .put("notes",doc.optJSONObject("notes") ?: JSONObject()))
                Baseline(state.selected,state.notes,saved.getBoolean("exists"),saved.getString("branch"))
            }
            Welfare(WelfareSyncJobs.selected(soulPrefs), WelfareSyncJobs.notes(soulPrefs),
                WelfareHistory.catalog(c,soulPrefs).map { WelfareSync.Item(it.id,it.category,it.title,it.keyword) }.sortedBy { it.id },
                base)
        } else null
        val old = Data(notes=currentNotes,events=currentHorizon.events,horizonCatalog=currentCatalog,
            horizonConfirmed=currentHorizon.confirmed,horizonRemoteSeen=currentHorizon.remoteSeen,
            welfare=currentWelfare,research=ResearchRecords.policies(soulPrefs),
            experiments=if (next.experiments.isNotEmpty()) decodeExperiments(JSONArray(archive.entries("experiment"))) else emptyList(),
            rules=AlbumFolderRules(c).read().filterValues { it != AlbumFolderRule.Ask })
        val merged = merge(old,next)
        if (next.welfare != null) require(!WelfareSyncJobs.busy) { "心愿正在同步，请稍后重试" }

        if (merged.notes != old.notes || merged.events != old.events || merged.horizonCatalog != old.horizonCatalog ||
            merged.horizonConfirmed != old.horizonConfirmed || merged.horizonRemoteSeen != old.horizonRemoteSeen) {
            val edit = horizonPrefs.edit()
            if (merged.notes != old.notes) edit.putString("notes", HorizonNotes.encode(merged.notes))
            if (merged.events != old.events || merged.horizonConfirmed != old.horizonConfirmed ||
                merged.horizonRemoteSeen != old.horizonRemoteSeen) edit.putString("reaction_state_v1", JSONObject()
                .put("local", JSONObject(HorizonHistory.encode(merged.events)))
                .put("confirmed", JSONObject(HorizonHistory.encode(merged.horizonConfirmed)))
                .put("seen",merged.horizonRemoteSeen).toString())
            if (merged.horizonCatalog != old.horizonCatalog) merged.horizonCatalog?.let {
                edit.putString("facts_catalog_v1",encodeHorizonCatalog(it)).putBoolean("facts_catalog_verified_remote_v2", false)
            }
            check(edit.commit()) { "本机茧房保存失败，可重试" }
        }
        if (merged.welfare != old.welfare) merged.welfare?.let {
            if (it.catalog != null) {
                val edit = soulPrefs.edit().putStringSet(WelfareSyncJobs.SELECTED,it.selected.map(Int::toString).toSet())
                    .putString(WelfareSyncJobs.NOTES,JSONObject(it.notes.mapKeys { (k,_) -> k.toString() }).toString())
                    .putString(WELFARE_CATALOG,encodeWelfareCatalog(it.catalog))
                    .putBoolean(WELFARE_PENDING,true)
                    .putLong("welfare_last_edit",System.currentTimeMillis())
                    .putString(WelfareSyncJobs.STATUS,"本机已导入；请核对后手动同步")
                it.baseline?.let { base ->
                    val doc = JSONObject().put("schema",1).put("selected",JSONArray(base.selected.sorted()))
                        .put("notes",JSONObject(base.notes.mapKeys { (k,_) -> k.toString() }))
                        .put("catalog",JSONArray(encodeWelfareCatalog(it.catalog)))
                    edit.putString(WelfareSync.CACHE_KEY,JSONObject().put("branch",base.branch)
                        .put("exists",base.exists).put("document",doc).toString())
                }
                check(edit.commit()) { "本机心愿保存失败，可重试" }
            }
        }
        if (merged.research != old.research) ResearchRecords.save(soulPrefs,merged.research)
        if (merged.rules != old.rules) {
            val edit = rulePrefs.edit()
            next.rules.forEach { (key,value) -> edit.putString(key,value.name) }
            check(edit.commit()) { "本机视频规则保存失败，可重试" }
        }
        val oldExperimentIds = old.experiments.mapTo(hashSetOf()) { it.id }
        merged.experiments.filter { it.id !in oldExperimentIds }.forEach {
            archive.save("experiment",it.record.payload(),it.id,it.at)
        }
        return Result(next.notes.size,next.events.size,next.welfare?.let { (it.selected + it.notes.keys).size } ?: 0,
            next.research.size,next.experiments.size,next.rules.size,next.horizonCatalog?.size ?: 0)
    }
}
