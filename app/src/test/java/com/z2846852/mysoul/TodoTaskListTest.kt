package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class TodoTaskListTest {
    private val id="00000000-0000-4000-8000-000000000001"
    private val closure="00000000-0000-4000-8000-000000000002"
    private val change="00000000-0000-4000-8000-000000000003"

    @Test fun quickCaptureNeedsOnlyTitleAndDoesNotQueue() {
        val captured=TodoTaskList.capture(TodoState(),"  买个冰柜  ",42,id)
        assertEquals(TodoTask(id,"买个冰柜",createdAt=42,updatedAt=42),captured.tasks.single())
        assertTrue(captured.pending.isEmpty())
        assertTrue(TodoTaskList.update(captured,id,"买个冰柜","量尺寸",TodoStatus.OPEN,43).pending.isEmpty())
    }
    @Test fun unfinishedReasonAndReopenedHistoryBothSurvive() {
        val start=TodoTaskList.capture(TodoState(),"买个冰柜",42,id)
        val closed=TodoTaskList.update(start,id,"买个冰柜","没位置",TodoStatus.CLOSED,50){closure}
        val event=closed.pending.single()
        assertEquals(TodoStatus.CLOSED,closed.tasks.single().status)
        assertEquals(50L,event.task.resolvedAt)
        assertEquals("没位置",event.task.note)
        assertEquals("data/mytodo/action-results/v1/$id/$closure.json",event.path)
        val wire=JSONObject(event.wire())
        assertEquals("closed",wire.getString("status"))
        assertEquals("mytodo_action_history",wire.getString("type"))
        assertFalse(wire.getBoolean("include_in_diary_analysis"))
        val now=TodoTaskList.update(closed,id,"买个冰柜","再看看",TodoStatus.OPEN,60){change}
        assertEquals(id,now.tasks.single().id)
        assertNull(now.tasks.single().resolvedAt)
        assertEquals(listOf(closure,change),now.pending.map{it.id})
        assertEquals("reopened",JSONObject(now.pending.last().wire()).getString("event"))
        assertEquals(event,now.pending.first())
        assertEquals(now,TodoTaskList.read(TodoTaskList.write(now)))
    }
    @Test fun receiptRemovesOnlyTheExactEvent() {
        val open=TodoTaskList.capture(TodoState(),"行动",42,id)
        val done=TodoTaskList.update(open,id,"行动","已处理",TodoStatus.DONE,50){closure}
        val edited=TodoTaskList.update(done,id,"行动","已经收到",TodoStatus.DONE,52){change}
        val sent=TodoTaskList.acknowledge(edited,closure)
        assertEquals(50L,sent.tasks.single().resolvedAt)
        assertEquals(52L,sent.tasks.single().updatedAt)
        assertEquals(listOf(change),sent.pending.map{it.id})
        assertEquals("已经收到",sent.pending.single().task.note)
        assertEquals(sent,TodoTaskList.acknowledge(sent,closure))
        assertThrows(IllegalArgumentException::class.java){TodoTaskList.removeOpen(edited,id)}
    }
    @Test fun upgradingV1DoesNotInventDatesOrLoseCompletion() {
        val v1="""{"schema":1,"tasks":[{"id":"$id","title":"旧待办","done":true},{"id":"$change","title":"没勾","done":false}]}"""
        val state=TodoTaskList.read(v1)
        assertEquals(TodoStatus.DONE,state.tasks.first().status)
        assertEquals(TodoStatus.OPEN,state.tasks.last().status)
        assertTrue(state.tasks.all{it.createdAt==null&&it.updatedAt==null&&it.resolvedAt==null})
        assertEquals(id,state.pending.single().id)
        assertEquals(state,TodoTaskList.read(v1))
        assertEquals(state,TodoTaskList.read(TodoTaskList.write(state)))
        assertTrue(JSONObject(state.pending.single().wire()).isNull("resolved_at_ms"))
        assertNull(TodoTaskList.update(state,id,"旧待办","补备注",TodoStatus.DONE,87){closure}.tasks.first().resolvedAt)
    }
    @Test fun malformedDataIsRejectedWithoutReplacingState() {
        assertThrows(Exception::class.java){TodoTaskList.read("[]")}
        assertThrows(IllegalArgumentException::class.java){TodoTaskList.capture(TodoState()," ",42,id)}
        assertThrows(Exception::class.java){TodoTaskList.update(TodoState(),id,"改名","",TodoStatus.DONE,43)}
    }
}
