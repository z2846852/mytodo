package com.z2846852.mysoul
import org.junit.Assert.assertEquals
import org.junit.Test
class DiaryPullMergeTest {
    @Test fun nonOverlappingEditsPreserveBothVersionsAndFinalNewline(){
        val p=DiaryPullMerge.plan("one\ntwo\nthree\n","local\ntwo\nthree\n","one\ntwo\nremote\n")
        assertEquals(0,p.conflicts.size)
        assertEquals("local\ntwo\nremote\n",p.render(emptyList()))
    }
    @Test fun sameLineRequiresOnlyThatBlockAndChoiceKeepsOtherEdits(){
        val p=DiaryPullMerge.plan("one\ntwo\nthree\nfour\nfive","start\ntwo\nlocal\nfour\nfive","one\ntwo\nremote\nfour\nend")
        assertEquals(1,p.conflicts.size)
        assertEquals("start\ntwo\nlocal\nfour\nend",p.render(listOf(DiaryPullMerge.Choice.LOCAL)))
        assertEquals("start\ntwo\nremote\nfour\nend",p.render(listOf(DiaryPullMerge.Choice.REMOTE)))
        assertEquals("start\ntwo\nlocal\nremote\nfour\nend",p.render(listOf(DiaryPullMerge.Choice.BOTH)))
    }
    @Test fun concurrentAppendsCanKeepBoth(){
        val p=DiaryPullMerge.plan("head\n","head\nlocal\n","head\nremote\n")
        assertEquals(1,p.conflicts.size)
        assertEquals("head\nlocal\nremote\n",p.render(listOf(DiaryPullMerge.Choice.BOTH)))
    }
}