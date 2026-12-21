package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DiaryAdvancedTest {
    @Test fun undoRedoAndBranching(){
        val h=DiaryUndo("甲",3)
        h.record("甲乙");h.record("甲乙丙")
        assertEquals("甲乙",h.undo())
        assertEquals("甲",h.undo())
        assertEquals("甲乙",h.redo())
        h.record("甲乙丁")
        assertNull(h.redo())
        assertEquals("甲乙",h.undo())
    }
    @Test fun splitMergePreservesBothBodies(){
        val original="【卷｜A】\n【日记｜20261202｜标题】\n甲乙丙丁\n【日记｜无｜末章】\n不变"
        val first=DiaryFormat.parse(original).sections.first{it.chapter}
        val split=DiaryFormat.splitChapter(original,first,2)
        val chapters=DiaryFormat.parse(split).sections.filter{it.chapter}
        assertEquals(3,chapters.size)
        assertEquals("甲乙\n",DiaryFormat.displayBody(split,chapters[0]))
        assertEquals("丙丁\n",DiaryFormat.displayBody(split,chapters[1]))
        assertEquals("不变",DiaryFormat.displayBody(split,chapters[2]))
        val merged=DiaryFormat.mergeNext(split,chapters[0])
        val after=DiaryFormat.parse(merged).sections.filter{it.chapter}
        assertEquals(2,after.size)
        val body=DiaryFormat.displayBody(merged,after[0])
        assertTrue(body.contains("甲乙"))
        assertTrue(body.contains("丙丁"))
        assertTrue(body.contains("标题（续）"))
        assertEquals("不变",DiaryFormat.displayBody(merged,after[1]))
    }
    @Test fun crossBookMoveAndTrashRestorePreserveBlock(){
        val a="【卷｜A】\n【日记｜20261202｜同名】\n原文\n【日记｜无｜另一章】\n保留"
        val b="【卷｜B】\n【日记｜20261202｜同名】\n已有\n"
        val s=DiaryFormat.parse(a).sections.first{it.chapter}
        val block=a.substring(s.start,s.end)
        val (left,right)=DiaryFormat.moveAcross(a,s,b,1)
        assertFalse(left.contains("原文"))
        assertTrue(left.contains("保留"))
        assertEquals(b+block,right)
        assertEquals(2,DiaryFormat.parse(right).sections.count{it.chapter})
        val restored=DiaryFormat.restoreBlock(left,1,block)
        assertTrue(restored.contains(block))
        assertTrue(restored.contains("保留"))
    }
    @Test fun restoreOneChapterDoesNotChangeOtherSections(){
        val current="【卷｜A】\n【日记｜无｜一】\n当前\n【日记｜无｜二】\n不动"
        val old="【卷｜A】\n【日记｜20261202｜旧标题】\n历史\n"
        val s=DiaryFormat.parse(current).sections.first{it.chapter}
        val h=DiaryFormat.parse(old).sections.first{it.chapter}
        assertEquals("【卷｜A】\n【日记｜20261202｜旧标题】\n历史\n【日记｜无｜二】\n不动",
            DiaryFormat.restoreChapter(current,s,old,h))
    }
    @Test fun searchTimelineAndStatsAcrossBooks(){
        val es=DiaryIndex.entries(mapOf("回忆录" to "【卷｜A】\n【日记｜20251202｜事件】\n甲 乙\n【日记｜无｜无日期】\n丙",
            "梦" to "【卷｜B】\n【日记｜20241202｜梦】\n事件丁\n【日记｜20261202｜今天】\n戊"))
        assertEquals(2,DiaryIndex.search(es,"事件").size)
        assertEquals(listOf(2026,2025,2024),DiaryIndex.timeline(es).map{it.date!!.year})
        assertEquals(2,DiaryIndex.onThisDay(es,LocalDate.of(2026,12,2)).size)
        assertEquals(2,DiaryIndex.daily(es)[LocalDate.of(2025,12,2)])
        assertEquals(3,DiaryFormat.wordCount("　甲😀乙\n"))
    }
    @Test fun dailyHeatmapSeparatesBooksAndIgnoresUndated(){
        val es=DiaryIndex.entries(mapOf(
            "梦" to "【卷｜A】\n【日记｜20240229｜一】\n甲乙\n【日记｜无｜无日期】\n不计",
            "回忆录" to "【卷｜B】\n【日记｜20240229｜二】\n甲乙丙",
            "杂记" to "【卷｜C】\n【日记｜20240229｜三】\n甲"))
        val daily=DiaryIndex.dailyByBook(es)
        assertEquals(mapOf("梦" to 2,"回忆录" to 3,"杂记" to 1),daily[LocalDate.of(2024,2,29)])
        assertEquals(1,daily.size)
    }
    @Test fun rejectSplitInsideSurrogatePair(){
        val text="【卷｜A】\n【日记｜无｜测试】\n甲😀乙"
        val s=DiaryFormat.parse(text).sections.first{it.chapter}
        assertTrue(runCatching{DiaryFormat.splitChapter(text,s,2)}.isFailure)
    }
}
