package com.z2846852.mysoul

/** Only new, receiver-acknowledged byte deltas count; initial resume/duplicate offsets never do. */
internal class AlbumTransferRate {
    private var offset: Long? = null
    private var lastAck = 0L
    private var windowStart = 0L
    private var bytes = 0L
    fun beginItem() { offset = null }
    fun ack(next: Long, now: Long) {
        val previous = offset
        offset = next
        if (previous == null) {
            if (bytes == 0L || now - lastAck > 3_000) { windowStart = now; bytes = 0L }
            return
        }
        if (next <= previous) return
        if (now - windowStart > 3_000) { windowStart = lastAck.coerceAtLeast(now - 3_000); bytes = 0L }
        bytes += next - previous
        lastAck = now
    }
    fun speed(now: Long): Long = if (bytes == 0L || now - lastAck > 3_000) 0L
        else bytes * 1_000 / (now - windowStart).coerceAtLeast(250)
}
