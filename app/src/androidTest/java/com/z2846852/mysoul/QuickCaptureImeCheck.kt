package com.z2846852.mysoul

import android.app.Activity
import android.app.Instrumentation
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText

/** Drive the real editor connection: KEYCODE_ENTER may not be an IME_ACTION_DONE. */
internal object QuickCaptureImeCheck {
    fun run(runner: Instrumentation, activity: Activity) {
        check(activity.packageName.endsWith(".qa")) { "QA fixture only" }
        val title = "qa-ime-" + java.util.UUID.randomUUID()
        val tasks = TodoTaskStore(activity)
        val before = tasks.counts()
        fun views(v: View): Sequence<View> = sequence {
            yield(v)
            if(v is ViewGroup) for(i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        fun editor() = views(activity.window.decorView).filterIsInstance<EditText>().single {
            it.isShown && it.contentDescription?.toString() == "快速添加待办标题"
        }
        fun ui(op: () -> Unit) {
            var failure: Throwable? = null
            runner.runOnMainSync { try { op() } catch(t: Throwable) { failure=t } }
            failure?.let { throw it }
            runner.waitForIdleSync()
        }
        ui {
            val field = editor()
            check(field.requestFocus())
            val info = EditorInfo()
            val connection = checkNotNull(field.onCreateInputConnection(info))
            check((info.imeOptions and EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_DONE)
            check(connection.commitText(title, 1))
            check(connection.performEditorAction(EditorInfo.IME_ACTION_DONE))
        }
        ui {
            check(editor().text.isEmpty()) { "Keyboard Done left stale draft" }
            check(views(activity.window.decorView).any {
                it.isShown && it.contentDescription?.toString() == "回填待办结果："+title
            }) { "Saved task not visible in the inbox" }
        }
        val after = tasks.counts()
        check(after.open == before.open + 1 && after.pending == before.pending)
        check(tasks.page(true, null, 0).count { it.first.title == title } == 1)
    }
}
