package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ActionScaleAndSourceTest {
    private fun id(n:Int)=UUID(0x1234L,n.toLong()).toString()
    @Test fun fullLegacySnapshotDoesNotBlockLocalCaptureOrResultNumber1501() {
        val old=JSONObject().put("schema",1).put("tasks",JSONArray((1..1500).map {
            JSONObject().put("id",id(it)).put("title","fixture-"+it).put("done",true)
        }))
        val state=TodoTaskList.read(old.toString())
        assertEquals(1500,state.tasks.size)
        assertEquals(1500,state.pending.size)
        val captured=TodoTaskList.capture(state,"new",4,id(1501))
        val closed=TodoTaskList.update(captured,id(1501),"new","offline",TodoStatus.DONE,5){id(5000)}
        assertEquals(1501,closed.tasks.size);assertEquals(1501,closed.pending.size)
        val restored=TodoTaskList.read(TodoTaskList.write(closed))
        assertEquals(closed,restored);assertEquals(state.pending,restored.pending.take(1500))
        assertTrue(restored.pending.first().task.resolvedAt==null)
    }
    @Test fun onlyCardIdentityDecidesReentryAndAnIndependentCaptureRemainsIndependent() {
        val first=TodoTaskList.captureCocoon(TodoState(),"card-1","same title",10)
        val task=first.tasks.single()
        val done=TodoTaskList.update(first,task.id,"edited title","memo",TodoStatus.DONE,20){id(1)}
        assertEquals(done,TodoTaskList.captureCocoon(done,"card-1","renamed card",30))
        val other=TodoTaskList.captureCocoon(done,"card-2","same title",40)
        val free=TodoTaskList.capture(other,"same title",45,id(2))
        assertEquals(3,free.tasks.map{it.id}.distinct().size)
        assertNull(free.tasks.first().cocoonSource)
        assertNull(task.thinkSource);assertNotEquals(ActionBridge.taskId("card-1","node"),task.id)
        assertEquals("card-1",TodoTaskList.read(TodoTaskList.write(done)).tasks.single().cocoonSource)
        assertFalse(done.pending.single().wire().contains("think_source"))
        assertEquals("card-1",JSONObject(done.pending.single().wire()).getString("todo_source_id"))
    }
    @Test fun overTenThousandLocalRecordsSurviveRestoreWithNoArtificialQuota() {
        val tasks=(1..10030).map{TodoTask(id(it),"fixture "+it,TodoStatus.DONE)}
        val restored=TodoTaskList.read(TodoTaskList.write(TodoState(tasks,tasks.map{TodoResult(it.id,it)})))
        assertEquals(tasks,restored.tasks);assertEquals(tasks,restored.pending.map{it.task})
    }
}
