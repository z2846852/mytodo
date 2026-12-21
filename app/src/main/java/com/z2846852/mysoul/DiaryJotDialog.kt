package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.util.concurrent.Executor

internal object DiaryJotDialog {
    fun open(activity:Activity,store:DiaryStore,worker:Executor,pull:(()->Unit)?,afterSave:()->Unit){
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        fun alive()=!activity.isDestroyed&&!activity.isFinishing
        val root=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),0,dp(12),dp(8))}
        val tabs=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL}
        val status=TextView(activity).apply{textSize=12f;setPadding(dp(4),dp(4),dp(4),dp(4))}
        val scroll=ScrollView(activity)
        val panel=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        scroll.addView(panel)
        root.addView(tabs);root.addView(status)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val d=AlertDialog.Builder(activity).setTitle("碎碎念").setView(root).setNegativeButton("关闭",null).create()
        var selected=1
        var busy=false
        var message=if(pull==null)"未配置 PAT，仅显示本机缓存" else "本机缓存"
        var dateDraft=LocalDate.now().toString()
        var textDraft=""
        var dateInput:EditText?=null
        var textInput:EditText?=null
        fun rememberDraft(){dateInput?.let{dateDraft=it.text.toString()};textInput?.let{textDraft=it.text.toString()}}
        fun addButton(parent:LinearLayout,label:String,click:()->Unit):Button=Button(activity).apply{
            text=label;isAllCaps=false;setOnClickListener{click()};parent.addView(this)
        }
        fun line(text:String)=TextView(activity).apply{textSize=14f;setPadding(dp(8),dp(7),dp(8),dp(7));setText(text)}
        fun view(j:DiaryJot){
            val detail=ScrollView(activity).apply{addView(TextView(activity).apply{
                setPadding(dp(16),dp(8),dp(16),dp(16));textSize=15f;setTextIsSelectable(true)
                text=buildString{
                    append(j.date).append(" · ").append(if(j.filed)j.type.ifBlank{"已归档（去向未记录）"} else "未分类")
                    if(j.filed){
                        append("\n\n归档位置\n")
                        if(j.targets.isEmpty())append("旧记录未提供归档索引，无法确认。")
                        else j.targets.forEach{append(it.file).append(" / ").append(it.volume).append(" / ").append(it.date).append(" ").append(it.title).append('\n')}
                    }else append(if(j.synced)"\n已上传，等待归类" else "\n本机待上传")
                    append("\n\n碎碎念原文\n").append(j.text)
                }
            })}
            AlertDialog.Builder(activity).setTitle("碎碎念详情").setView(detail).setPositiveButton("返回",null).show()
        }
        lateinit var render:()->Unit
        fun refresh(){
            if(busy||pull==null)return
            rememberDraft();busy=true;message="正在从私有日记同步分类状态…";render()
            worker.execute{
                val result=runCatching{pull.invoke()}
                activity.runOnUiThread{
                    busy=false
                    message=if(result.isSuccess)"已读取远端最新分类状态" else "读取失败，保留本机缓存；点击刷新重试"
                    if(alive()&&d.isShowing){rememberDraft();render();afterSave()}
                }
            }
        }
        render={
            tabs.removeAllViews();panel.removeAllViews();dateInput=null;textInput=null
            val result=runCatching{store.jots()}
            val rows=result.getOrDefault(emptyList())
            val pending=rows.filterNot{it.filed}
            val done=rows.filter{it.filed}
            listOf("新增","未分类 "+pending.size,"已完成 "+done.size).forEachIndexed{i,title->
                tabs.addView(Button(activity).apply{
                    text=title;isAllCaps=false;isEnabled=i!=selected
                    setOnClickListener{rememberDraft();selected=i;render()}
                },LinearLayout.LayoutParams(0,-2,1f))
            }
            status.text=(if(result.isFailure)"本机读取失败；未覆盖记录" else message)+" · 待上传 "+rows.count{!it.synced}
            if(selected==0){
                panel.addView(line("日期"))
                val date=EditText(activity).apply{isSingleLine=true;inputType=InputType.TYPE_CLASS_TEXT;setText(dateDraft);hint="YYYY-MM-DD"}
                dateInput=date;panel.addView(date)
                val notes=EditText(activity).apply{
                    hint="想说什么就写在这里";gravity=Gravity.TOP or Gravity.START;minLines=5;maxLines=10
                    inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    filters=arrayOf(InputFilter.LengthFilter(DiaryJot.MAX_CHARS));setText(textDraft)
                }
                textInput=notes;panel.addView(notes)
                val save=addButton(panel,"保存碎碎念"){
                    val day=runCatching{LocalDate.parse(date.text.toString().trim())}.getOrNull()
                    val raw=notes.text.toString()
                    if(day==null||day.year !in 1..9999){date.error="请输入 YYYY-MM-DD";return@addButton}
                    if(raw.isBlank()){notes.error="先记一句";return@addButton}
                    if(!busy){
                        rememberDraft();busy=true;render()
                        worker.execute{
                            val saved=runCatching{store.addJot(day,raw)}
                            activity.runOnUiThread{
                                busy=false
                                if(alive()&&d.isShowing){
                                    if(saved.isSuccess){dateDraft=LocalDate.now().toString();textDraft="";selected=1;message="本机已保存，待同步";afterSave()}
                                    else message="保存失败，原话保留"
                                    render()
                                }
                            }
                        }
                    }
                }
                save.isEnabled=!busy
            }else{
                addButton(panel,if(busy)"读取中…" else "刷新分类状态"){refresh()}.isEnabled=!busy&&pull!=null
                if(selected==1){
                    if(pending.isEmpty())panel.addView(line("暂无未分类碎碎念"))
                    pending.forEach{j->addButton(panel,j.date.toString()+" · "+(if(j.synced)"待归类" else "待上传")+"\n"+j.text.take(80)){view(j)}}
                }else{
                    if(done.isEmpty())panel.addView(line("暂无已完成碎碎念"))
                    val dated=done.sortedWith(compareByDescending<DiaryJot>{it.date}.thenByDescending{it.created}).groupBy{it.date}
                    for((day,items) in dated){
                        panel.addView(line(day.toString()+" · "+items.size+" 条").apply{
                            textSize=16f;setTypeface(typeface,android.graphics.Typeface.BOLD)
                        })
                        for(j in items){
                            val type=j.type.ifBlank{"类型未知"}
                            val target=if(j.targets.isEmpty())"归档去向未记录" else j.targets.joinToString("；"){it.book+" / "+it.title}
                            addButton(panel,type+" · "+target+"\n"+j.text.trim().take(80)){view(j)}.apply{
                                gravity=Gravity.START or Gravity.CENTER_VERTICAL
                                setPadding(dp(12),dp(8),dp(12),dp(8))
                            }
                        }
                    }
                }
            }
        }
        d.show()
        d.window?.setLayout(-1,(activity.resources.displayMetrics.heightPixels*.82).toInt())
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        render()
        refresh()
    }
}
