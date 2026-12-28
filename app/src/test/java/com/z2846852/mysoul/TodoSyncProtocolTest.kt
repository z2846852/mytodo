package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class TodoSyncProtocolTest {
    private val a="00000000-0000-4000-8000-000000000001"
    private val b="00000000-0000-4000-8000-000000000002"
    private fun record(id:String,title:String="Synthetic",day:String?=null)=TodoSyncRecord(TodoTask(id,title,createdAt=100L,updatedAt=100L),day)
    private val old=record(a)
    @Test fun firstSyncMergesDifferentIdsAndKeepsDates(){
        val local=record(a,day="2026-01-01")
        val remote=record(b)
        val m=TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to local),emptyMap()),mapOf(b to remote))
        assertEquals(mapOf(a to local,b to remote),m.records)
        assertTrue(m.conflicts.isEmpty())
        assertEquals(m.records,TodoSyncProtocol.read(TodoSyncProtocol.write(m.records)))
    }
    @Test fun unchangedLocalPullsAndUnchangedCloudPushes(){
        val changed=record(a,"Changed")
        assertEquals(changed,TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to old),mapOf(a to old)),mapOf(a to changed)).records[a])
        assertEquals(changed,TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to changed),mapOf(a to old)),mapOf(a to old)).records[a])
    }
    @Test fun sameIdAndSameValueNoDuplicate(){
        val m=TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to old),emptyMap()),mapOf(a to old))
        assertEquals(mapOf(a to old),m.records);assertTrue(m.conflicts.isEmpty())
    }
    @Test fun concurrentEditsAndDeleteVersusEditRequireChoice(){
        val l=record(a,"Local");val r=record(a,"Remote")
        val m=TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to l),mapOf(a to old)),mapOf(a to r))
        assertEquals(listOf(TodoSyncConflict(a,l,r,old)),m.conflicts)
        val d=TodoSyncProtocol.merge(TodoSyncSnapshot(emptyMap(),mapOf(a to old)),mapOf(a to r))
        assertEquals(TodoSyncProtocol.deleted,d.conflicts.single().local)
    }
    @Test fun syncedDeletionIsDurableAndRemoteDeletionPulls(){
        val del=TodoSyncProtocol.deleted
        assertEquals(del,TodoSyncProtocol.merge(TodoSyncSnapshot(emptyMap(),mapOf(a to old)),mapOf(a to old)).records[a])
        assertEquals(del,TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to old),mapOf(a to old)),mapOf(a to del)).records[a])
        assertEquals(del,TodoSyncProtocol.merge(TodoSyncSnapshot(emptyMap(),mapOf(a to del)),mapOf(a to del)).records[a])
        assertEquals(mapOf(a to del),TodoSyncProtocol.read(TodoSyncProtocol.write(mapOf(a to del))))
    }
    @Test fun missingCloudBaselineAndDuplicateIdsAreRejected(){
        assertTrue(runCatching{TodoSyncProtocol.merge(TodoSyncSnapshot(mapOf(a to old),mapOf(a to old)),emptyMap())}.isFailure)
        val obj=JSONObject(TodoSyncProtocol.write(mapOf(a to old)))
        val arr=obj.getJSONArray("records");arr.put(arr.getJSONObject(0))
        assertTrue(runCatching{TodoSyncProtocol.read(obj.toString())}.isFailure)
    }
    @Test fun stateRoundTripCompletedPreservesNoteAndNoSchedule(){
        val t=old.task!!.copy(status=TodoStatus.DONE,note="Synthetic note",updatedAt=200L,resolvedAt=200L)
        val rows=mapOf(a to TodoSyncRecord(t))
        assertEquals(rows,TodoSyncProtocol.read(TodoSyncProtocol.write(rows)))
        assertTrue(runCatching{TodoSyncProtocol.write(mapOf(a to TodoSyncRecord(t,"2026-01-01")))}.isFailure)
    }
}
