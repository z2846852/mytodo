package com.z2846852.mysoul

import com.z2846852.mykit.RequirementPreview
import com.z2846852.mykit.RequirementRow
import org.junit.Assert.*
import org.junit.Test

class HomeDevSummaryTest {
    private fun cached(build:Run?=null,test:Run?=null,req:RequirementPreview?=null,note:String="",releaseError:String?=null)=
        CachedRepo(RepoOverview(null,releaseError,build,"",test,"",req,note),1L)

    @Test fun unknownAndEmptyRegistryRemainDistinct(){
        val d=HomeDevSummary.from(listOf(null,cached(),cached(req=RequirementPreview(emptyList()))))
        assertEquals(3,d.total)
        assertEquals(2,d.cached)
        assertEquals(1,d.registered)
        assertEquals(0,d.pending)
        assertEquals(0,HomeDevSummary.from(emptyList()).registered)
    }

    @Test fun requirementsAndCiAreIndependentAndReposNotDoubleCounted(){
        val fail=Run("a","completed","failure","")
        val active=Run("b","in_progress","","")
        val preview=RequirementPreview(listOf(RequirementRow("AR-1","需求","验收","待自动化","模块","待自动化")))
        val d=HomeDevSummary.from(listOf(cached(fail,fail,preview),cached(active,active),cached(note="读取失败",releaseError="读取失败"),null))
        assertEquals(1,d.registered)
        assertEquals(preview.pending,d.pending)
        assertEquals(1,d.failed)
        assertEquals(1,d.running)
        assertEquals(1,d.readErrors)
        assertEquals(3,d.cached)
        assertEquals(4,d.total)
    }
}
