package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
class DiaryDirectoryTest {
    @Test fun reverseViewKeepsNotesAndOriginalText(){
        val text="【卷｜A】\n卷说明\n【日记｜20261201｜甲】\n正文\n【日记｜20261202｜乙】\n正文"
        val sections=DiaryFormat.parse(text).sections
        assertEquals(listOf("卷说明","乙","甲"),DiaryDirectory.order(sections,true).map{it.title})
        assertEquals(sections,DiaryDirectory.order(sections,false))
        assertEquals(text,sections.joinToString(""){text.substring(it.start,it.end)})
    }
    @Test fun adjacentFollowsDisplayedOrderAcrossVolumes(){
        val text="【卷｜A】\n【日记｜20261201｜甲】\n正文\n【日记｜20261202｜乙】\n正文\n【卷｜B】\n【日记｜20261203｜丙】\n正文"
        val sections=DiaryFormat.parse(text).sections
        val chapters=sections.filter{it.chapter}
        assertEquals(listOf("丙","乙","甲"),DiaryDirectory.order(sections,true).filter{it.chapter}.map{it.title})
        assertEquals("乙",DiaryDirectory.adjacent(sections,chapters.last(),1,true)?.title)
        assertEquals("甲",DiaryDirectory.adjacent(sections,chapters[1],1,true)?.title)
        assertNull(DiaryDirectory.adjacent(sections,chapters.first(),1,true))
        assertEquals("乙",DiaryDirectory.adjacent(sections,chapters.first(),1,false)?.title)
    }
    @Test fun dateAndUntitledLabelAreReadable(){
        val s=DiaryFormat.parse("【卷｜A】\n【日记｜20261202｜】\n正文").sections.last()
        assertEquals("2026-12-02",DiaryDirectory.title(s))
        assertEquals("无日期",DiaryDirectory.dateLabel("无"))
    }
}
