package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkStartupTest {
    @Test fun existingInstallDropsOldStateOnlyDuringUpgrade(){
        val upgraded=ThinkBootVersion.observe("2","1","0")
        assertEquals("1",upgraded.previous)
        assertTrue(upgraded.discardSavedState("1"))
        assertFalse(upgraded.discardSavedState("2"))
        val relaunch=ThinkBootVersion.observe("2","2",upgraded.previous)
        assertEquals("1",relaunch.previous)
        assertFalse(relaunch.discardSavedState("2"))
        assertFalse(ThinkBootVersion.observe("2",null,null).discardSavedState(null))
    }

    @Test fun diagnosticContainsVersionAndPhaseButNoMessages(){
        val problem=IllegalStateException("secret-test",IllegalArgumentException("private-text"))
        val value=ThinkCrashReport.render("test time",ThinkBootVersion("2","1",true),"恢复界面状态",problem)
        assertTrue(value.contains("My Todo 2 · 上版 1"))
        assertTrue(value.contains("恢复界面状态"))
        assertTrue(value.contains("java.lang.IllegalStateException"))
        assertFalse(value.contains("secret-test"))
        assertFalse(value.contains("private-text"))
    }
}
