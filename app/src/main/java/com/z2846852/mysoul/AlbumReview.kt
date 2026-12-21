package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** A review label is never a machine prediction promoted to a decision. */
internal enum class ReviewGroup(val key: String, val title: String) {
    NONE("none", "未检出"), ORDINARY("ordinary", "普通部位"), PRIVATE("private", "私密");

    companion object {
        fun parse(key: String): ReviewGroup = entries.firstOrNull { it.key == key } ?: throw AlbumProtocolError()
    }
}

internal enum class ReviewFilter(val key: String, val title: String) {
    PENDING("pending", "待确认"), DONE("done", "已确认"), ALL("all", "全部"),
    NONE("none", "未检出"), ORDINARY("ordinary", "普通部位"), PRIVATE("private", "私密");

    fun path(cursor: String?, limit: Int = 24): String {
        val status = if (this == PENDING || this == DONE) key else "all"
        val category = if (ReviewGroup.entries.any { it.key == key }) key else "all"
        val suffix = cursor?.let {
            require(it.length in 1..1024)
            "&cursor=" + URLEncoder.encode(it, "UTF-8")
        }.orEmpty()
        return "/v1/review?limit=$limit&category=$category&status=$status$suffix"
    }
}

internal data class ReviewChoice(val group: ReviewGroup?, val labels: Set<String>) {
    fun toggle(key: String) = copy(labels = if (key in labels) labels - key else labels + key)
    fun describe(names: Map<String, String>) =
        (group?.title ?: "未分类") + if (labels.isEmpty()) "" else " · " + labels.joinToString("、") { names.getValue(it) }
}

internal data class ReviewItem(
    val id: String, val numbers: List<Int>, val revision: Long,
    val human: ReviewChoice, val draft: ReviewChoice
) {
    val done get() = human.group != null
    val hasDraft get() = draft.group != null || draft.labels.isNotEmpty()
    val number get() = numbers.firstOrNull()?.let { "#$it" } ?: "图 · " + id.take(5)
    val badge get() = when {
        done -> "已确认 · " + human.group?.title
        hasDraft -> "AI 初标 · " + (draft.group?.title ?: "看不准")
        else -> "待判断"
    }

    companion object {
        private val allowedId = Regex("[a-f0-9]{32}")
        fun path(id: String, thumb: Boolean = false): String {
            require(id.matches(allowedId))
            return (if (thumb) "/v1/review/thumb/" else "/v1/review/") + id
        }

        fun parse(row: JSONObject, names: Map<String, String>, expected: String? = null): ReviewItem {
            val id = row.getString("id")
            require(id.matches(allowedId) && (expected == null || id == expected))
            fun choice(group: String, tags: String): ReviewChoice {
                val value = if (row.isNull(group)) null else ReviewGroup.parse(row.getString(group))
                val array = row.getJSONArray(tags)
                require(array.length() <= names.size)
                val labels = List(array.length()) { array.getString(it) }.toSet()
                require(labels.size == array.length() && names.keys.containsAll(labels))
                return ReviewChoice(value, labels)
            }
            val confirmed = choice("category", "labels")
            val draft = choice("draftCategory", "draftLabels")
            val revision = row.getLong("revision").also { require(it >= 0) }
            val numbers = row.getJSONArray("numbers").let { array ->
                List(array.length()) { array.getInt(it).also { n -> require(n > 0) } }
            }
            require(row.getString("status") == if (confirmed.group == null) "pending" else "done")
            // Legacy desktop records may have fine labels but no coarse decision yet.
            return ReviewItem(id, numbers, revision, confirmed, draft)
        }
    }
}

/** Local changes survive a refresh. A changed desktop decision cannot be overwritten
 * until the user has seen it and explicitly discarded/reconciled their edits. */
internal class ReviewEdit(var item: ReviewItem) {
    var selected = item.human
    val dirty get() = selected != item.human
    var conflict: ReviewItem? = null
        private set
    var uncertain = false
    val canConfirm get() = conflict == null && !uncertain && selected.group != null && dirty
    fun update(fresh: ReviewItem) {
        require(fresh.id == item.id)
        uncertain = false
        if (dirty && (fresh.revision != item.revision || fresh.human != item.human)) {
            conflict = fresh
        } else {
            if (!dirty) selected = fresh.human
            item = fresh
            conflict = null
        }
    }
    fun loadLatest(keepMine: Boolean = false) {
        item = checkNotNull(conflict)
        if (!keepMine) selected = item.human
        conflict = null
    }
    fun request(names: Map<String, String>): ByteArray {
        require(canConfirm && names.keys.containsAll(selected.labels))
        return JSONObject().put("revision", item.revision).put("category", checkNotNull(selected.group).key)
            .put("labels", JSONArray(selected.labels.toList())).put("confirmed", true)
            .toString().toByteArray(Charsets.UTF_8)
    }
}

internal data class ReviewPage(
    val items: List<ReviewItem>, val next: String?, val names: Map<String, String>,
    val counts: Map<String, Int>, val unavailable: Int
) {
    val summary get() = "已确认 " + counts["done"] + " / " + counts["all"] + " · 待确认 " + counts["pending"] +
        if (unavailable > 0) " · 不可用 " + unavailable else ""

    companion object {
        fun parse(body: String, cursor: String?, filter: ReviewFilter, limit: Int = 24): ReviewPage {
            val data = JSONObject(body)
            val labels = data.getJSONArray("labels")
            require(labels.length() in 1..80)
            val names = linkedMapOf<String, String>()
            repeat(labels.length()) {
                val label = labels.getJSONObject(it)
                val key = label.getString("key")
                val name = label.getString("name")
                require(key.matches(Regex("[A-Za-z0-9_-]{1,64}")) &&
                    name.matches(Regex("[一-龥A-Za-z0-9 （）()_-]{1,24}")) && names.put(key, name) == null)
            }
            val totals = data.getJSONObject("counts")
            val counts = ReviewFilter.entries.associate { it.key to totals.getInt(it.key).also { n -> require(n >= 0) } }
            val array = data.getJSONArray("items")
            require(limit in 1..100 && array.length() <= limit)
            val items = List(array.length()) { ReviewItem.parse(array.getJSONObject(it), names) }
            require(items.map { it.id }.distinct().size == items.size)
            require(items.all {
                when (filter) {
                    ReviewFilter.ALL -> true
                    ReviewFilter.PENDING -> !it.done
                    ReviewFilter.DONE -> it.done
                    else -> it.human.group?.key == filter.key
                }
            })
            val next = if (data.isNull("next")) null else data.getString("next")
            require(next == null || (next.length in 1..1024 && next != cursor && items.isNotEmpty()))
            return ReviewPage(items, next, names, counts, totals.optInt("unavailable", 0))
        }
    }
}

internal fun reviewFailure(error: Throwable): String = when ((error as? AlbumHttpError)?.status) {
    403 -> "电脑尚未授权复核，请在电脑端开启共享。普通相册仍可用。"
    404 -> "电脑未提供复核或该照片已移出，请刷新或更新 Windows 相册。"
    409 -> "电脑上的记录已更新，请核对最新结果。"
    503 -> "电脑正在准备复核列表，请稍后刷新。"
    else -> AlbumDiagnostics.reason(error)
}
