package com.z2846852.mysoul
import java.time.LocalDate
import java.time.ZoneId
internal object DiaryPhotoDates {
    /** Inclusive start, exclusive end; use local midnight, not fixed 24-hour increments. */
    fun window(day:LocalDate,radius:Int,zone:ZoneId):Pair<Long,Long>{
        require(radius in 0..7)
        return day.minusDays(radius.toLong()).atStartOfDay(zone).toInstant().toEpochMilli() to
            day.plusDays(radius.toLong()+1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
