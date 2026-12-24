package com.z2846852.mysoul

import android.app.Activity
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*

/** All tools are real destinations. Searching this catalog only searches feature names locally. */
internal class TodoToolbox(private val a:Activity, private val open:(TodoToolCatalog.Target)->Unit) {
    private val prefs=a.getSharedPreferences("todo_toolbox_v1",Context.MODE_PRIVATE)
    private fun dp(n:Int)=TodoDesign.d(a,n)
    var query=""
    var group:TodoToolCatalog.Group?=null
    var onlyPins=false
    private var pins=TodoToolCatalog.decodePins(prefs.getStringSet("pins", emptySet()).orEmpty())
    private lateinit var list:LinearLayout
    private lateinit var chips:LinearLayout
    private fun chip(t:String,selected:Boolean,fn:()->Unit)=TodoDesign.type(a,t,13f,if(selected)SoulColors.green else SoulColors.muted,selected).apply{
        gravity=Gravity.CENTER;minimumHeight=dp(48);setPadding(dp(10),0,dp(10),0)
        background=TodoDesign.touch(a,if(selected)SoulColors.selected else SoulColors.panel,if(selected)SoulColors.green else SoulColors.line,14)
        isSelected=selected;isFocusable=true;setOnClickListener{fn()}
    }
    fun render(parent:LinearLayout) {
        // Keep the search field and input connection alive when the filter changes.
        val search=EditText(a).apply{setSingleLine();hint="搜索功能，如「视频」";contentDescription="搜索工具"
            setTextColor(SoulColors.text);setHintTextColor(SoulColors.muted);textSize=15f;minimumHeight=dp(50)
            setPadding(dp(16),0,dp(14),0);background=TodoDesign.panel(a,SoulColors.panel);setText(query)
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        parent.addView(search,LinearLayout.LayoutParams(-1,-2))
        chips=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val hs=HorizontalScrollView(a).apply{isHorizontalScrollBarEnabled=false;addView(chips)}
        parent.addView(hs,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8);bottomMargin=dp(6)})
        list=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL};parent.addView(list)
        filterBar();items()
        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){query=s?.toString().orEmpty();items()}
            override fun afterTextChanged(e:Editable?){}
        })
    }
    private fun filterBar() {
        chips.removeAllViews()
        fun add(text:String,on:Boolean,fn:()->Unit){chips.addView(chip(text,on,fn),LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(5)})}
        fun select(g:TodoToolCatalog.Group?,p:Boolean=false){group=g;onlyPins=p;filterBar();items()}
        add("全部",group==null&&!onlyPins){select(null)}
        add("常用",onlyPins){select(null,true)}
        TodoToolCatalog.Group.values().forEach{g->add(g.label,group==g&&!onlyPins){select(g)}}
    }
    private fun items(){
        list.removeAllViews()
        val rows=TodoToolCatalog.match(query,group,if(onlyPins)pins else null)
        if(rows.isEmpty()){
            list.addView(TodoDesign.type(a,if(onlyPins&&query.isBlank())"还没有常用工具。点工具右边的图钉即可收藏。" else "没有匹配的工具，试试「阅读」或「备份」。",15f,SoulColors.muted).apply{setPadding(dp(12),dp(24),dp(12),dp(24))})
            return
        }
        rows.groupBy{it.group}.forEach { (g,tools)->
            val tint=when(g){TodoToolCatalog.Group.PLAN->SoulColors.green;TodoToolCatalog.Group.MEDIA->SoulColors.blue;TodoToolCatalog.Group.APP->SoulColors.amber}
            list.addView(TodoDesign.type(a,"${g.label}   ·   ${tools.size}",13f,tint,true).apply{setPadding(dp(4),dp(16),0,dp(7))})
            val section=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;background=TodoDesign.panel(a,SoulColors.panel)}
            list.addView(section)
            tools.forEachIndexed { i,tool->
                if(i>0)section.addView(View(a).apply{setBackgroundColor(SoulColors.line)},LinearLayout.LayoutParams(-1,dp(1)).apply{marginStart=dp(56);marginEnd=dp(14)})
                val row=LinearLayout(a).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(6),0,dp(3),0)}
                val button=LinearLayout(a).apply{gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(76);setPadding(dp(5),dp(6),0,dp(6))
                    background=TodoDesign.touch(a,SoulColors.panel,SoulColors.panel,14);isFocusable=true
                    contentDescription="${tool.title}。${tool.detail}";setOnClickListener{open(tool.id)}}
                button.addView(TodoDesign.emblem(a,tool.id.name,tint), LinearLayout.LayoutParams(dp(36),dp(36)))
                val txt=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(10),0,dp(4),0)}
                txt.addView(TodoDesign.type(a,tool.title,16f,SoulColors.text,true))
                txt.addView(TodoDesign.type(a,tool.detail,13f,SoulColors.muted))
                button.addView(txt,LinearLayout.LayoutParams(0,-2,1f))
                row.addView(button,LinearLayout.LayoutParams(0,-2,1f))
                val marked=tool.id in pins
                val pin=FrameLayout(a).apply{
                    contentDescription=(if(marked)"移出常用：" else "设为常用：")+tool.title
                    isFocusable=true;isSelected=marked;background=TodoDesign.touch(a,if(marked)SoulColors.selected else SoulColors.panel,SoulColors.panel,14)
                    addView(TodoGlyph(a,"PIN",if(marked)tint else SoulColors.muted),FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER))
                    setOnClickListener{ if(marked)pins.remove(tool.id) else pins.add(tool.id)
                        prefs.edit().putStringSet("pins",pins.map{it.name}.toSet()).apply();items()
                        announceForAccessibility(if(marked)"已从常用移除" else "已加入常用")
                    }
                }
                row.addView(pin,LinearLayout.LayoutParams(dp(48),dp(48)));section.addView(row)
            }
        }
    }
}
