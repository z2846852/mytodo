package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*

/** The identical editable result form is used on Home, from a Cocoon card and from an authorized Think caller. */
internal class TodoTaskEditor(private val activity:Activity,private val tasks:TodoTaskStore,private val task:TodoTask) {
    private fun dp(n:Int)=ThinkTabChrome.dp(activity,n)
    private var snapshot:(()->Bundle)?=null
    fun draft()=snapshot?.invoke()
    fun open(draft:Bundle?=null,afterSave:()->Unit,afterCancel:()->Unit={},deleteOpen:(()->Unit)?=null) {
        val initialDay = if(draft?.containsKey("base_day")==true) draft.getString("base_day") else runCatching{tasks.day(task.id)}.getOrElse{
            Toast.makeText(activity,"无法读取原计划，未修改这条行动",Toast.LENGTH_LONG).show();afterCancel();return
        }
        var chosenDay = if(draft?.containsKey("planned")==true) draft.getString("planned") else initialDay
        val today = java.time.LocalDate.now()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(10))
        }
        val title = EditText(activity).apply {
            setSingleLine(true); setText(draft?.getString("title") ?: task.title); hint = "待办标题"
            filters = arrayOf(android.text.InputFilter.LengthFilter(TodoTaskList.MAX_TITLE))
        }
        fun heading(text:String)=ThinkTabChrome.text(activity,text,12f,SoulColors.muted,true).also {
            it.setPadding(0,dp(8),0,dp(3));form.addView(it)
        }
        heading("行动名称")
        form.addView(title)
        heading("这件事现在怎样了？")
        val states = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        val buttons = TodoStatus.entries.associateWith { status ->
            RadioButton(activity).apply { id = View.generateViewId(); text = status.label; minHeight = dp(48) }
                .also { states.addView(it) }
        }
        states.check(requireNotNull(buttons[TodoStatus.entries.firstOrNull{it.name==draft?.getString("status")} ?: task.status]).id)
        form.addView(states)
        val scheduleLabel = heading("计划安排")
        val plan = Button(activity).apply {
            isAllCaps=false;gravity=Gravity.START or Gravity.CENTER_VERTICAL;minHeight=dp(48)
        }
        form.addView(plan)
        fun paintPlan() {
            val value=ActionPlan.caption(chosenDay,today)
            plan.text="计划日期   ·   "+value;plan.contentDescription="设置行动计划日期："+value
            val visible=if(states.checkedRadioButtonId==buttons[TodoStatus.OPEN]?.id) View.VISIBLE else View.GONE
            plan.visibility=visible;scheduleLabel.visibility=visible
        }
        paintPlan()
        states.setOnCheckedChangeListener{_,_->paintPlan()}
        plan.setOnClickListener {
            val choices=arrayOf("今天","明天","选日期…","不安排日期")
            AlertDialog.Builder(activity).setTitle("哪天想做？").setItems(choices){_,which->
                when(which){
                    0 -> chosenDay=today.toString()
                    1 -> chosenDay=today.plusDays(1).toString()
                    2 -> {
                        val date=ActionPlan.day(chosenDay) ?: today
                        android.app.DatePickerDialog(activity,{_,y,m,d->
                            chosenDay=java.time.LocalDate.of(y,m+1,d).toString();paintPlan()
                        },date.year,date.monthValue-1,date.dayOfMonth).show()
                    }
                    3 -> chosenDay=null
                }
                paintPlan()
            }.show()
        }
        heading("结果或下一步")
        val note = EditText(activity).apply {
            hint = "备注（选填）"; setText(draft?.getString("note") ?: task.note)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2; maxLines = 5; gravity = Gravity.TOP
            filters = arrayOf(android.text.InputFilter.LengthFilter(TodoTaskList.MAX_NOTE))
        }
        form.addView(note)
        fun status()=buttons.entries.single{it.value.id==states.checkedRadioButtonId}.key
        snapshot={Bundle().apply{putString("base_day",initialDay);putString("planned",chosenDay);putString("title",title.text.toString());putString("note",note.text.toString());putString("status",status().name)}}
        val dialog=AlertDialog.Builder(activity).setTitle("回填结果")
            .setView(ScrollView(activity).apply{addView(form)})
            .setNegativeButton("取消"){_,_->afterCancel()}.setOnCancelListener{afterCancel()}
            .setPositiveButton("保存",null).apply {
                if(deleteOpen!=null && task.status==TodoStatus.OPEN) setNeutralButton("删除待办"){_,_->deleteOpen()}
            }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(title.text.toString().isBlank()){title.error="请输入待办标题";return@setOnClickListener}
            runCatching{tasks.edit(task.id,title.text.toString(),note.text.toString(),status(),task,initialDay,chosenDay)}
                .onSuccess{dialog.dismiss();afterSave()}
                .onFailure{Toast.makeText(activity,if(it.message=="行动已被修改")"行动已在别处修改，取消并重新打开可查看最新记录" else "未保存，原内容和当前输入保留",Toast.LENGTH_LONG).show()}
        }
    }
}
