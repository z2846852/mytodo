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
        val store=TodoTaskStore(this)
        val existing=runCatching { store.findLinked(src,kind) }.getOrElse {
            Toast.makeText(this,"本机行动暂时无法读取，原内容未改动",Toast.LENGTH_LONG).show();finish();return
        }
        if(existing!=null){
            editor=TodoTaskEditor(this,store,existing).also{ it.open(savedInstanceState?.getBundle("editor"),afterSave={
                // The queue is already durable. Send only under the same explicit opt-in as Home.
                LinkedResultSync.resume(applicationContext)
                setResult(RESULT_OK); finish()
            },afterCancel={finish()}) }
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
                LinkedResultSync.resume(applicationContext)
                Toast.makeText(this,"已加入待办",Toast.LENGTH_SHORT).show();setResult(RESULT_OK);finish()
            }.onFailure{edit.error="未能保存，本机原记录未更改"}
        }
    }
    private var editor:TodoTaskEditor?=null
    private var draft:EditText?=null
    override fun onSaveInstanceState(out:Bundle){super.onSaveInstanceState(out);editor?.draft()?.let{out.putBundle("editor",it)};draft?.let{out.putString("draft",it.text.toString())}}
}
