package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WelfareHistoryTest {
    @Test fun replacementDoesNotConfuseSameNumberWithSameItem() {
        val old = WelfareCatalog.Option(1, "A", "old", "old")
        val next = WelfareCatalog.Option(1, "A", "new", "new")
        val a = WelfareHistory.Snapshot(1L, listOf(old), setOf(1), emptyMap())
        val b = WelfareHistory.Snapshot(2L, listOf(next), setOf(1), emptyMap())
        val change = WelfareHistory.diff(a, b)
        assertTrue(change.catalogChanged)
        assertEquals(listOf("old"), change.off)
        assertEquals(listOf("new"), change.on)
        assertEquals(listOf("old"), WelfareHistory.diff(a, a.copy(lit = emptySet())).off)
    }
}
