package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.Executor

/** One shelf inside Diary. Local saves are independent of explicit private sync. */
internal class MealBoard(private val activity:Activity,private val token:String,private val worker:Executor){
    private val prefs=activity.getSharedPreferences("meal_book_v1",Context.MODE_PRIVATE)
    private val selected=linkedSetOf<String>()
    private var entries=emptyList<MealEdit>()
    private var confirmed=emptyList<MealEdit>()
    private var seen=false
    private var busy=false
    private var ready=false
    private var filter=0
    private lateinit var dialog:AlertDialog
    private lateinit var contents:LinearLayout
    private lateinit var status:TextView
    private lateinit var add:Button
    private lateinit var sync:Button
    private lateinit var ideate:Button
    private lateinit var tabs:List<Button>
    private fun dp(n:Int)=(activity.resources.displayMetrics.density*n).toInt()
    private fun column()=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun text(value:String,size:Int=14)=TextView(activity).apply{text=value;textSize=size.toFloat()}
    private fun button(value:String,action:()->Unit)=Button(activity).apply{
        text=value;isAllCaps=false;textSize=13f;minimumWidth=0;minWidth=0
        setPadding(dp(5),0,dp(5),0);setOnClickListener{if(!busy)action()}
    }
    private fun LinearLayout.cell(v:View){addView(v,LinearLayout.LayoutParams(0,dp(48),1f))}
    private fun notify(value:String){Toast.makeText(activity,value,Toast.LENGTH_SHORT).show()}
    private fun updateStatus(message:String?=null){
        val remotely=confirmed.mapTo(hashSetOf()){it.id}
        val pending=entries.count{it.id !in remotely}
        status.text=message?:when{
            busy->"处理中…"
            !ready->"本机餐桌暂不可用"
            pending>0->"本机已保存 · 有改动未同步"
            seen->"已与私有 My Diary 对齐"
            else->"本机记录 · 需要时可同步"
        }
        add.isEnabled=ready&&!busy
        sync.isEnabled=ready&&!busy
        ideate.isEnabled=ready&&!busy&&selected.isNotEmpty()
        ideate.text=if(selected.isEmpty())"选菜找灵感" else "找灵感 · ${selected.size}"
        tabs.forEach{it.isEnabled=ready&&!busy}
        if(dialog.isShowing)dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled=!busy
    }
    private fun work(job:()->Unit,success:()->Unit={}){
        if(busy)return
        busy=true;dialog.setCancelable(false);updateStatus()
        worker.execute{
            val result=runCatching(job)
            activity.runOnUiThread{
                if(activity.isDestroyed||!dialog.isShowing)return@runOnUiThread
                busy=false;dialog.setCancelable(true)
                result.fold({success();render();updateStatus()},{e->
                    render()
                    updateStatus(e.message?.take(100)?:"操作没成功，本机记录保留")
                })
            }
        }
    }
    private fun persist(next:List<MealEdit>,remote:List<MealEdit>,remoteSeen:Boolean){
        val payload=JSONObject().put("local",JSONObject(MealBook.encode(next)))
            .put("remote",JSONObject(MealBook.encode(remote))).put("seen",remoteSeen)
        require(prefs.edit().putString("state",payload.toString()).commit()){"无法保存本机餐桌"}
        entries=next;confirmed=remote;seen=remoteSeen
    }
    fun open(){
        val root=column().apply{setPadding(dp(16),dp(6),dp(16),dp(8))}
        val subtitle=text("收藏要试的菜，记下做过后的真实口味。",14)
        root.addView(subtitle)
        status=text("正在读取本机记录…",12).apply{setPadding(0,dp(8),0,0)}
        root.addView(status)
        val navigation=row()
        tabs=listOf("全部","想试","做过").mapIndexed{i,name->button(name){filter=i;render()}}
        tabs.forEach{navigation.cell(it)};root.addView(navigation)
        contents=column()
        val scroll=ScrollView(activity).apply{addView(contents);isFillViewport=false}
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val actions=row()
        add=button("＋ 加道菜"){edit(null)}
        ideate=button("选菜找灵感"){showPrompt()}
        sync=button("同步"){menuSync()}
        listOf(add,ideate,sync).forEach{actions.cell(it)};root.addView(actions)
        dialog=AlertDialog.Builder(activity).setTitle("我的餐桌").setView(root).setNegativeButton("关闭",null).create()
        dialog.show()
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels-dp(24)).coerceAtLeast(dp(250)),
            (activity.resources.displayMetrics.heightPixels-dp(100)).coerceAtLeast(dp(360)))
        work({
            prefs.getString("state",null)?.let{raw->
                val j=JSONObject(raw)
                confirmed=MealBook.decode(j.getJSONObject("remote").toString())
                entries=MealBook.merge(MealBook.decode(j.getJSONObject("local").toString()),confirmed)
                seen=j.getBoolean("seen")
            }
        },{ready=true})
    }
    private fun render(){
        contents.removeAllViews()
        if(!ready)return
        val all=MealBook.latest(entries)
        val rows=all.filter{when(filter){1->!it.card.cooked;2->it.card.cooked;else->true}}
        val labels=listOf("全部 ${all.size}","想试 ${all.count{!it.card.cooked}}","做过 ${all.count{it.card.cooked}}")
        tabs.forEachIndexed{i,v->v.text=labels[i];v.isSelected=filter==i;v.alpha=if(filter==i)1f else .72f}
        if(rows.isEmpty()){contents.addView(text(if(all.isEmpty())"还没有菜卡。看到想试的，先加一道。" else "这一栏还没有菜。").apply{
            gravity=Gravity.CENTER;setPadding(0,dp(26),0,dp(26))
        });return}
        for(e in rows){
            val c=e.card
            val checked=CheckBox(activity).apply{
                text="";isChecked=e.cardId in selected;contentDescription="把 ${c.dish} 加入灵感参考"
                setOnCheckedChangeListener{_,chosen->
                    if(chosen)selected.add(e.cardId) else selected.remove(e.cardId)
                    updateStatus()
                }
            }
            val card=column().apply{
                background=GradientDrawable().apply{
                    cornerRadius=dp(12).toFloat()
                    setStroke(dp(1),0x44919d93)
                }
                setPadding(dp(8),dp(4),dp(8),dp(4))
            }
            val heading=row()
            heading.addView(checked,LinearLayout.LayoutParams(dp(44),dp(48)))
            heading.addView(text(c.dish,18).apply{
                setTypeface(null,Typeface.BOLD);setOnClickListener{if(!busy)edit(e)}
            },LinearLayout.LayoutParams(0,-2,1f))
            heading.addView(button("编辑"){edit(e)},LinearLayout.LayoutParams(dp(54),dp(46)))
            card.addView(heading)
            if(c.ingredients.isNotBlank())card.addView(text(c.ingredients,13).apply{setPadding(dp(8),0,0,dp(5))})
            if(c.note.isNotBlank())card.addView(text(c.note,13).apply{maxLines=3;setPadding(dp(8),0,0,0)})
            val marks=row()
            val done=button(if(c.cooked)"做过 ✓" else "标为做了"){save(e.cardId,c.copy(cooked=!c.cooked))}
            val like=button(if(c.taste==MealTaste.LIKE)"喜欢 ✓" else "喜欢"){
                save(e.cardId,c.copy(taste=if(c.taste==MealTaste.LIKE)MealTaste.NONE else MealTaste.LIKE))
            }
            val dislike=button(if(c.taste==MealTaste.DISLIKE)"不喜欢 ✓" else "不喜欢"){
                save(e.cardId,c.copy(taste=if(c.taste==MealTaste.DISLIKE)MealTaste.NONE else MealTaste.DISLIKE))
            }
            listOf(done,like,dislike).forEach{marks.cell(it)};card.addView(marks)
            contents.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
        }
    }
    private fun save(id:String?,card:MealCard){
        work({val next=MealBook.edit(entries,id,card);if(next!=entries)persist(next,confirmed,seen)})
    }
    private fun edit(old:MealEdit?){
        val panel=column().apply{setPadding(dp(16),0,dp(16),0)}
        fun input(label:String,value:String,length:Int,single:Boolean)=EditText(activity).apply{
            hint=label;setText(value);isSingleLine=single
            inputType=InputType.TYPE_CLASS_TEXT or (if(single)0 else InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            filters=arrayOf(android.text.InputFilter.LengthFilter(length))
            if(!single)minLines=2
            panel.addView(this)
        }
        val c=old?.card?:MealCard("")
        val name=input("菜名（必填）",c.dish,80,true)
        val ingredients=input("食材（可选）",c.ingredients,300,true)
        val note=input("做法或下次怎么改（可选）",c.note,1200,false)
        val edit=AlertDialog.Builder(activity).setTitle(if(old==null)"加道菜" else "编辑菜卡")
            .setView(panel).setPositiveButton("保存",null).setNegativeButton("取消",null).create()
        edit.show()
        edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val next=runCatching{MealBook.clean(c.copy(dish=name.text.toString(),ingredients=ingredients.text.toString(),
                note=note.text.toString()))}.getOrElse{name.error=it.message;return@setOnClickListener}
            save(old?.cardId,next)
            edit.dismiss()
        }
    }
    private fun showPrompt(){
        val cards=MealBook.latest(entries).filter{it.cardId in selected}
        if(cards.isEmpty())return
        val prompt=MealBook.prompt(cards)
        AlertDialog.Builder(activity).setTitle("用这 ${cards.size} 道菜找灵感")
            .setMessage(prompt).setNegativeButton("取消",null).setPositiveButton("复制给 AI"){_,_->
                (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("餐桌参考",prompt))
                notify("已复制，只包含你选中的菜卡")
            }.show()
    }
    private fun menuSync(){
        if(token.isBlank()){notify("请先在设置配置可访问私有 My Diary 的 GitHub 凭据");return}
        AlertDialog.Builder(activity).setTitle("私有 My Diary")
            .setItems(arrayOf("下载并合并","上传并合并")){_,choice->
                work({
                    val cloud=MealSync(activity.applicationContext,token)
                    val remote=if(choice==0)cloud.read() else cloud.upload(entries,seen)
                    require(remote.sha!=null||!seen){"远端餐桌被移除，本机记录保留"}
                    persist(MealBook.merge(entries,remote.edits),remote.edits,remote.sha!=null||seen)
                },{notify(if(choice==0)"已下载并合并" else "同步已核对")})
            }.setNegativeButton("取消",null).show()
    }
}
