package com.z2846852.mysoul
import com.z2846852.mykit.GitDiffView
import org.junit.Assert.*
import org.junit.Test

class GitDiffViewHostTest {
    private fun row(i:Int,changed:Boolean)=GitDiffView.Line(i,"旧"+i,i,"新"+i,changed)
    @Test fun contiguousLinesMakeOneJumpAndPrefixIsInitiallyCollapsed(){
        val rows=(1..10).map{row(it,it in setOf(6,7,10))}
        assertEquals(listOf(5,9),GitDiffView.changeStarts(rows))
        val html=GitDiffView.html("双栏",rows)
        assertTrue(html.contains("<details><summary>展开前 3 行"))
        assertTrue(html.contains("id='change-1'"))
        assertTrue(html.contains("href='#change-2'>下一处"))
        assertTrue(html.contains("href='#change-1'>上一处"))
        assertFalse(html.contains("id='change-3'"))
    }
    @Test fun untrustedDiaryTextAlwaysStaysTextAndNoChangeHasNoLinks(){
        val html=GitDiffView.html("<script>",listOf(GitDiffView.Line(1,"<img src=x>",1,"&",false)))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("&lt;img src=x&gt;"))
        assertTrue(html.contains("&amp;"))
        assertTrue(html.contains("没有差异"))
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("href="))
    }
}
