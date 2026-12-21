package com.z2846852.mysoul

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Geocoder
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.util.Locale
import kotlin.math.roundToInt

/** Regenerable, private derived index, isolated from the operation journal. */
internal class GalleryMetadataIndex(context:Context):SQLiteOpenHelper(context,"gallery-derived-meta.db",null,1){
    override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE meta (media_key TEXT PRIMARY KEY, camera TEXT, country TEXT, province TEXT)")}
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){db.execSQL("DROP TABLE IF EXISTS meta");onCreate(db)}
    fun load():Map<String,GalleryMediaMeta> = readableDatabase.rawQuery("SELECT media_key,camera,country,province FROM meta",null).use{c->
        buildMap{while(c.moveToNext())put(c.getString(0),GalleryMediaMeta(c.getString(1),c.getString(2),c.getString(3)))}
    }
    fun putAll(rows:Map<String,GalleryMediaMeta>){
        val db=writableDatabase;db.beginTransaction()
        try{
            rows.forEach{(key,value)->
                val cv=ContentValues().apply{put("media_key",key);put("camera",value.camera);put("country",value.country);put("province",value.province)}
                check(db.insertWithOnConflict("meta",null,cv,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
}

/** Only created following an explicit user confirmation. Raw coordinates never persisted.
 * Rounded coordinates reduce precision and repeated system geocoder calls. */
internal class GalleryRegionLookup(context:Context){
    private val geocoder=Geocoder(context,Locale.SIMPLIFIED_CHINESE)
    private val cache=HashMap<Pair<Int,Int>,Pair<String,String>>()
    private var failures=0
    @Suppress("DEPRECATION")
    fun region(lat:Double,lon:Double):Pair<String,String>{
        val unknown=GalleryMediaMeta.REGION_UNKNOWN to GalleryMediaMeta.REGION_UNKNOWN
        if(!lat.isFinite()||!lon.isFinite()||lat !in -90.0..90.0||lon !in -180.0..180.0)return unknown
        val key=(lat*100).roundToInt() to (lon*100).roundToInt()
        cache[key]?.let{return it}
        // Stop calling a failing service after several consecutive failures; retry via a new explicit scan.
        if(failures>=3)return unknown
        val result=runCatching{
            val a=geocoder.getFromLocation(key.first/100.0,key.second/100.0,1)?.firstOrNull()?:error("No address")
            val country=a.countryName?.trim()?.takeIf{it.isNotEmpty()}?:a.countryCode?:GalleryMediaMeta.REGION_UNKNOWN
            val area=a.adminArea?.trim()?.takeIf{it.isNotEmpty()}
            country to (if(area==null)GalleryMediaMeta.REGION_UNKNOWN else "$country · $area")
        }.getOrNull()
        if(result==null){failures++;return unknown}
        failures=0;cache[key]=result;return result
    }
}
internal object GalleryMetadataReader{
    private val videoGps=Regex("^([+-][0-9]+(?:\\.[0-9]+)?)([+-][0-9]+(?:\\.[0-9]+)?).*")
    fun read(context:Context,uri:Uri,video:Boolean,old:GalleryMediaMeta?,lookup:GalleryRegionLookup?):GalleryMediaMeta{
        var camera=old?.camera
        var country=old?.country
        var province=old?.province
        val resolver=context.contentResolver
        val needsRegion=lookup!=null&&(country==null||province==null||country==GalleryMediaMeta.REGION_UNKNOWN||province==GalleryMediaMeta.REGION_UNKNOWN)
        if(video){
            if(camera==null)camera=GalleryMediaMeta.CAMERA_NONE
            if(needsRegion){
                val coords=runCatching{
                    val retriever=MediaMetadataRetriever()
                    try{
                        retriever.setDataSource(context,if(Build.VERSION.SDK_INT>=29)MediaStore.setRequireOriginal(uri) else uri)
                        val text=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                        if(text==null)null else{
                            val m=videoGps.matchEntire(text)?:error("Unknown GPS")
                            m.groupValues[1].toDouble() to m.groupValues[2].toDouble()
                        }
                    }finally{retriever.release()}
                }
                val region=coords.fold({if(it==null)GalleryMediaMeta.NO_GPS to GalleryMediaMeta.NO_GPS else lookup!!.region(it.first,it.second)},{GalleryMediaMeta.REGION_UNKNOWN to GalleryMediaMeta.REGION_UNKNOWN})
                country=region.first;province=region.second
            }
        }else if(camera==null||needsRegion){
            val result=runCatching{
                val source=if(needsRegion&&Build.VERSION.SDK_INT>=29)MediaStore.setRequireOriginal(uri) else uri
                resolver.openInputStream(source)?.use{stream->
                    val exif=ExifInterface(stream)
                    if(camera==null)camera=GalleryMediaMeta.cameraName(exif.getAttribute(ExifInterface.TAG_MAKE),exif.getAttribute(ExifInterface.TAG_MODEL))
                    if(needsRegion){
                        val coords=FloatArray(2)
                        val region=if(exif.getLatLong(coords))lookup!!.region(coords[0].toDouble(),coords[1].toDouble()) else GalleryMediaMeta.NO_GPS to GalleryMediaMeta.NO_GPS
                        country=region.first;province=region.second
                    }
                }?:error("Unreadable media")
            }
            if(result.isFailure){
                if(camera==null)camera=GalleryMediaMeta.CAMERA_UNKNOWN
                if(needsRegion){country=GalleryMediaMeta.REGION_UNKNOWN;province=GalleryMediaMeta.REGION_UNKNOWN}
            }
        }
        return GalleryMediaMeta(camera,country,province)
    }
}
