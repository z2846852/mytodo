package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

internal object GalleryMealIndex {
    const val ROOT = "nutrition/v1"
    const val MAX_IMAGE = 200_000
    private val idPattern = Regex("[0-9a-f]{32}")
    const val PENDING = "pending"
    const val CONFIRMED = "confirmed"

    fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .take(16).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun monthPath(month: YearMonth) = "$ROOT/index/$month.json"
    fun imagePath(day: LocalDate, id: String): String {
        require(idPattern.matches(id))
        return "$ROOT/photos/$day/$id.jpg"
    }
    fun newMonth() = JSONObject().put("v", 1).put("days", JSONObject())
    fun days(index: JSONObject): JSONObject {
        require(index.getInt("v") == 1) { "不支持的餐照索引版本" }
        return index.getJSONObject("days")
    }
    fun revision(photos: JSONArray): String {
        val ids = (0 until photos.length()).map { photos.getJSONObject(it).getString("id") }
        require(ids.isNotEmpty() && ids.distinct().size == ids.size && ids.all(idPattern::matches))
        return digest(ids.sorted().joinToString("\n").toByteArray(Charsets.UTF_8))
    }
    fun resultPath(day: LocalDate, rev: String): String {
        require(idPattern.matches(rev))
        return "$ROOT/final/$day/$rev.json"
    }
    fun status(row: JSONObject?): String? {
        val photos = row?.optJSONArray("p") ?: return null
        if (photos.length() == 0) return null
        return if (row.optString("r") == revision(photos)) CONFIRMED else PENDING
    }
    fun append(index: JSONObject, day: LocalDate, id: String, meal: String, note: String, captured: OffsetDateTime? = null): Boolean {
        require(idPattern.matches(id) && meal in setOf("breakfast", "lunch", "dinner", "snack") && note.length <= 160)
        require(captured == null || captured.toLocalDate() == day)
        val days = days(index)
        val existing = days.optJSONObject(day.toString())
        val row = existing ?: JSONObject().put("p", JSONArray())
        val photos = row.getJSONArray("p")
        if ((0 until photos.length()).any { photos.getJSONObject(it).getString("id") == id }) return false
        require(photos.length() < 24) { "当天餐照已达 24 张" }
        photos.put(JSONObject().put("id", id).put("m", meal).apply { if (note.isNotBlank()) put("n", note); if(captured!=null)put("t",captured.toString()) })
        row.remove("r")?.let { row.put("prev", it) }
        days.put(day.toString(), row)
        return true
    }
}
