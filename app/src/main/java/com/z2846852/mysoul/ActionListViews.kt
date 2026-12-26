package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.time.LocalDate

/** Small accessible native controls, with dynamically measured text, stable button names and no embedded demo rows. */
internal class ActionListViews(val a: Activity) {
    private val c = SoulColors
    fun dp(n:Int)=ThinkTabChrome.dp(a,n)
    fun text(value:String,size:Float,color:Int=c.text,bold:Boolean=false)=ThinkTabChrome.text(a,value,size,color,bold)
    fun surface(fill:Int,r:Int,stroke:Int?=null)=GradientDrawable().apply {
        setColor(fill);cornerRadius=dp(r).toFloat();stroke?.let { setStroke(dp(1),it) }
    }
    fun row()=LinearLayout(a).apply { gravity=Gravity.CENTER_VERTICAL }
    fun column()=LinearLayout(a).apply { orientation=LinearLayout.VERTICAL }
    fun box(host:LinearLayout)=column().also {
        it.background=surface(c.panel,20,c.line);it.setPadding(dp(14),dp(12),dp(14),dp(12))
        host.addView(it,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(10)})
    }
    fun spacer(host:LinearLayout,n:Int)=host.addView(View(a),LinearLayout.LayoutParams(1,dp(n)))
    fun line(host:LinearLayout)=host.addView(View(a).apply{setBackgroundColor(c.line)},LinearLayout.LayoutParams(-1,dp(1)))
    fun ctl(value:String,desc:String,fill:Int,ink:Int,action:()->Unit)=text(value,14f,ink,true).apply{
        gravity=Gravity.CENTER;isFocusable=true;isClickable=true;contentDescription=desc
        minimumHeight=dp(48);setPadding(dp(9),dp(4),dp(9),dp(4))
        background=RippleDrawable(ColorStateList.valueOf(0x33777777),surface(fill,12),null)
        setOnClickListener { action() }
    }
    fun search(lane:String,term:String,save:(String)->Unit) {
        val wrap=column().apply {setPadding(dp(20),0,dp(20),0)}
        val input=EditText(a).apply{isSingleLine=true;hint="输入标题或备注";contentDescription="搜索关键词"
            filters=arrayOf(InputFilter.LengthFilter(TodoTaskList.MAX_NOTE));setText(term);setSelection(length())
            imeOptions=EditorInfo.IME_ACTION_SEARCH}
        wrap.addView(input)
        val note=text("在"+lane+"的所有记录中查找，不限当前这一页。",13f,c.muted)
        wrap.addView(note)
        val dialog=AlertDialog.Builder(a).setTitle("搜索"+lane).setView(wrap)
            .setNegativeButton("取消",null).setNeutralButton("清除"){_,_->save("")}
            .setPositiveButton("查找"){_,_->save(input.text.toString().trim())}.create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show();input.requestFocus()
        input.setOnEditorActionListener { _,action,_ ->
            if(action==EditorInfo.IME_ACTION_SEARCH){dialog.dismiss();save(input.text.toString().trim());true}else false
        }
    }
    fun lanes(host:LinearLayout,selected:PlanLane,choose:(PlanLane)->Unit) {
        val strip=row();strip.background=surface(c.bg,14);host.addView(strip)
        PlanLane.entries.forEach { lane ->
            val on=lane==selected
            val t=ctl(lane.label,"待办筛选："+lane.label,if(on)c.selected else c.bg,if(on)c.green else c.muted){choose(lane)}
            t.isSelected=on;t.textSize=13f;t.setPadding(dp(1),0,dp(1),0)
            strip.addView(t,LinearLayout.LayoutParams(0,-2,1f).apply {setMargins(dp(1),dp(2),dp(1),dp(2))})
        }
    }
    fun actionRow(host:LinearLayout,entry:PlannedAction,today:LocalDate,done:()->Unit,tomorrow:()->Unit,open:()->Unit) {
        val task=entry.task
        val strip=row().apply{minimumHeight=dp(63)};host.addView(strip)
        strip.addView(ctl("○","完成："+task.title,c.panel,c.green,done).apply{textSize=24f;minimumWidth=dp(46)})
        val content=column().apply {
            gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(60);isClickable=true;isFocusable=true
            setPadding(dp(1),dp(6),dp(6),dp(6));contentDescription="回填待办结果："+task.title
            background=RippleDrawable(ColorStateList.valueOf(0x22777777),null,surface(c.panel,8))
            setOnClickListener{open()}
        }
        strip.addView(content,LinearLayout.LayoutParams(0,-2,1f))
        content.addView(text(task.title,17f,c.text,true).apply {maxLines=2;ellipsize=TextUtils.TruncateAt.END})
        val source=when {task.cocoonSource!=null -> "来自旧线索";task.thinkSource!=null&&task.sourceKind=="node" -> "来自 My Think 知识点"
            task.thinkSource!=null -> "来自 My Think 纠偏记录";else->null}
        val tags=listOfNotNull(entry.day?.let{ActionPlan.caption(it,today)},source).joinToString(" · ")
        if(tags.isNotEmpty())content.addView(text(tags,12f,if(entry.day!=null)c.amber else c.muted))
        if(task.note.isNotBlank())content.addView(text(task.note,13f,c.muted).apply {maxLines=1;ellipsize=TextUtils.TruncateAt.END})
        if(entry.day==null||entry.day<=today.toString())
            strip.addView(ctl("明天","移到明天："+task.title,c.panel,c.green,tomorrow))
        line(host)
    }
}
