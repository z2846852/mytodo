package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast

/** No auto-save on launch; an unrelated caller can neither create nor inspect an action. */
class LinkedActionActivity : Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val src=intent.getStringExtra(ActionBridge.ID).orEmpty()
        val kind=intent.getStringExtra(ActionBridge.KIND).orEmpty()
        if(!ActionBridge.validKind(kind) || callingPackage!=ActionBridge.THINK || !ActionBridge.official(packageManager,ActionBridge.THINK) ||
            intent.action!=ActionBridge.ACTION || !ActionBridge.valid(src)){finish();return}
        val store=TodoTaskStore(getSharedPreferences("soul",MODE_PRIVATE))
        val state=runCatching{store.state()}.getOrElse{finish();return}
        val existing=state.tasks.firstOrNull{it.id==ActionBridge.taskId(src,kind)}
        if(existing!=null){
            AlertDialog.Builder(this).setTitle("已有这条行动 · "+existing.status.label)
                .setMessage(existing.title+if(existing.note.isBlank()) "" else "\n"+existing.note)
                .setPositiveButton("返回原处"){_,_->finish()}.setOnCancelListener{finish()}.show()
            return
        }
        val edit=EditText(this).apply{
            hint="实际要做什么？"; setText(savedInstanceState?.getString("draft") ?: intent.getStringExtra(ActionBridge.TITLE).orEmpty().take(TodoTaskList.MAX_TITLE))
            setSelection(text.length); id=android.R.id.edit
        }
        draft=edit
        val dialog=AlertDialog.Builder(this).setTitle("新建 My Todo 行动").setView(edit)
            .setNegativeButton("取消"){_,_->finish()}.setPositiveButton("加入待办",null)
            .setOnCancelListener{finish()}.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val text=edit.text.toString().trim()
            if(text.length !in 1..TodoTaskList.MAX_TITLE){edit.error="请填 1 至 280 字";return@setOnClickListener}
            runCatching{store.captureLinked(src,text,kind)}.onSuccess {
                Toast.makeText(this,"已加入待办",Toast.LENGTH_SHORT).show();setResult(RESULT_OK);finish()
            }.onFailure{edit.error="未能保存，本机原记录未更改"}
        }
    }
    private var draft:EditText?=null
    override fun onSaveInstanceState(out:Bundle){super.onSaveInstanceState(out);draft?.let{out.putString("draft",it.text.toString())}}
}
