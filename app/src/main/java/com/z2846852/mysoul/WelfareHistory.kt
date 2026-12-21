package com.z2846852.mysoul

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Device-private, append-only snapshots. Catalog bodies are stored only when they change. */
internal object WelfareHistory {
    private const val KEY = "welfare_history_v1"
    data class Snapshot(val time: Long, val catalog: List<WelfareCatalog.Option>, val lit: Set<Int>, val notes: Map<Int, String>)
    data class Change(val on: List<String>, val off: List<String>, val catalogChanged: Boolean)
    fun diff(before: Snapshot, after: Snapshot): Change {
        // IDs alone are not identities across a catalog replacement.
        fun lights(s: Snapshot) = s.catalog.filter { it.id in s.lit }.associateBy { Triple(it.id, it.category, it.title) }
        val old = lights(before)
        val new = lights(after)
        return Change(new.filterKeys { it !in old }.values.map { it.title },
            old.filterKeys { it !in new }.values.map { it.title }, before.catalog != after.catalog)
    }
    fun catalog(context: Context, prefs: SharedPreferences): List<WelfareCatalog.Option> =
        WelfareSync(context.applicationContext, prefs, "").cachedCatalog()?.map {
            WelfareCatalog.Option(it.id, it.category, it.title, it.keyword?.take(3)?.takeIf(String::isNotBlank) ?: it.title.take(3))
        } ?: WelfareCatalog.options

    fun capture(context: Context, prefs: SharedPreferences) {
        record(prefs, Snapshot(System.currentTimeMillis(), catalog(context, prefs),
            WelfareSyncJobs.selected(prefs), WelfareSyncJobs.notes(prefs)))
    }

    private fun decode(array: JSONArray): List<Snapshot> {
        var catalog = emptyList<WelfareCatalog.Option>()
        return (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            obj.optJSONArray("catalog")?.let { items ->
                catalog = (0 until items.length()).map { k ->
                    val item = items.getJSONObject(k)
                    WelfareCatalog.Option(item.getInt("id"), item.getString("category"), item.getString("title"), item.getString("keyword"))
                }
            }
            val lit = obj.getJSONArray("lit")
            val notes = obj.getJSONObject("notes")
            Snapshot(obj.getLong("time"), catalog, (0 until lit.length()).map { lit.getInt(it) }.toSet(),
                notes.keys().asSequence().associate { it.toInt() to notes.getString(it) })
        }
    }

    fun read(prefs: SharedPreferences): List<Snapshot> = decode(JSONArray(prefs.getString(KEY, "[]") ?: "[]"))

    private fun record(prefs: SharedPreferences, next: Snapshot) {
        val array = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
        val previous = decode(array).lastOrNull()
        if (previous != null && previous.catalog == next.catalog && previous.lit == next.lit && previous.notes == next.notes) return
        val obj = JSONObject().put("time", next.time).put("lit", JSONArray(next.lit.sorted()))
            .put("notes", JSONObject(next.notes.mapKeys { it.key.toString() }))
        if (previous?.catalog != next.catalog) obj.put("catalog", JSONArray(next.catalog.map {
            JSONObject().put("id", it.id).put("category", it.category).put("title", it.title).put("keyword", it.keyword)
        }))
        array.put(obj)
        prefs.edit().putString(KEY, array.toString()).apply()
    }
}
