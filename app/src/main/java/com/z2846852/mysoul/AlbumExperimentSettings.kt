package com.z2846852.mysoul

import android.content.Context

internal object AlbumExperimentSettings {
    private const val NAME = "album_experiment_v1"
    fun read(context: Context): AlbumIngestExperiments =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).let { prefs ->
            val chunk = prefs.getInt("chunk", 0)
            AlbumIngestExperiments(prefs.getBoolean("keep", false),
                chunk.takeIf { it in AlbumIngestExperiments.CHUNK_CHOICES } ?: 0, prefs.getBoolean("micro", false))
        }
    fun save(context: Context, options: AlbumIngestExperiments) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("keep", options.keepAlive).putInt("chunk", options.chunkBytes)
            .putBoolean("micro", options.microBatch).apply()
    }
}

internal data class AlbumUploadProbeResult(
    val bytes: Long, val requests: Int, val windowMs: Long, val bodyUs: Long,
    val interrupted: Boolean = false, val reason: String? = null
) {
    fun text(): String {
        val s = windowMs / 1000.0
        val rate = if (s == 0.0) 0.0 else bytes / 1_048_576.0 / s
        val mbps = rate * 8_388_608.0 / 1_000_000
        return "已确认 %.2f MiB/s（%.2f Mbps） · %.2f 秒\n%.2f MiB · %d 次完整回执\n电脑收测试数据：%.2f 秒（累计）\n%s"
            .format(java.util.Locale.ROOT, rate, mbps, s, bytes / 1_048_576.0, requests,
                bodyUs / 1_000_000.0, if (reason != null) reason
                else if (interrupted) "已停止，未完成的请求不计。"
                else "只传随机测试数据，Windows 不保存；不读相册、不改备份断点。")
    }
}

/** Bounded one-way same-peer upload. Cancellation closes in-flight I/O without blocking Android UI. */
internal class AlbumUploadProbe(private val context: Context, private val options: AlbumIngestExperiments) {
    @Volatile private var stopped = false
    @Volatile private var expired = false
    @Volatile private var api: IngestClient? = null
    @Volatile private var runner: Thread? = null

    fun cancel() {
        stopped = true
        runner?.interrupt()
        api?.let { Thread(it::cancel, "album-probe-close").apply { isDaemon = true }.start() }
    }

    fun run(progress: (AlbumUploadProbeResult) -> Unit): AlbumUploadProbeResult {
        runner = Thread.currentThread()
        var bytes = 0L; var requests = 0; var bodyUs = 0L; var started = 0L
        val now = android.os.SystemClock::elapsedRealtime
        fun snapshot(reason: String? = null) = AlbumUploadProbeResult(bytes, requests,
            if (started == 0L) 0 else (now() - started).coerceIn(0L, 30_000L), bodyUs, stopped, reason)
        val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "album-probe-watchdog").apply { isDaemon = true }
        }
        try {
            checkRunning()
            val pair = IngestRuntime.pair(context) ?: return snapshot("没有保存的配对。请先配对 Windows。")
            val prefs = context.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
            val endpoint = AlbumAddress.parse(prefs.getString("endpoint", "").orEmpty()) ?:
                return snapshot("没有保存的局域网地址，未发出测速。")
            val client = AlbumDiscovery(context, AlbumDiagnostics(), strictWifi = true).find(pair, endpoint, false)
            val remote = IngestClient(AlbumIngestPerf(), options, allowProbe = true,
                tlsSockets = client::tlsSocketCreations) {
                checkRunning()
                val current = IngestRuntime.pair(context)
                if (current?.id != pair.id || current?.pin != pair.pin || current?.token != pair.token)
                    throw IngestSource("PAIR_CHANGED")
                client.transferConnection(it, pair)
            }
            api = remote
            val cap = remote.limits().experiments?.benchmarkBytes ?: 0
            if (cap <= 0) return snapshot("电脑接收端未开启测速实验。没有发送测试数据。")
            val data = ByteArray(cap).also { java.security.SecureRandom().nextBytes(it) }
            checkRunning()
            started = now()
            val deadline = started + 30_000L
            timer.schedule({
                expired = true
                runner?.interrupt()
                remote.cancel()
            }, 30, java.util.concurrent.TimeUnit.SECONDS)
            while (!stopped && !expired && now() < deadline) {
                val confirmedBodyUs = remote.benchmark(data)
                if (now() >= deadline || expired) break
                bytes += data.size
                requests++
                bodyUs += confirmedBodyUs
                progress(snapshot())
            }
            return snapshot()
        } catch (e: Exception) {
            if (expired || stopped) return snapshot()
            val pinError = generateSequence<Throwable>(e) { it.cause }.take(10)
                .any { it is java.security.cert.CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException }
            val message = when {
                pinError -> "电脑证书与配对不一致；未继续测速。"
                e is IngestHttp && e.status in setOf(401, 403) -> "电脑未接受当前配对或未开启测速实验。"
                e is IngestHttp && e.status == 429 -> "电脑正在接收其他测速或实验请求，请稍后再测。"
                e is AlbumNoWifi || e is AlbumOffLink || e is AlbumRouteChanged -> "局域网 Wi‑Fi 不符合备份条件，未继续测速。"
                e is IngestSource && e.code == "PAIR_CHANGED" -> "配对已变动，未继续测速。"
                else -> "测速提前结束；只统计已确认的测试数据。"
            }
            return snapshot(message)
        } finally {
            // Release the lease only after all sending has unwound.
            timer.shutdownNow()
            api?.cancel()
            api = null
            runner = null
        }
    }

    private fun checkRunning() {
        if (stopped || expired || Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
    }
}
