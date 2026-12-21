package com.z2846852.mysoul
import org.junit.Test
import org.junit.Assert.*
class ResearchRecordsTest {
    private val option=WelfareCatalog.Option(1,"测试","项目","项目")
    private val key=ResearchRecords.Key(1,"项目","测试")
    @Test fun defaultOnlyMeaningfulAndNoFalsePreference(){
        val empty=ResearchRecords.rows(listOf(option),emptySet(),emptyMap(),emptyMap(),emptyList())
        assertFalse(empty.single().meaningful)
        val picked=ResearchRecords.rows(listOf(option),setOf(1),emptyMap(),emptyMap(),emptyList())
        assertEquals(ResearchRecords.State.EXPERIENCED,picked.single().state)
        assertTrue(ResearchRecords.markdown(picked,ResearchRecords.Scope.RESEARCH).contains("项目"))
    }
    @Test fun scopeAndIdentityIndependent(){
        val policies=mapOf(key to ResearchRecords.Policy(ResearchRecords.State.FAILED,ResearchRecords.Scope.MISC))
        val rows=ResearchRecords.rows(listOf(option),setOf(1),emptyMap(),policies,emptyList())
        assertFalse(ResearchRecords.markdown(rows,ResearchRecords.Scope.RESEARCH).contains("## 项目"))
        assertTrue(ResearchRecords.markdown(rows,ResearchRecords.Scope.MISC).contains("实验失败"))
        val changed=ResearchRecords.rows(listOf(option.copy(title="新项目")),emptySet(),emptyMap(),policies,emptyList())
        assertEquals(ResearchRecords.Scope.RESEARCH,changed.first{it.key.title=="新项目"}.policy.scope)
        assertNotEquals(key.stable,ResearchRecords.Key(1,"新项目","测试").stable)
    }
}
