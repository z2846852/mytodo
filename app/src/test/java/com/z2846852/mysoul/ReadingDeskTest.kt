package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ReadingDeskTest {
    private val chapters=(1..3).map { TxtChapter("卷$it", "txt/mint/$it.txt") }
    private val mint=TxtBook("mint","Tea Almanac","雨后的散步",chapters)
    private val empty=TxtBook("sky","夜空指南","蓝色笔记",emptyList())
    private val books=listOf(empty,mint)
    @Test fun startsNewAndMatchesMultipleTermsAcrossTitleAndSummary() {
        assertEquals(books, ReadingDesk.select(books,emptyMap(),ReadingDesk.Filter.NEW,""))
        assertEquals(listOf(mint),ReadingDesk.select(books,emptyMap(),ReadingDesk.Filter.ALL,"TEA  雨后"))
        assertEquals(emptyList<TxtBook>(),ReadingDesk.select(books,emptyMap(),ReadingDesk.Filter.ALL,"不存在"))
    }
    @Test fun resumeUsesChapterIdentityNotIndex() {
        val mark=ReadingDesk.Mark(chapters[1].path,500,30);val moved=mint.copy(chapters=chapters.reversed().drop(1))
        assertEquals(0,ReadingDesk.index(moved,mark))
        assertEquals(mint,ReadingDesk.latest(books,mapOf(mint.id to mark)))
        assertEquals(ReadingDesk.Filter.NEW,ReadingDesk.state(empty,mark))
    }
    @Test fun explicitFinishNotJustLastPageAndNewChaptersReopenBook() {
        val last=ReadingDesk.Mark(chapters.last().path,1000,60)
        assertEquals(ReadingDesk.Filter.ACTIVE,ReadingDesk.state(mint,last))
        val done=last.copy(finishedAt=chapters.size)
        assertNull(ReadingDesk.latest(books,mapOf(mint.id to done)))
        assertEquals(listOf(mint),ReadingDesk.select(books,mapOf(mint.id to done),ReadingDesk.Filter.FINISHED,""))
        val extended=mint.copy(chapters=chapters+TxtChapter("新章","txt/mint/4.txt"))
        assertEquals(ReadingDesk.Filter.ACTIVE,ReadingDesk.state(extended,done))
    }
    @Test fun discoverySearchCombinesCurrentGroupAndMetadataWithoutChangingUnderlyingRows() {
        val a=DiscoveryQueue.Card("1","看看海湾","旅行","靠近栈道","旅行")
        val b=DiscoveryQueue.Card("2","整理柜子","家","需要腾出一层","家")
        val all=listOf(a,b)
        assertEquals(listOf(a),DiscoveryQueue.select(all,null,"海湾 栈道"))
        assertTrue(DiscoveryQueue.select(all,"家","栈道").isEmpty())
        assertEquals(listOf(b),DiscoveryQueue.select(all,"家",""))
        assertEquals(listOf(a,b),all)
    }
}
