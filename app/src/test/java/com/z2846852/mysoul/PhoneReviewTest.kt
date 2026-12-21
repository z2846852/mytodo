package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhoneReviewTest {
    private val source = "abc".toByteArray()
    private val known = PhonePhoto("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
    private val record = PhoneMark(known, ReviewChoice(ReviewGroup.ORDINARY,
        setOf("FEET_EXPOSED", "BELLY_COVERED")), "local-version", true)

    @Test fun bytesNotNamesOrCompressedPreviews() {
        assertEquals(known, PhoneReview.fingerprint(source.inputStream(), 3))
        assertNotEquals(known, PhoneReview.fingerprint("acb".byteInputStream(), 3))
        for (n in listOf(-1L, 0L, 2L, 4L, PhoneReview.MAX_SIZE + 1)) {
            assertTrue(runCatching { PhoneReview.fingerprint(source.inputStream(), n) }.isFailure)
        }
        assertTrue(runCatching { PhoneReview.fingerprint(source.inputStream(), 3) { error("cancelled") } }.isFailure)
    }

    @Test fun desktopContractNeverIncludesLocalState() {
        val doc = JSONObject(PhoneReview.packet(listOf(record)).toString(Charsets.UTF_8))
        assertEquals(setOf("items", "format"), doc.keys().asSequence().toSet())
        assertEquals("mythink-photo-review-v1", doc.getString("format"))
        val row = doc.getJSONArray("items").getJSONObject(0)
        assertEquals(setOf("id", "category", "size", "labels"), row.keys().asSequence().toSet())
        assertEquals(known.id, row.getString("id"))
        assertEquals(3, row.getInt("size"))
        assertEquals("ordinary", row.getString("category"))
        assertEquals("BELLY_COVERED", row.getJSONArray("labels").getString(0))
        assertEquals("FEET_EXPOSED", row.getJSONArray("labels").getString(1))
        assertEquals(16, PhoneReview.names.size)
    }

    @Test fun rejectAmbiguousOrUnconfirmedRows() {
        fun rejected(rows: List<PhoneMark>) = assertTrue(runCatching { PhoneReview.packet(rows) }.isFailure)
        rejected(emptyList())
        rejected(listOf(record, record))
        rejected(listOf(record.copy(pending = false)))
        rejected(listOf(record.copy(photo = PhonePhoto("a".repeat(32), 3))))
        rejected(listOf(record.copy(choice = ReviewChoice(null, emptySet()))))
        rejected(listOf(record.copy(choice = ReviewChoice(ReviewGroup.ORDINARY, setOf("private local free text")))))
    }

    @Test fun notLimitedToDesktopTestCollection() {
        val many = (1..512).map { record.copy(photo = known.copy(id = it.toString(16).padStart(64, '0'))) }
        assertEquals(512, JSONObject(String(PhoneReview.packet(many))).getJSONArray("items").length())
    }
}
