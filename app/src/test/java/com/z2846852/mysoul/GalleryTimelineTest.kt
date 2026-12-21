package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class GalleryTimelineTest {
    data class Media(val date:String,val video:Boolean=false)
    @Test fun onlyPopulatedDatesNewestFirst(){
        val result=GalleryTimeline.days(listOf(Media("2024-12-30"),Media("2026-12-03"),Media("2026-12-03",true),Media(GalleryTimeline.UNKNOWN),Media("2026-11-29")),{it.date},{it.video})
        assertEquals(listOf("2026-12-03","2026-11-29","2024-12-30",GalleryTimeline.UNKNOWN),result.map{it.key})
        assertEquals(1,result.first().photos)
        assertEquals(1,result.first().videos)
        assertEquals(2,result.first().total)
        assertTrue(GalleryTimeline.days(emptyList<Media>(),{it.date},{it.video}).isEmpty())
    }
    @Test fun captureTimeAndLocalMidnight(){
        val zone=ZoneId.of("Asia/Shanghai")
        val t=Instant.parse("2026-12-02T16:01:00Z").toEpochMilli()
        assertEquals("2026-12-03",GalleryTimeline.date(t,1,zone))
        assertEquals("2026-12-03",GalleryTimeline.date(0,t/1000,zone))
        assertEquals(GalleryTimeline.UNKNOWN,GalleryTimeline.date(0,0,zone))
    }
    @Test fun weeksAlignMondayAndSkipEmptyWeeks(){
        val d=GalleryTimeline.days(listOf(Media("2026-12-03"),Media("2026-12-07"),Media("2026-11-16"),Media(GalleryTimeline.UNKNOWN)),{it.date},{it.video})
        val w=GalleryTimeline.weeks(d)
        assertEquals(listOf("2026-12-07","2026-11-30","2026-11-16",null),w.map{it.monday?.toString()})
        assertEquals("2026-12-03",w[1].cells[3]?.key)
        assertNull(w[1].cells[0])
        assertEquals(7,w[1].cells.size)
        assertEquals(GalleryTimeline.UNKNOWN,w.last().cells[0]?.key)
    }
    @Test fun selectedDayOverviewAndCategoryFilters(){
        val k=GalleryTimeline.Kind.values()
        val items=k.map{"2026-12-03" to it}+listOf("2026-12-02" to k[0],"2026-12-03" to k[0])
        assertEquals(5,GalleryTimeline.filterDay(items,"2026-12-03",null,{it.first},{it.second}).size)
        assertEquals(2,GalleryTimeline.filterDay(items,"2026-12-03",k[0],{it.first},{it.second}).size)
        assertEquals(1,GalleryTimeline.filterDay(items,"2026-12-03",k[2],{it.first},{it.second}).size)
        assertTrue(GalleryTimeline.filterDay(items,"2026-12-01",null,{it.first},{it.second}).isEmpty())
    }
    @Test fun categoryCountsAndPrecedence(){
        val k=GalleryTimeline.Kind.values()
        val days=GalleryTimeline.categorizedDays(listOf(k[0],k[0],k[1],k[2],k[3]),{"2026-12-03"},{it})
        val day=days.single()
        assertEquals(listOf(2,1,1,1),k.map{day.count(it)})
        assertEquals(5,day.total)
        assertEquals(4,day.photos)
        assertEquals(GalleryTimeline.Kind.VIDEO,GalleryTimeline.kind(true,"Screenshots","Pictures/Screenshots/","Screenshot_1.mp4",1))
        assertEquals(GalleryTimeline.Kind.SCREENSHOT,GalleryTimeline.kind(false,"Screenshots","DCIM/Screenshots/","Screenshot_1.jpg",1))
        assertEquals(GalleryTimeline.Kind.CAPTURE,GalleryTimeline.kind(false,"Camera","DCIM/Camera/","IMG_1.jpg",1))
        assertEquals(GalleryTimeline.Kind.OTHER,GalleryTimeline.kind(false,"Camera","DCIM/Camera/","IMG_1.jpg",0))
        assertEquals(GalleryTimeline.Kind.CAPTURE,GalleryTimeline.kind(false,"WeChat","Pictures/WeChat/","IMG_1.jpg",1))
        assertEquals(GalleryTimeline.Kind.CAPTURE,GalleryTimeline.kind(false,"Downloads","Download/","photo.jpg",1))
        assertEquals(GalleryTimeline.Kind.OTHER,GalleryTimeline.kind(false,"Downloads","Download/","photo.jpg",0))
        assertEquals(listOf(0,1,1,2,2,3,3,4,4,5),listOf(0,1,5,6,20,21,50,51,100,101).map{GalleryTimeline.intensity(it)})
    }
}
