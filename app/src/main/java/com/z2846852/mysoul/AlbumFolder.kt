package com.z2846852.mysoul

import org.json.JSONObject

internal data class AlbumFolder(val id: String, val name: String, val primary: Boolean) {
    init {
        require(id.matches(Regex("[a-f0-9]{32}")))
        require(name.isNotBlank() && name.length <= 255 &&
            name.none { it.isISOControl() || it in "/\\:" })
    }
    val prefix get() = if (primary) "/v1" else "/v1/folders/$id"

    companion object {
        fun parse(body: String): List<AlbumFolder> {
            val rows = JSONObject(body).getJSONArray("folders")
            return List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                AlbumFolder(row.get("id") as String, row.get("name") as String, row.get("default") as Boolean)
            }.also {
                require(it.first().primary && it.count { f -> f.primary } == 1)
                require(it.distinctBy { f -> f.id }.size == it.size)
            }
        }

        // An empty list represents the old single-folder server only (HTTP 404).
        fun resolve(rows: List<AlbumFolder>, saved: String?) =
            if (saved == null) rows.firstOrNull() else rows.find { it.id == saved }
    }
}
