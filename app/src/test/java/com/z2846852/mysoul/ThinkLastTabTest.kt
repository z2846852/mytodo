package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkLastTabTest {
    @Test fun validDestinations() {
        for (n in listOf(0, 7, 8)) {
            assertTrue(ThinkLastTab.valid(ThinkLastTab.main(n)))
            assertEquals(n, ThinkLastTab.mainIndex(ThinkLastTab.main(n)))
        }
        assertTrue(ThinkLastTab.valid(ThinkLastTab.BACKUP))
        assertFalse(ThinkLastTab.valid(ThinkLastTab.GALLERY))
        assertTrue(ThinkLastTab.valid(ThinkLastTab.COMPUTER))
        for (tab in listOf(null, "main:1", "main:2", "main:3", "main:4", "main:5", "main:6", "main:-1", "main:999", "2", "main:02", "unknown")) {
            assertFalse(ThinkLastTab.valid(tab))
        }
        assertEquals(0, ThinkLastTab.mainIndex("2"))
    }
}
