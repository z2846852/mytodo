package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class AlbumIngestTest {
    private val content = "abcdefghijklmnopq".toByteArray()
    private val batch = "a".repeat(32)
    private val id = "b".repeat(32)
    private val item = IngestMedia(id, "content://synthetic/media/1", "clip.mp4", "DCIM/Test/clip.mp4", false, 0)
    private val hash = IngestBytes.hash(content.inputStream(), 100) {}
    private class Receiver(private val data: ByteArray) : IngestRemote {
        var offset = 0
        var dropAt = -1
        var terminal = ""
        var badOffset = false
        val offsets = mutableListOf<Long>()
        override fun item(batch: String, media: IngestMedia, hash: IngestHash) =
            IngestReceipt(terminal.ifEmpty { "pending" }, if (badOffset) hash.count + 1 else offset.toLong())
        override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt {
            assertEquals(this.offset.toLong(), offset)
            assertArrayEquals(this.data.copyOfRange(this.offset, this.offset + data.size), data)
            offsets.add(offset)
            this.offset += data.size
            if (this.offset == dropAt) throw IOException("response lost after durable write")
            return IngestReceipt("pending", this.offset.toLong())
        }
        override fun complete(batch: String, id: String): IngestReceipt {
            assertEquals(data.size, offset)
            terminal = "uploaded"
            return IngestReceipt(terminal, offset.toLong())
        }
    }
    private fun run(remote: IngestRemote, open: () -> ByteArrayInputStream = { content.inputStream() },
                    progress: (Long) -> Unit = {}) = IngestItemTransfer.send(batch, item, hash, 4, remote, open, {}, progress)

    @Test fun disconnectAfterDurableCommitResumesAtServerOffsetWithoutReplay() {
        val receiver = Receiver(content).apply { dropAt = 8 }
        val before = mutableListOf<Long>()
        assertThrows(IOException::class.java) { run(receiver, progress = { before.add(it) }) }
        assertEquals(listOf(0L, 4L), before)
        val after = mutableListOf<Long>()
        assertTrue(run(receiver, progress = { after.add(it) }).done)
        assertEquals(listOf(0L, 4L, 8L, 12L, 16L), receiver.offsets)
        assertEquals(listOf(8L, 12L, 16L, 17L, 17L), after)
    }
    @Test fun knownDuplicateNeedsNoSourceStreamOrBytes() {
        val receiver = Receiver(content).apply { terminal = "duplicate"; offset = content.size }
        assertEquals("duplicate", run(receiver, { error("duplicate touched phone original") }).status)
        assertTrue(receiver.offsets.isEmpty())
    }
    @Test fun allBytesAlreadyStagedOnlyNeedsComplete() {
        val receiver = Receiver(content).apply { offset = content.size }
        assertEquals("uploaded", run(receiver, { error("already has bytes") }).status)
    }
    @Test fun lostFinishReplyMustAcceptTerminalReceiptWithoutSendingAgain() {
        val receiver = Receiver(content)
        assertTrue(run(receiver).done)
        assertTrue(run(receiver, { error("already uploaded") }).done)
        assertEquals(listOf(0L, 4L, 8L, 12L, 16L), receiver.offsets)
    }
    @Test fun receiverOffsetOutsideSourceNeverOpensPhotos() {
        val receiver = Receiver(content).apply { badOffset = true }
        assertThrows(IngestMalformed::class.java) { run(receiver, { error("invalid resume offset") }) }
    }
    @Test fun shortenedPhoneSourceDoesNotFinalize() {
        val receiver = Receiver(content)
        assertEquals("SOURCE_CHANGED", assertThrows(IngestSource::class.java) {
            run(receiver, { "abcdefgh".toByteArray().inputStream() })
        }.code)
        assertEquals("", receiver.terminal)
    }
    @Test fun growingPhoneSourceDoesNotFinalize() {
        val receiver = Receiver(content)
        assertEquals("SOURCE_CHANGED", assertThrows(IngestSource::class.java) {
            run(receiver, { (content + byteArrayOf(1)).inputStream() })
        }.code)
        assertEquals("", receiver.terminal)
    }
    @Test fun digestReconstructsExactInputAndRejectsTooLarge() {
        val abc = "abc".toByteArray()
        val h = IngestBytes.hash(abc.inputStream(), 3) {}
        assertEquals(3L, h.count)
        assertEquals("900150983cd24fb0d6963f7d28e17f72", h.md5)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", h.sha)
        assertEquals("FILE_TOO_LARGE", assertThrows(IngestSource::class.java) {
            IngestBytes.hash(abc.inputStream(), 2) {}
        }.code)
    }
    @Test fun portableOutputNameAndReportPathHaveDifferentJobs() {
        assertEquals("_CON.jpg", IngestBytes.name("CON.jpg", "image/jpeg", "media-0"))
        assertEquals("旅行.mp4", IngestBytes.name("旅行", "video/mp4", "media-0"))
        assertEquals("DCIM/_/Test/CON.jpg", IngestBytes.source("/DCIM/../Test/", "CON.jpg"))
        val chinese = IngestBytes.name("相".repeat(200) + ".jpg", "", "x")
        assertTrue(chinese.endsWith(".jpg")); assertTrue(chinese.toByteArray().size <= 184)
    }

    private class Https(path: String, private val status: Int, private val response: String) :
        HttpsURLConnection(URL("https://example.invalid" + path)) {
        val written = ByteArrayOutputStream()
        override fun getOutputStream() = written
        override fun getInputStream() = response.byteInputStream()
        override fun getErrorStream() = response.byteInputStream()
        override fun getResponseCode() = status
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate>? = null
    }
    @Test fun protocolProducesExactPinnedReceiverPathsAndChunkDigest() {
        val paths = mutableListOf<String>()
        val calls = mutableListOf<Https>()
        val client = IngestClient {
            paths.add(it)
            Https(it, 200, if (it.endsWith("/report")) """{"report_name":"batch.txt"}"""
                else """{"status":"pending","offset":4}""").also(calls::add)
        }
        val bytes = byteArrayOf(11, 22, 33, 44)
        client.item(batch, item, hash)
        client.chunk(batch, id, 0, bytes)
        assertEquals("batch.txt", client.report(batch, 4, listOf(IngestFailure(id, item.source, "READ_FAILED"))))
        assertEquals(listOf("/v1/album-ingest/item", "/v1/album-ingest/chunk/$batch/$id?offset=0",
            "/v1/album-ingest/report"), paths)
        assertEquals(IngestBytes.sha(bytes), calls[1].getRequestProperty("X-Chunk-SHA256"))
        assertEquals("PUT", calls[1].requestMethod)
        assertArrayEquals(bytes, calls[1].written.toByteArray())
        val sent = JSONObject(calls[0].written.toString("UTF-8"))
        assertEquals(batch, sent.getString("batch_id")); assertEquals(hash.md5, sent.getString("md5"))
        assertEquals(hash.sha, sent.getString("sha256")); assertEquals(item.source, sent.getString("source_path"))
        val report = JSONObject(calls[2].written.toString("UTF-8"))
        assertEquals(4, report.getInt("expected_count"))
        assertEquals(1, report.getInt("failure_total"))
        assertEquals("READ_FAILED", report.getJSONArray("failures").getJSONObject(0).getString("reason"))
    }

    @Test fun distinguishesOldDisabledAndTemporaryReceiver() {
        assertEquals("OLD_RECEIVER", assertThrows(IngestHttp::class.java) {
            IngestClient { Https(it, 404, "{}") }.limits()
        }.code)
        assertEquals("INGEST_DISABLED", assertThrows(IngestHttp::class.java) {
            IngestClient { Https(it, 200, """{"version":1,"enabled":false}""") }.limits()
        }.code)
        val temporary = assertThrows(IngestHttp::class.java) {
            IngestClient { Https(it, 503, """{"error":"INDEX_BUILDING"}""") }.batch(batch)
        }
        assertEquals(503, temporary.status); assertEquals("INDEX_BUILDING", temporary.code)
    }

    @Test fun falsePauseReceiptAndReportPathTraversalsNeverAccepted() {
        val client = IngestClient { Https(it, 200, """{"report_name":"../bad.txt"}""") }
        assertThrows(IngestMalformed::class.java) { client.report(batch, 0, emptyList()) }
        val receiver = Receiver(content).apply { terminal = "duplicate"; offset = 1 }
        assertThrows(IngestMalformed::class.java) { run(receiver) }
    }
}
