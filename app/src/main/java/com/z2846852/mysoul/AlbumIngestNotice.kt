package com.z2846852.mysoul

import java.text.NumberFormat

internal data class IngestNoticeCounts(val found: Int = 0, val copied: Int = 0,
                                       val duplicates: Int = 0, val failed: Int = 0) {
    val synced get() = copied + duplicates
}

internal data class IngestNotice(
    val scanned: Boolean = false,
    val photos: IngestNoticeCounts = IngestNoticeCounts(),
    val videos: IngestNoticeCounts = IngestNoticeCounts(),
    val state: String = "queued",
    val reason: String = "",
    val bytesPerSecond: Long = 0
) {
    val ongoing get() = state in setOf("queued", "scanning", "connecting", "running", "waiting")
    val total get() = photos.found + videos.found
    val synced get() = photos.synced + videos.synced

    fun content(locale: java.util.Locale = java.util.Locale.getDefault()): IngestNoticeText {
        val format = NumberFormat.getIntegerInstance(locale)
        fun n(value: Int) = format.format(value)
        val mode = when (state) {
            "queued" -> "等待后台启动"
            "connecting" -> "正在连接电脑、登记批次"
            "scanning" -> "正在扫描已授权的相册"
            "waiting" -> "等待重试"
            "paused" -> "已暂停"
            "blocked" -> "等待处理"
            "finished" -> "备份结束"
            else -> ""
        }
        val status = if (reason.isEmpty()) mode else mode + "：" + ingestError(reason)
        if (!scanned) {
            val title = if (mode.isEmpty()) "手机相册备份" else mode
            val found = "本轮已发现 " + n(photos.found) + " 张照片 · " + n(videos.found) + " 段视频"
            val scope = "仅计已授权且已扫描到的内容，扫描完才确定本轮总数"
            return IngestNoticeText(title, found, listOf(found, status, scope).filter { it.isNotEmpty() }.joinToString("\n"))
        }
        val videoOnly = photos.found == 0 && videos.found > 0
        val chosen = if (videoOnly) videos else photos
        val kind = if (videoOnly) "视频" else "照片"
        val title = "$kind " + n(chosen.synced) + "/" + n(chosen.found) + " 已同步"
        fun breakdown(count: IngestNoticeCounts) = "新复制 " + n(count.copied) + " · 重复已核对 " + n(count.duplicates)
        fun line(name: String, count: IngestNoticeCounts) =
            "$name " + n(count.synced) + "/" + n(count.found) + " 已同步（" + breakdown(count) + "）"
        val collapsed = (if (mode.isNotEmpty()) "$mode · " else "") + breakdown(chosen)
        val failures = photos.failed + videos.failed
        val failLine = if (failures == 0) "" else
            "未同步失败：" + n(photos.failed) + " 张照片 · " + n(videos.failed) + " 段视频"
        return IngestNoticeText(title, collapsed,
            listOf(line("本轮照片", photos), line("本轮视频", videos), failLine, status)
                .filter { it.isNotEmpty() }.joinToString("\n"))
    }

    companion object {
        fun batch(batch: IngestBatch) = IngestNotice(batch.scanned, batch.photos, batch.videos, batch.state, batch.reason)
    }
}

internal data class IngestNoticeText(val title: String, val collapsed: String, val expanded: String)
