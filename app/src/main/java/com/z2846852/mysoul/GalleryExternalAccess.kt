package com.z2846852.mysoul

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore

/** Fail closed: never transfer marks or an upload to a different MediaStore item. */
internal object GalleryExternalAccess {
    enum class Outcome { MATCH, CHANGED, NOT_VISIBLE, UNVERIFIED }
    data class Report(val changed:Int=0,val notVisible:Int=0,val unverified:Int=0) {
        val blocked get()=changed+notVisible+unverified
        fun explanation():String = buildList {
            if(changed>0)add(changed.toString()+" 项在相册中已被改动或替换")
            if(notVisible>0)add(notVisible.toString()+" 项已不可见（可能已删除、移动或权限已变化）")
            if(unverified>0)add(unverified.toString()+" 项暂时无法核对")
        }.joinToString("；")
    }
    class Blocked(val report:Report):IllegalStateException(report.explanation())
    fun check(resolver:ContentResolver,key:String):Outcome {
        val uri=Uri.parse(key.substringBefore('|'))
        if(uri.scheme!="content"||uri.authority!="media")return Outcome.UNVERIFIED
        return try {
            resolver.query(uri,arrayOf(MediaStore.MediaColumns.DATE_ADDED,MediaStore.MediaColumns.DATE_MODIFIED,MediaStore.MediaColumns.SIZE),null,null,null)?.use{c->
                if(!c.moveToFirst())Outcome.NOT_VISIBLE
                else compare(key,MediaObservation(uri.toString(),c.getLong(0),c.getLong(1),if(c.isNull(2))-1L else c.getLong(2)).key())
            }?:Outcome.UNVERIFIED
        } catch(_:SecurityException){Outcome.NOT_VISIBLE}
          catch(_:Exception){Outcome.UNVERIFIED}
    }
    fun compare(expected:String,current:String?):Outcome =
        if(current==null)Outcome.NOT_VISIBLE else if(expected==current)Outcome.MATCH else Outcome.CHANGED
    fun inspect(keys:Collection<String>,lookup:(String)->Outcome):Report {
        var changed=0;var absent=0;var unknown=0
        keys.distinct().forEach{key->when(lookup(key)){
            Outcome.MATCH->Unit
            Outcome.CHANGED->changed++
            Outcome.NOT_VISIBLE->absent++
            Outcome.UNVERIFIED->unknown++
        }}
        return Report(changed,absent,unknown)
    }
    fun requireMatch(resolver:ContentResolver,keys:Collection<String>){
        val flags=inspect(keys){check(resolver,it)}
        if(flags.blocked>0)throw Blocked(flags)
    }
}
