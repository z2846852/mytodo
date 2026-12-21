package com.z2846852.mysoul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ContentUris
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Read-only MediaStore access. Only user-selected local URI references are saved. */
internal class DiaryPhotoGallery(private val activity:Activity,private val prefs:SharedPreferences,private val worker:ExecutorService){
    data class Photo(val uri:Uri,val time:Long,val fallback:Boolean)
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density).toInt()
    fun permissions()=when{
        Build.VERSION.SDK_INT>=34->arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT>=33->arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else->arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    fun hasAccess()=permissions().any{activity.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
    private fun fullAccess()=activity.checkSelfPermission(permissions().first())==PackageManager.PERMISSION_GRANTED
    private fun collection()=if(Build.VERSION.SDK_INT>=29)MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private fun query(day:LocalDate,radius:Int):List<Photo>{
        val (from,until)=DiaryPhotoDates.window(day,radius,ZoneId.systemDefault())
        val id=MediaStore.Images.Media._ID;val taken=MediaStore.Images.Media.DATE_TAKEN;val added=MediaStore.Images.Media.DATE_ADDED
        val selection="(($taken >= ? AND $taken < ?) OR (($taken IS NULL OR $taken <= 0) AND $added >= ? AND $added < ?))"
        val args=arrayOf(from.toString(),until.toString(),(from/1000).toString(),(until/1000).toString())
        val result=ArrayList<Photo>()
        val projection=if(Build.VERSION.SDK_INT>=29)arrayOf(id,taken,added,MediaStore.Images.Media.VOLUME_NAME) else arrayOf(id,taken,added)
        activity.contentResolver.query(collection(),projection,selection,args,null)?.use{c->
            while(c.moveToNext()){
                val time=c.getLong(1);val fallback=time<=0
                val volume=if(Build.VERSION.SDK_INT>=29)c.getString(3) else null
                val source=if(Build.VERSION.SDK_INT>=29&&!volume.isNullOrBlank())MediaStore.Images.Media.getContentUri(volume) else collection()
                result.add(Photo(ContentUris.withAppendedId(source,c.getLong(0)),if(fallback)c.getLong(2)*1000 else time,fallback))
            }
        }?:error("相册不可读取")
        return result.sortedBy{it.time}
    }
    fun memories(day:LocalDate):List<Photo> = query(day,0).filter{!it.fallback}.take(3)

    @Suppress("DEPRECATION")
    internal fun thumbnail(uri:Uri,size:Int):Bitmap?{
        return if(Build.VERSION.SDK_INT>=29)activity.contentResolver.loadThumbnail(uri,Size(size,size),null)
        else MediaStore.Images.Thumbnails.getThumbnail(activity.contentResolver,ContentUris.parseId(uri),
            MediaStore.Images.Thumbnails.MINI_KIND,null)
    }
    fun open(day:LocalDate,changed:()->Unit){
        val root=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(0xff141619.toInt());setPadding(dp(10),dp(6),dp(10),dp(6))}
        fun label(s:String)=TextView(activity).apply{text=s;textSize=14f;setTextColor(0xffd8d8d8.toInt());setPadding(dp(6),dp(7),dp(6),dp(7))}
        val title=label("‹  "+day.toString()+" · 相册");title.textSize=18f;root.addView(title)
        val options=LinearLayout(activity).apply{gravity=Gravity.CENTER_VERTICAL}
        root.addView(options)
        val ranges=listOf(0,1,3,7)
        val spinner=Spinner(activity)
        spinner.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,listOf("当天","前后 1 天","前后 3 天","前后 7 天"))
        options.addView(spinner,LinearLayout.LayoutParams(0,dp(48),1f))
        val only=CheckBox(activity).apply{text="已关联"}
        options.addView(only)
        val status=label("读取中…");root.addView(status)
        val grid=GridView(activity).apply{numColumns=3;verticalSpacing=dp(4);horizontalSpacing=dp(4);stretchMode=GridView.STRETCH_COLUMN_WIDTH}
        root.addView(grid,LinearLayout.LayoutParams(-1,0,1f))
        val dialog=Dialog(activity,android.R.style.Theme_Material_NoActionBar)
        dialog.setContentView(root);dialog.show();dialog.window?.setLayout(-1,-1)
        title.setOnClickListener{dialog.dismiss()}
        val thumbs=Executors.newFixedThreadPool(2)
        // Keep cache byte-bounded using a separate size-aware cache.
        val images=object:android.util.LruCache<String,Bitmap>(16*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.byteCount}
        var items=emptyList<Photo>()
        var selected=linked(prefs,day).toMutableSet()
        var revision=0
        fun setLink(uri:String,value:Boolean){
            if(value)selected.add(uri)else selected.remove(uri)
            prefs.edit().putStringSet(key(day),selected.toSet()).apply();changed()
        }
        val adapter=object:BaseAdapter(){
            override fun getCount()=items.size
            override fun getItem(position:Int)=items[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:View?,parent:ViewGroup?):View{
                val photo=items[position];val key=photo.uri.toString()
                val tile=convertView as? FrameLayout?:FrameLayout(activity).apply{
                    layoutParams=AbsListView.LayoutParams(-1,dp(126))
                    addView(ImageView(activity).apply{scaleType=ImageView.ScaleType.CENTER_CROP;setBackgroundColor(0xff303238.toInt())},FrameLayout.LayoutParams(-1,-1))
                    addView(TextView(activity).apply{textSize=11f;setTextColor(Color.WHITE);setBackgroundColor(0x99000000.toInt());setPadding(dp(4),dp(3),dp(4),dp(3))},FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
                }
                val image=tile.getChildAt(0) as ImageView;val caption=tile.getChildAt(1) as TextView
                image.tag=key;image.setImageDrawable(null)
                val date=if(photo.time>0)Instant.ofEpochMilli(photo.time).atZone(ZoneId.systemDefault()).toLocalDate().toString().drop(5) else "日期未知"
                caption.text=date+(if(photo.fallback)" · 文件时间" else "")+(if(key in selected)"  ✓" else "")
                tile.contentDescription=caption.text.toString()
                val cached=images.get(key)
                if(cached!=null)image.setImageBitmap(cached) else if(!thumbs.isShutdown)thumbs.execute{
                    val bmp=runCatching{thumbnail(photo.uri,dp(150))}.getOrNull()
                    if(bmp!=null){images.put(key,bmp);activity.runOnUiThread{if(dialog.isShowing&&image.tag==key)image.setImageBitmap(bmp)}}
                }
                return tile
            }
        }
        grid.adapter=adapter
        fun refresh(){
            val serial=++revision;status.text="读取中…"
            val linkedOnly=only.isChecked;val radius=ranges[spinner.selectedItemPosition.coerceIn(0,ranges.lastIndex)]
            val refs=selected.toSet()
            worker.execute{
                val result=runCatching{
                    if(linkedOnly)refs.mapNotNull{runCatching{Photo(Uri.parse(it),0,false)}.getOrNull()}
                    else query(day,radius)
                }
                activity.runOnUiThread{
                    if(!dialog.isShowing||serial!=revision)return@runOnUiThread
                    result.fold({list->
                        items=list;adapter.notifyDataSetChanged()
                        status.text=list.size.toString()+" 张 · 已关联 "+selected.size+" 张"+(if(!fullAccess())" · 仅授权照片" else "")
                    },{status.text="读取失败，请检查相册授权";items=emptyList();adapter.notifyDataSetChanged()})
                }
            }
        }
        grid.setOnItemClickListener{_,_,position,_->
            val photo=items.getOrNull(position)?:return@setOnItemClickListener
            val uri=photo.uri.toString()
            val preview=ImageView(activity).apply{adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER;minimumHeight=dp(260)}
            val view=AlertDialog.Builder(activity).setTitle(if(uri in selected)"已关联照片" else "照片预览")
                .setView(preview).setNegativeButton("关闭",null)
                .setPositiveButton(if(uri in selected)"取消关联" else "关联到 "+day){_,_->setLink(uri,uri !in selected);refresh()}
                .setNeutralButton("查看原图"){_,_->runCatching{
                    activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(photo.uri,"image/*").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure{Toast.makeText(activity,"无法打开原图",Toast.LENGTH_SHORT).show()}}.create()
            view.show()
            if(!thumbs.isShutdown)thumbs.execute{
                val bmp=runCatching{thumbnail(photo.uri,dp(800))}.getOrNull()
                activity.runOnUiThread{if(view.isShowing){if(bmp!=null)preview.setImageBitmap(bmp)else preview.contentDescription="照片不可用或已删除"}}
            }
        }
        spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){refresh()}
        }
        only.setOnCheckedChangeListener{_,_->refresh()}
        dialog.setOnDismissListener{revision++;thumbs.shutdownNow();images.evictAll();changed()}
        refresh()
    }
    companion object{
        private fun key(day:LocalDate)="diary/photos/"+day
        fun linked(prefs:SharedPreferences,day:LocalDate):Set<String> = prefs.getStringSet(key(day),emptySet()).orEmpty().toSet()
    }
}
