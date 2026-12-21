package com.z2846852.mysoul

/** Derived metadata only; unknown and unindexed are distinct. */
internal data class GalleryMediaMeta(val camera:String?=null,val country:String?=null,val province:String?=null){
    companion object{
        const val CAMERA_NONE="无相机型号"
        const val CAMERA_UNKNOWN="相机读取未知"
        const val NO_GPS="无 GPS"
        const val REGION_UNKNOWN="地区未知"
        fun cameraName(make:String?,model:String?):String{
            val a=make.orEmpty().trim();val b=model.orEmpty().trim()
            return when{b.isEmpty()->a.ifEmpty{CAMERA_NONE};a.isEmpty()||b.startsWith(a,true)->b;else->"$a $b"}.take(120)
        }
        fun counts(values:Iterable<String>):List<Pair<String,Int>> =
            values.groupingBy{it}.eachCount().map{it.key to it.value}.sortedWith(compareByDescending<Pair<String,Int>>{it.second}.thenBy{it.first})
    }
}
