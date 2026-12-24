package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class HorizonDeskQueryTest {
    private val n = HorizonNote("mine", HorizonKind.TRIAL, "冰浴计时", "比较两次的感受")
    private val f = HorizonFacts.Entry("fact-one", "计时", "冰浴计时", "公开说明", "https://example.org/clock", topic = "实验")
    private fun mark(card: String, value: HorizonReaction, i: Int) = HorizonEvent(
        java.util.UUID.nameUUIDFromBytes("test-$i".toByteArray()).toString(), card, value, i.toLong())
    @Test fun overlapInTitleDoesNotMergeSourceIdsOrSourceTypes() {
        val c = HorizonFilter.cards(listOf(n), listOf(f), emptyList())
        assertEquals(listOf("mine","fact-one"), c.map { it.note.id })
        assertEquals(listOf("fact-one"), HorizonFilter(origin = HorizonOrigin.SYNC).scope(c).map { it.note.id })
        assertEquals(listOf("mine"), HorizonFilter(origin = HorizonOrigin.LOCAL).scope(c).map { it.note.id })
    }
    @Test fun sourceSearchAndTermsCombineWithQueue() {
        val c = HorizonFilter.cards(listOf(n), listOf(f), listOf(mark(f.id,HorizonReaction.UNSURE,1)))
        val q = HorizonFilter(HorizonQueue.VERIFY, "EXAMPLE  实验", HorizonOrigin.SYNC)
        assertEquals(listOf(f.id), q.project(q.scope(c)).map { it.note.id })
        assertTrue(HorizonFilter(query="missing").scope(c).isEmpty())
        assertEquals(2,c.size)
    }
    @Test fun markingAsTriedReplacesPlanWithoutOverwritingBelief() {
        val c = HorizonFilter.cards(listOf(n), listOf(f), listOf(mark(n.id,HorizonReaction.PLAN, 1),
            mark(n.id,HorizonReaction.UNSURE, 2), mark(n.id,HorizonReaction.TRIED, 3)))
        assertTrue(HorizonFilter(HorizonQueue.PLAN).project(c).isEmpty())
        assertEquals(listOf(n.id), HorizonFilter(HorizonQueue.TRIED).project(c).map { it.note.id })
        assertEquals(listOf(n.id), HorizonFilter(HorizonQueue.VERIFY).project(c).map { it.note.id })
        assertEquals(listOf(f.id), HorizonFilter(HorizonQueue.UNMARKED).project(c).map { it.note.id })
    }
    @Test fun clearingMarksReopensUnmarkedQueueWithoutDroppingHistory() {
        val e = listOf(mark(f.id,HorizonReaction.UNSURE,1),mark(f.id,HorizonReaction.BELIEF_CLEAR,2))
        val c = HorizonFilter.cards(listOf(n), listOf(f), e)
        assertEquals(2, HorizonFilter(HorizonQueue.UNMARKED).project(c).size)
        assertTrue(HorizonFilter(HorizonQueue.VERIFY).project(c).isEmpty())
        assertEquals(listOf(f.id,n.id),HorizonFilter(recent = true).project(c).map { it.note.id })
        assertEquals(2, e.size)
    }
    @Test fun unlinkedHistoryIsNotAnInventedCardOrTask() {
        val c = HorizonFilter.cards(emptyList(), emptyList(), listOf(mark("gone",HorizonReaction.PLAN,1)))
        assertTrue(c.isEmpty())
        HorizonQueue.entries.forEach { assertTrue(HorizonFilter(it).project(c).isEmpty()) }
    }
}
