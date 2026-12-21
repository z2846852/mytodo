package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumIngestPerfTest {
    @Test fun overlapResumeAndRollingWindow() {
        var now = 0L
        val p = AlbumIngestPerf { now }
        val hash = p.begin(IngestPerfStage.HASH)
        now = 1_000_000_000L
        val chunk = p.begin(IngestPerfStage.CHUNK)
        now = 2_000_000_000L
        assertEquals(2, p.snapshot().active.size)
        p.requestEnd(chunk, true, mapOf(IngestPerfStage.WINDOW to 500_000L), 1)
        p.end(hash)
        p.beginItem()
        p.ack(100) // resume offset, not bytes just transferred
        p.ack(300)
        p.ack(300)
        var s = p.snapshot()
        assertEquals(200L, s.counters[IngestPerfCounter.ACK_BYTES.ordinal])
        assertEquals(2_000_000_000L, s.stages[IngestPerfStage.HASH.ordinal].ns)
        assertEquals(500_000_000L, s.stages[IngestPerfStage.EXTRA.ordinal].ns)
        now = 33_000_000_000L
        s = p.snapshot()
        assertEquals(0L, s.counters[IngestPerfCounter.ACK_BYTES.ordinal])
        assertEquals(30.0, s.seconds, 0.01)
    }

    @Test fun oldWindowAndFailedRequestAreNotInventedAsServerMetrics() {
        var now = 0L
        val p = AlbumIngestPerf { now }
        val request = p.begin(IngestPerfStage.PREFLIGHT)
        now += 1_000_000
        p.requestEnd(request, false, null, 0)
        val s = p.snapshot()
        assertEquals(1L, s.counters[IngestPerfCounter.REQUESTS.ordinal])
        assertEquals(1L, s.counters[IngestPerfCounter.ERRORS.ordinal])
        assertEquals(0L, s.counters[IngestPerfCounter.SERVER_SAMPLES.ordinal])
        assertTrue(s.text().contains("未收到数据"))
    }
}
