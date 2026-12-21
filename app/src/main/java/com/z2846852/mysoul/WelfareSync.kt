package com.z2846852.mysoul

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.z2846852.mykit.GitHubClient
import com.z2846852.mykit.GitHubRequestStats
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** GitHub-only persistence. Call run on IO; apply and remember the result together on the UI thread. */
internal class WelfareSync(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val token: String,
) {
    data class Item(val id: Int, val category: String, val title: String, val keyword: String?)
    data class Result(
        val selected: Set<Int>,
        val notes: Map<Int, String>,
        val catalog: List<Item>?,
        val uploaded: Boolean,
        val remoteExists: Boolean,
        /** Local changes remain after a pull; this must not be treated as an upload acknowledgement. */
        val dirty: Boolean,
        internal val baseline: String,
    )
    class Conflict(message: String) : IllegalStateException(message)

    fun cachedCatalog(): List<Item>? = runCatching { cache()?.document?.catalog ?: importedCatalog() }.getOrNull()

    private fun importedCatalog(): List<Item>? =
        prefs.getString(TodoMigration.WELFARE_CATALOG, null)?.let {
            TodoMigration.decodeWelfareCatalog(JSONArray(it))
        }

    fun remember(result: Result) {
        prefs.edit().putString(CACHE_KEY, result.baseline).apply()
    }

    fun run(upload: Boolean, selected: Set<Int>, notes: Map<Int, String>, seedCatalog: List<Item>? = null): Result {
        require(token.isNotBlank()) { "请先设置能访问私有 mydiary 的 GitHub PAT" }
        val local = State(selected.toSet(), notes.filterValues { it.isNotBlank() })
        validate(local)
        val saved = cache()
        val client = GitHubClient(context, REPO)
        val branch = privateBranch(client)
        if (saved != null && saved.exists && saved.branch != branch) {
            throw Conflict("mydiary 默认分支已改变，已停止同步；本机勾选和备注保留")
        }
        val remote = readRemote(client, branch)
        if (saved?.exists == true && remote == null) {
            throw Conflict("GitHub 上的福利清单已删除或移走，未重新创建；本机记录保留")
        }
        val remoteState = remote?.document?.state ?: State()
        val imported = importedCatalog()
        val remoteCatalog = remote?.document?.catalog ?: seedCatalog
        // The source can have a private catalog that differs from Todo's seed.
        // Never reinterpret imported wishes or notes as another project in the same slot.
        if (imported != null && remote != null && remoteCatalog != null) {
            checkImportedCatalog(imported, remoteCatalog, local)
        }
        val seed = imported ?: seedCatalog
        val merged = mergeCatalog(saved?.document?.state ?: State(), local, remoteState,
            saved?.document?.catalog ?: seed, remote?.document?.catalog)
        val mustWrite = upload && (remote == null || merged != remoteState || (remote.document.catalog == null && seed != null))
        val doc = remote?.document ?: Document(State(), null, JSONObject().put("schema", 1))
        val catalog = if (mustWrite && doc.catalog == null) seed else doc.catalog
        val raw = if (mustWrite && doc.catalog == null && catalog != null) {
            validateCatalog(catalog)
            JSONObject(doc.raw.toString()).put("catalog", JSONArray(catalog.map { item ->
                JSONObject().put("id", item.id).put("category", item.category).put("title", item.title).apply {
                    item.keyword?.let { put("keyword", it) }
                }
            }))
        } else doc.raw
        if (mustWrite) {
            if (privateBranch(client) != branch) throw Conflict("默认分支已改变，请重新打开后再试")
            put(branch, remote?.sha, raw, merged)
        }
        val baseline = if (mustWrite) merged else remoteState
        val payload = stateInto(raw, baseline)
        val exists = remote != null || mustWrite
        return Result(
            selected = merged.selected,
            notes = merged.notes,
            catalog = catalog,
            uploaded = mustWrite,
            remoteExists = exists,
            dirty = merged != baseline,
            baseline = JSONObject().put("branch", branch).put("exists", exists).put("document", payload).toString(),
        )
    }

    private fun cache(): Cache? {
        val raw = prefs.getString(CACHE_KEY, null) ?: return null
        val json = JSONObject(raw)
        return Cache(json.getString("branch"), json.getBoolean("exists"), parse(json.getJSONObject("document")))
    }

    private fun privateBranch(client: GitHubClient): String {
        val info = client.repositoryInfo(token)
        require(info.optString("full_name").equals(REPO, ignoreCase = true) &&
            info.optBoolean("private") && info.optString("visibility", "private") == "private") {
            "福利清单和备注只允许同步到私有 mydiary"
        }
        return info.optString("default_branch").also { require(it.isNotBlank()) { "mydiary 没有默认分支" } }
    }

    private fun readRemote(client: GitHubClient, branch: String): Remote? {
        val json = try {
            client.getJson("/contents/$PATH?ref=" + URLEncoder.encode(branch, "UTF-8"), token, 512_000)
        } catch (error: GitHubClient.HttpError) {
            if (error.status == 404) return null
            throw error
        }
        require(json.optString("path") == PATH && json.optString("type") == "file" &&
            json.optString("encoding") == "base64" && !json.has("target") && !json.has("submodule_git_url")) {
            "福利清单不是普通 JSON 文件"
        }
        val sha = json.getString("sha")
        require(sha.matches(Regex("[a-f0-9]{40}"))) { "福利清单版本无效" }
        val bytes = Base64.decode(json.getString("content"), Base64.DEFAULT)
        require(bytes.size <= MAX_BYTES) { "福利清单文件过大" }
        return Remote(sha, parse(JSONObject(bytes.toString(Charsets.UTF_8))))
    }

    private fun put(branch: String, sha: String?, raw: JSONObject, state: State) {
        val content = stateInto(raw, state).toString(2).toByteArray(Charsets.UTF_8)
        require(content.size <= MAX_BYTES) { "福利清单文件过大" }
        val body = JSONObject().put("message", "data: sync My Think welfare")
            .put("branch", branch).put("content", Base64.encodeToString(content, Base64.NO_WRAP))
        if (sha != null) body.put("sha", sha)
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val connection = (URL("https://api.github.com/repos/$REPO/contents/$PATH").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "MyThink")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            GitHubRequestStats.record(context, "welfare-write", status)
            if (status == 409 || status == 422) {
                throw Conflict("GitHub 内容已变或拒绝写入，未覆盖；本机记录保留，请重试")
            }
            if (status != 200 && status != 201) {
                throw GitHubClient.HttpError(status, connection.getHeaderField("Retry-After"))
            }
        } finally {
            connection.disconnect()
        }
    }

    private data class Cache(val branch: String, val exists: Boolean, val document: Document)
    private data class Remote(val sha: String, val document: Document)
    private data class Document(val state: State, val catalog: List<Item>?, val raw: JSONObject)
    internal data class State(val selected: Set<Int> = emptySet(), val notes: Map<Int, String> = emptyMap())

    companion object {
        const val REPO = "z2846852/mydiary"
        const val PATH = "data/mythink/welfare.json"
        internal const val CACHE_KEY = "cognition_welfare_remote_baseline_v1"
        private const val MAX_BYTES = 256_000
        private val ids = 1..100

        private fun validate(state: State) {
            require(state.selected.all { it in ids } &&
                state.notes.all { (id, value) -> id in ids && value.length <= 500 }) { "福利记录格式无效" }
        }

        internal fun checkImportedCatalog(old: List<Item>, remote: List<Item>, local: State) {
            val a = old.associateBy { it.id }
            val b = remote.associateBy { it.id }
            val conflict = (local.selected + local.notes.keys).filter { id ->
                val x = a[id]; val y = b[id]
                x == null || y == null || x.title != y.title || x.category != y.category
            }
            if (conflict.isNotEmpty()) {
                throw Conflict("第 "+conflict.sorted().joinToString("、")+" 条心愿的项目已在云端换过，未覆盖两边")
            }
        }

        /** A replaced catalog slot has a new identity. Its remote state is authoritative;
         * the catalog publisher must clear selected/notes for replaced items in the same commit.
         * Local old-slot edits are archived before the new catalog is applied. */
        internal fun mergeCatalog(base: State, local: State, remote: State, oldCatalog: List<Item>?, newCatalog: List<Item>?): State {
            if (oldCatalog == null || newCatalog == null) return merge(base, local, remote)
            val old = oldCatalog.associateBy { it.id }
            val replaced = newCatalog.filter { item ->
                old[item.id]?.let { it.title != item.title || it.category != item.category } ?: true
            }.mapTo(hashSetOf()) { it.id }
            fun withoutOld(state: State) = State(state.selected - replaced, state.notes - replaced)
            return merge(withoutOld(base), withoutOld(local), remote)
        }

        internal fun merge(base: State, local: State, remote: State): State {
            val picked = linkedSetOf<Int>()
            val notes = linkedMapOf<Int, String>()
            val conflicts = mutableListOf<Int>()
            for (id in ids) {
                val checked = resolve(id in base.selected, id in local.selected, id in remote.selected)
                if (checked) picked += id
                val old = base.notes[id]
                val now = local.notes[id]
                val server = remote.notes[id]
                if (old != now && old != server && now != server) {
                    conflicts += id
                } else {
                    resolve(old, now, server)?.let { notes[id] = it }
                }
            }
            if (conflicts.isNotEmpty()) {
                throw Conflict("第 ${conflicts.joinToString("、")} 条备注在本机和 GitHub 都改过，未覆盖任何一方")
            }
            return State(picked, notes)
        }

        private fun <T> resolve(old: T, local: T, remote: T): T = if (local == old) remote else local

        private fun validateCatalog(items: List<Item>) {
            require(items.size == ids.count() && items.map { it.id }.toSet() == ids.toSet()) {
                "福利项目编号须覆盖 1–100，不能重复或删除"
            }
            val groups = items.groupingBy { it.category }.eachCount()
            require(groups.size == 10 && groups.values.all { it == 10 }) { "福利清单应有 10 组，每组 10 项" }
            require(items.all { it.category.trim() == it.category && it.category.length in 1..32 &&
                it.title.trim() == it.title && it.title.length in 1..160 &&
                (it.keyword == null || it.keyword.length in 1..8) }) {
                "GitHub 上的福利项目格式无效"
            }
        }

        private fun parse(raw: JSONObject): Document {
            require(raw.optInt("schema") == 1) { "GitHub 上的福利清单版本不支持" }
            val selected = if (raw.has("selected")) raw.getJSONArray("selected") else JSONArray()
            val picked = (0 until selected.length()).map { selected.getInt(it) }.toSet()
            val notes = if (raw.has("notes")) raw.getJSONObject("notes") else JSONObject()
            val state = State(picked, notes.keys().asSequence().associate { it.toInt() to notes.getString(it) }
                .filterValues { it.isNotBlank() })
            validate(state)
            val catalog = (if (raw.has("catalog")) raw.getJSONArray("catalog") else null)?.let { array ->
                val items = (0 until array.length()).map { index ->
                    val item = array.getJSONObject(index)
                    val id = item.getInt("id")
                    val category = item.getString("category").trim()
                    val title = item.getString("title").trim()
                    val keyword = item.optString("keyword").trim().takeIf { it.isNotBlank() }
                    Item(id, category, title, keyword)
                }
                validateCatalog(items)
                items
            }
            return Document(state, catalog, raw)
        }

        private fun stateInto(raw: JSONObject, state: State): JSONObject =
            JSONObject(raw.toString()).put("selected", JSONArray(state.selected.sorted()))
                .put("notes", JSONObject(state.notes.toSortedMap().mapKeys { it.key.toString() }))
    }
}
