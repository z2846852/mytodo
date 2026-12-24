package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkTabChromeTest {
    @Test fun sharedNavigationAndSelection() {
        val tabs = ThinkTabChrome.tabs
        assertEquals(listOf("今天", "备份", "茧房", "书架", "工具箱"), tabs.map { it.title })
        assertTrue(tabs.all { ThinkLastTab.valid(it.entry) })
        assertFalse(tabs.any { it.entry == ThinkLastTab.COMPUTER || it.entry == ThinkLastTab.GALLERY })
        assertEquals(ThinkLastTab.BACKUP, ThinkTabChrome.selected(ThinkLastTab.COMPUTER))
        assertEquals(ThinkLastTab.BACKUP, ThinkTabChrome.selected(ThinkLastTab.BACKUP))
    }

    @Test fun fingerUpEntersImmersiveAndFingerDownRestoresControls() {
        assertEquals(true, ThinkImmersiveGesture.target(3f, -80f, 44f))
        assertEquals(false, ThinkImmersiveGesture.target(3f, 80f, 44f))
    }

    @Test fun ignoresShortOrNonVerticalDrags() {
        assertNull(ThinkImmersiveGesture.target(3f, 20f, 44f))
        assertNull(ThinkImmersiveGesture.target(3f, -20f, 44f))
        assertNull(ThinkImmersiveGesture.target(90f, 50f, 44f))
    }
}
