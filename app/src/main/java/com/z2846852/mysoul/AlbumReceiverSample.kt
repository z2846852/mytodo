package com.z2846852.mysoul

/** Process-local samples only; durable counts come from the album checkpoint. */
internal data class AlbumReceiverSample(val lastReplyMs: Long? = null, val phase: String = "连接电脑",
                                        val lastContactMs: Long? = null) {
    fun contact(nowMs: Long, confirmedOffset: Long = 0, terminal: Boolean = false) = copy(
        lastContactMs = nowMs,
        lastReplyMs = if (confirmedOffset > 0 || terminal) nowMs else lastReplyMs,
    )

    fun text(nowMs: Long, running: Boolean, paused: Boolean, sent: Int, duplicates: Int): String {
        val status = when {
            paused -> "已暂停"
            !running -> "未在传输"
            lastReplyMs != null && nowMs - lastReplyMs <= 10_000L -> "Windows 刚刚有回执"
            lastContactMs != null && nowMs - lastContactMs <= 10_000L -> "Windows 已响应，等文件回执"
            lastReplyMs == null && lastContactMs == null -> "本次尚未收到 Windows 回执"
            else -> "Windows 暂无新回执"
        }
        val phone = if (running && !paused) "手机：$phase · " else ""
        return "$phone$status\nWindows 已确认：$sent 个已收 · $duplicates 个重复跳过"
    }
}
