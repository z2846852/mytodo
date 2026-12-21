package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.view.View
import android.view.WindowManager

internal fun showSecureReviewDialog(builder: AlertDialog.Builder): AlertDialog =
    builder.create().apply {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        show()
    }

internal fun showReviewBatchForm(
    host: Activity, names: Map<String, String>, count: Int, needsCategory: Boolean, next: (ReviewBatchChange) -> Unit
): AlertDialog {
    fun dp(n: Int) = (host.resources.displayMetrics.density * n).toInt()
    var category: ReviewGroup? = null
    val addition = linkedSetOf<String>()
    val removal = linkedSetOf<String>()
    val options = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), 0, dp(20), dp(8))
    }
    fun caption(value: String) {
        options.addView(TextView(host).apply {
            text = value
            setPadding(0, dp(12), 0, dp(3))
        })
    }
    var dialog: AlertDialog? = null
    fun enableNext() {
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled =
            category != null || (!needsCategory && (addition.isNotEmpty() || removal.isNotEmpty()))
    }
    caption(if (needsCategory) "所选含未分类照片，请为本批选分类" else "分类 · 不选则保留原分类")
    options.addView(RadioGroup(host).apply {
        val groups = linkedMapOf<Int, ReviewGroup?>()
        val choices = if (needsCategory) ReviewGroup.entries else listOf<ReviewGroup?>(null) + ReviewGroup.entries
        choices.forEach { choice ->
            addView(RadioButton(host).apply {
                id = View.generateViewId()
                text = choice?.title ?: "保留原分类"
                groups[id] = choice
            })
        }
        if (!needsCategory) check(groups.keys.first())
        setOnCheckedChangeListener { _, id -> category = groups.getValue(id); enableNext() }
    })
    caption("细标签 · 保留未勾选的标签")
    val tagRows = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    val checkboxes = names.map { (key, name) ->
        CheckBox(host).apply { text = name; minHeight = dp(44) }.also { tagRows.addView(it) } to key
    }
    var adding = true
    var rendering = false
    options.addView(RadioGroup(host).apply {
        orientation = RadioGroup.HORIZONTAL
        val add = RadioButton(host).apply { id = View.generateViewId(); text = "添加细标签" }
        val remove = RadioButton(host).apply { id = View.generateViewId(); text = "移除细标签" }
        addView(add)
        addView(remove)
        check(add.id)
        setOnCheckedChangeListener { _, id ->
            adding = id == add.id
            rendering = true
            for ((box, key) in checkboxes) box.isChecked = key in if (adding) addition else removal
            rendering = false
        }
    })
    for ((box, key) in checkboxes) box.setOnCheckedChangeListener { _, checked ->
        if (!rendering) {
            val chosen = if (adding) addition else removal
            val opposite = if (adding) removal else addition
            if (checked) {
                chosen.add(key)
                opposite.remove(key)
            } else chosen.remove(key)
            enableNext()
        }
    }
    options.addView(tagRows)
    val reviewForm = showSecureReviewDialog(AlertDialog.Builder(host)
        .setTitle("批量复核 · $count 张")
        .setView(ScrollView(host).apply { addView(options) })
        .setNegativeButton("取消", null)
        .setPositiveButton("下一步") { _, _ ->
            next(ReviewBatchChange(category, addition.toSet(), removal.toSet()))
        })
    dialog = reviewForm
    enableNext()
    return reviewForm
}

internal fun showReviewBatchConfirmation(
    host: Activity, names: Map<String, String>, count: Int, change: ReviewBatchChange, confirm: () -> Unit
): AlertDialog {
    fun namesOf(keys: Set<String>) = keys.joinToString("、") { names.getValue(it) }
    val summary = buildString {
        append("对已选的 $count 张逐张写回电脑。")
        append("\n分类：").append(change.group?.title ?: "保留原分类")
        if (change.add.isNotEmpty()) append("\n添加：").append(namesOf(change.add))
        if (change.remove.isNotEmpty()) append("\n移除：").append(namesOf(change.remove))
        append("\n未选标签保留。不会删除照片。")
    }
    return showSecureReviewDialog(AlertDialog.Builder(host)
        .setTitle("确认批量复核？")
        .setMessage(summary)
        .setNegativeButton("取消", null)
        .setPositiveButton("确认写回") { _, _ -> confirm() })
}
