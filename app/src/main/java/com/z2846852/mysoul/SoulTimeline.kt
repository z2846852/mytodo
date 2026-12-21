package com.z2846852.mysoul

import java.time.LocalDate

/** Local chronological index; unknown dates and plans retain their source semantics. */
internal object SoulTimeline {
    data class Item(val date:LocalDate?,val kind:String,val title:String,val detail:String,val open:()->Unit)
    fun group(items:List<Item>,scope:String,kind:String,today:LocalDate):List<Map.Entry<LocalDate?,List<Item>>> {
        val year=scope.removeSuffix(" 年").toIntOrNull()
        return items.asSequence().filter{kind=="全部"||it.kind==kind}.filter{item->
            when(scope){
                "全部日期"->true
                "无日期"->item.date==null
                "那年今日"->item.date?.let{it.year<today.year&&it.month==today.month&&it.dayOfMonth==today.dayOfMonth}==true
                else->year!=null&&item.date?.year==year
            }
        }.groupBy{it.date}.entries.sortedWith(compareByDescending<Map.Entry<LocalDate?,List<Item>>>{it.key!=null}.thenByDescending{it.key})
    }
}
