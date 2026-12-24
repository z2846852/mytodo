package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class LinkedActionTest {
    @Test fun optInCreatesOnlyOneLocalTaskAndArchiveKeepsItsSource(){
        val s=TodoTaskList.captureLinked(TodoState(),"sample-correction","做一次验证",10)
        val reopened=TodoTaskList.read(TodoTaskList.write(s))
        val id=ActionBridge.taskId("sample-correction")
        assertNotEquals(ActionBridge.taskId("sample-correction","node"),ActionBridge.taskId("sample-correction"))
        assertEquals(s,reopened)
        assertEquals(s,TodoTaskList.captureLinked(reopened,"sample-correction","不覆盖原标题",11))
        assertTrue(s.pending.isEmpty())
        val done=TodoTaskList.update(s,id,"做一次验证","结果已记录",TodoStatus.DONE,20)
        val event=JSONObject(done.pending.single().wire())
        assertEquals("sample-correction",event.getString("think_source_id"))
        assertEquals("结果已记录",event.getString("note"))
        assertFalse(event.getBoolean("include_in_diary_analysis"))
        assertEquals(done,TodoTaskList.captureLinked(done,"sample-correction","不重开",30))
        val ordinary=TodoTaskList.capture(TodoState(),"买冰柜",1)
        assertFalse(JSONObject(TodoTaskList.update(ordinary,ordinary.tasks.single().id,"买冰柜","",TodoStatus.DONE,2).pending.single().wire()).has("think_source_id"))
    }
}
