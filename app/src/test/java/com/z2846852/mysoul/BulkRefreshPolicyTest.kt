package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class BulkRefreshPolicyTest {
    @Test fun exclusionsPreserveOrderAndKeepNewReposByDefault(){
        val discovered=listOf("u/B","u/A","u/C")
        assertEquals(listOf("u/B","u/C"),BulkRefreshPolicy.targets(discovered,setOf("u/a")))
        assertEquals(discovered,BulkRefreshPolicy.targets(discovered,emptySet()))
        assertEquals(emptyList<String>(),BulkRefreshPolicy.targets(discovered,setOf("u/a","u/b","u/c")))
    }
    @Test fun removedRepoCanStillBeReincludedAndCaseDoesNotDuplicate(){
        assertEquals(listOf("u/A","u/b"),BulkRefreshPolicy.choices(listOf("u/A"),setOf("u/a","u/b")))
        assertEquals(listOf("u/A"),BulkRefreshPolicy.targets(listOf("u/A"),emptySet()))
    }
    @Test fun hiddenReposAreAbsentFromDashboardAndEveryRefreshButRemainInSettings(){
        val discovered=listOf("u/B","u/A","u/C")
        val hidden=setOf("u/a","u/c")
        val visible=BulkRefreshPolicy.visible(discovered,hidden)
        assertEquals(listOf("u/B"),visible)
        assertEquals(visible,BulkRefreshPolicy.targets(discovered,hidden))
        assertEquals(listOf("u/A","u/B","u/C"),BulkRefreshPolicy.choices(discovered,hidden))
        assertEquals(listOf("u/B","u/A"),BulkRefreshPolicy.visible(discovered,setOf("u/c")))
    }
    @Test fun preferencesAreOwnerScoped(){
        assertEquals(BulkRefreshPolicy.preferenceKey("Owner"),BulkRefreshPolicy.preferenceKey("owner"))
        assertNotEquals(BulkRefreshPolicy.preferenceKey("one"),BulkRefreshPolicy.preferenceKey("two"))
    }
}
