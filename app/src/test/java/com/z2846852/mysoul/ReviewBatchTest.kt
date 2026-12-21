package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewBatchTest {
    private val names = mapOf("foot" to "足部", "waist" to "腹部", "other" to "手部")
    private fun item(n: Int, choice: ReviewChoice = ReviewChoice(ReviewGroup.ORDINARY, emptySet())) =
        ReviewItem(n.toString(16).padStart(32, '0'), listOf(n), 3, choice,
            ReviewChoice(ReviewGroup.PRIVATE, setOf("other")))
    private val addFoot = ReviewBatchChange(null, setOf("foot"), emptySet())
    private fun ReviewItem.applied(payload: ByteArray): ReviewItem {
        val parsed = JSONObject(payload.toString(Charsets.UTF_8))
        assertEquals(revision, parsed.getLong("revision"))
        assertTrue(parsed.getBoolean("confirmed"))
        val tags = parsed.getJSONArray("labels")
        return copy(revision = revision + 1, human = ReviewChoice(
            ReviewGroup.parse(parsed.getString("category")),
            List(tags.length()) { tags.getString(it) }.toSet()
        ))
    }

    @Test fun keepsDifferentHumanTagsAndDoesNotApplyDraft() {
        val a = item(1, ReviewChoice(ReviewGroup.ORDINARY, setOf("waist")))
        val b = item(2, ReviewChoice(ReviewGroup.PRIVATE, setOf("other")))
        val map = listOf(a, b).associateBy { it.id }
        val result = ReviewBatch.run(listOf(a, b), names,
            ReviewBatchChange(null, setOf("foot"), setOf("other")),
            map::getValue, { id, body -> map.getValue(id).applied(body) }, { true })
        assertEquals(listOf(ReviewBatchStatus.WRITTEN, ReviewBatchStatus.WRITTEN), result.entries.map { it.status })
        assertEquals(ReviewChoice(ReviewGroup.ORDINARY, setOf("foot", "waist")), result.entries[0].item.human)
        assertEquals(ReviewChoice(ReviewGroup.PRIVATE, setOf("foot")), result.entries[1].item.human)
    }

    @Test fun handlesBothPreReadAndWriteConflictsWithoutOverwriting() {
        val a = item(1); val b = item(2)
        val map = mapOf(a.id to a.copy(revision = 4), b.id to b)
        val attempts = mutableListOf<String>()
        val result = ReviewBatch.run(listOf(a, b), names, addFoot, map::getValue, { id, _ ->
            attempts.add(id)
            throw AlbumHttpError(409)
        }, { true })
        assertEquals(listOf(b.id), attempts)
        assertEquals(listOf(ReviewBatchStatus.CONFLICT, ReviewBatchStatus.CONFLICT), result.entries.map { it.status })
    }

    @Test fun unknownWritesReadBackOnceAndAreNeverReplayed() {
        val a = item(1); val b = item(2)
        val map = listOf(a, b).associateBy { it.id }.toMutableMap()
        val reads = mutableListOf<String>()
        val writes = mutableListOf<String>()
        val result = ReviewBatch.run(listOf(a, b), names, addFoot,
            { id -> reads.add(id); map.getValue(id) },
            { id, payload ->
                writes.add(id)
                if (id == a.id) map[id] = a.applied(payload)
                throw AlbumHttpError(503)
            }, { true })
        assertEquals(listOf(a.id, a.id, b.id, b.id), reads)
        assertEquals(listOf(a.id, b.id), writes)
        assertEquals(listOf(ReviewBatchStatus.READ_BACK, ReviewBatchStatus.UNKNOWN), result.entries.map { it.status })
    }

    @Test fun authorizationDenialStopsTheNextRecordAndKeepsThePriorSuccess() {
        val a = item(1); val b = item(2); val c = item(3)
        val ids = mutableListOf<String>()
        val result = ReviewBatch.run(listOf(a, b, c), names, addFoot,
            read = { id ->
                ids.add(id)
                if (id == b.id) throw AlbumHttpError(403)
                a
            },
            write = { _, body -> a.applied(body) },
            active = { true })
        assertEquals(listOf(a.id, b.id), ids)
        assertEquals(403, result.denied?.status)
        assertEquals(listOf(ReviewBatchStatus.WRITTEN, ReviewBatchStatus.NOT_WRITTEN, ReviewBatchStatus.NOT_ATTEMPTED),
            result.entries.map { it.status })
    }

    @Test fun exactMatchAndUnclassifiedWithTagsOnlyMakeNoWrites() {
        val a = item(1, ReviewChoice(ReviewGroup.ORDINARY, setOf("foot")))
        val b = item(2, ReviewChoice(null, setOf("waist")))
        val map = listOf(a, b).associateBy { it.id }
        val result = ReviewBatch.run(listOf(a, b), names, addFoot, map::getValue,
            { _, _ -> error("Unexpected POST") }, { true })
        assertEquals(listOf(ReviewBatchStatus.ALREADY, ReviewBatchStatus.NOT_WRITTEN), result.entries.map { it.status })
    }

    @Test fun interruptionBetweenReadAndWritePreventsPostAndStopsTheRest() {
        var started = true
        val a = item(1); val b = item(2)
        val result = ReviewBatch.run(listOf(a, b), names, addFoot,
            { id -> assertEquals(a.id, id); started = false; a },
            { _, _ -> error("Unexpected POST") },
            { started })
        assertEquals(listOf(ReviewBatchStatus.NOT_ATTEMPTED, ReviewBatchStatus.NOT_ATTEMPTED), result.entries.map { it.status })
    }

    @Test fun movedOrChangedRecordNumbersCannotInheritTheOldSelection() {
        val a = item(1)
        val result = ReviewBatch.run(listOf(a), names, addFoot,
            { a.copy(numbers = listOf(7)) },
            { _, _ -> error("Unexpected POST") }, { true })
        assertEquals(ReviewBatchStatus.CONFLICT, result.entries.single().status)
    }
}
