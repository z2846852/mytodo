package com.z2846852.mysoul
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
import java.time.ZoneId
class DiaryPhotoDatesTest{
    @Test fun dateRangeIncludesWholeDayAndNeighbors(){
        val d=LocalDate.of(2026,7,4);val z=ZoneId.of("Asia/Shanghai")
        val (from,until)=DiaryPhotoDates.window(d,1,z)
        assertEquals(d.minusDays(1).atStartOfDay(z).toInstant().toEpochMilli(),from)
        assertEquals(d.plusDays(2).atStartOfDay(z).toInstant().toEpochMilli(),until)
        assertEquals(72L*3600000,until-from)
    }
    @Test fun daylightSavingUsesLocalCalendar(){
        val (from,until)=DiaryPhotoDates.window(LocalDate.of(2026,3,29),0,ZoneId.of("Europe/Berlin"))
        assertEquals(23L*3600000,until-from)
    }
}
