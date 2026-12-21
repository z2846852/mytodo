package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DiaryFormatTest {
    @Test fun noOpPreservesEveryCharacter(){
        val original="\uFEFF卷前\r\n\r\n第1卷 2024\r\n简介\r\n　　第1章20240229\r\n 内容 \r\n\r\n第1章重复\r\n末尾"
        val p=DiaryFormat.parse(original)
        assertEquals(2,p.sections.count{it.chapter})
        assertEquals(original,p.sections.joinToString(""){original.substring(it.start,it.end)})
        for(s in p.sections)assertEquals(original,DiaryFormat.replace(original,s,original.substring(s.start,s.end)))
    }
    @Test fun editOnlySelectedRange(){
        val original="第1卷 A\n第1章旧\n正文\n第2章新\n不动"
        val s=DiaryFormat.parse(original).sections.first{it.chapter}
        val updated=DiaryFormat.replace(original,s,"第1章改\n新正文\n")
        assertEquals("第1卷 A\n第1章改\n新正文\n第2章新\n不动",updated)
    }
    @Test fun insertBeforeNextVolumeWithoutChangingExistingText(){
        val original="第1卷 A\r\n第1章正文\r\n第2卷 B\r\n第1章末尾"
        val updated=DiaryFormat.addChapter(original,1,LocalDate.of(2026,12,2))
        assertEquals(original,updated.replace("第2章20261202\r\n\r\n",""))
        assertEquals(3,DiaryFormat.parse(updated).sections.count{it.chapter})
    }
    @Test fun diffIncludesWhitespaceAndFinalNewline(){
        assertNotEquals("无变化",DiaryFormat.diff("a\r\n","a\n"))
        assertTrue(DiaryFormat.diff("a\n","a").contains("No newline"))
        assertEquals("无变化",DiaryFormat.diff("原文","原文"))
    }
    @Test fun appendToLargeBookWithoutTruncation(){
        val original="第1卷 2026\n第1章20261128\n"+"中文日记\n".repeat(100_000)
        assertTrue(original.toByteArray(Charsets.UTF_8).size>1_048_576)
        val updated=DiaryFormat.addChapter(original,1,LocalDate.of(2026,12,2))
        assertTrue(updated.startsWith(original))
        assertEquals(original+"第2章20261202\n\n",updated)
    }

    @Test fun migratedMarkersAreOnlyBoundaries(){
        val original="【卷｜序】\n【序｜书前内容】\n序文\n【卷｜2026】\n第1卷 2026\n【日记｜未知｜旧】\n第1章旧\n第5章这是正文\n【日记｜2026-12-02｜】\n尾文"
        val p=DiaryFormat.parse(original)
        assertEquals(2,p.volumes.size)
        assertEquals(2,p.sections.count{it.chapter})
        assertEquals(original,p.sections.joinToString(""){original.substring(it.start,it.end)})
        val s=p.sections.first{it.chapter}
        assertEquals(original,DiaryFormat.editBody(original,s,DiaryFormat.displayBody(original,s)))
        assertTrue(DiaryFormat.displayBody(original,s).contains("第5章这是正文"))
    }
    @Test fun literalMarkerEscapesAndRoundTrips(){
        val original="【卷｜2026】\n【日记｜未知｜A】\n原文\n【日记｜未知｜B】\n尾文"
        val s=DiaryFormat.parse(original).sections.first{it.chapter}
        val body="【日记｜未知｜正文】\n\\【卷｜正文】\n第5章\n"
        val edited=DiaryFormat.editBody(original,s,body)
        val p=DiaryFormat.parse(edited)
        assertEquals(2,p.sections.count{it.chapter})
        assertEquals(body,DiaryFormat.displayBody(edited,p.sections.first{it.chapter}))
    }
    @Test fun chapterMoveInsertRenameDelete(){
        val original="【卷｜A】\n【日记｜未知｜一】\n甲\n【日记｜未知｜二】\n乙\n【卷｜B】\n【日记｜未知｜三】\n丙"
        val s=DiaryFormat.parse(original).sections.first{it.chapter}
        val moved=DiaryFormat.moveChapter(original,s,2,1)
        val q=DiaryFormat.parse(moved)
        assertEquals(listOf("二","三","一"),q.sections.filter{it.chapter}.map{it.title})
        assertTrue(moved.contains("丙\n【日记｜未知｜一】\n甲\n"))
        val inserted=DiaryFormat.insertChapter(moved,2,q.sections.last{it.chapter},"新","2026-12-02")
        val last=DiaryFormat.parse(inserted).sections.last{it.chapter}
        val renamed=DiaryFormat.renameChapter(inserted,last,"未知","改")
        val changed=DiaryFormat.parse(renamed).sections.last{it.chapter}
        assertEquals("改",changed.title)
        assertEquals(moved,DiaryFormat.deleteChapter(renamed,changed))
    }
    @Test fun volumeOperations(){
        val original="【卷｜A】\n【日记｜未知｜a】\n甲\n【卷｜B】\n【日记｜未知｜b】\n乙\n"
        val moved=DiaryFormat.moveVolume(original,1,1)
        assertEquals(listOf("B","A"),DiaryFormat.parse(moved).volumes.map{it.title})
        val renamed=DiaryFormat.renameVolume(moved,2,"C")
        assertEquals(listOf("B","C"),DiaryFormat.parse(renamed).volumes.map{it.title})
        assertEquals("【卷｜B】\n【日记｜未知｜b】\n乙\n",DiaryFormat.deleteVolume(renamed,2))
    }

    @Test fun newDateMarkersAndLegacyAreAllRecognized(){
        val text="【卷｜A】\n【日记｜20261202｜新】\n甲\n【日记｜无｜杂记】\n乙\n【日记｜2026-12-01｜旧】\n丙\n【日记｜未知｜旧】\n丁"
        assertEquals(listOf("20261202","无","2026-12-01","未知"),DiaryFormat.parse(text).sections.filter{it.chapter}.map{it.date})
        assertEquals("20261202",DiaryFormat.dateField("2026-12-02"))
        assertEquals("20261202",DiaryFormat.dateField("20261202"))
        assertEquals("无",DiaryFormat.dateField("未知"))
        assertTrue(runCatching{DiaryFormat.dateField("20260230")}.isFailure)
        val appended=DiaryFormat.insertChapter(text,1,null,"新","2026-12-03")
        assertTrue(appended.contains("【日记｜20261203｜新】"))
    }
    @Test fun formattingPreservesNonblankLinesAndIsIdempotent(){
        val text="【卷｜A】\r\n第1卷 A\r\n【日记｜20261202｜新】\r\n　　第1章 原标题\r\n\t甲　 \r\n　　\t乙\r\n  \r\n【小标题】\r\n正文"
        val result=DiaryFormat.formatBook(text)
        assertEquals("【卷｜A】\r\n第1卷 A\r\n【日记｜20261202｜新】\r\n第1章 原标题\r\n\r\n　　甲　 \r\n\r\n　　乙\r\n\r\n【小标题】\r\n\r\n　　正文",result)
        assertEquals(result,DiaryFormat.formatBook(result))
        assertEquals(text.lines().map{it.trimStart(' ','\t','\u3000','\u00a0')}.filter{it.isNotEmpty()},result.lines().map{it.trimStart(' ','\t','\u3000','\u00a0')}.filter{it.isNotEmpty()})
        assertEquals(1,DiaryFormat.parse(result).sections.count{it.chapter})
    }
    @Test fun formatKeepsEscapedMarkersAndNormalChapterWords(){
        val original="【卷｜A】\n【日记｜无｜测试】\n正文\n\\【日记｜20261202｜正文】\n第5章 是正文\n"
        val result=DiaryFormat.formatBook(original)
        assertTrue(result.contains("\\【日记｜20261202｜正文】"))
        assertTrue(result.contains("　　第5章 是正文"))
        assertEquals(1,DiaryFormat.parse(result).sections.count{it.chapter})
        assertEquals(result,DiaryFormat.formatBook(result))
    }
    @Test fun autoIndentOnlyAfterTypedNewline(){
        assertEquals("\n　　",DiaryFormat.autoIndent("甲\n",2))
        assertEquals("\n　　",DiaryFormat.autoIndent("甲\n乙",2))
        assertEquals("\n",DiaryFormat.autoIndent("甲\n　　乙",2))
        assertEquals("",DiaryFormat.autoIndent("甲",1))
    }

    @Test fun typedBreakKeepsExactlyOneBlankLine(){
        fun check(text:String,at:Int,expected:String){
            val edit=DiaryFormat.paragraphBreak(text,at)!!
            val actual=text.replaceRange(edit.start,edit.end,edit.replacement)
            assertEquals(expected,actual)
            assertEquals(expected.indexOf("　　",expected.indexOf('\n'))+2,edit.cursor)
        }
        check("甲\n",2,"甲\n\n　　")
        check("甲\n乙",2,"甲\n\n　　乙")
        check("甲\n\n　　乙",2,"甲\n\n　　乙")
        check("甲\n\n\n　　乙",3,"甲\n\n　　乙")
        check("甲\n\n　　\n",6,"甲\n\n　　")
        check("甲\r\n乙",3,"甲\r\n\r\n　　乙")
        assertNull(DiaryFormat.paragraphBreak("甲",1))
    }

    @Test fun paragraphGapsExactlyOneWithoutChangingSectionEdges(){
        val text="【卷｜A】\n【日记｜无｜测试】\n\n甲\n乙\n\n\n\n丙\n\n【日记｜无｜尾】\n丁"
        val expected="【卷｜A】\n【日记｜无｜测试】\n\n　　甲\n\n　　乙\n\n　　丙\n\n【日记｜无｜尾】\n　　丁"
        assertEquals(expected,DiaryFormat.formatBook(text))
        assertEquals(expected,DiaryFormat.formatBook(expected))
        assertEquals("　　",DiaryFormat.autoIndent("甲\n\n",3))
        assertEquals("\r\n　　",DiaryFormat.autoIndent("甲\r\n",3))
    }
}
