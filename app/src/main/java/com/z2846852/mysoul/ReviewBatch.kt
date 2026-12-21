package com.z2846852.mysoul

/** Unchanged categories and tags keep each photograph's human labels; never
 * borrow an AI draft and never replace the entire tag set on the client. */
internal data class ReviewBatchChange(
    val group: ReviewGroup?, val add: Set<String>, val remove: Set<String>
) {
    init { require(add.intersect(remove).isEmpty()) }
    val empty get() = group == null && add.isEmpty() && remove.isEmpty()
    fun applyTo(choice: ReviewChoice) =
        ReviewChoice(group ?: choice.group, (choice.labels + add) - remove)
}

internal enum class ReviewBatchStatus {
    WRITTEN, ALREADY, READ_BACK, CONFLICT, NOT_WRITTEN, UNKNOWN, NOT_ATTEMPTED
}

internal data class ReviewBatchEntry(val item: ReviewItem, val status: ReviewBatchStatus) {
    val ok get() = status in listOf(ReviewBatchStatus.WRITTEN, ReviewBatchStatus.ALREADY, ReviewBatchStatus.READ_BACK)
}

internal data class ReviewBatchResult(val entries: List<ReviewBatchEntry>, val denied: AlbumHttpError?)

/** A sequence of existing, conditional review writes, NOT a transaction. */
internal object ReviewBatch {
    const val LIMIT = 100

    fun run(
        items: List<ReviewItem>,
        names: Map<String, String>,
        change: ReviewBatchChange,
        read: (String) -> ReviewItem,
        write: (String, ByteArray) -> ReviewItem,
        active: () -> Boolean,
        progress: (Int) -> Unit = {}
    ): ReviewBatchResult {
        require(items.isNotEmpty() && items.size <= LIMIT && items.distinctBy { it.id }.size == items.size)
        require(!change.empty && names.keys.containsAll(change.add + change.remove))
        var denied: AlbumHttpError? = null
        fun available() = !Thread.currentThread().isInterrupted && active()
        fun auth(error: Exception) {
            if (error is AlbumHttpError && error.status in listOf(401, 403)) denied = error
        }
        fun execute(item: ReviewItem): ReviewBatchEntry {
            fun entry(status: ReviewBatchStatus, updated: ReviewItem = item) = ReviewBatchEntry(updated, status)
            if (denied != null || !available()) return entry(ReviewBatchStatus.NOT_ATTEMPTED)
            val fresh = try {
                read(item.id)
            } catch (error: Exception) {
                auth(error)
                return entry(ReviewBatchStatus.NOT_WRITTEN)
            }
            if (fresh.id != item.id || fresh.revision != item.revision ||
                fresh.human != item.human || fresh.numbers != item.numbers) {
                return entry(ReviewBatchStatus.CONFLICT)
            }
            val desired = change.applyTo(fresh.human)
            if (desired.group == null) return entry(ReviewBatchStatus.NOT_WRITTEN)
            if (desired == fresh.human) return entry(ReviewBatchStatus.ALREADY, fresh)
            val edit = ReviewEdit(fresh).apply { selected = desired }
            val payload = edit.request(names)
            if (!available()) return entry(ReviewBatchStatus.NOT_ATTEMPTED)
            try {
                val result = write(item.id, payload)
                if (result.id == item.id && result.revision > fresh.revision && result.human == desired)
                    return entry(ReviewBatchStatus.WRITTEN, result)
            } catch (error: Exception) {
                auth(error)
                when ((error as? AlbumHttpError)?.status) {
                    409 -> return entry(ReviewBatchStatus.CONFLICT)
                    400, 401, 403, 404, 422 -> return entry(ReviewBatchStatus.NOT_WRITTEN)
                }
            }
            // A lost response is not permission to issue another POST. Verify
            // once with a read; otherwise leave the outcome as unknown.
            if (available()) {
                val stored = try {
                    read(item.id)
                } catch (error: Exception) {
                    auth(error)
                    null
                }
                if (stored != null && stored.id == item.id && stored.revision > fresh.revision && stored.human == desired)
                    return entry(ReviewBatchStatus.READ_BACK, stored)
            }
            return entry(ReviewBatchStatus.UNKNOWN)
        }
        val entries = items.mapIndexed { ordinal, item ->
            execute(item).also { if (available() && it.status != ReviewBatchStatus.NOT_ATTEMPTED) progress(ordinal + 1) }
        }
        return ReviewBatchResult(entries, denied)
    }
}
