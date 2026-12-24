package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*

/** Reusable local browsing surface. The caller retains ownership of every record and write. */
internal class DiscoveryQueue(private val activity: Activity) {
    data class Card(val identity:String, val title:String, val eyebrow:String, val detail:String, val group:String)
    data class Command(val label:String, val act:(() -> Unit)->Unit)
    companion object {
        fun select(rows: List<Card>, group:String?, query:String): List<Card> {
            val words=query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return rows.filter { row -> (group==null || row.group==group) &&
                words.all { word -> listOf(row.title,row.eyebrow,row.detail).any { it.contains(word,true) } } }
        }
    }
    val c = SoulColors
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private fun lp(w:Int=-1,h:Int=-2,weight:Float=0f)=LinearLayout.LayoutParams(w,h,weight)
    private fun bg(fill:Int,stroke:Int,rad:Int)=GradientDrawable().apply{
        setColor(fill);setStroke(dp(1),stroke);cornerRadius=dp(rad).toFloat()
    }
    private fun text(s:String,sp:Int,ink:Int,bold:Boolean=false)=TextView(activity).apply{
        text=s;textSize=sp.toFloat();setTextColor(ink);if(bold)setTypeface(typeface,Typeface.BOLD)
        setLineSpacing(dp(2).toFloat(),1f)
    }
    private fun column()=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
    private fun horizontal()=LinearLayout(activity).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun pill(s:String,chosen:Boolean=false,click:()->Unit)=text(s,14,if(chosen)c.green else c.text,true).apply{
        gravity=Gravity.CENTER;minimumHeight=dp(48);setPadding(dp(12),0,dp(12),0)
        background=bg(if(chosen)c.selected else c.panel,if(chosen)c.green else c.line,13)
        isFocusable=true;isSelected=chosen;setOnClickListener{click()}
    }

    fun show(kicker:String,title:String,intro:String,hintText:String,empty:String,load:()->List<Card>,
        commands:(List<Card>)->List<Command>,open:(Card,()->Unit)->Unit) {
        val dialog=Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root=column().apply {
            isFocusableInTouchMode=true;setBackgroundColor(c.bg)
            setPadding(dp(16),dp(12),dp(16),dp(8))
        }
        val top=horizontal()
        val headings=column().apply {
            addView(text(kicker,12,c.green,true))
            addView(text(title,26,c.text,true))
        }
        top.addView(headings,lp(0,-2,1f))
        top.addView(pill("关闭"){dialog.dismiss()},lp(-2))
        root.addView(top)
        root.addView(text(intro,14,c.muted).apply { setPadding(0,dp(7),0,dp(10)) })
        val search=EditText(activity).apply {
            hint=hintText;contentDescription=hintText;isSingleLine=true;textSize=15f
            setTextColor(c.text);setHintTextColor(c.muted);minimumHeight=dp(48)
            setPadding(dp(14),0,dp(12),0);background=bg(c.panel,c.line,12)
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        root.addView(search)
        val chips=horizontal()
        root.addView(HorizontalScrollView(activity).apply {isHorizontalScrollBarEnabled=false;addView(chips)})
        val status=text("",13,c.muted,true).apply{setPadding(0,dp(7),0,dp(6))}
        root.addView(status)
        val rowsView=ListView(activity).apply { divider=null;dividerHeight=dp(7);cacheColorHint=0 }
        root.addView(rowsView,lp(-1,0,1f))
        val controls=horizontal()
        root.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled=false;addView(controls) })
        var all=emptyList<Card>();var shown=emptyList<Card>();var group:String?=null;var failed=false
        val adapter=object: BaseAdapter(){
            override fun getCount()=shown.size
            override fun getItem(position:Int)=shown[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:View?,parent:ViewGroup?):View {
                val card=getItem(position)
                val box=(convertView as? LinearLayout)?:column().apply {
                    background=bg(c.panel,c.line,14);setPadding(dp(14),dp(11),dp(14),dp(12))
                    addView(text("",12,c.green,true)); addView(text("",18,c.text,true));addView(text("",14,c.muted).apply{
                        maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                    })
                }
                (box.getChildAt(0) as TextView).text=card.eyebrow
                (box.getChildAt(1) as TextView).text=card.title
                (box.getChildAt(2) as TextView).apply {text=card.detail;visibility=if(card.detail.isBlank())View.GONE else View.VISIBLE}
                return box
            }
        }
        rowsView.adapter=adapter
        fun paint(){
            shown=select(all,group,search.text.toString())
            adapter.notifyDataSetChanged()
            status.text=when { failed -> "读取失败，原记录未改动。请关闭后重试。"
                all.isEmpty() -> empty
                shown.isEmpty() -> "没有匹配的记录。清除关键词或切到「全部」。"
                else -> "${shown.size} 条 · 点开查看" }
        }
        fun filters(){
            chips.removeAllViews()
            if(all.isEmpty() && group==null)return
            (listOf<String?>(null)+(all.map{it.group}+listOfNotNull(group)).distinct()).forEach{g->
                chips.addView(pill(g?:"全部",g==group) { group=g;filters();paint();rowsView.setSelection(0) },
                    lp(-2).apply{topMargin=dp(6);marginEnd=dp(6)})
            }
        }
        fun refresh(){
            if(!dialog.isShowing)return
            val result=runCatching(load)
            failed=result.isFailure;all=result.getOrDefault(emptyList())
            // Keep a deliberately selected filter when its final row leaves the queue.
            controls.removeAllViews()
            if(!failed)commands(all).forEach{cmd->
                controls.addView(pill(cmd.label) { cmd.act { refresh() } },lp(-2).apply{topMargin=dp(6);marginEnd=dp(6)})
            }
            filters();paint()
        }
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,a:Int){}
            override fun onTextChanged(s:CharSequence?,st:Int,b:Int,c:Int){ paint();rowsView.setSelection(0) }
            override fun afterTextChanged(e:Editable?){}
        })
        rowsView.setOnItemClickListener { _,_,position,_ -> shown.getOrNull(position)?.let{open(it){refresh()}} }
        dialog.setContentView(root);dialog.show();dialog.window?.apply{
            setBackgroundDrawableResource(android.R.color.transparent);setLayout(-1,-1)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        refresh()
    }
}
