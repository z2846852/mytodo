package com.z2846852.mysoul

/** One position in the current filtered sequence. A swipe over the cursor
 * boundary is fulfilled once after append, never skipped or replayed. */
internal class AlbumViewerCursor(start: Int) {
    var position = start
        private set
    var waiting = false
        private set

    fun step(delta: Int, count: Int, more: Boolean): Boolean {
        require(delta == -1 || delta == 1)
        val target = position + delta
        waiting = target == count && more
        if (target !in 0 until count) return false
        position = target
        return true
    }

    fun appended(count: Int): Boolean {
        if (!waiting) return false
        return step(1, count, false)
    }

    fun failed() { waiting = false }

    fun nearEnd(count: Int) = position >= count - 5
}
