package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WelfareGraphLayoutTest {
    @Test fun overviewCardsHaveRoomForKeywords() {
        for (group in 0 until 10) {
            for (lane in 0..1) {
                val row = (0..4).map { WelfareGraphLayout.position(group, lane * 5 + it, 10) }
                assertTrue(row.zipWithNext().all { (a, b) -> b.x - a.x >= 90f })
            }
            val top = WelfareGraphLayout.position(group, 0, 10)
            val bottom = WelfareGraphLayout.position(group, 5, 10)
            assertTrue(bottom.y - top.y >= 90f)
        }
    }

    @Test fun litEdgesPersistAndDeduplicateUnderFilters() {
        val stars = (1..5).map { WelfareGraphLayout.Star(it, 0, WelfareGraphLayout.position(0, it - 1, 5)) }
        val visible = (1..5).toSet()
        val edges = WelfareGraphLayout.litRelations(stars, visible, setOf(1, 2), emptyList())
        assertEquals(1, edges.count { it.from == 1 && it.to == 2 })
        assertTrue(edges.all { it.from in setOf(1, 2) || it.to in setOf(1, 2) })
        assertEquals(edges.filter { it.from != 3 && it.to != 3 },
            WelfareGraphLayout.litRelations(stars, visible - 3, setOf(1, 2), emptyList()))
        assertTrue(WelfareGraphLayout.litRelations(stars, visible, emptySet(), emptyList()).isEmpty())
    }

    @Test fun onlyFocusedVisibleStarHasRelations() {
        val stars = listOf(1, 2, 3, 4, 5, 10, 11).mapIndexed { index, id ->
            val group = if (index < 5) 0 else 1
            WelfareGraphLayout.Star(id, group, WelfareGraphLayout.position(group, index % 5, 5))
        }
        val curated = listOf(1 to 10, 11 to 1, 10 to 1, 4 to 5)
        assertTrue(WelfareGraphLayout.relations(null, stars, curated).isEmpty())
        assertTrue(WelfareGraphLayout.relations(20, stars, curated).isEmpty())
        assertEquals(listOf(10, 11, 2, 3, 4), WelfareGraphLayout.relations(1, stars, curated).map { it.id })
        assertEquals(listOf(2, 3, 4),
            WelfareGraphLayout.relations(1, stars.filter { it.group == 0 }, curated).map { it.id })
    }
}
