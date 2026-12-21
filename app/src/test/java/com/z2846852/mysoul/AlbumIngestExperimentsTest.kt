package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class AlbumIngestExperimentsTest {
    private val batch = "0".repeat(32)
    private fun media(n: Char, image: Boolean = true) =
        IngestMedia(n.toString().repeat(32), "unused", "舟.jpg", "DCIM/舟.jpg", image, 17300000)
    private fun row(n: Char, bytes: String = "abcd", image: Boolean = true): AlbumMicroMember {
        val data = bytes.toByteArray()
        val hash = IngestBytes.hash(data.inputStream(), 1024) {}
        return AlbumMicroMember(IngestFingerprint(media(n, image), hash), data)
    }
    private fun allowed() = JSONObject().put("benchmark_max_bytes", 8 * 1024 * 1024)
        .put("microbatch_max_items", 16).put("microbatch_max_bytes", 8 * 1024 * 1024)
        .put("microbatch_max_item_bytes", 1024 * 1024).put("keepalive_max_requests", 8)
        .put("chunk_ab_bytes", JSONArray().put(1024 * 1024).put(4 * 1024 * 1024))
    private fun caps() = AlbumIngestExperimentCaps.from(allowed(), IngestBytes.MAX_CHUNK)!!
    private fun limits(include: Boolean): JSONObject = JSONObject().put("version", 1).put("enabled", true)
        .put("max_chunk_bytes", IngestBytes.MAX_CHUNK).put("max_file_bytes", IngestBytes.MAX_FILE).apply {
            if (include) put("experiment_v1", allowed())
        }

    @Test fun disabledAndOlderReceiversStayAtThePreviousChunkLimit() {
        val options = AlbumIngestExperiments(true, 4 * 1024 * 1024, true)
        val default = Response("/", limits(true))
        val defaultClient = IngestClient { default }
        val defaultLimits = defaultClient.limits()
        assertNull(defaultLimits.experiments)
        assertEquals(2 * 1024 * 1024, defaultLimits.chunk)
        assertNull(default.headersOut["X-Ingest-Experiment"])
        assertTrue(default.disconnected)
        val old = Response("/", limits(false))
        val oldClient = IngestClient(experiments = options) { old }
        val oldLimits = oldClient.limits()
        assertNull(oldLimits.experiments)
        assertEquals(2 * 1024 * 1024, oldLimits.chunk)
        assertEquals("1", old.headersOut["X-Ingest-Experiment"])
        assertNull(old.headersOut["X-Ingest-Keepalive"])
        val advertised = Response("/", limits(true))
        val client = IngestClient(experiments = options) { advertised }
        assertEquals(4 * 1024 * 1024, client.limits().chunk)
        assertTrue(advertised.disconnected) // GET is never eligible.
        val safe = AlbumIngestExperimentCaps.from(allowed().put("benchmark_max_bytes", Int.MAX_VALUE)
            .put("microbatch_max_items", Int.MAX_VALUE), 2 * 1024 * 1024)!!
        assertEquals(16, safe.batchItems)
        assertEquals(8 * 1024 * 1024, safe.benchmarkBytes)
        assertEquals(2 * 1024 * 1024, options.effectiveChunk(2 * 1024 * 1024, safe))
    }

    @Test fun frameLengthsAndMixedReceiptsAreVerifiedBeforeSettlement() {
        val first = row('1'); val second = row('2', "照片")
        val frame = AlbumIngestMicro.frame(batch, listOf(first, second), caps())!!
        assertEquals(frame.length, frame.manifest.size + first.data.size + second.data.size)
        val document = JSONObject(frame.manifest.toString(Charsets.UTF_8))
        assertEquals(batch, document.getString("batch_id"))
        assertEquals("DCIM/舟.jpg", document.getJSONArray("items").getJSONObject(1).getString("source_path"))
        assertEquals(6, document.getJSONArray("items").getJSONObject(1).getInt("bytes"))
        assertEquals('\n'.code, frame.manifest.last().toInt())
        assertFalse(AlbumIngestMicro.eligible(IngestPreflightOutcome.Accepted(IngestReceipt("pending", 1)),
            first.fingerprint, caps()))
        assertFalse(AlbumIngestMicro.eligible(IngestPreflightOutcome.Accepted(IngestReceipt("pending", 0)),
            row('3', image = false).fingerprint, caps()))
        assertFalse(AlbumIngestMicro.eligible(IngestPreflightOutcome.Deferred, first.fingerprint, caps()))
        assertNull(AlbumIngestMicro.frame(batch, listOf(first, first), caps()))
        assertNull(AlbumIngestMicro.frame(batch, listOf(first, second), caps().copy(batchBytes = frame.length - 1)))
        val ok = JSONObject().put("item_id", first.fingerprint.media.id).put("status", "uploaded").put("offset", 4)
        val fail = JSONObject().put("item_id", second.fingerprint.media.id).put("error", "SOURCE_CHANGED")
        val response = JSONObject().put("batch_id", batch).put("items", JSONArray().put(ok).put(fail))
        val result = AlbumIngestMicro.parse(batch, frame, response)
        assertEquals(IngestReceipt("uploaded", 4), result[0].confirmed)
        assertNull(result[1].confirmed)
        val short = JSONObject().put("batch_id", batch).put("items", JSONArray().put(ok))
        assertThrows(IngestMalformed::class.java) { AlbumIngestMicro.parse(batch, frame, short) }
        fail.put("item_id", first.fingerprint.media.id)
        assertThrows(IngestMalformed::class.java) { AlbumIngestMicro.parse(batch, frame, response) }
        fail.put("item_id", second.fingerprint.media.id)
        ok.put("offset", "4")
        assertThrows(IngestMalformed::class.java) { AlbumIngestMicro.parse(batch, frame, response) }
    }

    @Test fun optedInKeepAliveOnlyKeepsFullyReadSuccessfulAdvertisedResponses() {
        val options = AlbumIngestExperiments(keepAlive = true)
        val endpoints = ArrayDeque(listOf(Response("/", limits(true)), Response("/batch", JSONObject(), keep = true),
            Response("/batch", JSONObject(), keep = true, status = 429)))
        val client = IngestClient(AlbumIngestPerf(), options) { endpoints.removeFirst() }
        client.limits()
        val good = endpoints.first()
        client.batch(batch)
        assertEquals("1", good.headersOut["X-Ingest-Keepalive"])
        assertEquals("1", good.headersOut["X-Ingest-Experiment"])
        assertEquals("1", good.headersOut["X-Ingest-Perf"])
        assertFalse(good.disconnected)
        val bad = endpoints.first()
        assertThrows(IngestHttp::class.java) { client.batch(batch) }
        assertTrue(bad.disconnected)
        assertTrue(endpoints.isEmpty()) // no silent retry of a mutation.
    }

    @Test fun responseStagesMeasureSeparateReadWaitAndParseWithoutLeakingCapture() {
        var clock = 0L
        val perf = AlbumIngestPerf { clock }
        val bytes = limits(true).toString().toByteArray()
        var read = 0
        var closed = 0
        val socket = Response("/", limits(true), body = {
            clock += 3_000_000
            object : ByteArrayInputStream(bytes) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    clock += if (read++ == 0) 7_000_000L else 2_000_000L
                    return super.read(b, off, minOf(len, if (read == 1) 5 else len))
                }
                override fun close() { closed++; clock += 3_000_000 }
            }
        })
        val client = IngestClient(perf) { socket }
        assertEquals(2 * 1024 * 1024, client.limits().chunk)
        assertEquals(1, closed)
        val s = perf.snapshot()
        val first = s.stages[IngestPerfStage.CLIENT_FIRST_READ.ordinal]
        val rest = s.stages[IngestPerfStage.CLIENT_READ_REST.ordinal]
        val parse = s.stages[IngestPerfStage.CLIENT_PARSE.ordinal]
        assertEquals(1L, first.count)
        assertEquals(10_000_000L, first.ns)
        assertEquals(7_000_000L, rest.ns)
        assertEquals(1L, parse.count)
        assertEquals(0L, parse.ns)
        assertEquals(17_000_000L, s.stages[IngestPerfStage.CONTROL.ordinal].ns)
        val text = s.text()
        assertTrue(text.contains("回执体首批读取（头后）"))
        assertTrue(text.contains("回执 UTF-8/JSON 解析"))
        assertTrue(text.contains("不等于链路首字节"))
        assertFalse(text.contains("example.test"))
    }

    @Test fun syntacticallyValidButTruncatedReceiptIsNotRetained() {
        val ready = Response("/", limits(true))
        val truncated = Response("/batch", JSONObject(), keep = true, declaredBytes = 20L)
        val endpoints = ArrayDeque(listOf(ready, truncated))
        val client = IngestClient(AlbumIngestPerf(), AlbumIngestExperiments(keepAlive = true)) { endpoints.removeFirst() }
        client.limits()
        assertThrows(java.io.EOFException::class.java) { client.batch(batch) }
        assertTrue(truncated.disconnected)
        assertTrue(endpoints.isEmpty())
    }

    @Test fun benchmarkHasExactRawLengthAndRejectsBadCounts() {
        val ready = Response("/", limits(true))
        val okay = Response("/benchmark", JSONObject().put("bytes", 6).put("body_us", 18))
        val wrong = Response("/benchmark", JSONObject().put("bytes", 5).put("body_us", 18))
        val endpoints = ArrayDeque(listOf(ready, okay, wrong))
        val client = IngestClient(allowProbe = true) { endpoints.removeFirst() }
        client.limits()
        val data = "123456".toByteArray()
        assertEquals(18L, client.benchmark(data))
        assertEquals(6, okay.fixed)
        assertEquals("application/octet-stream", okay.headersOut["Content-Type"])
        assertArrayEquals(data, okay.written.toByteArray())
        assertThrows(IngestMalformed::class.java) { client.benchmark(data) }
    }

    @Test fun changingChunkSizeResumesFromAnOddAuthoritativeOffset() {
        val data = (0..16).map(Int::toByte).toByteArray()
        val hash = IngestBytes.hash(data.inputStream(), 17) {}
        val writes = ArrayList<Pair<Long, Int>>()
        val remote = object : IngestRemote {
            override fun item(batch: String, media: IngestMedia, hash: IngestHash) = IngestReceipt("pending", 5)
            override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt {
                assertArrayEquals((0..16).map(Int::toByte).toByteArray().copyOfRange(offset.toInt(), offset.toInt()+data.size), data)
                writes += offset to data.size
                return IngestReceipt("pending", offset + data.size)
            }
            override fun complete(batch: String, id: String) = IngestReceipt("uploaded", 17)
        }
        assertTrue(IngestItemTransfer.send(batch, media('a'), hash, 7, remote, data::inputStream, {}, {}).done)
        assertEquals(listOf(5L to 7, 12L to 5), writes)
    }

    private class Response(path: String, private val reply: JSONObject, private val keep: Boolean = false,
                           private val status: Int = 200, private val body: (() -> java.io.InputStream)? = null,
                           private val declaredBytes: Long? = null) : HttpsURLConnection(URL("https://example.test$path")) {
        private val raw = reply.toString().toByteArray()
        val written = ByteArrayOutputStream()
        val headersOut = LinkedHashMap<String, String>()
        var disconnected = false
        var fixed = -1
        override fun setRequestProperty(key: String, value: String) { headersOut[key] = value }
        override fun setFixedLengthStreamingMode(length: Int) { fixed = length }
        override fun connect() { connected = true }
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getInputStream() = body?.invoke() ?: ByteArrayInputStream(raw)
        override fun getOutputStream() = written
        override fun getResponseCode() = status
        override fun getContentLengthLong() = declaredBytes ?: raw.size.toLong()
        override fun getHeaderField(name: String?) = if (name.equals("Connection", true)) {
            if (keep) "Keep-Alive" else "close"
        } else null
        override fun getCipherSuite() = "test"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }
}
