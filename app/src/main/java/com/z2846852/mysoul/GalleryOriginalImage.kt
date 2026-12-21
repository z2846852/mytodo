package com.z2846852.mysoul

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build

/** Decode original local bytes rather than MediaStore thumbnails; bound decoded memory. */
internal object GalleryOriginalImage {
    data class Result(val bitmap:Bitmap,val width:Int,val height:Int,val sampled:Boolean)
    fun sampleSize(width:Int,height:Int):Int{
        var sample=1
        while(maxOf(width,height)/sample>4096||
            (width.toLong()/sample)*(height.toLong()/sample)>16_777_216L)sample*=2
        return sample
    }
    fun decode(resolver:ContentResolver,uri:Uri):Result{
        if(Build.VERSION.SDK_INT>=28){
            var width=0;var height=0;var sample=1
            val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,uri)){decoder,info,_->
                width=info.size.width;height=info.size.height
                sample=sampleSize(width,height)
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sample)
            }
            return Result(bitmap,width,height,sample>1)
        }
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        resolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,bounds)}
        require(bounds.outWidth>0&&bounds.outHeight>0)
        val sample=sampleSize(bounds.outWidth,bounds.outHeight)
        val options=BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}
        val bitmap=resolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}?:error("Image unavailable")
        val orientation=runCatching{resolver.openInputStream(uri)?.use{ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)}?:1}.getOrDefault(1)
        val matrix=Matrix()
        when(orientation){
            2->matrix.setScale(-1f,1f)
            3->matrix.setRotate(180f)
            4->matrix.setScale(1f,-1f)
            5->{matrix.setRotate(90f);matrix.postScale(-1f,1f)}
            6->matrix.setRotate(90f)
            7->{matrix.setRotate(270f);matrix.postScale(-1f,1f)}
            8->matrix.setRotate(270f)
        }
        val oriented=if(matrix.isIdentity)bitmap else Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,matrix,true).also{if(it!==bitmap)bitmap.recycle()}
        return if(orientation in 5..8)Result(oriented,bounds.outHeight,bounds.outWidth,sample>1)
            else Result(oriented,bounds.outWidth,bounds.outHeight,sample>1)
    }
}
