package com.z2846852.mysoul

/** Pure layout and category rules for the single scrolling gallery. */
internal object GalleryBrowseLayout {
    const val COLUMNS=3
    val DENSITIES=listOf(2,3,4,5,6,8,10,12,16,20)
    fun normalizeColumns(columns:Int)=DENSITIES.minByOrNull{kotlin.math.abs(it-columns)}?:COLUMNS
    fun rows(count:Int,columns:Int=COLUMNS):Int = if(count<=0)0 else (count-1)/columns.coerceIn(2,20)+1
    fun zoomColumns(columns:Int,ratio:Float):Int{
        val index=DENSITIES.indexOf(normalizeColumns(columns))
        val next=when{ratio>=1.3f->index-1;ratio<=0.77f->index+1;else->index}
        return DENSITIES[next.coerceIn(0,DENSITIES.lastIndex)]
    }
    fun tileEdge(width:Int,columns:Int,gap:Int)=((width-gap*(columns-1))/columns).coerceAtLeast(1)
    fun thumbnailEdge(edge:Int)=listOf(64,128,256,512).firstOrNull{it>=edge}?:512
    fun showOverlay(enabled:Boolean,columns:Int)=enabled&&columns<=8
    data class Row(val start:Int,val count:Int,val header:Boolean=false)
    fun groupRows(dates:List<String>,columns:Int,group:Boolean):List<Row>{
        val result=ArrayList<Row>()
        var start=0
        while(start<dates.size){
            var end=start+1
            if(group){while(end<dates.size&&dates[end]==dates[start])end++;result.add(Row(start,end-start,true))}
            else end=dates.size
            var i=start
            while(i<end){val count=minOf(columns,end-i);result.add(Row(i,count));i+=count}
            start=end
        }
        return result
    }
    fun scrubSensitivity(insetDp:Float)=when{insetDp>=150f->0.025f;insetDp>=80f->0.1f;insetDp>=40f->0.35f;else->1f}
    fun scrub(fraction:Float,dy:Float,track:Float,sensitivity:Float)=(fraction+dy/track.coerceAtLeast(1f)*sensitivity).coerceIn(0f,1f)
    fun seekIndex(count:Int,fraction:Float)=if(count<=1)0 else ((count-1)*fraction.coerceIn(0f,1f)).toInt()
    fun rowFor(rows:List<Row>,index:Int):Int{
        var low=0;var high=rows.lastIndex
        while(low<=high){
            val mid=(low+high)/2
            if(rows[mid].start<=index)low=mid+1 else high=mid-1
        }
        return high.coerceAtLeast(0)
    }
    fun reanchor(first:Int,oldColumns:Int,newColumns:Int):Int =
        if(first<=0)0 else ((first-1)*oldColumns)/newColumns+1
    fun showReturn(first:Int,headerTop:Int,threshold:Int)=first>0||headerTop<=-threshold
    fun toggle(current:Set<GalleryTimeline.Kind>,index:Int):Set<GalleryTimeline.Kind>{
        if(index==0)return emptySet()
        val kind=GalleryTimeline.Kind.values().getOrNull(index-1)?:return current
        val next=if(kind in current)current-kind else current+kind
        return if(next.size==GalleryTimeline.Kind.values().size)emptySet() else next
    }
}
