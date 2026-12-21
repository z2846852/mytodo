package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.AtomicFile
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executor

/** Resolve evidence against its immutable source before locating the current diary.
 * Never interpret historical line numbers as offsets in a changed local draft. */
internal object CognitionDiaryLink {
    data class Passage(val section:DiaryFormat.Section?,val body:String,val anchor:String)
    data class Match(val section:DiaryFormat.Section,val anchor:String)

    fun passage(raw:String,first:Int,last:Int):Passage {
        require(first>0&&last>=first)
        val starts=mutableListOf(0)
        raw.forEachIndexed{i,c->if(c=='\n'&&i+1<raw.length)starts.add(i+1)}
        require(last<=starts.size)
        val lo=starts[first-1]
        val hi=starts.getOrNull(last)?:raw.length
        val section=DiaryFormat.parse(raw).sections.singleOrNull{lo>=it.start&&hi<=it.end}
        if(section==null){
            val excerpt=raw.substring(lo,hi)
            return Passage(null,excerpt,excerpt.trimEnd('\r','\n'))
        }
        val body=DiaryFormat.displayBody(raw,section)
        val anchor=raw.substring(maxOf(lo,section.bodyStart).coerceAtMost(hi),hi).trimEnd('\r','\n')
        return Passage(section,body,anchor)
    }

    fun match(raw:String,p:Passage):Match? {
        val old=p.section?:return null
        if(p.anchor.isBlank()||!p.body.contains(p.anchor))return null
        val candidates=DiaryFormat.parse(raw).sections.filter{
            it.kind==old.kind&&it.title==old.title&&it.date==old.date
        }.mapNotNull{s->
            val body=DiaryFormat.displayBody(raw,s)
            val index=body.indexOf(p.anchor)
            if(index>=0&&body.indexOf(p.anchor,index+1)<0)Match(s,p.anchor)else null
        }
        return candidates.singleOrNull()
    }

    fun highlight(text:CharSequence,anchor:String):Pair<CharSequence,Int>{
        if(anchor.isBlank())return text to -1
        val plain=text.toString()
        val index=plain.indexOf(anchor)
        if(index<0||plain.indexOf(anchor,index+1)>=0)return text to -1
        val result=SpannableString(text)
        result.setSpan(BackgroundColorSpan(0xffb36b00.toInt()),index,index+anchor.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        result.setSpan(ForegroundColorSpan(0xffffffff.toInt()),index,index+anchor.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return result to index
    }

    fun open(activity:Activity,token:String,executor:Executor,prefs:SharedPreferences,
             book:String,revision:String,first:Int,last:Int,
             openCurrent:(Passage)->Boolean){
        val name=book.removeSuffix(".txt")
        if(name !in DiaryFormat.books||!revision.matches(Regex("[a-f0-9]{40}"))||first<=0||last<first)return
        val wait=AlertDialog.Builder(activity).setTitle("查看日记原文")
            .setMessage("正在定位引用版本…").setNegativeButton("取消",null).create()
        wait.show()
        executor.execute{
            val result=runCatching{
                val root=File(activity.noBackupFilesDir,"cognition-diary-history")
                check(root.isDirectory||root.mkdirs())
                val cache=AtomicFile(File(root,"$revision-$name.txt"))
                val raw=runCatching{String(cache.readFully(),Charsets.UTF_8)}.getOrNull()
                    ?:DiaryRemote(activity.applicationContext,token).historicalBook(name,revision).also{historical->
                        val output=cache.startWrite()
                        try{output.write(historical.toByteArray(Charsets.UTF_8));cache.finishWrite(output)}
                        catch(e:Exception){cache.failWrite(output);throw e}
                    }
                passage(raw,first,last)
            }
            activity.runOnUiThread{
                if(activity.isFinishing||activity.isDestroyed||!wait.isShowing)return@runOnUiThread
                wait.dismiss()
                result.fold({p->
                    if(!openCurrent(p))historical(activity,prefs,name,revision,first,last,p)
                },{
                    AlertDialog.Builder(activity).setTitle("无法定位原文")
                        .setMessage("引用版本尚未缓存或读取失败。请联网并检查日记仓库权限后重试；不会使用当前版本的旧行号猜测位置。")
                        .setPositiveButton("返回",null).show()
                })
            }
        }
    }

    private fun historical(activity:Activity,prefs:SharedPreferences,name:String,revision:String,
                           first:Int,last:Int,p:Passage){
        val a=DiaryPageAppearance(prefs).get()
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        val panel=LinearLayout(activity).apply{
            orientation=LinearLayout.VERTICAL;setBackgroundColor(a.background)
            setPadding(dp(a.margin),dp(12),dp(a.margin),dp(16))
        }
        val note=TextView(activity).apply{
            text="历史引用 · 只读 · "+revision.take(8)+" · "+first+"–"+last+" 行"
            setTextColor(a.muted);textSize=13f
        }
        panel.addView(note)
        val reader=TextView(activity).apply{
            setTextColor(a.foreground);textSize=a.size.toFloat()
            typeface=Typeface.create(a.family,if(a.bold)Typeface.BOLD else Typeface.NORMAL)
            setLineSpacing(dp(a.lineExtra).toFloat(),1f);letterSpacing=a.letterSpacing
            setTextIsSelectable(true)
        }
        val decorated=highlight(DiaryPageAppearance.readingText(p.body,
            a.size*activity.resources.displayMetrics.scaledDensity,a.indent,dp(a.paragraphExtra)),p.anchor)
        reader.text=decorated.first
        val scroll=ScrollView(activity).apply{addView(reader)}
        panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val dialog=AlertDialog.Builder(activity).setTitle(name+" · "+(p.section?.title?.ifBlank{"日记"}?:"引用片段"))
            .setView(panel).setPositiveButton("返回认知",null).create()
        dialog.show()
        dialog.window?.setLayout(-1,(activity.resources.displayMetrics.heightPixels*.9).toInt())
        reader.post{
            if(decorated.second>=0)reader.layout?.let{layout->
                scroll.scrollTo(0,layout.getLineTop(layout.getLineForOffset(decorated.second)))
            }
        }
    }
}
