package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class TodoTaskListTest {
    @Test fun creationEditAndRoundTripPreserveIdentityAndCompletion() {
        val first = TodoTaskList.save(emptyList(), null, "  测试一  ").single().copy(done = true)
        val second = TodoTaskList.save(listOf(first), null, "测试二")
        assertEquals("测试一", second.last().title)
        val edited = TodoTaskList.save(second, first.id, "改名")
        assertEquals(first.copy(title = "改名"), edited.last())
        assertEquals(edited, TodoTaskList.read(TodoTaskList.write(edited)))
    }
    @Test fun malformedDataIsRejectedInsteadOfReplacingTheList() {
        assertThrows(Exception::class.java) { TodoTaskList.read("[]") }
        assertThrows(IllegalArgumentException::class.java) { TodoTaskList.save(emptyList(), null, " ") }
        assertThrows(IllegalArgumentException::class.java) { TodoTaskList.save(emptyList(), "missing", "改名") }
    }
}
