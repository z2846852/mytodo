package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.*

internal object ResearchOverview {
    fun open(activity:Activity,prefs:SharedPreferences,catalog:List<WelfareCatalog.Option>,onChange:()->Unit){
        val selected=linkedSetOf<ResearchRecords.Key>()
        var scope=ResearchRecords.Scope.RESEARCH
        var allRows=false
        val root=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(16,8,16,8)}
        val summary=TextView(activity);root.addView(summary)
        val tabs=LinearLayout(activity);root.addView(tabs)
        val tools=LinearLayout(activity);root.addView(tools)
        val scroll=ScrollView(activity);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val list=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL};scroll.addView(list)
        fun rows()=ResearchRecords.rows(catalog,WelfareSyncJobs.selected(prefs),WelfareSyncJobs.notes(prefs),
            ResearchRecords.policies(prefs),Archive(activity).entries("experiment").map{
                ExperimentRecord.parse(it.getJSONObject("payload"))
            })
        var displayed=emptyList<ResearchRecords.Row>()
        fun toast(s:String)=Toast.makeText(activity,s,Toast.LENGTH_SHORT).show()
        fun btn(parent:LinearLayout,title:String,action:()->Unit){
            parent.addView(Button(activity).apply{text=title;isAllCaps=false;setOnClickListener{action()}},
                LinearLayout.LayoutParams(0,-2,1f))
        }
        fun render(){
            list.removeAllViews()
            val all=try{rows()}catch(e:Exception){summary.text="读取失败，未覆盖原资料："+e.message;return}
            displayed=all.filter{it.policy.scope==scope&&(allRows||it.meaningful||scope==ResearchRecords.Scope.DELETED)}
            selected.retainAll(displayed.map{it.key}.toSet())
            summary.text=ResearchRecords.Scope.values().joinToString(" · "){s->
                s.label+" "+all.count{it.policy.scope==s&&(it.meaningful||s==ResearchRecords.Scope.DELETED)}
            }+"\n已选 "+selected.size+" / "+displayed.size
            for(r in displayed){
                val line=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL}
                line.addView(CheckBox(activity).apply{
                    isChecked=r.key in selected;contentDescription="选择 "+r.key.title
                    setOnCheckedChangeListener{_,checked->if(checked)selected.add(r.key) else selected.remove(r.key)
                        summary.text=summary.text.toString().substringBeforeLast("\n")+"\n已选 "+selected.size+" / "+displayed.size}
                })
                line.addView(TextView(activity).apply{
                    text=r.key.title+"\n"+r.key.category+" · "+r.state.label+(if(r.note.isBlank())"" else "\n"+r.note)
                    setPadding(8,12,8,12);setOnClickListener{
                        val input=EditText(activity).apply{setText(r.note);filters=arrayOf(android.text.InputFilter.LengthFilter(1500))}
                        AlertDialog.Builder(activity).setTitle("编辑研究摘要 · "+r.key.title).setView(input)
                            .setPositiveButton("保存"){_,_->runCatching{
                                ResearchRecords.save(prefs,mapOf(r.key to r.policy.copy(note=input.text.toString().trim())))
                                onChange();render()
                            }.onFailure{toast("保存失败："+it.message)}}.setNegativeButton("取消",null).show()
                    }
                },LinearLayout.LayoutParams(0,-2,1f));list.addView(line)
            }
            if(displayed.isEmpty())list.addView(TextView(activity).apply{text="没有符合条件的记录"})
        }
        fun move(target:ResearchRecords.Scope){
            val picked=displayed.filter{it.key in selected}
            if(picked.isEmpty()){toast("先选择记录");return}
            val apply={
                runCatching{ResearchRecords.save(prefs,picked.associate{it.key to it.policy.copy(scope=target)})}
                    .onSuccess{selected.clear();onChange();render()}
                    .onFailure{toast("保存失败："+it.message)}
                Unit
            }
            if(target==ResearchRecords.Scope.DELETED)AlertDialog.Builder(activity).setTitle("删除 "+picked.size+" 条有效资料？")
                .setMessage("从研究和杂项摘要移除，并阻止同项目后续记录自动纳入。原始星图及实验归档仍保留，可在已删除中恢复。")
                .setPositiveButton("删除"){_,_->apply()}.setNegativeButton("取消",null).show() else apply()
        }
        fun preview(){
            if(scope==ResearchRecords.Scope.DELETED){toast("已删除内容不导出");return}
            val md=runCatching{ResearchRecords.markdown(rows(),scope)}.getOrElse{toast("生成失败："+it.message);return}
            val box=ScrollView(activity).apply{addView(TextView(activity).apply{text=md;setTextIsSelectable(true);setPadding(16,16,16,16)})}
            AlertDialog.Builder(activity).setTitle(scope.label+" · Markdown 预览").setView(box)
                .setPositiveButton("复制 MD"){_,_->(activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("My Todo",md));toast("已复制")}
                .setNegativeButton("关闭",null).show()
        }
        ResearchRecords.Scope.values().forEach{s->btn(tabs,s.label){scope=s;selected.clear();render()}}
        btn(tools,"全选"){selected.addAll(displayed.map{it.key});render()}
        btn(tools,"清空选择"){selected.clear();render()}
        btn(tools,"全部/有效"){allRows=!allRows;render()}
        val bottom=LinearLayout(activity);root.addView(bottom)
        btn(bottom,"研究"){move(ResearchRecords.Scope.RESEARCH)}
        btn(bottom,"杂项"){move(ResearchRecords.Scope.MISC)}
        btn(bottom,"删除"){move(ResearchRecords.Scope.DELETED)}
        btn(bottom,"MD"){preview()}
        val d=android.app.Dialog(activity,android.R.style.Theme_Material_NoActionBar)
        val close=Button(activity).apply{text="返回 · 研究资料总览";setOnClickListener{d.dismiss()}}
        root.addView(close,0);d.setContentView(root);d.show()
        d.window?.setLayout(-1,-1);render()
    }
}
