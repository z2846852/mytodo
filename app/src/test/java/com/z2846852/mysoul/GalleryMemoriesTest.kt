package com.z2846852.mysoul

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class GalleryMemoriesTest {
    private val today=LocalDate.parse("2026-12-07")

    @Test fun choosesPastSameDayAndSurpriseWithoutScreenshotOrVideoOnlyDates(){
        val days=listOf(
            GalleryTimeline.Day("2026-12-07",2,0,0,0),
            GalleryTimeline.Day("2025-12-07",1,0,0,0),
            GalleryTimeline.Day("2024-12-07",0,10,0,0),
            GalleryTimeline.Day("2023-12-07",0,0,1,0),
            GalleryTimeline.Day("2022-12-07",0,0,0,1),
            GalleryTimeline.Day("2026-09-08",1,0,0,0),
            GalleryTimeline.Day("2026-09-09",1,0,0,0),
            GalleryTimeline.Day(GalleryTimeline.UNKNOWN,1,0,0,0)
        )
        val choices=GalleryMemories.choices(days,today)
        assertEquals(listOf("2025-12-07","2022-12-07"),choices.anniversaries)
        assertEquals(listOf("2025-12-07","2022-12-07","2026-09-08"),choices.surprises)
    }

    @Test fun surpriseIsEmptySafeAndDoesNotImmediatelyRepeatAnAvailableDay(){
        assertNull(GalleryMemories.surprise(emptyList(),null))
        assertEquals("a",GalleryMemories.surprise(listOf("a"),"a"))
        val random=Random(17)
        val shown=List(50){GalleryMemories.surprise(listOf("a","b","c"),"b",random)}
        assertEquals(setOf("a","c"),shown.toSet())
    }
}
