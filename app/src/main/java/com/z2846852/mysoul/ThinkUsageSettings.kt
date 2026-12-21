package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.z2846852.mykit.FeatureUsageHost
import com.z2846852.mykit.FeatureUsageSync
import java.time.LocalDate

internal object ThinkUsageSettings {
    fun show(activity: Activity, host: FeatureUsageHost<ThinkFeature>, pat: String) {
        fun dp(n: Int) = (n * activity.resources.displayMetrics.density + .5f).toInt()
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }
        fun text(body: String) = TextView(activity).apply {
            text = body
            setPadding(0, dp(5), 0, dp(5))
            panel.addView(this)
        }
        text("只统计主动打开功能的次数，不记录日记内容、标题、照片、输入或停留时长。")
        val collect = Switch(activity).apply { text = "本机统计"; panel.addView(this) }
        val upload = Switch(activity).apply { text = "同步到私有 My Diary"; panel.addView(this) }
        text("仅同步已结束日期的各功能次数；每台安装有独立随机标识，用于合并而不重复计数。关闭同步不删除已上传历史。")
        val sync = Button(activity).apply { text = "立即同步"; isAllCaps = false; panel.addView(this) }
        val status = text("正在读取本机统计…")
        val counts = text("")
        val dialog = AlertDialog.Builder(activity).setTitle("功能使用统计")
            .setView(ScrollView(activity).apply { addView(panel) }).setPositiveButton("关闭", null).create()
        var busy = true
        var rendering = false
        var current: FeatureUsageHost.State? = null
        fun updateButtons() {
            val data = current
            collect.isEnabled = !busy && data != null
            upload.isEnabled = !busy && data?.enabled == true
            sync.isEnabled = !busy && data?.syncEnabled == true
        }

        fun render(next: FeatureUsageHost.State?, message: String? = null) {
            current = next ?: current
            busy = false
            rendering = true
            val data = current
            collect.isChecked = data?.enabled == true
            upload.isChecked = data?.syncEnabled == true
            rendering = false
            updateButtons()
            status.text = message ?: if (data == null) "没有读取到本机统计。"
                else data.lastChecked?.let { "上次同步检查：$it" } ?: "尚未检查同步"
            val today = data?.days?.get(LocalDate.now())
            counts.text = if (today == null) "" else ThinkFeature.entries
                .mapNotNull { f -> today[f.key()]?.let { "${f.title} $it 次" } }
                .joinToString(" · ").let { if (it.isBlank()) "今日尚无功能打开记录。" else "今日 · $it" }
        }

        fun runState(call: ((Result<FeatureUsageHost.State>) -> Unit) -> Unit) {
            busy = true
            updateButtons()
            call { result ->
                activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    render(result.getOrNull(), if (result.isFailure) "无法读取或保存本机统计设置。" else null)
                }
            }
        }

        collect.setOnCheckedChangeListener { _, checked ->
            if (!rendering && !busy) runState { host.setCollection(checked, it) }
        }
        upload.setOnCheckedChangeListener { _, checked ->
            if (!rendering && !busy) runState { host.setCloudSync(checked, it) }
        }
        sync.setOnClickListener {
            if (pat.isBlank()) { status.text = "请先在设置配置可访问私有 My Diary 的 PAT。"; return@setOnClickListener }
            busy = true
            updateButtons()
            status.text = "正在同步已结束日期…"
            host.syncNow(pat) { result ->
                activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    val out = result.getOrNull()
                    val message = when (out?.second) {
                        FeatureUsageSync.WriteResult.NO_COMPLETED_DAYS -> "暂无已结束日期的统计。"
                        FeatureUsageSync.WriteResult.UNCHANGED -> "已核对，远端没有新增变更。"
                        FeatureUsageSync.WriteResult.UPLOADED -> "已上传私有 My Diary，可到 My Plan 刷新。"
                        null -> "同步失败，本机统计保留。请核对网络与 My Diary 的 PAT 权限。"
                    }
                    render(out?.first, message)
                }
            }
        }
        dialog.show()
        runState(host::snapshot)
    }
}
