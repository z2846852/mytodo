package com.z2846852.mysoul

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ActionPlanTest {
    @Test fun homeKeepsEveryUnfinishedDayAndNeverSchedulesImplicitly(){
        val today=LocalDate.of(2026,12,31)
        assertEquals("status = 'OPEN'",ActionPlan.where(PlanLane.ALL,null,"",today).first)
        assertNull(ActionPlan.captureDay(PlanLane.ALL,today))
        assertNull(ActionPlan.captureDay(PlanLane.INBOX,today))
        assertEquals("2026-12-31",ActionPlan.captureDay(PlanLane.TODAY,today))
        assertEquals("2027-01-01",ActionPlan.captureDay(PlanLane.UPCOMING,today))
    }
    private val dec31=LocalDate.of(2026,12,31)
    @Test fun localDaysDoNotExpireAtMidnightOrBecomeFakeDeadlines() {
        assertEquals("未安排", ActionPlan.caption(null,dec31))
        assertEquals("今天做", ActionPlan.caption("2026-12-31",dec31))
        assertEquals("明天做", ActionPlan.caption("2027-01-01",dec31))
        assertTrue(ActionPlan.caption("2026-12-30",dec31).contains("待续办"))
        assertTrue(ActionPlan.caption("2027-01-02",dec31).contains("2027/1/2"))
        assertThrows(java.time.format.DateTimeParseException::class.java){ActionPlan.day("2026-02-30")}
    }
    @Test fun allSearchesAreBoundLiteralAndCoverTitlesAndNotes(){
        val (sql,args)=ActionPlan.where(PlanLane.TODAY,null,"  猫_%'  ",dec31)
        assertArrayEquals(arrayOf("2026-12-31","猫_%'","猫_%'"),args)
        assertTrue(sql.contains("plan_day <= ?"));assertTrue(sql.contains("instr(lower(note_text)"));assertFalse(sql.contains("猫"))
        assertFalse(sql.contains("LIKE",true));assertEquals(3,sql.count{it=='?'})
        assertTrue(ActionPlan.where(PlanLane.UPCOMING,null,"",dec31).first.contains("plan_day > ?"))
        assertTrue(ActionPlan.where(PlanLane.INBOX,null,"",dec31).first.contains("plan_day IS NULL"))
        assertEquals("status = 'OPEN'",ActionPlan.where(PlanLane.ALL,null,"",dec31).first)
    }
    @Test fun resultFiltersCannotIncludeOpenTasksAndNeverChangeOldEvidence(){
        val (s,a)=ActionPlan.where(null,TodoStatus.CLOSED,"",dec31)
        assertEquals("status = ?",s);assertArrayEquals(arrayOf("CLOSED"),a)
        assertTrue(ActionPlan.where(null,null,"",dec31).first.contains("!= 'OPEN'"))
        assertThrows(IllegalArgumentException::class.java){ActionPlan.where(null,TodoStatus.OPEN,"",dec31)}
        val raw=TodoResult("local-event",TodoTask("local-id","fixture",TodoStatus.DONE)).wire()
        assertFalse(raw.contains("plan_day"));assertFalse(raw.contains("title_text"))
    }
}
