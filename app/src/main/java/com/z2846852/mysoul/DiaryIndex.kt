package com.z2846852.mysoul

import java.time.LocalDate

/** In-memory editor undo/redo; persistent recovery is handled independently by DiaryStore. */
internal class DiaryUndo(initial:String,private val limit:Int=60){
    private val undo=ArrayDeque<String>()
    private val redo=ArrayDeque<String>()
    var current=initial
        private set
    fun record(value:String){
        if(value==current)return
        undo.addLast(current)
        while(undo.size>limit)undo.removeFirst()
        current=value;redo.clear()
    }
    val canUndo get()=undo.isNotEmpty()
    val canRedo get()=redo.isNotEmpty()
    fun undo():String?{
        val value=undo.removeLastOrNull()?:return null
        redo.addLast(current);current=value;return value
    }
    fun redo():String?{
        val value=redo.removeLastOrNull()?:return null
        undo.addLast(current);current=value;return value
    }
}
internal object DiaryIndex {
    data class Entry(val book:String,val volume:String,val section:DiaryFormat.Section,val body:String){
        val date get()=DiaryFormat.dateOf(section.date)
        val words get()=DiaryFormat.wordCount(body)
        val title get()=section.title.ifBlank{"无标题"}
    }
    fun entries(books:Map<String,String>):List<Entry> = books.flatMap{(book,text)->
        val p=DiaryFormat.parse(text)
        p.sections.filter{it.chapter||DiaryFormat.displayBody(text,it).isNotBlank()}.map{s->
            Entry(book,p.volumes.firstOrNull{it.id==s.volume}?.title.orEmpty(),s,DiaryFormat.displayBody(text,s))
        }
    }
    fun search(entries:List<Entry>,query:String)=entries.filter{e->
        query.isNotBlank()&&listOf(e.book,e.volume,e.title,e.section.date,e.body).any{it.contains(query,true)}
    }
    fun snippet(e:Entry,query:String):String{
        val i=e.body.indexOf(query,ignoreCase=true)
        if(i<0)return e.body.take(100)
        val start=(i-32).coerceAtLeast(0)
        return (if(start>0)"…" else "")+e.body.substring(start,(i+query.length+64).coerceAtMost(e.body.length))+(if(i+query.length+64<e.body.length)"…" else "")
    }
    fun timeline(entries:List<Entry>)=entries.filter{it.date!=null}.sortedByDescending{it.date}
    fun onThisDay(entries:List<Entry>,today:LocalDate)=timeline(entries).filter{e->
        e.date?.let{it.year<today.year&&it.month==today.month&&it.dayOfMonth==today.dayOfMonth}==true
    }
    fun dailyByBook(entries:List<Entry>):Map<LocalDate,Map<String,Int>> = entries.filter{it.date!=null}.groupBy{it.date!!}.mapValues{(_,es)->es.groupBy{it.book}.mapValues{(_,book)->book.sumOf{it.words}}}
    fun daily(entries:List<Entry>):Map<LocalDate,Int> = entries.filter{it.date!=null}.groupBy{it.date!!}.mapValues{(_,es)->es.sumOf{it.words}}
}
