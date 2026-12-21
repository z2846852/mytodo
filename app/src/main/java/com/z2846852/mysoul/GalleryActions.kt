package com.z2846852.mysoul

/** A provisional local identity, NOT a global photo ID. Changes in observations
 * deliberately orphan old intents rather than apply them to reused MediaStore IDs. */
internal data class MediaObservation(
    val uri:String,val addedSeconds:Long,val modifiedSeconds:Long,val size:Long
){
    fun key():String = listOf(uri,addedSeconds.toString(),modifiedSeconds.toString(),size.toString()).joinToString("|")
}

internal enum class GalleryState { INBOX, REVIEWED, ARCHIVE, TRASH }
internal data class GalleryMark(val state:GalleryState=GalleryState.INBOX,
    val favorite:Boolean=false,val hidden:Boolean=false,val tags:Set<String> = emptySet())

internal object GalleryActions {
    fun apply(mark:GalleryMark,action:String,value:String=""):GalleryMark = when(action){
        "inbox" -> mark.copy(state=GalleryState.INBOX)
        "reviewed" -> mark.copy(state=GalleryState.REVIEWED)
        "archive" -> mark.copy(state=GalleryState.ARCHIVE)
        "trash" -> mark.copy(state=GalleryState.TRASH)
        "favorite" -> mark.copy(favorite=value=="true")
        "hidden" -> mark.copy(hidden=value=="true")
        "tag_add" -> mark.copy(tags=mark.tags+validatedTag(value))
        "tag_remove" -> mark.copy(tags=mark.tags-validatedTag(value))
        else -> throw IllegalArgumentException("Unknown gallery action")
    }
    private fun validatedTag(value:String):String {
        val tag=value.trim()
        require(tag.isNotEmpty() && tag.length<=80 && !tag.any{it.isISOControl()})
        return tag
    }
    fun active(mark:GalleryMark)=mark.state in setOf(GalleryState.INBOX,GalleryState.REVIEWED) && !mark.hidden
}
