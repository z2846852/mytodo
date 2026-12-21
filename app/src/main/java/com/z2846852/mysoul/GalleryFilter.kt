package com.z2846852.mysoul

internal enum class MediaLocation { PRESENT, ABSENT, UNKNOWN }
internal enum class LocationFilter { ANY, PRESENT, ABSENT, UNKNOWN }
internal data class GalleryFilter(
    val minBytes:Long?=null,val maxBytes:Long?=null,val location:LocationFilter=LocationFilter.ANY,
    val kinds:Set<GalleryTimeline.Kind> = GalleryTimeline.Kind.values().toSet(),
    val camera:String?=null,val country:String?=null,val province:String?=null
){
    init { require(minBytes==null||minBytes>=0);require(maxBytes==null||maxBytes>=0);require(minBytes==null||maxBytes==null||minBytes<=maxBytes) }
    val hasFacets get()=camera!=null||country!=null||province!=null
    val active get()=minBytes!=null||maxBytes!=null||location!=LocationFilter.ANY||kinds.size!=GalleryTimeline.Kind.values().size||hasFacets
    fun facetsMatch(meta:GalleryMediaMeta?)=(camera==null||camera==meta?.camera)&&(country==null||country==meta?.country)&&(province==null||province==meta?.province)
    fun metadataMatches(size:Long,kind:GalleryTimeline.Kind)=kind in kinds&&
        ((minBytes==null&&maxBytes==null)||(size>=0&&(minBytes==null||size>=minBytes)&&(maxBytes==null||size<=maxBytes)))
    fun locationMatches(value:MediaLocation)=when(location){
        LocationFilter.ANY->true
        LocationFilter.PRESENT->value==MediaLocation.PRESENT
        LocationFilter.ABSENT->value==MediaLocation.ABSENT
        LocationFilter.UNKNOWN->value==MediaLocation.UNKNOWN
    }
    companion object{
        fun bytesFromMiB(value:String):Long?{
            if(value.isBlank())return null
            val bytes=value.trim().toBigDecimal().multiply(java.math.BigDecimal(1048576))
            require(bytes.signum()>=0&&bytes<=java.math.BigDecimal(Long.MAX_VALUE))
            return bytes.setScale(0,java.math.RoundingMode.HALF_UP).longValueExact()
        }
    }
}
