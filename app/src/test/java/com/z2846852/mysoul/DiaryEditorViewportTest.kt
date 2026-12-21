package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Test

class DiaryEditorViewportTest {
    @Test fun lastLineCanCenterWithAndWithoutKeyboard(){
        for(height in listOf(861,459,220)){
            val lastCenter=3400
            val maxScroll=3416+DiaryEditorViewport.tailSpace(height)-height
            val y=DiaryEditorViewport.center(lastCenter,height,maxScroll)
            assertEquals(height/2,lastCenter-y)
        }
    }
    @Test fun shortPagesAndScrollBoundsStayStable(){
        assertEquals(0,DiaryEditorViewport.center(60,400,0))
        assertEquals(75,DiaryEditorViewport.center(700,400,75))
        assertEquals(0,DiaryEditorViewport.tailSpace(0))
    }
}
