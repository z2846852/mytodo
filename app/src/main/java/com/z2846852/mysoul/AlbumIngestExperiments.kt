package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

/** Limits are jointly bounded, even when the paired receiver advertises more. */
internal data class AlbumIngestExperiments(
    val keepAlive: Boolean = false,
    val chunkBytes: Int = 0,
    val microBatch: Boolean = false
) {
    val enabled get() = keepAlive || chunkBytes != 0 || microBatch

    fun effectiveChunk(legacy: Int, capability: AlbumIngestExperimentCaps?): Int =
        chunkBytes.takeIf { capability != null && it in capability.chunks } ?: legacy

    companion object {
        const val MIB = 1024 * 1024
        val CHUNK_CHOICES = listOf(0, MIB, 4 * MIB)
    }
}

internal data class AlbumIngestExperimentCaps(
    val benchmarkBytes: Int, val batchItems: Int, val batchBytes: Int, val itemBytes: Int,
    val chunks: Set<Int>, val keepAliveRequests: Int
) {
    companion object {
        private const val MIB = AlbumIngestExperiments.MIB
        fun from(json: JSONObject?, serverChunk: Int): AlbumIngestExperimentCaps? {
            if (json == null) return null
            val sizes = json.optJSONArray("chunk_ab_bytes")
            val allowed = AlbumIngestExperiments.CHUNK_CHOICES.filter { n ->
                n > 0 && n <= serverChunk && (0 until minOf(sizes?.length() ?: 0, 16)).any { sizes?.optInt(it) == n }
            }.toSet()
            return AlbumIngestExperimentCaps(json.optInt("benchmark_max_bytes").coerceIn(0, 8 * MIB),
                json.optInt("microbatch_max_items").coerceIn(0, 16),
                json.optInt("microbatch_max_bytes").coerceIn(0, 8 * MIB),
                json.optInt("microbatch_max_item_bytes").coerceIn(0, MIB), allowed,
                json.optInt("keepalive_max_requests").coerceIn(0, 8))
        }
    }
}

internal data class AlbumMicroMember(val fingerprint: IngestFingerprint, val data: ByteArray)
internal data class AlbumMicroFrame(val manifest: ByteArray, val members: List<AlbumMicroMember>) {
    val length = manifest.size + members.sumOf { it.data.size }
}
internal data class AlbumMicroResult(val id: String, val confirmed: IngestReceipt?)

/** Bytes are bounded; observations or invalid receipts never count as completed files. */
internal object AlbumIngestMicro {
    const val MAX_HEADER = 32768
    internal val ID = Regex("[0-9a-f]{32,64}")
    private val ERROR = Regex("[A-Za-z0-9_]{1,60}")

    fun eligible(result: IngestPreflightOutcome, fingerprint: IngestFingerprint, caps: AlbumIngestExperimentCaps): Boolean =
        fingerprint.media.image && fingerprint.hash.count in 1..caps.itemBytes.toLong() &&
            (result as? IngestPreflightOutcome.Accepted)?.receipt?.let { !it.done && it.offset == 0L } == true

    fun frame(batch: String, members: List<AlbumMicroMember>, caps: AlbumIngestExperimentCaps): AlbumMicroFrame? {
        if (!ID.matches(batch) || members.size !in 2..caps.batchItems ||
            members.map { it.fingerprint.media.id }.distinct().size != members.size) return null
        val items = JSONArray()
        for (row in members) {
            val fp = row.fingerprint
            if (!ID.matches(fp.media.id) || !fp.media.image || row.data.size !in 1..caps.itemBytes ||
                fp.hash.count != row.data.size.toLong()) return null
            items.put(IngestPreflight.member(fp))
        }
        val head = (JSONObject().put("batch_id", batch).put("items", items).toString() + "\n").toByteArray(Charsets.UTF_8)
        if (head.size > MAX_HEADER) return null
        return AlbumMicroFrame(head, members).takeIf { it.length <= caps.batchBytes }
    }

    fun parse(batch: String, frame: AlbumMicroFrame, json: JSONObject): List<AlbumMicroResult> {
        if (json.optString("batch_id") != batch) throw IngestMalformed()
        val array = json.optJSONArray("items") ?: throw IngestMalformed()
        if (array.length() != frame.members.size) throw IngestMalformed()
        return frame.members.mapIndexed { i, member ->
            val row = array.optJSONObject(i) ?: throw IngestMalformed()
            val id = member.fingerprint.media.id
            if (row.optString("item_id") != id) throw IngestMalformed()
            val error = row.optString("error")
            if (error.isNotEmpty()) {
                if (!ERROR.matches(error) || row.has("status") || row.has("offset")) throw IngestMalformed()
                AlbumMicroResult(id, null)
            } else {
                val status = row.optString("status")
                val offset = jsonInteger(row, "offset") ?: throw IngestMalformed()
                if (status !in setOf("uploaded", "duplicate") || offset != member.fingerprint.hash.count)
                    throw IngestMalformed()
                AlbumMicroResult(id, IngestReceipt(status, offset))
            }
        }
    }
}

internal fun jsonInteger(json: JSONObject, key: String): Long? = when (val value = json.opt(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> null
}
