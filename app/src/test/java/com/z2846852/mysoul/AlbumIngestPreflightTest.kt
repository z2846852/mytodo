package com.z2846852.mysoul

import java.io.ByteArrayInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AlbumIngestPreflightTest {
    private val batch = "a".repeat(32)
    private val row = fingerprint("b")
    private val second = fingerprint("c")
    private fun fingerprint(seed: String, name: String = "夏天\"相片.png"): IngestFingerprint {
        val sample = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)
        val media = IngestMedia(seed.repeat(32), "content://fixture/$seed", name,
            "Pictures/旅行/$name", true, 10L)
        return IngestFingerprint(media, IngestBytes.hash(ByteArrayInputStream(sample), 100) {})
    }
    private fun answer(vararg items: JSONObject, batchId: String = batch): JSONObject =
        JSONObject().put("batch_id", batchId).put("items", JSONArray(items.toList()))
    private fun result(value: IngestFingerprint, status: String, offset: Any = 0): JSONObject =
        JSONObject().put("item_id", value.media.id).put("status", status).put("offset", offset)

    @Test fun groupingUsesExactUtf8EnvelopeAndDoesNotSendOversizedMember() {
        val whole = IngestPreflight.groups(batch, listOf(row, second), 4 * 1024 * 1024).single()
        val limit = IngestPreflight.groups(batch, listOf(row), 4 * 1024 * 1024).single().body!!.size
        val groups = IngestPreflight.groups(batch, listOf(row, second), limit)
        assertEquals(2, groups.size)
        assertTrue(groups.all { it.body!!.size <= limit })
        assertEquals(listOf(row, second), groups.flatMap { it.rows })
        assertEquals(batch, JSONObject(whole.body!!.toString(Charsets.UTF_8)).getString("batch_id"))
        val wireRow = JSONObject(groups.first().body!!.toString(Charsets.UTF_8)).getJSONArray("items")
            .getJSONObject(0)
        assertFalse(wireRow.has("batch_id"))
        assertEquals(row.media.name, wireRow.getString("name"))
        assertNull(IngestPreflight.groups(batch, listOf(row), limit - 1).single().body)
    }

    @Test fun onlyDurableCompleteOffsetCanSkip() {
        val out = IngestPreflight.outcomes(batch, listOf(row, second),
            answer(result(row, "duplicate", row.hash.count), result(second, "pending", 4L)))
        assertTrue((out[0] as IngestPreflightOutcome.Accepted).receipt.done)
        val pending = (out[1] as IngestPreflightOutcome.Accepted).receipt
        assertFalse(pending.done)
        assertEquals(4L, pending.offset)
        for (bad in listOf(result(row, "duplicate", 8), result(row, "uploaded", "9"),
            result(row, "pending", -1), result(row, "pending", 10), result(row, "guessed", 9))) {
            assertThrows(IngestMalformed::class.java) {
                IngestPreflight.outcomes(batch, listOf(row), answer(bad))
            }
        }
    }

    @Test fun malformedOrMismatchedResponseDoesNotPartiallyApplyAnyItem() {
        val first = result(row, "duplicate", 9)
        val last = result(second, "pending", 4)
        listOf(answer(first, last, batchId="d".repeat(32)), answer(last, first),
            answer(first, first), answer(first)).forEach { bad ->
            assertThrows(IngestMalformed::class.java) {
                IngestPreflight.outcomes(batch, listOf(row, second), bad)
            }
        }
        val deferred = JSONObject().put("item_id", row.media.id).put("status", "deferred")
        val rejected = JSONObject().put("item_id", second.media.id).put("error", "ITEM_CONFLICT")
            .put("http_status", 409)
        assertEquals(listOf(IngestPreflightOutcome.Deferred, IngestPreflightOutcome.Rejected(409, "ITEM_CONFLICT")),
            IngestPreflight.outcomes(batch, listOf(row, second), answer(deferred, rejected)))
    }

    @Test fun registeredPartialGoesDirectToChunkAndRetriesAuthoritativelyOnStaleOffset() {
        val calls = mutableListOf<String>()
        var stale = true
        val fixture = object : IngestRemote {
            override fun item(batch: String, media: IngestMedia, hash: IngestHash): IngestReceipt {
                calls.add("item")
                return IngestReceipt("pending", 5)
            }
            override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt {
                calls.add("chunk:$offset")
                if (stale) { stale = false; throw IngestHttp(409, "OFFSET_MISMATCH") }
                return IngestReceipt("pending", offset + data.size)
            }
            override fun complete(batch: String, id: String): IngestReceipt {
                calls.add("complete")
                return IngestReceipt("uploaded", 9)
            }
        }
        val done = IngestPreflightTransfer.send(batch, row.media, row.hash, 4, fixture,
            IngestReceipt("pending", 3), { ByteArrayInputStream(ByteArray(9)) },
            {}, { calls.add("reset") }, {})
        assertTrue(done.done)
        assertEquals(listOf("chunk:3", "reset", "item", "chunk:5", "complete"), calls)
        assertThrows(IngestHttp::class.java) {
            IngestPreflightTransfer.send(batch, row.media, row.hash, 4, object : IngestRemote by fixture {
                override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt =
                    throw IngestHttp(403, "AUTH_FAILED")
            }, IngestReceipt("pending", 3), { ByteArrayInputStream(ByteArray(9)) },
                {}, { fail("Auth failure must not downgrade") }, {})
        }
    }

    @Test fun completeDuplicateDoesNotOpenInputOrSendAnyExtraRequest() {
        val never = object : IngestRemote {
            override fun item(batch: String, media: IngestMedia, hash: IngestHash): IngestReceipt = error("unexpected /item")
            override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt = error("unexpected /chunk")
            override fun complete(batch: String, id: String): IngestReceipt = error("unexpected /complete")
        }
        val done = IngestPreflightTransfer.send(batch, row.media, row.hash, 4, never,
            IngestReceipt("duplicate", row.hash.count), { error("unexpected local read") }, {}, {}, {})
        assertTrue(done.done)
    }
    @Test fun freshRunnerReconcilesCompletedFileWhenPreviousPhoneLostCommitAck() {
        val sentOffsets = mutableListOf<Long>()
        var durableOffset = 0L
        var committed = false
        val fixture = object : IngestRemote {
            override fun item(batch: String, media: IngestMedia, hash: IngestHash): IngestReceipt =
                IngestReceipt(if (committed) "uploaded" else "pending", durableOffset)
            override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt {
                assertEquals(durableOffset, offset)
                sentOffsets.add(offset)
                durableOffset += data.size
                return IngestReceipt("pending", durableOffset)
            }
            override fun complete(batch: String, id: String): IngestReceipt {
                committed = true
                throw java.io.EOFException("response lost after receiver commit")
            }
        }
        assertThrows(java.io.EOFException::class.java) {
            IngestPreflightTransfer.send(batch, row.media, row.hash, 4, fixture, null,
                { ByteArrayInputStream(ByteArray(9)) }, {}, {}, {})
        }
        val recovered = IngestPreflightTransfer.send(batch, row.media, row.hash, 4, fixture, null,
            { error("Receiver already settled this item; don't reopen or resend it") }, {}, {}, {})
        assertEquals(IngestReceipt("uploaded", 9), recovered)
        assertEquals(listOf(0L, 4L, 8L), sentOffsets)
    }

    @Test fun onlyRepeatedTransientPreflightTroubleDegradesToPairedSingleItem() {
        val gate = AlbumPreflightRetry()
        val busy = IngestHttp(429, "BUSY")
        assertFalse(gate.isSafeToDefer(busy))
        assertFalse(gate.isSafeToDefer(IngestHttp(403, "AUTH_FAILED")))
        assertFalse(gate.isSafeToDefer(IngestMalformed()))
        assertFalse(gate.isSafeToDefer(IngestHttp(503, "INGEST_DISABLED")))
        gate.succeeded()
        assertFalse(gate.isSafeToDefer(busy))
        assertFalse(gate.isSafeToDefer(java.net.SocketTimeoutException()))
        assertTrue(gate.isSafeToDefer(IngestHttp(502, "")))
        assertTrue(gate.disabled)
    }
}
