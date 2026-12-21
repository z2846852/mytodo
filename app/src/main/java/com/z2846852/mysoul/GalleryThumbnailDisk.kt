package com.z2846852.mysoul

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.security.MessageDigest

/** Regenerable, private, bounded cache. No original bytes or metadata exported. */
internal class GalleryThumbnailDisk(cache:File){
    private val dir=File(cache,"gallery-thumbnails-v1").apply{mkdirs()}
    private val limit=96L*1024*1024
    private var writes=0
    private fun file(key:String)=File(dir,MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString(""){ "%02x".format(it.toInt() and 255) }+".jpg")
    @Synchronized fun get(key:String):Bitmap?{
        val f=file(key);if(!f.isFile)return null
        return BitmapFactory.decodeFile(f.path)?.also{f.setLastModified(System.currentTimeMillis())}
    }
    @Synchronized fun put(key:String,bitmap:Bitmap){
        val f=file(key);if(f.exists())return
        val tmp=File(dir,f.name+".tmp")
        try{tmp.outputStream().use{if(!bitmap.compress(Bitmap.CompressFormat.JPEG,82,it))return};tmp.renameTo(f)}
        finally{tmp.delete()}
        if(++writes%64==0){
            val files=dir.listFiles()?.filter{it.extension=="jpg"}?.sortedBy{it.lastModified()}.orEmpty()
            var size=files.sumOf{it.length()}
            for(old in files){if(size<=limit)break;val length=old.length();if(old.delete())size-=length}
        }
    }
}
