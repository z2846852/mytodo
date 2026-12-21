package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class GraphCaptionLayoutTest {
    private fun box(x: Int, y: Int, w: Int = 40, h: Int = 14) =
        GraphCaptionLayout.Bounds(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
    private fun label(id: Int, priority: Int, vararg options: GraphCaptionLayout.Bounds) =
        GraphCaptionLayout.Candidate(id, priority, options.toList())

    @Test fun focusWinsAndHiddenCaptionCannotBeTapped() {
        val close = listOf(label(1, 10, box(28, 30)), label(2, 40, box(16, 30)))
        val visible = GraphCaptionLayout.place(box(0, 0, 320, 240), close, emptyList(), 2f)
        assertEquals(listOf(2), visible.map { it.key })
        assertEquals(2, GraphCaptionLayout.labelAt(visible, 38f, 39f))
        assertNull(GraphCaptionLayout.labelAt(visible, 66f, 39f))
    }

    @Test fun secondPlacementKeepsFocusClearOfOtherStarsAndViewportEdge() {
        val default = box(100, 25)
        val second = box(100, 56)
        val visible = GraphCaptionLayout.place(box(0, 0, 160, 120),
            listOf(label(4, 40, box(100, -5), default, second), label(6, 10, box(134, 85))),
            listOf(box(113, 30, 8, 8)), 2f)
        assertEquals(listOf(GraphCaptionLayout.Placed(4, second)), visible)
    }

    @Test fun labelsNeverOverlapOnPhoneWidthWithOneHundredCandidates() {
        val topic = label(100, 30, box(125, 25, 70))
        val stars = (0 until 100).map { id ->
            label(id, if (id == 42) 40 else 10, box(10 + (id % 10) * 28, 25 + (id / 10) * 21, 64, 16))
        }
        val viewport = box(0, 0, 320, 240)
        val a = GraphCaptionLayout.place(viewport, stars + topic, emptyList(), 2f)
        val b = GraphCaptionLayout.place(viewport, (stars + topic).reversed(), emptyList(), 2f)
        assertEquals(a, b)
        assertTrue(a.any { it.key == 42 })
        assertTrue(a.any { it.key == 100 })
        assertTrue(a.size < 101)
        assertTrue(a.all { viewport.contains(it.bounds) })
        assertTrue(a.indices.all { i -> a.drop(i + 1).none { a[i].bounds.overlaps(it.bounds, 2f) } })
    }
}
