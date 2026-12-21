package com.z2846852.mysoul

/** Main-thread-only coalescing for present-day inventory reads; does not own backup batches. */
internal class AlbumPhoneInventoryRefresh {
    var active = false
        private set
    private var renewRequested = false

    /** Returns true when the caller should start a MediaStore count. */
    fun begin(renewAfterActive: Boolean = false): Boolean {
        if (active) {
            if (renewAfterActive) renewRequested = true
            return false
        }
        active = true
        return true
    }

    /** Returns true if the just-read count should be discarded in favor of one fresh read. */
    fun complete(): Boolean {
        if (!active) return false
        active = false
        return renewRequested.also { renewRequested = false }
    }
}
