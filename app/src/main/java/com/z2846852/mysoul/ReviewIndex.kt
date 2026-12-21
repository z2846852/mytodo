package com.z2846852.mysoul

/** Display buckets do not alter what the user has actually confirmed. The v1
 * service doesn't tell an uncertain draft apart from an absent one. */
internal enum class ReviewBucket(val title: String) {
    UNKNOWN("看不准"), PRIVATE("疑似私密"), ORDINARY("普通部位"), NONE("未检出"),
    PENDING("待确认"), DONE("已确认"), ALL("全部");

    companion object {
        val groups = listOf(UNKNOWN, PRIVATE, ORDINARY, NONE)
        fun of(item: ReviewItem) = when (item.human.group ?: item.draft.group) {
            null -> UNKNOWN
            ReviewGroup.PRIVATE -> PRIVATE
            ReviewGroup.ORDINARY -> ORDINARY
            ReviewGroup.NONE -> NONE
        }
    }
}

internal data class ReviewIndex(
    val items: List<ReviewItem>, val names: Map<String, String>, val unavailable: Int
) {
    val done = items.count { it.done }
    val summary get() = "已确认 " + done + " / " + items.size +
        if (unavailable > 0) " · 不可用 " + unavailable else ""
    fun rows(group: ReviewBucket) = when (group) {
        ReviewBucket.ALL -> items
        ReviewBucket.PENDING -> items.filterNot { it.done }
        ReviewBucket.DONE -> items.filter { it.done }
        else -> items.filter { ReviewBucket.of(it) == group }
    }
    fun update(item: ReviewItem) = copy(items = items.map { if (it.id == item.id) item else it })

    companion object {
        const val LIMIT = 100

        /** Reject truncated, repeated, or mismatched pages instead of showing false totals.
         * Counts come from the records themselves, not the server's confirmed-only groups. */
        fun collect(read: (String?) -> ReviewPage): ReviewIndex {
            val items = arrayListOf<ReviewItem>()
            val ids = hashSetOf<String>()
            val visited = hashSetOf<String>()
            var cursor: String? = null
            var first: ReviewPage? = null
            do {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val page = read(cursor)
                val base = first ?: page.also { first = it }
                val total = base.counts.getValue("all")
                require(total in 0..5000 && page.unavailable >= 0 && page.names == base.names)
                if (total != page.counts["all"] || page.unavailable != base.unavailable) throw AlbumHttpError(409)
                require(page.items.size <= LIMIT && page.items.all { ids.add(it.id) })
                items.addAll(page.items)
                cursor = page.next
                if (cursor != null) require(items.size < total && page.items.isNotEmpty() &&
                    visited.add(cursor) && visited.size < 100)
                else require(items.size == total)
            } while (cursor != null)
            val reference = checkNotNull(first)
            return ReviewIndex(items, reference.names, reference.unavailable)
        }
    }
}
