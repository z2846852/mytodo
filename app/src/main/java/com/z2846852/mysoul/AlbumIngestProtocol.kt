package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

internal data class IngestHash(val count: Long, val sha: String, val md5: String)
internal data class IngestFailure(val id: String, val source: String, val reason: String)
internal data class IngestMedia(val id: String, val uri: String, val name: String, val source: String,
    val image: Boolean, val modified: Long, val hash: IngestHash? = null, val folderKey: String? = null, val estimatedBytes: Long? = null)
internal data class IngestLimits(val chunk: Int, val file: Long,
    val preflightItems: Int = 0, val preflightBytes: Int = 0,
    val experiments: AlbumIngestExperimentCaps? = null)
internal data class IngestReceipt(val status: String, val offset: Long) {
    val done get() = status == "uploaded" || status == "duplicate"
}
internal class IngestHttp(val status: Int, val code: String) : IOException()
internal class IngestMalformed : IOException()
internal class IngestSource(val code: String) : IOException()

internal object IngestBytes {
    const val MAX_CHUNK = 4 * 1024 * 1024
    const val MAX_FILE = 10L * 1024 * 1024 * 1024
    private val hex = "0123456789abcdef"
    fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) { val n = b.toInt() and 255; append(hex[n shr 4]); append(hex[n and 15]) }
    }
    fun sha(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    fun hash(input: InputStream, max: Long, check: () -> Unit): IngestHash {
        val sha = MessageDigest.getInstance("SHA-256")
        val md5 = MessageDigest.getInstance("MD5")
        val buf = ByteArray(256 * 1024)
        var size = 0L
        while (true) {
            check()
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) throw IOException()
            size += n
            if (size > max) throw IngestSource("FILE_TOO_LARGE")
            sha.update(buf, 0, n); md5.update(buf, 0, n)
        }
        if (size == 0L) throw IngestSource("EMPTY_FILE")
        return IngestHash(size, hex(sha.digest()), hex(md5.digest()))
    }
    fun seek(input: InputStream, target: Long, check: () -> Unit) {
        var left = target
        while (left > 0) {
            check()
            val n = input.skip(left)
            if (n > 0) left -= n else if (input.read() < 0) throw EOFException() else left--
        }
    }
    fun read(input: InputStream, count: Int, check: () -> Unit): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            check()
            val n = input.read(bytes, offset, count - offset)
            if (n <= 0) throw EOFException()
            offset += n
        }
        return bytes
    }
    fun fit(text: String, cap: Int): String {
        val result = StringBuilder()
        var i = 0; var size = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            size += when { cp < 128 -> 1; cp < 2048 -> 2; cp < 65536 -> 3; else -> 4 }
            if (size > cap) break
            result.appendCodePoint(cp); i += Character.charCount(cp)
        }
        return result.toString()
    }
    fun source(folder: String, original: String): String {
        fun safe(value: String): String = value.map {
            if (it.isISOControl() || it == '\\' || it == ':' || it == '/') '_' else it
        }.joinToString("").trim().let { if (it == "." || it == "..") "_" else it }
        val path = fit(folder.split('/').map(::safe).filter { it.isNotBlank() }.joinToString("/"), 1400)
            .trimEnd('/').split('/').joinToString("/") { if (it == "." || it == "..") "_" else it }
        val name = fit(safe(original).ifEmpty { "未命名" }, 260)
        return if (path.isEmpty()) name else "$path/$name"
    }
    private val reserved = Regex("(?i)^(CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?:\\.|$)")
    private val suffix = Regex("[a-zA-Z0-9]{1,10}")
    private val ext = mapOf("image/jpeg" to "jpg", "image/png" to "png", "image/webp" to "webp",
        "image/gif" to "gif", "image/heif" to "heif", "image/heic" to "heic", "image/avif" to "avif",
        "image/bmp" to "bmp", "image/tiff" to "tiff", "image/x-adobe-dng" to "dng",
        "video/mp4" to "mp4", "video/quicktime" to "mov", "video/webm" to "webm", "video/3gpp" to "3gp",
        "video/x-matroska" to "mkv", "video/x-msvideo" to "avi")
    fun name(original: String, mime: String, fallback: String): String {
        val suffix = original.substringAfterLast('.', "").takeIf(suffix::matches) ?: ext[mime] ?: return ""
        val stem = (if (original.endsWith(".$suffix")) original.dropLast(suffix.length + 1) else original)
            .map { if (it.isISOControl() || it in "<>:\"/\\|?*") '_' else it }
            .joinToString("").trim(' ', '.').ifEmpty { fallback }
        return fit(if (reserved.containsMatchIn(stem)) "_$stem" else stem, 180).trimEnd('.', ' ') + ".$suffix"
    }
}

internal interface IngestRemote {
    fun item(batch: String, media: IngestMedia, hash: IngestHash): IngestReceipt
    fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt
    fun complete(batch: String, id: String): IngestReceipt
}

internal object IngestItemTransfer {
    /** The Windows receiver, not the last receipt observed by the phone, owns the resume offset. */
    fun send(batch: String, item: IngestMedia, hash: IngestHash, limit: Int, remote: IngestRemote,
             open: () -> InputStream, check: () -> Unit, progress: (Long) -> Unit): IngestReceipt {
        require(limit in 1..IngestBytes.MAX_CHUNK)
        check()
        val initial = remote.item(batch, item, hash).validated(hash.count)
        progress(initial.offset)
        if (initial.done) return initial
        var cursor = initial.offset
        if (cursor < hash.count) open().use { stream ->
            local { IngestBytes.seek(stream, cursor, check) }
            while (cursor < hash.count) {
                check()
                val next = local { IngestBytes.read(stream, minOf(limit.toLong(), hash.count - cursor).toInt(), check) }
                val reply = remote.chunk(batch, item.id, cursor, next).validated(hash.count)
                if (reply.offset != cursor + next.size) throw IngestMalformed()
                cursor = reply.offset
                progress(cursor)
                if (reply.done) return reply
            }
            if (local { stream.read() } != -1) throw IngestSource("SOURCE_CHANGED")
        }
        check()
        return remote.complete(batch, item.id).validated(hash.count).also {
            if (!it.done) throw IngestMalformed()
            progress(it.offset)
        }
    }
    private inline fun <T> local(block: () -> T): T = try { block() }
    catch (e: InterruptedIOException) { throw e }
    catch (_: EOFException) { throw IngestSource("SOURCE_CHANGED") }
    catch (_: IOException) { throw IngestSource("READ_FAILED") }
    private fun IngestReceipt.validated(total: Long): IngestReceipt {
        if (status !in setOf("pending", "uploaded", "duplicate") || offset !in 0..total || (done && offset != total))
            throw IngestMalformed()
        return this
    }
}

internal class IngestClient(
    private val perf: AlbumIngestPerf? = null,
    private val experiments: AlbumIngestExperiments = AlbumIngestExperiments(),
    private val allowProbe: Boolean = false,
    private val tlsSockets: (() -> Long)? = null,
    private val connect: (String) -> HttpsURLConnection
) : IngestRemote {
    private companion object {
        const val BASE = "/v1/album-ingest"
        val ID = Regex("[0-9a-f]{32,64}")
        val ERROR = Regex("[A-Za-z0-9_]{1,60}")
    }
    @Volatile private var active: HttpsURLConnection? = null
    @Volatile private var stopped = false
    private val requestedExperiment get() = experiments.enabled || allowProbe
    private var caps: AlbumIngestExperimentCaps? = null
    var preflightSupported = true
        private set
    fun cancel() { stopped = true; active?.disconnect() }

    fun limits(): IngestLimits {
        val v = try { call("") } catch (e: IngestHttp) {
            if (e.status == 404 || e.status == 405) throw IngestHttp(e.status, "OLD_RECEIVER")
            throw e
        }
        if (v.optInt("version") != 1) throw IngestHttp(400, "OLD_RECEIVER")
        if (!v.optBoolean("enabled")) throw IngestHttp(503, "INGEST_DISABLED")
        perf?.index(v.optString("index_state").takeIf { it.isNotBlank() },
            v.optLong("index_rows", -1).takeIf { it >= 0 })
        val chunk = v.optInt("max_chunk_bytes"); val file = v.optLong("max_file_bytes")
        if (chunk <= 0 || file <= 0L) throw IngestMalformed()
        caps = if (requestedExperiment) AlbumIngestExperimentCaps.from(v.optJSONObject("experiment_v1"), chunk) else null
        val legacy = minOf(chunk, 2 * 1024 * 1024)
        val effective = experiments.effectiveChunk(legacy, caps)
        perf?.experiment(requestedExperiment, experiments.keepAlive && (caps?.keepAliveRequests ?: 0) > 0,
            effective, experiments.microBatch && (caps?.batchItems ?: 0) >= 2,
            unavailable = requestedExperiment && caps == null)
        return IngestLimits(effective, minOf(file, IngestBytes.MAX_FILE),
            v.optInt("max_preflight_items").coerceIn(0, IngestPreflight.MAX_ITEMS),
            v.optInt("max_preflight_bytes").coerceIn(0, IngestPreflight.MAX_BYTES), caps)
    }
    fun batch(id: String) { post("/batch", base(id)) }
    override fun item(batch: String, media: IngestMedia, hash: IngestHash) =
        receipt(post("/item", IngestPreflight.member(IngestFingerprint(media, hash))
            .put("batch_id", base(batch).getString("batch_id"))))

    fun preflight(batch: String, rows: List<IngestFingerprint>, limits: IngestLimits): List<IngestPreflightOutcome> {
        require(ID.matches(batch) && rows.size in 1..limits.preflightItems)
        if (!preflightSupported || limits.preflightBytes <= 0) return rows.map { IngestPreflightOutcome.Deferred }
        return IngestPreflight.groups(batch, rows, limits.preflightBytes).flatMap { group ->
            val result = if (group.body == null || !preflightSupported) null else try {
                call("/preflight", "POST", group.body)
            } catch (e: IngestHttp) {
                when {
                    e.status == 404 || e.status == 405 -> { preflightSupported = false; null }
                    e.status == 503 && e.code == "PREFLIGHT_SOURCE_CHANGED" -> null
                    else -> throw e
                }
            }
            if (result == null) group.rows.map { IngestPreflightOutcome.Deferred }
            else IngestPreflight.outcomes(batch, group.rows, result)
        }
    }
    override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt {
        require(ID.matches(batch) && ID.matches(id) && offset >= 0 && data.size in 1..IngestBytes.MAX_CHUNK)
        val digest = perf?.measure(IngestPerfStage.CHUNK_HASH) { IngestBytes.sha(data) } ?: IngestBytes.sha(data)
        return receipt(call("/chunk/$batch/$id?offset=$offset", "PUT", data, digest))
    }
    fun benchmark(data: ByteArray): Long {
        require(allowProbe && data.size in 1..(caps?.benchmarkBytes ?: 0))
        val v = call("/benchmark", "PUT", data, binary = true)
        if (jsonInteger(v, "bytes") != data.size.toLong()) throw IngestMalformed()
        return jsonInteger(v, "body_us")?.takeIf { it in 0..30_000_000 } ?: throw IngestMalformed()
    }
    fun microbatch(batch: String, frame: AlbumMicroFrame): List<AlbumMicroResult> {
        val limit = caps ?: throw IngestMalformed()
        require(experiments.microBatch && frame.length <= limit.batchBytes && AlbumIngestMicro.ID.matches(batch))
        val v = call("/microbatch", "POST", binary = true, chunks = listOf(frame.manifest) + frame.members.map { it.data })
        return AlbumIngestMicro.parse(batch, frame, v)
    }
    override fun complete(batch: String, id: String) = receipt(post("/complete", base(batch, id)))
    fun report(batch: String, total: Int, errors: List<IngestFailure>, failureTotal: Int = errors.size): String {
        val arr = JSONArray()
        var size = 0
        for (item in errors.take(5000)) {
            val row = JSONObject().put("item_id", item.id).put("source_path", item.source).put("reason", item.reason)
            size += row.toString().toByteArray(Charsets.UTF_8).size + 1
            if (size > 900 * 1024) break
            arr.put(row)
        }
        val name = post("/report", base(batch).put("expected_count", total).put("failure_total", failureTotal).put("failures", arr)).optString("report_name")
        if (!name.endsWith(".txt", true) || name.length > 240 || name.any { it in "\\/:" || it.isISOControl() })
            throw IngestMalformed()
        return name
    }
    private fun base(batch: String, id: String? = null): JSONObject {
        require(ID.matches(batch) && (id == null || ID.matches(id)))
        return JSONObject().put("batch_id", batch).also { if (id != null) it.put("item_id", id) }
    }
    private fun receipt(v: JSONObject) = IngestReceipt(v.optString("status"), v.optLong("offset", -1))
    private fun post(path: String, data: JSONObject) = call(path, "POST", data.toString().toByteArray(Charsets.UTF_8))
    private fun <T> timed(stage: IngestPerfStage, block: () -> T): T = if (perf != null) perf.measure(stage, block) else block()

    private fun call(path: String, method: String = "GET", bytes: ByteArray? = null, hash: String? = null,
                     binary: Boolean = hash != null, chunks: List<ByteArray> = emptyList()): JSONObject {
        val stage = when {
            path == "/preflight" -> IngestPerfStage.PREFLIGHT
            path == "/item" -> IngestPerfStage.OFFER
            path.startsWith("/chunk/") -> IngestPerfStage.CHUNK
            path == "/complete" -> IngestPerfStage.COMPLETE
            path == "/microbatch" -> IngestPerfStage.MICRO
            path == "/benchmark" -> IngestPerfStage.BENCHMARK
            else -> IngestPerfStage.CONTROL
        }
        val payload = if (bytes != null) listOf(bytes) else chunks
        val payloadLength = payload.sumOf { it.size }
        val ticket = perf?.begin(stage)
        val beforeSockets = tlsSockets?.invoke()
        var response: JSONObject? = null
        var kept = false
        try {
            return callMeasured(path, method, payload, payloadLength, hash, binary) { kept = it }.also { response = it }
        } finally {
            if (ticket != null) {
                val v = response?.optJSONObject("perf")?.takeIf { it.optInt("version") == 1 }
                val pairs = mapOf("server_us" to IngestPerfStage.WINDOW, "body_us" to IngestPerfStage.BODY,
                    "lock_us" to IngestPerfStage.LOCK, "hash_us" to IngestPerfStage.VERIFY,
                    "write_us" to IngestPerfStage.WRITE, "fsync_us" to IngestPerfStage.FSYNC,
                    "sqlite_us" to IngestPerfStage.SQLITE, "sqlite_commit_us" to IngestPerfStage.SQL_COMMIT,
                    "chunk_verify_us" to IngestPerfStage.CHUNK_VERIFY)
                val timings = v?.let { obj -> pairs.mapNotNull { (key, metric) ->
                    obj.optLong(key, -1).takeIf { it in 0..1_800_000_000L }?.let { metric to it }
                }.toMap() }
                val opened = if (beforeSockets == null) null else tlsSockets?.invoke()?.minus(beforeSockets)?.coerceAtLeast(0)
                perf?.requestEnd(ticket, response != null, timings, v?.optLong("fsync_count", 0) ?: 0L,
                    payloadLength, kept, opened)
            }
        }
    }

    private fun callMeasured(path: String, method: String, payload: List<ByteArray>, payloadLength: Int,
                             hash: String?, binary: Boolean, retained: (Boolean) -> Unit): JSONObject {
        checkRunning()
        // The existing AlbumClient connection callback re-reads the pair and validates the
        // current physical Wi-Fi/allowed local route before EACH request, even when it pools.
        val conn = timed(IngestPerfStage.CLIENT_ROUTE) { connect(BASE + path) }
        active = conn
        var keep = false
        try {
            checkRunning()
            val allowed = requestedExperiment && caps != null
            val control = path in setOf("/batch", "/item", "/preflight", "/complete", "/report", "/microbatch")
            val wantsKeep = allowed && experiments.keepAlive && (caps?.keepAliveRequests ?: 0) > 0 &&
                (method == "POST" && control || method == "PUT" && (path == "/benchmark" || path.startsWith("/chunk/")))
            conn.readTimeout = when (path) {
                "/benchmark" -> 6_000
                "/complete", "/report", "/item", "/preflight", "/microbatch" -> 120_000
                else -> 20_000
            }
            conn.requestMethod = method
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Connection", if (wantsKeep) "keep-alive" else "close")
            if (perf != null) conn.setRequestProperty("X-Ingest-Perf", "1")
            if (requestedExperiment && (method == "GET" || allowed)) conn.setRequestProperty("X-Ingest-Experiment", "1")
            if (wantsKeep) conn.setRequestProperty("X-Ingest-Keepalive", "1")
            if (payload.isNotEmpty()) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", if (binary) "application/octet-stream" else "application/json")
                if (hash != null) conn.setRequestProperty("X-Chunk-SHA256", hash)
                conn.setFixedLengthStreamingMode(payloadLength)
            }
            // This phase is the observable HTTPS connect() call, not a claim to split
            // TCP from TLS. The platform may defer internal work; see separate socket counts.
            timed(IngestPerfStage.CLIENT_CONNECT) { conn.connect() }
            if (payload.isNotEmpty()) timed(IngestPerfStage.CLIENT_SEND) { conn.outputStream.use { write(it, payload) } }
            val status = timed(IngestPerfStage.CLIENT_ACK) { conn.responseCode }
            if (status != 200) {
                val code = runCatching { conn.errorStream?.use { parseJson(readJsonBytes(it, 8192)).optString("error") } }
                    .getOrNull().orEmpty()
                throw IngestHttp(status, code.takeIf(ERROR::matches).orEmpty().uppercase(Locale.ROOT))
            }
            val cap = 128 * 1024
            val declared = conn.contentLengthLong
            if (declared > cap) throw IngestMalformed()
            val body = readSuccessfulReceipt(conn, cap, declared)
            keep = wantsKeep && !stopped && !Thread.currentThread().isInterrupted &&
                declared in 1..cap.toLong() && conn.getHeaderField("Connection").equals("keep-alive", true)
            retained(keep)
            return body
        } finally {
            // Only release a fully consumed successful explicitly negotiated response to
            // the OS pool. Errors, cancellation, GET probes and legacy requests shut down.
            if (!keep || stopped) conn.disconnect()
            active = null
        }
    }

    private fun checkRunning() {
        if (stopped || Thread.currentThread().isInterrupted) throw InterruptedIOException()
    }

    private fun write(out: OutputStream, payload: List<ByteArray>) {
        for (part in payload) {
            var sent = 0
            while (sent < part.size) {
                checkRunning()
                val end = minOf(sent + 64 * 1024, part.size)
                out.write(part, sent, end - sent)
                sent = end
            }
        }
    }
    private fun readSuccessfulReceipt(conn: HttpsURLConnection, cap: Int, declared: Long): JSONObject {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var stream: InputStream? = null
        try {
            val first = timed(IngestPerfStage.CLIENT_FIRST_READ) {
                conn.inputStream.also { stream = it }.read(buf)
            }
            // Exactly one owner closes the stream. Any close/read failure still
            // prevents the outer request from releasing a connection to the pool.
            val received = stream.also { stream = null } ?: throw IngestMalformed()
            timed(IngestPerfStage.CLIENT_READ_REST) {
                received.use { readJsonBytes(it, cap, out, buf, first) }
            }
        } finally { stream?.let { runCatching(it::close) } }
        // Some HTTPS stacks return EOF rather than throwing on a truncated
        // Content-Length. A syntactically valid prefix is still not a receipt.
        if (declared >= 0 && out.size().toLong() != declared) throw EOFException("Incomplete ingest response")
        return timed(IngestPerfStage.CLIENT_PARSE) { parseJson(out) }
    }

    private fun readJsonBytes(stream: InputStream, cap: Int, out: ByteArrayOutputStream = ByteArrayOutputStream(),
                              buf: ByteArray = ByteArray(8192), first: Int? = null): ByteArrayOutputStream {
        var size = first ?: stream.read(buf)
        while (size >= 0) {
            if (size == 0 || out.size() + size > cap) throw IngestMalformed()
            out.write(buf, 0, size)
            size = stream.read(buf)
        }
        return out
    }

    private fun parseJson(out: ByteArrayOutputStream): JSONObject =
        try { JSONObject(out.toString("UTF-8")) } catch (_: org.json.JSONException) { throw IngestMalformed() }
}
