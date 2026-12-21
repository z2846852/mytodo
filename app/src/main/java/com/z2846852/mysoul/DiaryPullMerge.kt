package com.z2846852.mysoul

/** Read-only three-way merge against the last synced book, preserving line endings. */
internal object DiaryPullMerge {
    enum class Choice { LOCAL, REMOTE, BOTH }
    data class Conflict(val start:Int,val local:List<String>,val remote:List<String>)
    private data class Edit(val start:Int,val end:Int,val lines:List<String>,val local:Boolean)
    data class Plan(val parts:List<List<String>>,val conflicts:List<Conflict>){
        fun render(choices:List<Choice>):String {
            require(choices.size==conflicts.size)
            val lines=mutableListOf<String>()
            for(i in parts.indices){
                lines.addAll(parts[i])
                if(i<conflicts.size){
                    val c=conflicts[i]
                    when(choices[i]){
                        Choice.LOCAL->lines.addAll(c.local)
                        Choice.REMOTE->lines.addAll(c.remote)
                        Choice.BOTH->{lines.addAll(c.local);lines.addAll(c.remote)}
                    }
                }
            }
            return lines.joinToString("\n")
        }
    }
    private fun lines(text:String):List<String> = if(text.isEmpty())emptyList() else text.split('\n')
    private fun edits(base:String,other:String,local:Boolean):List<Edit>{
        val result=mutableListOf<Edit>()
        var at=0
        var start=-1
        val replacement=mutableListOf<String>()
        fun flush(){
            if(start>=0){result.add(Edit(start,at,replacement.toList(),local));start=-1;replacement.clear()}
        }
        for(row in GitSideDiff.align(base,other)){
            if(!row.changed){flush();at++;continue}
            if(start<0)start=at
            if(row.oldNo!=null)at++
            if(row.newNo!=null)replacement.add(requireNotNull(row.new))
        }
        flush()
        return result
    }
    fun plan(base:String,local:String,remote:String):Plan {
        val source=lines(base)
        val all=(edits(base,local,true)+edits(base,remote,false))
            .sortedWith(compareBy<Edit>{it.start}.thenBy{it.end})
        val parts=mutableListOf<List<String>>()
        val conflicts=mutableListOf<Conflict>()
        var current=mutableListOf<String>()
        var cursor=0
        var i=0
        while(i<all.size){
            val first=i++
            val low=all[first].start
            var high=all[first].end
            while(i<all.size&&(all[i].start<high||all[i].start==low)){
                high=maxOf(high,all[i].end);i++
            }
            current.addAll(source.subList(cursor,low))
            val group=all.subList(first,i)
            fun side(localSide:Boolean):List<String> = buildList {
                var p=low
                for(e in group)if(e.local==localSide){
                    addAll(source.subList(p,e.start));addAll(e.lines);p=e.end
                }
                addAll(source.subList(p,high))
            }
            val left=side(true);val right=side(false)
            when{
                left==right || group.all{it.local}->current.addAll(left)
                group.none{it.local}->current.addAll(right)
                else->{parts.add(current);current=mutableListOf();conflicts.add(Conflict(low+1,left,right))}
            }
            cursor=high
        }
        current.addAll(source.subList(cursor,source.size));parts.add(current)
        return Plan(parts,conflicts)
    }
}
