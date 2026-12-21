package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkFeatureUsageTest {
    @Test fun stableKeysContainOnlyKnownFeatures() {
        assertEquals(setOf("diary", "album", "cognition", "cognition_models", "welfare", "cocoon",
            "finance", "this_day", "jots"), ThinkFeature.entries.map { it.key() }.toSet())
        assertEquals(9, ThinkFeature.entries.size)
    }

    @Test fun onlyActualTabChangesEmitEntryEvents() {
        assertEquals(ThinkFeature.DIARY, ThinkFeature.forTabEntry(0, 2))
        assertEquals(ThinkFeature.COGNITION, ThinkFeature.forTabEntry(6, 3))
        assertEquals(ThinkFeature.COCOON, ThinkFeature.forTabEntry(3, 6))
        assertEquals(ThinkFeature.FINANCE, ThinkFeature.forTabEntry(2, 5))
        for (tab in 0..6) assertNull(ThinkFeature.forTabEntry(tab, tab))
        for (target in listOf(0, 1, 4)) assertNull(ThinkFeature.forTabEntry(2, target))
    }
}
