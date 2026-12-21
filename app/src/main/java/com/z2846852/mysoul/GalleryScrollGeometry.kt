package com.z2846852.mysoul

/** One pixel-distance coordinate for seeking and reporting position.
 * Includes the calendar header, date headers, photo rows and the viewport.
 * Prefix sums are cached by the caller; seeking is logarithmic.
 */
internal class GalleryScrollGeometry(heights:IntArray,viewport:Int){
    data class Target(val position:Int,val inset:Int)
    private val starts=LongArray(heights.size+1)
    init{for(i in heights.indices)starts[i+1]=starts[i]+heights[i].coerceAtLeast(1)}
    val maxOffset=(starts.last()-viewport.coerceAtLeast(0)).coerceAtLeast(0L)
    fun offset(fraction:Float):Long=(maxOffset*fraction.coerceIn(0f,1f).toDouble()).toLong().coerceIn(0L,maxOffset)
    fun fraction(offset:Long):Float=if(maxOffset==0L)0f else (offset.coerceIn(0L,maxOffset).toDouble()/maxOffset).toFloat()
    fun currentOffset(position:Int,inset:Int):Long {
        if(starts.size<=1)return 0L
        return (starts[position.coerceIn(0,starts.size-2)]+inset).coerceIn(0L,maxOffset)
    }
    fun locate(offset:Long):Target{
        if(starts.size<=1)return Target(0,0)
        val value=offset.coerceIn(0L,maxOffset)
        var low=0;var high=starts.size-2
        while(low<high){
            val mid=(low+high+1)/2
            if(starts[mid]<=value)low=mid else high=mid-1
        }
        return Target(low,(value-starts[low]).coerceAtMost(starts[low+1]-starts[low]).toInt())
    }
}
