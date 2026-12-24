package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class TodoToolCatalogTest {
    @Test fun featuresHaveOneReachableIdentityAndAnExplanation(){
        val entries=TodoToolCatalog.tools
        assertEquals(TodoToolCatalog.Target.values().toSet(),entries.map{it.id}.toSet())
        assertEquals(entries.size,entries.distinctBy{it.id}.size)
        assertTrue(entries.all{it.title.isNotBlank()&&it.detail.length>=10})
    }
    @Test fun searchCombinesTermsAcrossNameAndExplanation(){
        assertEquals(listOf(TodoToolCatalog.Target.BACKUP,TodoToolCatalog.Target.COMPUTER),TodoToolCatalog.match("视频  配对").map{it.id})
        assertEquals(listOf(TodoToolCatalog.Target.BACKUP),TodoToolCatalog.match("视频  续传").map{it.id})
        assertTrue(TodoToolCatalog.match("txt").any{it.id==TodoToolCatalog.Target.BOOKS})
        assertTrue(TodoToolCatalog.match("not-present").isEmpty())
    }
    @Test fun pinnedToolsRespectFiltersAndDiscardUnknownOldKeys(){
        val pins=TodoToolCatalog.decodePins(setOf("BOOKS","DELETED_FEATURE"))
        assertEquals(setOf(TodoToolCatalog.Target.BOOKS),pins)
        assertEquals(listOf(TodoToolCatalog.Target.BOOKS),TodoToolCatalog.match("",pins=pins).map{it.id})
        assertTrue(TodoToolCatalog.match("",TodoToolCatalog.Group.PLAN,pins).isEmpty())
        assertTrue(TodoToolCatalog.match("",pins=emptySet()).isEmpty())
    }
}
