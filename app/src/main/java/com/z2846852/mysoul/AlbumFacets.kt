package com.z2846852.mysoul

import org.json.JSONObject

/** Counts are for the entire authorised folder, never the thumbnails currently loaded. */
internal data class AlbumChoice(val id: String, val label: String, val count: Int)
internal data class AlbumFacet(val key: String, val label: String, val options: List<AlbumChoice>)
internal data class AlbumFacets(
    val total: Int,
    val indexing: Boolean,
    val indexError: Boolean,
    val facets: List<AlbumFacet>
) {
    /** A selection is valid only against the complete catalogue that supplied it. */
    fun select(values: Map<String, String>): AlbumFilters {
        require(values.all { (key, id) -> facets.any { it.key == key && it.options.any { item -> item.id == id } } })
        return AlbumFilters(values.toMap())
    }

    companion object {
        const val MAX_BYTES = 256 * 1024
        private fun label(obj: JSONObject): String {
            val text = obj.get("label") as? String ?: throw AlbumProtocolError()
            require(text.isNotBlank() && text.codePointCount(0, text.length) <= 64 &&
                text.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
            return text
        }

        fun parse(text: String): AlbumFacets {
            val body = JSONObject(text)
            val total = body.get("total") as? Int ?: throw AlbumProtocolError()
            val indexing = body.get("indexing") as? Boolean ?: throw AlbumProtocolError()
            val failed = body.get("indexError") as? Boolean ?: throw AlbumProtocolError()
            val list = body.getJSONArray("facets")
            require(total >= 0 && !(indexing && failed) && list.length() <= 32)
            val seen = mutableSetOf<String>()
            val facets = mutableListOf<AlbumFacet>()
            for (i in 0 until list.length()) {
                val row = list.getJSONObject(i)
                val key = row.get("key") as? String ?: throw AlbumProtocolError()
                if (key !in AlbumFilters.KEYS) continue // No unknown query parameters from response data.
                require(seen.add(key))
                val options = row.getJSONArray("options")
                require(options.length() <= 2048)
                val ids = mutableSetOf<String>()
                val choices = List(options.length()) { index ->
                    val item = options.getJSONObject(index)
                    val id = item.get("id") as? String ?: throw AlbumProtocolError()
                    val count = item.get("count") as? Int ?: throw AlbumProtocolError()
                    require(id.matches(AlbumFilters.ID) && ids.add(id) && count in 0..total)
                    AlbumChoice(id, label(item), count)
                }.filter { it.count > 0 }
                if (choices.isNotEmpty()) facets.add(AlbumFacet(key, label(row), choices))
            }
            return AlbumFacets(total, indexing, failed, facets)
        }
    }
}

/** Single choice per dimension. Stable query form for the first and subsequent pages. */
internal class AlbumFilters(values: Map<String, String> = emptyMap()) {
    val values = values.toMap()
    val active get() = values.isNotEmpty()
    init {
        require(values.all { (key, id) -> key in KEYS && id.matches(ID) })
    }

    fun query(): String = buildString {
        for (key in KEYS) values[key]?.let { append('&').append(key).append('=').append(it) }
    }

    // Refuse a first page, empty result or cursor page from a server that silently ignored a filter.
    fun verify(response: JSONObject) {
        if (!active && !response.has("appliedFilters")) return
        val echoed = response.optJSONObject("appliedFilters") ?: throw AlbumProtocolError()
        if (echoed.length() != values.size || values.any { (key, id) -> echoed.opt(key) != id })
            throw AlbumProtocolError()
    }

    companion object {
        val KEYS = listOf("month", "device", "category", "format", "size")
        val ID = Regex("[a-zA-Z0-9_-]{1,64}")
        val NONE = AlbumFilters()
    }
}
