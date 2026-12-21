package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.MessageDigest

/** Offline evidence is a digest of the bytes actually available to this phone.
 * A resized, transcoded or metadata-redacted copy may not match the PC original. */
internal data class PhonePhoto(val id: String, val size: Long)
internal data class PhoneMark(val photo: PhonePhoto, val choice: ReviewChoice, val version: String, val pending: Boolean)

internal object PhoneReview {
    const val MAX_SIZE = 256L * 1024 * 1024
    const val PACKET_LIMIT = 5000
    val names = linkedMapOf(
        "FEMALE_BREAST_EXPOSED" to "女性胸部露出", "BUTTOCKS_EXPOSED" to "臀部露出",
        "FEMALE_GENITALIA_EXPOSED" to "女性私处露出", "MALE_GENITALIA_EXPOSED" to "男性私处露出",
        "ANUS_EXPOSED" to "肛门露出", "MALE_BREAST_EXPOSED" to "男性胸部露出",
        "BELLY_EXPOSED" to "腹部露出", "ARMPITS_EXPOSED" to "腋下露出", "FEET_EXPOSED" to "足部露出",
        "FEMALE_BREAST_COVERED" to "女性胸部遮挡", "BUTTOCKS_COVERED" to "臀部遮挡",
        "FEMALE_GENITALIA_COVERED" to "女性私处遮挡", "ANUS_COVERED" to "肛门遮挡",
        "BELLY_COVERED" to "腹部遮挡", "ARMPITS_COVERED" to "腋下遮挡", "FEET_COVERED" to "足部遮挡"
    )

    fun fingerprint(input: InputStream, size: Long, checkActive: () -> Unit = {}): PhonePhoto {
        require(size in 1..MAX_SIZE)
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(128 * 1024)
        var actual = 0L
        while (true) {
            checkActive()
            val n = input.read(buf)
            if (n < 0) break
            actual += n
            require(n > 0 && actual <= size)
            digest.update(buf, 0, n)
        }
        require(actual == size)
        return PhonePhoto(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }, size)
    }

    // Keep a narrow wire allowlist; no local identifiers, free text, names, thumbnails or metadata.
    fun packet(rows: List<PhoneMark>): ByteArray {
        require(rows.size in 1..PACKET_LIMIT && rows.distinctBy { it.photo.id }.size == rows.size)
        val items = JSONArray()
        rows.forEach { row ->
            val choice = row.choice
            require(row.photo.id.matches(Regex("[0-9a-f]{64}")) && row.photo.size in 1..MAX_SIZE)
            require(row.pending && choice.group != null && names.keys.containsAll(choice.labels))
            items.put(JSONObject().put("id", row.photo.id).put("size", row.photo.size)
                .put("category", choice.group.key).put("labels", JSONArray(choice.labels.sorted())))
        }
        return JSONObject().put("format", "mythink-photo-review-v1").put("items", items)
            .toString().toByteArray(Charsets.UTF_8)
    }
}
