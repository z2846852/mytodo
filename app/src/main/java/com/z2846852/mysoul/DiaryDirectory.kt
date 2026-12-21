package com.z2846852.mysoul
internal object DiaryDirectory {
    fun order(sections:List<DiaryFormat.Section>,newestFirst:Boolean):List<DiaryFormat.Section>{
        if(!newestFirst)return sections
        return sections.groupBy{it.volume}.values.toList().asReversed().flatMap{group->group.filter{!it.chapter}+group.filter{it.chapter}.asReversed()}
    }
    fun adjacent(sections:List<DiaryFormat.Section>,current:DiaryFormat.Section,delta:Int,newestFirst:Boolean):DiaryFormat.Section?{
        val ordered=order(sections,newestFirst).filter{!current.chapter||it.chapter}
        val index=ordered.indexOf(current)
        return if(index<0)null else ordered.getOrNull(index+delta)
    }
    fun dateLabel(value:String)=DiaryFormat.dateOf(value)?.toString()?: "无日期"
    fun title(s:DiaryFormat.Section):String=if(s.chapter)s.title.ifBlank{dateLabel(s.date)}else s.title
}
