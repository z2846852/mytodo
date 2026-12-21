package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WelfareCatalogTest {
    @Test fun catalogHas100DistinctStableIdsAcrossTenCategories() {
        assertEquals((1..100).toList(), WelfareCatalog.options.map { it.id })
        assertEquals(10, WelfareCatalog.categories.size)
        assertTrue(WelfareCatalog.categories.all { WelfareCatalog.visible(it, false, emptySet()).size == 10 })
    }

    @Test fun selectedViewAndCategoryFilterCompose() {
        val selected = WelfareCatalog.decode(setOf("1", "13", "100", "101", "0", "invalid"))
        assertEquals(setOf(1, 13, 100), selected)
        assertEquals(listOf(1, 13, 100), WelfareCatalog.visible(null, true, selected).map { it.id })
        assertEquals(listOf(13), WelfareCatalog.visible(WelfareCatalog.categories[1], true, selected).map { it.id })
        assertTrue(WelfareCatalog.visible(WelfareCatalog.categories[2], true, selected).isEmpty())
    }
}
