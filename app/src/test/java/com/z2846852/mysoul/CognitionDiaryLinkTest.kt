package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class CognitionDiaryLinkTest {
    private val original="【卷｜2026】\n【日记｜20260101｜样例】\n第一段\n目标段落\n结尾\n【日记｜20260102｜另章】\n其他内容"
    @Test fun resolvesPinnedLineToChapter(){
        val p=CognitionDiaryLink.passage(original,4,4)
        assertEquals("样例",p.section?.title)
        assertEquals("目标段落",p.anchor)
        assertTrue(p.body.contains("第一段"))
    }
    @Test fun findsMovedEvidenceAfterInsertion(){
        val p=CognitionDiaryLink.passage(original,4,4)
        val modified=original.replace("第一段","新内容\n第一段")
        val m=CognitionDiaryLink.match(modified,p)
        assertEquals("目标段落",m?.anchor)
        assertEquals("样例",m?.section?.title)
    }
    @Test fun refusesChangedEvidence(){
        val p=CognitionDiaryLink.passage(original,4,4)
        assertNull(CognitionDiaryLink.match(original.replace("目标段落","不同段落"),p))
    }
    @Test fun refusesAmbiguousChapters(){
        val p=CognitionDiaryLink.passage(original,4,4)
        assertNull(CognitionDiaryLink.match(original+"\n【日记｜20260101｜样例】\n目标段落",p))
    }
    @Test fun refusesRepeatedAnchorInsideChapter(){
        val p=CognitionDiaryLink.passage(original,4,4)
        assertNull(CognitionDiaryLink.match(original.replace("目标段落","目标段落\n目标段落"),p))
    }
    @Test fun crossingChapterBoundaryFallsBackToHistoricalExcerpt(){
        val p=CognitionDiaryLink.passage(original,5,7)
        assertNull(p.section)
        assertTrue(p.body.contains("【日记｜20260102｜另章】"))
        assertNull(CognitionDiaryLink.match(original,p))
    }
    @Test fun acceptsCrLfAndUnterminatedLastLine(){
        val p=CognitionDiaryLink.passage(original.replace("\n","\r\n"),7,7)
        assertEquals("其他内容",p.anchor)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsOutOfRangeLine(){
        CognitionDiaryLink.passage(original,9,9)
    }
}
