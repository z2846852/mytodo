package com.z2846852.mysoul

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SoulTimelineTest {
    private val today=LocalDate.of(2026,12,3)
    private fun item(date:String?,kind:String)=SoulTimeline.Item(date?.let{LocalDate.parse(it)},kind,kind,""){}
    @Test fun groupedChronologicallyWithUnknownLast(){
        val list=listOf(item(null,"日记"),item("2024-12-03","财务"),item("2026-12-03","日记"),item("2026-12-03","认知"))
        val groups=SoulTimeline.group(list,"全部日期","全部",today)
        assertEquals(listOf(today,LocalDate.of(2024,12,3),null),groups.map{it.key})
        assertEquals(2,groups.first().value.size)
        assertEquals(1,SoulTimeline.group(list,"那年今日","全部",today).size)
        assertEquals(1,SoulTimeline.group(list,"2026 年","认知",today).single().value.size)
        assertNull(SoulTimeline.group(list,"无日期","全部",today).single().key)
    }
}
