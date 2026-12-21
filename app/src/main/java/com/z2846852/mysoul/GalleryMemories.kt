package com.z2846852.mysoul

import java.time.LocalDate
import kotlin.random.Random

/** Photo memories reuse available day counts, without enumerating or opening image files. */
internal object GalleryMemories {
    data class Choices(val anniversaries:List<String>,val surprises:List<String>)
    fun choices(days:List<GalleryTimeline.Day>,today:LocalDate):Choices {
        val cutoff=today.minusDays(90)
        val anniversaries=ArrayList<String>()
        val surprises=ArrayList<String>()
        for(day in days){
            // Exclude screenshot-only and video-only dates from discovery.
            if(day.capture+day.other==0)continue
            val date=runCatching{LocalDate.parse(day.key)}.getOrNull()?:continue
            if(date.year<today.year&&date.month==today.month&&date.dayOfMonth==today.dayOfMonth)anniversaries.add(day.key)
            if(date<=cutoff)surprises.add(day.key)
        }
        return Choices(anniversaries,surprises)
    }
    fun surprise(days:List<String>,last:String?,random:Random=Random.Default):String? {
        if(days.isEmpty())return null
        val excluded=if(days.size>1)days.indexOf(last) else -1
        if(excluded<0)return days.random(random)
        val index=random.nextInt(days.size-1)
        return days[if(index>=excluded)index+1 else index]
    }
}
