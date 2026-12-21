package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.widget.*

internal class DiaryPageAppearance(private val prefs:SharedPreferences){
    data class Style(val background:Int,val foreground:Int,val muted:Int,val divider:Int,val light:Boolean,
        val size:Int,val family:String,val bold:Boolean,val lineExtra:Int,val letterSpacing:Float,
        val margin:Int,val indent:Boolean,val paragraphExtra:Int,val autoIndent:Boolean)
    fun get():Style{
        val theme=prefs.getInt("diary/page/theme",0).coerceIn(0,3)
        val palette=palettes[theme]
        val family=families[prefs.getInt("diary/page/font",0).coerceIn(0,families.lastIndex)]
        return Style(palette[0],palette[1],palette[2],palette[3],theme>=2,
            prefs.getInt("diary/page/size",18).coerceIn(12,30),family,prefs.getBoolean("diary/page/bold",false),
            prefs.getInt("diary/page/line",8).coerceIn(0,20),prefs.getInt("diary/page/letter",1).coerceIn(0,10)/100f,
            prefs.getInt("diary/page/margin",22).coerceIn(8,40),prefs.getBoolean("diary/page/indent",true),
            prefs.getInt("diary/page/paragraph",4).coerceIn(0,20),prefs.getBoolean("diary/page/autoIndent",true))
    }
    fun settings(activity:Activity,changed:()->Unit){
        val panel=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(24,12,24,16)}
        fun caption(s:String)=TextView(activity).apply{text=s;textSize=14f;panel.addView(this)}
        fun pick(label:String,key:String,options:List<String>,default:Int=0){
            caption(label)
            val spinner=Spinner(activity)
            spinner.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,options)
            spinner.setSelection(prefs.getInt("diary/page/"+key,default).coerceIn(0,options.lastIndex))
            spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){
                    prefs.edit().putInt("diary/page/"+key,position).apply();changed()
                }
            }
            panel.addView(spinner)
        }
        fun slider(label:String,key:String,min:Int,max:Int,default:Int){
            val value=prefs.getInt("diary/page/"+key,default).coerceIn(min,max)
            val title=caption(label+" · "+value)
            val seek=SeekBar(activity).apply{this.max=max-min;progress=value-min}
            seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(bar:SeekBar?){}
                override fun onStopTrackingTouch(bar:SeekBar?){}
                override fun onProgressChanged(bar:SeekBar?,progress:Int,fromUser:Boolean){
                    val n=progress+min;title.text=label+" · "+n
                    if(fromUser){prefs.edit().putInt("diary/page/"+key,n).apply();changed()}
                }
            })
            panel.addView(seek)
        }
        fun toggle(label:String,key:String,default:Boolean){
            panel.addView(Switch(activity).apply{text=label;isChecked=prefs.getBoolean("diary/page/"+key,default)
                setOnCheckedChangeListener{_,checked->prefs.edit().putBoolean("diary/page/"+key,checked).apply();changed()}})
        }
        pick("主题","theme",listOf("墨黑","暖灰","米黄","白纸"))
        pick("字体（中文由系统字体回退）","font",listOf("系统黑体","衬线 / 宋体","等宽"))
        slider("字号 sp","size",12,30,18);slider("行距 dp","line",0,20,8)
        slider("字间距 % em","letter",0,10,1);slider("页边距 dp","margin",8,40,22)
        slider("额外段间距 dp（阅读）","paragraph",0,20,4)
        toggle("粗体","bold",false);toggle("阅读时自动补首行缩进（不改原文）","indent",true)
        toggle("写作时自动缩进及空行","autoIndent",true)
        AlertDialog.Builder(activity).setTitle("阅读与字体设置").setView(ScrollView(activity).apply{addView(panel)})
            .setPositiveButton("完成",null).setNeutralButton("恢复默认"){_,_->
                val edit=prefs.edit();prefs.all.keys.filter{it.startsWith("diary/page/")}.forEach{edit.remove(it)};edit.apply();changed()
            }.show()
    }
    companion object{
        private val families=listOf("sans-serif","serif","monospace")
        private val palettes=listOf(
            intArrayOf(0xff141619.toInt(),0xffd8d6d1.toInt(),0xffa4a4a4.toInt(),0xff323438.toInt()),
            intArrayOf(0xff302e2a.toInt(),0xffe6dbca.toInt(),0xffb7aa99.toInt(),0xff504a41.toInt()),
            intArrayOf(0xfff1e7d2.toInt(),0xff42382c.toInt(),0xff756858.toInt(),0xffd4c6ae.toInt()),
            intArrayOf(0xfffafafa.toInt(),0xff292929.toInt(),0xff666666.toInt(),0xffdddddd.toInt()))
        /** Visual indentation and spacing are never written back to the editor. */
        fun readingText(raw:String,em:Float,indent:Boolean,paragraphExtra:Int):CharSequence{
            val result=SpannableString(raw)
            var start=0
            while(start<raw.length){
                val end=raw.indexOf('\n',start).let{if(it<0)raw.length else it+1}
                val line=raw.substring(start,end).trimEnd('\r','\n')
                if(line.isNotBlank()){
                    if(indent&&!line.first().isWhitespace()&&line.first()!='　'&&!line.startsWith("【")&&!line.startsWith("第"))
                        result.setSpan(LeadingMarginSpan.Standard((em*2).toInt(),0),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if(paragraphExtra>0)result.setSpan(object:android.text.style.LineHeightSpan{
                        override fun chooseHeight(text:CharSequence?,start:Int,end:Int,spanstartv:Int,v:Int,fm:android.graphics.Paint.FontMetricsInt){
                            if(end>=result.getSpanEnd(this)){fm.descent+=paragraphExtra;fm.bottom+=paragraphExtra}
                        }
                    },start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                start=end
            }
            return result
        }
    }
}
