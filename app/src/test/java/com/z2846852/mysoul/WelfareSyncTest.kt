package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WelfareSyncTest {
    @Test
    fun independentLocalAndRemoteEditsSurvivePull() {
        val base = WelfareSync.State(setOf(4), mapOf(8 to "old"))
        val local = WelfareSync.State(setOf(4, 1), mapOf(8 to "local", 9 to "mine"))
        val remote = WelfareSync.State(setOf(2), mapOf(8 to "old", 10 to "theirs"))
        assertEquals(
            WelfareSync.State(setOf(1, 2), mapOf(8 to "local", 9 to "mine", 10 to "theirs")),
            WelfareSync.merge(base, local, remote),
        )
    }

    @Test
    fun replacementUsesNewRemoteStateAndKeepsUnchangedLocalEdits() {
        val old = listOf(WelfareSync.Item(1, "A", "old", "old"), WelfareSync.Item(2, "A", "same", "same"))
        val next = listOf(WelfareSync.Item(1, "A", "new", "new"), old[1])
        val base = WelfareSync.State(setOf(1), mapOf(1 to "old note"))
        val local = WelfareSync.State(setOf(1, 2), mapOf(1 to "local old note", 2 to "keep"))
        assertEquals(WelfareSync.State(setOf(2), mapOf(2 to "keep")),
            WelfareSync.mergeCatalog(base, local, WelfareSync.State(), old, next))
        assertEquals(WelfareSync.State(setOf(1, 2), mapOf(1 to "new note", 2 to "keep")),
            WelfareSync.mergeCatalog(base, local, WelfareSync.State(setOf(1), mapOf(1 to "new note")), old, next))
    }

    @Test
    fun divergentSameNoteEditsDoNotSelectAWinner() {
        val base = WelfareSync.State(notes = mapOf(8 to "old"))
        val local = WelfareSync.State()
        val remote = WelfareSync.State(notes = mapOf(8 to "changed remotely"))
        assertThrows(WelfareSync.Conflict::class.java) { WelfareSync.merge(base, local, remote) }
    }

    @Test
    fun sameRevisionFromBothDevicesDoesNotConflict() {
        val changed = WelfareSync.State(notes = mapOf(8 to "same"))
        assertEquals(changed, WelfareSync.merge(WelfareSync.State(), changed, changed))
    }
}
