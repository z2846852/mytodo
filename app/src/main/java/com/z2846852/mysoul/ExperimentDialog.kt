package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView

internal object ExperimentDialog {
    fun open(activity:Activity,option:WelfareCatalog.Option,onSaved:()->Unit={}){
        val archive=Archive(activity)
        val form=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(24,12,24,12)}
        val scroll=ScrollView(activity).apply{addView(form)}
        fun label(value:String){form.addView(TextView(activity).apply{text=value;setTextIsSelectable(true);setPadding(0,8,0,8)})}
        fun field(name:String,hintText:String):EditText{
            label(name)
            return EditText(activity).apply{
                hint=hintText;minLines=1;maxLines=4
                inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                filters=arrayOf(android.text.InputFilter.LengthFilter(1500))
                form.addView(this)
            }
        }
        label("每次保存一条独立记录；不改变星星点亮状态。明确没有得到支持也是有效结果。")
        val phase=Spinner(activity).apply{
            adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,
                ExperimentRecord.phases.map(ExperimentRecord::phaseLabel))
        }
        form.addView(phase)
        val hypothesis=field("假设 / 目标","想验证什么？")
        val cost=field("投入成本（可选）","时间、金额、精力")
        val outcome=field("实际结果","发生了什么？")
        val feedback=field("反馈 / 证据（可选）","真实反馈、链接或观察；不确定就写不确定")
        val next=field("下一步（可选）","继续、调整或停止")
        val cognition=field("关联认知（可选）","问卷题号或自己的观点")
        val previous=runCatching{archive.entries("experiment").map{it to ExperimentRecord.parse(it.getJSONObject("payload"))}
            .filter{it.second.sameStar(option.id,option.title,option.category)}.asReversed()}
        previous.onSuccess{rows->
            if(rows.isNotEmpty()){
                label("历史实验 · "+rows.size+" 条")
                rows.take(10).forEach{(event,record)->label(event.optString("captured_at").take(10)+" · "+record.summary()+"\n"+record.detail())}
            }
        }.onFailure{label("历史记录读取失败，未修改原数据")}
        val dialog=AlertDialog.Builder(activity).setTitle("实验 · "+option.title).setView(scroll)
            .setNegativeButton("取消",null).setPositiveButton("保存记录",null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            fun value(input:EditText)=input.text.toString().trim()
            val record=ExperimentRecord(option.id,option.title,option.category,ExperimentRecord.phases[phase.selectedItemPosition],
                value(hypothesis),value(cost),value(outcome),value(feedback),value(next),value(cognition))
            if(!record.valid()){
                if(record.phase=="PLAN")hypothesis.error="待验证实验需要填写假设" else outcome.error="请填写实际结果"
                return@setOnClickListener
            }
            runCatching{archive.save("experiment",record.payload())}.onSuccess{
                dialog.dismiss();onSaved()
            }.onFailure{android.widget.Toast.makeText(activity,"保存失败，草稿保留："+(it.message?:"未知错误"),android.widget.Toast.LENGTH_LONG).show()}
        }
    }
}
