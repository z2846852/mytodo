package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference
import java.util.concurrent.Executor

/** 茧房里的只读入口。只在用户确认标题后交给现有待办流程。 */
internal class HorizonCorrectionPanel(
    private val activity: Activity, private val worker: Executor,
    private val credential: () -> String, private val capture: (String) -> Unit
) {
    private val local = HorizonLocal(activity.applicationContext)
    private var button: WeakReference<Button>? = null
    private var data: HorizonCorrections? = null
    private var status = ""
    private var loaded = false
    private var attempted = false
    private var loading = false

    fun attach(entry: Button) {
        button = WeakReference(entry)
        if (credential().isBlank()) attempted = false
        if (!loaded || (!attempted && credential().isNotBlank())) refresh()
        render()
    }

    private fun render() {
        val rows = data?.current.orEmpty()
        val priority = rows.count { it.gap == HorizonCorrections.Gap.B }
        val untested = rows.count { it.gap == HorizonCorrections.Gap.UNKNOWN }
        val count = when {
            rows.isEmpty() -> "认知差集与纠正线索"
            untested == rows.size -> "认知差集 · ${rows.size} 条待核线索"
            else -> "认知差集 · 优先 $priority · 待核 $untested"
        }
        button?.get()?.text = if (status.isBlank()) count else "$count\n$status"
    }

    fun refresh() {
        if (loading) return
        loading = true
        val token = credential()
        attempted = token.isNotBlank()
        status = "正在读取…"
        render()
        worker.execute {
            val saved = runCatching { local.corrections() }
            activity.runOnUiThread {
                if (!activity.isDestroyed && !activity.isFinishing) {
                    data = saved.getOrNull()?.data
                    render()
                }
            }
            val download = runCatching {
                if (token.isBlank()) null else {
                    val raw = DiaryRemote(activity.applicationContext, token).corrections()
                    if (raw != null && credential() == token) local.saveCorrections(raw, saved.getOrThrow()) else null
                }
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                loading = false
                loaded = true
                if (credential() != token) {
                    refresh()
                    return@runOnUiThread
                }
                val fresh = download.getOrNull()
                data = fresh ?: saved.getOrNull()?.data
                status = when {
                    fresh != null -> if (fresh.current.isEmpty()) "暂无纠正线索" else ""
                    saved.isFailure -> "本机线索无法读取，原数据保留"
                    token.isBlank() -> if (data == null) "可在设置中连接 My Diary" else "本机缓存"
                    download.isFailure -> if (data == null) "未能读取，点此重试" else "更新失败，显示本机缓存"
                    data != null -> "远端文件缺失，显示本机缓存"
                    else -> "暂无纠正线索"
                }
                render()
            }
        }
    }

    private fun toast(value: String) = Toast.makeText(activity, value, Toast.LENGTH_SHORT).show()

    fun open() {
        val snapshot = data
        if (snapshot == null || snapshot.current.isEmpty()) {
            if (loading || credential().isBlank()) toast(status) else refresh()
            return
        }
        val rows = snapshot.current
        AlertDialog.Builder(activity).setTitle("认知差集与纠正线索")
            .setItems(rows.map { "${it.gap.label}  ·  ${it.title}" }.toTypedArray()) { _, i ->
                details(snapshot, rows[i])
            }.setPositiveButton("按类别查看") { _, _ -> byGap(snapshot) }
            .setNeutralButton("刷新线索") { _, _ -> refresh() }
            .setNegativeButton("关闭", null).show()
    }

    private fun byGap(snapshot: HorizonCorrections) {
        val groups = HorizonCorrections.Gap.values()
        val rows = snapshot.current.groupBy { it.gap }
        AlertDialog.Builder(activity).setTitle("按本次回答与本人证据区分")
            .setItems(groups.map { "${it.label}  ·  ${rows[it].orEmpty().size}" }.toTypedArray()) { _, i ->
                val group = groups[i]
                val choices = rows[group].orEmpty()
                val dialog = AlertDialog.Builder(activity).setTitle(group.label)
                if (choices.isEmpty()) dialog.setMessage(group.explanation + "\n\n还没有符合条件的证据。")
                else dialog.setItems(choices.map { it.title }.toTypedArray()) { _, index ->
                    details(snapshot, choices[index])
                }
                dialog.setNegativeButton("返回") { _, _ -> byGap(snapshot) }.show()
            }.setNegativeButton("返回") { _, _ -> open() }.show()
    }

    private fun readable(content: String): ScrollView {
        val padding = ThinkTabChrome.dp(activity, 20)
        return ScrollView(activity).apply {
            addView(TextView(activity).apply {
                setPadding(padding, padding / 2, padding, padding / 2)
                textSize = 16f
                setLineSpacing(0f, 1.15f)
                setTextIsSelectable(true)
                text = content
            })
        }
    }

    private fun details(snapshot: HorizonCorrections, row: HorizonCorrections.Event) {
        val kind = when (row.kind) {
            "fact" -> "事实"
            "preference" -> "偏好"
            "requirement" -> "要求"
            else -> "判断"
        }
        val detail = buildString {
            appendLine(row.gap.label)
            appendLine(row.gap.explanation)
            if (row.gap != HorizonCorrections.Gap.UNKNOWN) {
                val reply = snapshot.source(requireNotNull(row.assessment))
                appendLine("仅对应这次回复 · ${reply.model} · ${reply.at}")
            }
            appendLine("\n$kind · ${row.at.atZone(java.time.ZoneId.systemDefault()).toLocalDate()} · ${row.scope}")
            appendLine("\n我的纠正原话\n${row.quote}")
            appendLine("\n整理者解读\n${row.interpretation}")
            appendLine("\n核验情况\n${row.verification}")
            row.action?.let { append("\n建议行动\n$it") }
        }
        AlertDialog.Builder(activity).setTitle(row.title).setView(readable(detail))
            .setNeutralButton("查看原文") { _, _ -> originals(snapshot, row) }
            .setPositiveButton("转为待办") { _, _ -> confirm(row.action ?: row.title) }
            .setNegativeButton("返回") { _, _ -> open() }.show()
    }

    private fun originals(snapshot: HorizonCorrections, row: HorizonCorrections.Event) {
        val sources = linkedMapOf<String, String>()
        sources[row.correction] = "纠正所在消息"
        sources[row.before] = "纠正前的 AI 背景"
        row.after?.let { sources[it] = "纠正后的 AI 回复" }
        row.assessment?.let { sources[it] = listOfNotNull(sources[it], "评估依据").joinToString(" · ") }
        row.context.forEach { if (it !in sources) sources[it] = "相关上下文" }
        val content = buildString {
            for ((id, title) in sources) {
                val m = snapshot.source(id)
                val time = when (m.timeBasis) {
                    "turn_started" -> "轮次开始"
                    "turn_completed" -> "轮次结束"
                    else -> "消息时间"
                }
                val author = when (m.origin) {
                    "ai_summary" -> "AI 摘要"
                    "ai_reply" -> "AI 回复"
                    "self" -> "本人"
                    "mixed" -> "含引用的用户消息"
                    "quoted" -> "引文"
                    else -> "来源未判定"
                }
                appendLine("$title · $author")
                appendLine("${m.source} · ${m.model ?: "模型未记录"}")
                appendLine("$time · ${m.at}")
                appendLine("会话 ${m.thread}\n消息 ${m.messageId}\n")
                appendLine(m.text)
                appendLine()
            }
        }
        AlertDialog.Builder(activity).setTitle("原始消息").setView(readable(content))
            .setPositiveButton("返回") { _, _ -> details(snapshot, row) }.show()
    }

    private fun confirm(suggestion: String) {
        val title = EditText(activity).apply {
            isSingleLine = true
            hint = "待办标题"
            filters = arrayOf(InputFilter.LengthFilter(TodoTaskList.MAX_TITLE))
            setText(suggestion.replace(Regex("[\r\n]+"), " "))
        }
        val dialog = AlertDialog.Builder(activity).setTitle("添加本机待办")
            .setMessage("仅添加下方标题，可先修改。原始对话不会随待办保存。")
            .setView(title).setNegativeButton("取消", null).setPositiveButton("确认添加", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = title.text.toString().trim()
            if (value.isBlank()) { title.error = "请填写待办标题"; return@setOnClickListener }
            runCatching { capture(value) }.onSuccess {
                dialog.dismiss()
                toast("已添加到首页待办")
            }.onFailure { title.error = "未保存，请重试" }
        }
    }
}
