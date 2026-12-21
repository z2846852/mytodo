package com.z2846852.mysoul

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ThisDayReplayPlanTest {
    @Test fun onlyUsesExactPastDatesIncludingLeapDays(){
        assertEquals(listOf(LocalDate.of(2020,2,29)),ThisDayReplayPlan.photoDates(LocalDate.of(2024,2,29),6))
        assertEquals(listOf(LocalDate.of(2025,12,6),LocalDate.of(2024,12,6)),
            ThisDayReplayPlan.photoDates(LocalDate.of(2026,12,6),2))
    }
    @Test fun alternatesMediaAndIncludesDatesWithOnlyOneSource(){
        val recent=LocalDate.of(2025,12,6);val old=recent.minusYears(1)
        assertEquals(listOf("d1","p1","d2","p2","p3","older"),ThisDayReplayPlan.interleave(
            mapOf(recent to listOf("d1","d2","excluded")),mapOf(recent to listOf("p1","p2","p3","excluded"),old to listOf("older"))))
    }
}
