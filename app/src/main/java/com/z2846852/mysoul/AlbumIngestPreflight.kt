package com.z2846852.mysoul

import org.json.JSONObject

internal data class IngestFingerprint(val media: IngestMedia, val hash: IngestHash)

internal sealed interface IngestPreflightOutcome {
    data class Accepted(val receipt: IngestReceipt) : IngestPreflightOutcome
    data class Rejected(val httpStatus: Int, val error: String) : IngestPreflightOutcome
    data object Deferred : IngestPreflightOutcome
}

internal object IngestPreflight {
    const val MAX_ITEMS = 250
    const val MAX_BYTES = 4 * 1024 * 1024
    private val id = Regex("[0-9a-f]{32,64}")
    private val errorCode = Regex("[A-Z0-9_]{1,60}")
    data class Group(val rows: List<IngestFingerprint>, val body: ByteArray?)

    fun member(row: IngestFingerprint): JSONObject {
        val m = row.media
        require(id.matches(m.id))
        return JSONObject().put("item_id", m.id).put("name", m.name).put("source_path", m.source)
            .put("bytes", row.hash.count).put("sha256", row.hash.sha).put("md5", row.hash.md5).also {
                if (m.modified > 0) it.put("modified_ms", m.modified)
            }
    }

    /** Documents one bounded request at a time, with exact UTF-8 length and an oversized-row fallback. */
    fun groups(batch: String, rows: List<IngestFingerprint>, byteBudget: Int): List<Group> {
        require(id.matches(batch) && rows.size in 1..MAX_ITEMS && rows.map { it.media.id }.toSet().size == rows.size)
        val cap = byteBudget.coerceIn(0, MAX_BYTES)
        // The batch ID is ASCII hex and member strings are JSON-escaped independently.
        val start = "{\"batch_id\":\"$batch\",\"items\":["
        val end = "]}"
        val envelope = start.length + end.length
        val result = ArrayList<Group>()
        val selected = ArrayList<IngestFingerprint>()
        val body = StringBuilder(start)
        var bytes = envelope
        fun flush() {
            if (selected.isNotEmpty()) result.add(Group(selected.toList(),
                (body.toString() + end).toByteArray(Charsets.UTF_8)))
            selected.clear()
            body.setLength(start.length)
            bytes = envelope
        }
        for (row in rows) {
            val json = member(row).toString()
            val n = json.toByteArray(Charsets.UTF_8).size
            if (bytes + n + (if (selected.isEmpty()) 0 else 1) > cap) flush()
            if (envelope + n > cap) {
                result.add(Group(listOf(row), null))
                continue
            }
            if (selected.isNotEmpty()) { body.append(','); bytes++ }
            body.append(json)
            selected.add(row)
            bytes += n
        }
        flush()
        return result
    }

    /** Validate the entire authenticated response before making any skip or checkpoint decisions. */
    fun outcomes(batch: String, requested: List<IngestFingerprint>, response: JSONObject): List<IngestPreflightOutcome> {
        if (response.optString("batch_id") != batch) throw IngestMalformed()
        val results = response.optJSONArray("items") ?: throw IngestMalformed()
        if (results.length() != requested.size) throw IngestMalformed()
        return requested.mapIndexed { index, original ->
            val row = results.optJSONObject(index) ?: throw IngestMalformed()
            if (row.optString("item_id") != original.media.id) throw IngestMalformed()
            if (row.has("error")) {
                val shape = row.optString("error")
                val status = row.opt("http_status") as? Int ?: throw IngestMalformed()
                if (row.has("status") || !errorCode.matches(shape) || status !in 400..599)
                    throw IngestMalformed()
                IngestPreflightOutcome.Rejected(status, shape)
            } else {
                when (val status = row.optString("status")) {
                    "deferred" -> IngestPreflightOutcome.Deferred
                    "pending", "uploaded", "duplicate" -> {
                        val offset = when (val n = row.opt("offset")) {
                            is Int -> n.toLong()
                            is Long -> n
                            else -> throw IngestMalformed()
                        }
                        val receipt = IngestReceipt(status, offset)
                        if (offset !in 0..original.hash.count || (receipt.done && offset != original.hash.count))
                            throw IngestMalformed()
                        IngestPreflightOutcome.Accepted(receipt)
                    }
                    else -> throw IngestMalformed()
                }
            }
        }
    }
}

/** Use the same item validation, resumable chunks, and completion for both receiver generations. */
internal object IngestPreflightTransfer {
    fun send(batch: String, item: IngestMedia, hash: IngestHash, limit: Int,
             api: IngestRemote, staged: IngestReceipt?, open: () -> java.io.InputStream,
             check: () -> Unit, resetProgress: () -> Unit = {}, progress: (Long) -> Unit): IngestReceipt {
        fun send(remote: IngestRemote) = IngestItemTransfer.send(batch, item, hash, limit, remote, open, check, progress)
        if (staged == null) return send(api)
        val prepared = object : IngestRemote by api {
            override fun item(batch: String, media: IngestMedia, hash: IngestHash): IngestReceipt {
                require(media.id == item.id)
                return staged
            }
        }
        return try { send(prepared) } catch (e: IngestHttp) {
            if (e.code != "OFFSET_MISMATCH" && e.status != 404) throw e
            check()
            resetProgress()
            send(api)
        }
    }
}

/** A repeatedly busy optional route must not block the established transfer indefinitely. */
internal class AlbumPreflightRetry {
    private var consecutive = 0
    var disabled = false
        private set

    fun succeeded() { consecutive = 0 }

    fun isSafeToDefer(error: Exception): Boolean {
        val retriable = error is java.net.SocketTimeoutException || (error is IngestHttp &&
            error.status in setOf(429, 500, 502, 503, 504) &&
            error.code !in setOf("AUTH_FAILED", "INGEST_DISABLED", "LIBRARY_UNAVAILABLE", "NO_SPACE", "INDEX_BUILDING"))
        if (!retriable) return false
        disabled = ++consecutive >= 3
        return disabled
    }
}
