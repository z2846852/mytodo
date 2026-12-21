package com.z2846852.mysoul

internal enum class AlbumRunnerLane { UIDT, FOREGROUND, TEMPORARY }
internal enum class AlbumWifiEvidence { READY, MISSING, NOT_ON_LINK, NO_ENDPOINT, UNKNOWN }
internal enum class AlbumQueueReason { UNDEFINED, CONNECTIVITY, SYSTEM, EXECUTING }
internal enum class AlbumServiceStart { START, ACK_AND_REMOVE, KEEP_EXISTING }

internal object AlbumBackupLaunchPolicy {
    const val LONG_JOB_ID = 0x5753
    const val BRIDGE_DELAY_MS = 15_000L
    const val BRIDGE_LIMIT_MS = 10L * 60_000L

    fun initialLane(api: Int, trial: Boolean) =
        if (api >= 34 && !trial) AlbumRunnerLane.UIDT else AlbumRunnerLane.FOREGROUND

    fun acceptsJob(id: Int, token: String?, pendingToken: String?) =
        id == LONG_JOB_ID && !token.isNullOrBlank() && token == pendingToken

    fun bridgeAllowed(elapsed: Long, wifi: AlbumWifiEvidence, reason: AlbumQueueReason,
                      visible: Boolean, attempted: Boolean, executing: Boolean) =
        visible && !attempted && !executing && elapsed >= BRIDGE_DELAY_MS && wifi == AlbumWifiEvidence.READY &&
            (reason == AlbumQueueReason.CONNECTIVITY || reason == AlbumQueueReason.UNDEFINED)

    fun serviceStart(allowed: Boolean, runningService: Boolean) = when {
        allowed -> AlbumServiceStart.START
        runningService -> AlbumServiceStart.KEEP_EXISTING
        else -> AlbumServiceStart.ACK_AND_REMOVE
    }

    fun canClaim(batch: String, lane: AlbumRunnerLane, heldBatch: String?, heldLane: AlbumRunnerLane?) =
        heldBatch == null ||
            (heldBatch == batch && lane == AlbumRunnerLane.UIDT && heldLane == AlbumRunnerLane.TEMPORARY)

    fun waitingText(wifi: AlbumWifiEvidence, reason: AlbumQueueReason, bridgeAttempted: Boolean): String =
        when (wifi) {
            AlbumWifiEvidence.MISSING -> "未检测到可用的物理 Wi-Fi。连上与电脑同一个 Wi-Fi 后再开始传输；不会用移动数据"
            AlbumWifiEvidence.NOT_ON_LINK -> "保存的电脑地址不在当前 Wi-Fi 网段。请确认使用同一局域网；尚未开始上传"
            AlbumWifiEvidence.NO_ENDPOINT -> "尚未记录电脑地址，Android 在等待备份启动；可回电脑相册重新连接"
            AlbumWifiEvidence.UNKNOWN -> "无法确认 Wi-Fi 路由。仍在等 Android 启动，尚未开始上传"
            AlbumWifiEvidence.READY -> when (reason) {
                AlbumQueueReason.CONNECTIVITY -> if (bridgeAttempted)
                    "同一 Wi-Fi 已就绪；临时传输已尝试，Android 长时任务仍未接管"
                    else "同一 Wi-Fi 已就绪，Android 仍在等待网络条件；尚未开始上传"
                AlbumQueueReason.SYSTEM -> "Android 暂缓了长时备份，尚未开始上传。可检查系统的电池和后台限制"
                else -> if (bridgeAttempted) "等待 Android 长时备份接管；已确认的进度保留"
                    else "已请求 Android 长时备份，尚未开始上传"
            }
        }
}


/** Both lanes share the same single-owner boundary covering hashing, network and checkpoint writes. */
internal class AlbumCheckpointSerial {
    private val lock = java.util.concurrent.locks.ReentrantLock(true)
    fun <T> own(work: () -> T): T {
        lock.lockInterruptibly()
        try { return work() } finally { lock.unlock() }
    }
}
