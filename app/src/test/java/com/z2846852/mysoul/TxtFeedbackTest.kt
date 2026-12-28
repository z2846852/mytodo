package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class TxtFeedbackTest {
    private val chapter=TxtChapter("第一章","txt/book/ch1.txt")
    private val book=TxtBook("book","书","简介",listOf(chapter))
    private val shelf=TxtShelf("a".repeat(40),listOf(book))
    @Test fun feedbackRoundTripsAndPreservesRevision() {
        val event=TxtFeedback.create(shelf,book,chapter,10,"喜欢","改进")
        assertEquals(event,TxtFeedback.parse(event.wire()))
        assertTrue(event.path.startsWith("data/mytodo/txt-feedback/v1/book/"))
        assertEquals(chapter.path,event.chapterPath)
        assertNotEquals(event.id,TxtFeedback.create(shelf,book,chapter,0,"","").id)
    }
    @Test fun invalidScoreOrWrongChapterRejected() {
        assertTrue(runCatching{TxtFeedback.create(shelf,book,null,11,"","")}.isFailure)
        assertTrue(runCatching{TxtFeedback.create(shelf,book,TxtChapter("X","txt/other/a.txt"),5,"","")}.isFailure)
    }
}
