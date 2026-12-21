package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class DiaryParagraphEnterTest {
    @Test fun splitParagraphKeepsTheRightSideAndPlacesCaretAfterIndent(){
        val source="　　前半段后半段"
        val at=source.indexOf("后")
        val change=DiaryFormat.enterParagraph(source,at,at)!!
        val result=source.replaceRange(change.start,change.end,change.replacement)
        assertEquals("　　前半段\n\n　　后半段",result)
        assertEquals(result.indexOf("后"),change.cursor)
    }
    @Test fun selectedTextAndCrLfFollowTheSameRule(){
        val source="第一段\r\n\r\n　　保留删掉后半段"
        val lo=source.indexOf("删");val hi=source.indexOf("后")
        val change=DiaryFormat.enterParagraph(source,hi,lo)!!
        val result=source.replaceRange(change.start,change.end,change.replacement)
        assertEquals("第一段\r\n\r\n　　保留\r\n\r\n　　后半段",result)
        assertEquals(result.indexOf("后"),change.cursor)
        assertNull(DiaryFormat.enterParagraph(source,-1,-1))
    }
    @Test fun emptyEditorCanStartAnIndentedParagraph(){
        val change=DiaryFormat.enterParagraph("",0,0)!!
        assertEquals("\n　　",change.replacement)
        assertEquals(3,change.cursor)
    }
}
