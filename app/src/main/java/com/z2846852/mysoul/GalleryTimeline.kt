package com.z2846852.mysoul

import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate

/** Metadata-only day index. Never accesses media bytes. */
internal object GalleryTimeline {
    const val UNKNOWN = "未知日期"
    enum class Kind { CAPTURE, SCREENSHOT, VIDEO, OTHER }
    data class Day(val key:String,val capture:Int,val screenshots:Int,val videos:Int,val other:Int){
        val photos get()=capture+screenshots+other
        val total get()=photos+videos
        fun count(kind:Kind)=when(kind){
            Kind.CAPTURE->capture
            Kind.SCREENSHOT->screenshots
            Kind.VIDEO->videos
            Kind.OTHER->other
        }
    }
    /** Product categories: videos and known screenshots first; remaining dated images are photos. DATE_TAKEN is not proof of camera ownership. */
    fun kind(video:Boolean,album:String,relativePath:String,name:String,takenMs:Long):Kind{
        if(video)return Kind.VIDEO
        val parts=relativePath.replace('\\','/').split('/').filter{it.isNotBlank()}
        val screenshot=album.equals("Screenshots",true)||album.equals("Screenshot",true)||album=="截图"||
            parts.any{it.equals("Screenshots",true)||it.equals("Screenshot",true)||it=="截图"}||
            name.startsWith("Screenshot_",true)||name.startsWith("Screenshot-",true)
        if(screenshot)return Kind.SCREENSHOT
        return if(takenMs>0)Kind.CAPTURE else Kind.OTHER
    }
    fun <T> filterDay(items:Iterable<T>,day:String,category:Kind?,date:(T)->String,kind:(T)->Kind):List<T> =
        items.filter{date(it)==day&&(category==null||kind(it)==category)}
    fun date(takenMs:Long,addedSeconds:Long,zone:ZoneId):String {
        val millis=if(takenMs>0)takenMs else if(addedSeconds>0&&addedSeconds<=Long.MAX_VALUE/1000)addedSeconds*1000 else 0
        return if(millis>0)Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString() else UNKNOWN
    }
    data class Week(val monday:LocalDate?,val cells:List<Day?>)
    /** Keep weekday alignment, but skip whole weeks with no matches. */
    fun weeks(days:List<Day>):List<Week>{
        val byWeek=sortedMapOf<LocalDate,MutableList<Day?>>(reverseOrder())
        var unknown:Day?=null
        for(day in days){
            if(day.total<=0)continue
            val date=runCatching{LocalDate.parse(day.key)}.getOrNull()
            if(date==null){unknown=day;continue}
            val weekday=date.dayOfWeek.value-1
            val monday=date.minusDays(weekday.toLong())
            byWeek.getOrPut(monday){MutableList(7){null}}[weekday]=day
        }
        val result=byWeek.map{(monday,cells)->Week(monday,cells.toList())}
        return result + listOfNotNull(unknown?.let{Week(null,listOf(it)+List(6){null})})
    }
    /** Fixed bins keep a day's color comparable across refreshes and filters. */
    fun intensity(count:Int):Int=when{
        count<=0->0
        count<=5->1
        count<=20->2
        count<=50->3
        count<=100->4
        else->5
    }
    fun <T> days(items:Iterable<T>,key:(T)->String,isVideo:(T)->Boolean):List<Day> =
        categorizedDays(items,key){if(isVideo(it))Kind.VIDEO else Kind.OTHER}
    fun <T> categorizedDays(items:Iterable<T>,key:(T)->String,kind:(T)->Kind):List<Day>{
        val counts=linkedMapOf<String,IntArray>()
        for(item in items){
            val entry=counts.getOrPut(key(item)){IntArray(4)}
            entry[kind(item).ordinal]++
        }
        return counts.map{(date,n)->Day(date,n[0],n[1],n[2],n[3])}.sortedWith(
            compareBy<Day>{it.key==UNKNOWN}.thenByDescending{runCatching{LocalDate.parse(it.key)}.getOrDefault(LocalDate.MIN)})
    }
}
