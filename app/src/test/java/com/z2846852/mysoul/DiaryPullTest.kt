package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Test

class DiaryPullTest {
    private val clean=DiaryStore.Book("梦","old","base","base")
    private val pending=clean.copy(draft="draft")

    @Test fun downloadsOnlyCleanOrAlreadyMatchingBooks(){
        assertEquals(DiaryPullDecision.DOWNLOAD,diaryPullDecision(null,"new","remote"))
        assertEquals(DiaryPullDecision.DOWNLOAD,diaryPullDecision(clean,"new","remote"))
        assertEquals(DiaryPullDecision.DOWNLOAD,diaryPullDecision(pending,"new","draft"))
        assertEquals(DiaryPullDecision.KEEP,diaryPullDecision(clean,"old","base"))
    }

    @Test fun neverOverwritesAnUnpublishedDraft(){
        assertEquals(DiaryPullDecision.KEEP,diaryPullDecision(pending,"old","base"))
        assertEquals(DiaryPullDecision.CONFLICT,diaryPullDecision(pending,"new","remote"))
    }
}
