package com.z2846852.mysoul

import java.time.LocalDate
import java.time.YearMonth

internal object ThisDayReplayPlan {
    const val PHOTO_YEARS=25
    fun photoDates(today:LocalDate,years:Int=PHOTO_YEARS):List<LocalDate> =
        (1..years.coerceIn(0,PHOTO_YEARS)).mapNotNull{offset->
            val month=YearMonth.of(today.year-offset,today.monthValue)
            today.dayOfMonth.takeIf{month.isValidDay(it)}?.let{month.atDay(it)}
        }

    fun <T:Any> interleave(diaries:Map<LocalDate,List<T>>,photos:Map<LocalDate,List<T>>):List<T> =
        (diaries.keys+photos.keys).sortedDescending().flatMap{day->
            val text=diaries[day].orEmpty().take(2)
            val pictures=photos[day].orEmpty().take(3)
            (0 until maxOf(text.size,pictures.size)).flatMap{i->listOfNotNull(text.getOrNull(i),pictures.getOrNull(i))}
        }
}
