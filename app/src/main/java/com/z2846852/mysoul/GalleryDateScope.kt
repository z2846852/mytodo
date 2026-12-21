package com.z2846852.mysoul

/** Explicit browse scope; NONE keeps the initial calendar metadata-only. */
internal data class GalleryDateScope(val all:Boolean=false,val day:String?=null,val start:String?=null,val end:String?=null){
    init { require((start==null)==(end==null));require(start==null||start<=end!!);require(listOf(all,day!=null,start!=null).count{it}<=1) }
    val active get()=all||day!=null||start!=null
    fun key():String?=when{all->"*";day!=null->day;start!=null->"$start/$end";else->null}
    fun label()=when{all->"全部日期";day!=null->day;start!=null->"$start 至 $end";else->"浏览范围"}
    fun includes(date:String)=when{all->true;day!=null->date==day;start!=null->date!=GalleryTimeline.UNKNOWN&&date>=start&&date<=end!!;else->false}
}
