package com.z2846852.mysoul

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PersistableBundle
import android.os.SystemClock
import java.io.IOException
import java.io.InterruptedIOException
import java.security.cert.CertificateException
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ExecutionException

private const val JOB_ID = 0x5750
private const val STALE_NOTICE_ID = 0x5754
internal const val INGEST_NOTICE_CHANNEL = "phone_album_ingest_v1"
private const val BATCH = "batch"
private const val TICKET = "album_launch_v2"
private const val AUTOMATIC = "album_auto_resume"
internal const val INGEST_OPEN_BATCH = "album_ingest_open_batch"
private const val RETRY_BUDGET = 30L * 60_000

internal object IngestRuntime {
    private val active = AtomicReference<IngestRunner?>()
    private val serial = AlbumCheckpointSerial()
    private var benchmarkToken: Any? = null
    private val autoReading = java.util.concurrent.atomic.AtomicBoolean()
    private var lastAutoCheck = -5_000L
    private var lastAutoAttempt: Pair<String, Long>? = null
    private data class LongLaunch(val id: String, val ticket: String, val at: Long, var bridgeAttempted: Boolean = false)
    private data class ShortLaunch(val id: String, val ticket: String, val lane: AlbumRunnerLane)
    private var launchingService: ShortLaunch? = null
    private var requestedLong: LongLaunch? = null
    private var lastNotice: Pair<String, IngestNotice>? = null
    private var lastNoticeAt = 0L
    @Volatile private var lastPerformance: Pair<String, AlbumIngestPerfSnapshot>? = null

    fun performance(id: String): AlbumIngestPerfSnapshot? =
        active.get()?.takeIf { it.id == id }?.performance()
            ?: lastPerformance?.takeIf { it.first == id }?.second

    fun pair(context: Context): AlbumPair? =
        context.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE).let { prefs ->
            if (prefs.getString(TodoManagementPair.PREF_ROLE, null) == TodoManagementPair.ROLE)
                AlbumPair.decode(prefs.getString("pair", null))
            else null
        }

    private fun scheduler(c: Context) = c.getSystemService(JobScheduler::class.java)
    private fun pendingLong(c: Context): JobInfo? = if (Build.VERSION.SDK_INT >= 34)
        scheduler(c).getPendingJob(AlbumBackupLaunchPolicy.LONG_JOB_ID) else null

    @Synchronized fun longPending(c: Context, id: String) = pendingLong(c)?.extras?.getString(BATCH) == id

    @Synchronized fun scheduled(c: Context, id: String? = null): Boolean {
        if (active.get()?.let { id == null || it.id == id } == true) return true
        launchingService?.let { if (id == null || id == it.id) return true }
        val pending = pendingLong(c) ?: return false
        return id == null || pending.extras.getString(BATCH) == id
    }

    fun currentPreview(id: String): IngestPreviewItem? =
        active.get()?.takeIf { it.id == id && !it.stopped }?.preview()

    fun receiverSample(id: String): AlbumReceiverSample? =
        active.get()?.takeIf { it.id == id && it.ownsCheckpoint && !it.stopped }?.receiverSample()

    fun executing(id: String): Boolean = active.get()?.let { it.id == id && it.ownsCheckpoint && !it.stopped } == true
    fun lane(id: String): AlbumRunnerLane? = active.get()?.takeIf { it.id == id && !it.stopped }?.lane
    @Synchronized fun currentNotice(id: String): IngestNotice? =
        lastNotice?.takeIf { it.first == id }?.second?.let {
            if (SystemClock.elapsedRealtime() - lastNoticeAt > 3_000) it.copy(bytesPerSecond = 0) else it
        }

    @Synchronized fun benchmarkRunning(): Boolean = benchmarkToken != null

    /** A probe and a backup must never fight for the paired receiver or distort each other's rates. */
    @Synchronized fun beginBenchmark(c: Context): Any? {
        if (benchmarkToken != null || scheduled(c)) return null
        return Any().also { benchmarkToken = it }
    }

    @Synchronized fun endBenchmark(token: Any) {
        if (benchmarkToken === token) benchmarkToken = null
    }

    /** Read only one batch identity off the UI thread. Start nothing until the same window is visible. */
    fun resumeOptedIn(activity: android.app.Activity, stillVisible: () -> Boolean) {
        if (Build.VERSION.SDK_INT < 34 || !stillVisible() || !activity.hasWindowFocus() ||
            !AlbumIngestAutoResume.enabled(activity, pair(activity)) ||
            scheduled(activity) || benchmarkRunning()) return
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (now - lastAutoCheck < 5_000L || !autoReading.compareAndSet(false, true)) return
            lastAutoCheck = now
        }
        val context = activity.applicationContext
        Thread({
            val candidate = runCatching { IngestStore.open(context).autoCheckpoint() }.getOrNull()
            val userStopped = AlbumIngestAutoResume.userStopped(context)
            Handler(context.mainLooper).post {
                try {
                    val owner = activity
                    val current = pair(context)
                    val visible = !owner.isFinishing && !owner.isDestroyed && owner.hasWindowFocus() &&
                        stillVisible()
                    if (AlbumIngestAutoResumePolicy.mayLaunch(Build.VERSION.SDK_INT, candidate,
                            AlbumIngestAutoResume.enabled(context, current), current?.id,
                            AlbumIngestAutoResume.suppressedBatch(context), AlbumIngestAutoResume.fullGrant(context),
                            visible, !scheduled(context) && !benchmarkRunning(),
                            visible && runCatching { wifiEvidence(context) == AlbumWifiEvidence.READY }.getOrDefault(false),
                            userStopped)) {
                        checkNotNull(candidate)
                        val previous = lastAutoAttempt
                        if (previous?.first != candidate.id || now - previous.second >= 60_000L) {
                            lastAutoAttempt = candidate.id to now
                            start(owner, candidate.id, trial = false, automatic = true)
                        }
                    }
                } finally {
                    autoReading.set(false)
                }
            }
        }, "album-auto-resume-check").start()
    }

    @Synchronized fun cancelAutomatic(c: Context) {
        if (Build.VERSION.SDK_INT < 34) return
        if (active.get()?.automatic == true || pendingLong(c)?.extras?.getBoolean(AUTOMATIC) == true) stop(c)
    }

    /** The activity calls this after the user's visible Start/Continue has a durable batch. */
    @Synchronized fun start(c: Context, id: String, trial: Boolean, automatic: Boolean = false): Boolean {
        if (benchmarkToken != null || scheduled(c)) return false
        if (automatic && (trial || Build.VERSION.SDK_INT < 34 ||
                !AlbumIngestAutoResume.enabled(c, pair(c)) || AlbumIngestAutoResume.suppressedBatch(c) == id)) return false
        if (Build.VERSION.SDK_INT >= 34 && !automatic) retireLegacy(c)
        val ticket = java.util.UUID.randomUUID().toString()
        if (Build.VERSION.SDK_INT >= 34 &&
            AlbumBackupLaunchPolicy.initialLane(Build.VERSION.SDK_INT, trial) == AlbumRunnerLane.UIDT) {
            val launched = runCatching {
                // VPN networks backed by Wi-Fi also advertise TRANSPORT_WIFI. Do not
                // exclude them at scheduling time; the runner revalidates the actual LAN route.
                val network = NetworkRequest.Builder().clearCapabilities()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                // A scanned album does not yet have lengths for all media; don't give Android
                // a bogus estimate of the full transfer from only the current checkpoint.
                val builder = JobInfo.Builder(AlbumBackupLaunchPolicy.LONG_JOB_ID,
                    ComponentName(c, AlbumIngestJob::class.java))
                    .setUserInitiated(true).setRequiredNetwork(network)
                    .setExtras(PersistableBundle().apply {
                        putString(BATCH, id)
                        putString(TICKET, ticket)
                        putBoolean(AUTOMATIC, automatic)
                    })
                scheduler(c).schedule(builder.build()) == JobScheduler.RESULT_SUCCESS
            }.getOrDefault(false)
            if (launched) {
                requestedLong = LongLaunch(id, ticket, SystemClock.elapsedRealtime())
                return true
            }
            // A visible opt-in resume must be accepted by UIDT. It never starts a service fallback.
            if (automatic) return false
            // Only an already verified local route may start the small foreground fallback.
            return wifiEvidence(c) == AlbumWifiEvidence.READY &&
                launchService(c, ShortLaunch(id, ticket, AlbumRunnerLane.TEMPORARY))
        }
        return launchService(c, ShortLaunch(id, ticket, AlbumRunnerLane.FOREGROUND))
    }

    @Synchronized fun queueMessage(c: Context, id: String, foreground: Boolean): String {
        val pending = pendingLong(c)?.takeIf { it.extras.getString(BATCH) == id }
        if (pending == null) return "已请求启动备份，尚未开始上传"
        val wifi = wifiEvidence(c)
        val reason = if (Build.VERSION.SDK_INT >= 34) runCatching {
            when (scheduler(c).getPendingJobReason(AlbumBackupLaunchPolicy.LONG_JOB_ID)) {
                JobScheduler.PENDING_JOB_REASON_CONSTRAINT_CONNECTIVITY -> AlbumQueueReason.CONNECTIVITY
                JobScheduler.PENDING_JOB_REASON_UNDEFINED -> AlbumQueueReason.UNDEFINED
                JobScheduler.PENDING_JOB_REASON_EXECUTING -> AlbumQueueReason.EXECUTING
                else -> AlbumQueueReason.SYSTEM
            }
        }.getOrDefault(AlbumQueueReason.UNDEFINED) else AlbumQueueReason.UNDEFINED
        val pendingTicket = pending.extras.getString(TICKET)
        // After a process restart the OS can still own the job; restore a fresh
        // foreground wait window only for this already user-requested live batch.
        if (pending.extras.getBoolean(AUTOMATIC)) return AlbumBackupLaunchPolicy.waitingText(wifi, reason, false)
        val launch = requestedLong?.takeIf { it.id == id && it.ticket == pendingTicket }
            ?: pendingTicket?.takeIf { foreground && it.isNotBlank() }?.let {
                LongLaunch(id, it, SystemClock.elapsedRealtime()).also { resumed -> requestedLong = resumed }
            }
        if (launch != null && launchingService == null && active.get() == null &&
            AlbumBackupLaunchPolicy.bridgeAllowed(SystemClock.elapsedRealtime() - launch.at,
                wifi, reason, foreground, launch.bridgeAttempted, executing(id))) {
            launch.bridgeAttempted = true
            launchService(c, ShortLaunch(id, java.util.UUID.randomUUID().toString(), AlbumRunnerLane.TEMPORARY))
        }
        return AlbumBackupLaunchPolicy.waitingText(wifi, reason, launch?.bridgeAttempted == true)
    }

    private fun wifiEvidence(c: Context): AlbumWifiEvidence {
        if (pair(c) == null) return AlbumWifiEvidence.NO_ENDPOINT
        val prefs = c.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
        val address = AlbumAddress.parse(prefs.getString("endpoint", "").orEmpty())
        return AlbumDiscovery(c, AlbumDiagnostics(), strictWifi = true).backupWifiEvidence(address)
    }

    private fun launchService(c: Context, request: ShortLaunch): Boolean {
        launchingService = request
        return try {
            c.startForegroundService(Intent(c, AlbumIngestService::class.java)
                .putExtra(BATCH, request.id).putExtra(TICKET, request.ticket))
            Handler(c.mainLooper).postDelayed({
                // Invalidate a late command, but don't stop an as-yet unpromoted foreground
                // service. Android treats that as a failure to call startForeground().
                failLaunch(c, request.id, request.ticket, "SERVICE_NOT_STARTED")
            }, 15_000)
            true
        } catch (e: Exception) {
            launchingService = null
            android.util.Log.w("AlbumIngest", "Foreground launch rejected: " + e.javaClass.simpleName)
            false
        }
    }

    @Synchronized fun failLaunch(c: Context, id: String, ticket: String, reason: String): Boolean {
        if (launchingService?.let { it.id == id && it.ticket == ticket } != true) return false
        launchingService = null
        if (!longPending(c, id)) {
            val info = currentNotice(id) ?: IngestNotice()
            notice(c, id, info.copy(state = "blocked", reason = reason))
            Thread({
                if (!scheduled(c, id)) runCatching { IngestStore.open(c).state(id, "blocked", reason) }
            }, "album-ingest-launch-error").start()
        }
        return true
    }

    @Synchronized fun claimJob(c: Context, params: JobParameters): IngestRunner? {
        if (benchmarkToken != null) return null
        val id = params.extras.getString(BATCH) ?: return null
        val ticket = params.extras.getString(TICKET)
        val pending = pendingLong(c)?.takeIf { it.extras.getString(BATCH) == id } ?: return null
        if (!AlbumBackupLaunchPolicy.acceptsJob(params.jobId, ticket, pending.extras.getString(TICKET))) return null
        val automatic = params.extras.getBoolean(AUTOMATIC)
        if (automatic && (!AlbumIngestAutoResume.enabled(c, pair(c)) ||
                AlbumIngestAutoResume.suppressedBatch(c) == id || !AlbumIngestAutoResume.fullGrant(c))) return null
        val held = active.get()
        if (!AlbumBackupLaunchPolicy.canClaim(id, AlbumRunnerLane.UIDT, held?.id, held?.lane)) return null
        // Stop the temporary owner before the new thread waits on the same serialized checkpoint lock.
        held?.stop()
        if (launchingService?.id == id) launchingService = null
        requestedLong = null
        return IngestRunner(c.applicationContext, id, AlbumRunnerLane.UIDT, automatic).also(active::set)
    }

    @Synchronized fun eligibleService(id: String?, ticket: String?): Boolean {
        val request = launchingService?.takeIf { it.id == id && it.ticket == ticket } ?: return false
        val held = active.get()
        return AlbumBackupLaunchPolicy.canClaim(request.id, request.lane, held?.id, held?.lane)
    }

    @Synchronized fun claimService(c: Context, id: String, ticket: String): IngestRunner? {
        if (benchmarkToken != null) return null
        val request = launchingService?.takeIf { it.id == id && it.ticket == ticket } ?: return null
        val held = active.get()
        if (!AlbumBackupLaunchPolicy.canClaim(id, request.lane, held?.id, held?.lane)) return null
        launchingService = null
        return IngestRunner(c.applicationContext, id, request.lane).also(active::set)
    }

    fun releaseUnstarted(runner: IngestRunner) { runner.stop(); active.compareAndSet(runner, null) }

    private fun retireLegacy(c: Context) {
        scheduler(c).cancel(JOB_ID)
        scheduler(c).cancel(0x5751)
        scheduler(c).cancel(0x5752) // 194's queued job used the incompatible NOT_VPN constraint.
    }

    @Synchronized fun stop(c: Context) {
        launchingService = null
        requestedLong = null
        val running = active.get()
        running?.stop()
        if (Build.VERSION.SDK_INT >= 34) {
            retireLegacy(c)
            scheduler(c).cancel(AlbumBackupLaunchPolicy.LONG_JOB_ID)
        }
        // A requested service must first acknowledge foreground startup even if the user
        // paused, or UIDT took ownership before its onStartCommand was delivered.
        if (running != null && running.lane != AlbumRunnerLane.UIDT)
            c.stopService(Intent(c, AlbumIngestService::class.java))
        clearNotice(c)
    }

    fun run(runner: IngestRunner) {
        val thread = Thread.currentThread()
        runner.thread = thread
        try {
            serial.own {
                try {
                    if (!runner.stopped) {
                        runner.ownsCheckpoint = true
                        runner.run()
                    }
                } finally {
                    runner.ownsCheckpoint = false
                    runner.persistSystemStop()
                    runner.cancelUnneededLong()
                }
            }
        } catch (_: InterruptedException) { thread.interrupt() }
        finally {
            lastPerformance = runner.id to runner.performance().copy(active = emptyList())
            active.compareAndSet(runner, null); runner.thread = null
        }
    }
    fun noticeVisible(c: Context): Boolean {
        val manager = c.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(INGEST_NOTICE_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }
    fun channelCreated(c: Context) = c.getSystemService(NotificationManager::class.java)
        .getNotificationChannel(INGEST_NOTICE_CHANNEL) != null

    @Synchronized fun initialNotice(c: Context, id: String): Notification =
        notification(c, id, lastNotice?.takeIf { it.first == id }?.second ?: IngestNotice())

    private fun notification(c: Context, id: String, info: IngestNotice): Notification {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(INGEST_NOTICE_CHANNEL, "手机相册备份到电脑", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(c, 0, Intent(c, AlbumIngestActivity::class.java)
            .putExtra(INGEST_OPEN_BATCH, id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = info.content()
        val builder = Notification.Builder(c, INGEST_NOTICE_CHANNEL).setContentTitle(text.title)
            .setContentText(text.collapsed).setStyle(Notification.BigTextStyle().bigText(text.expanded))
            .setCategory(Notification.CATEGORY_PROGRESS).setShowWhen(false)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOnlyAlertOnce(true).setOngoing(info.ongoing)
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
        if (info.ongoing) {
            if (!info.scanned) builder.setProgress(0, 0, true)
            else {
                val shown = if (info.photos.found > 0) info.photos else info.videos
                if (shown.found > 0) builder.setProgress(shown.found, shown.synced, false)
            }
        }
        return builder.build()
    }
    @Synchronized fun notice(c: Context, id: String, info: IngestNotice, stillRunning: () -> Boolean = { true }) {
        if (!stillRunning()) return
        lastNotice = id to info
        lastNoticeAt = SystemClock.elapsedRealtime()
        val n = notification(c, id, info)
        if (noticeVisible(c)) runCatching { c.getSystemService(NotificationManager::class.java).notify(JOB_ID, n) }
    }
    @Synchronized fun interrupted(c: Context, id: String, reason: String) {
        val previous = lastNotice?.takeIf { it.first == id }?.second ?: IngestNotice()
        if (previous.ongoing) notice(c, id, previous.copy(state = "waiting", reason = reason))
    }
    @Synchronized private fun clearNotice(c: Context) {
        lastNotice = null
        c.getSystemService(NotificationManager::class.java).cancel(JOB_ID)
    }

}

@android.annotation.TargetApi(34)
internal class AlbumIngestJob : JobService() {
    private var job: IngestRunner? = null
    private var ticket: String? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val runner = IngestRuntime.claimJob(this, params) ?: return false
        if (runCatching {
                setNotification(params, JOB_ID, IngestRuntime.initialNotice(this, runner.id), JOB_END_NOTIFICATION_POLICY_DETACH)
            }.isFailure) {
            IngestRuntime.releaseUnstarted(runner)
            return false
        }
        ticket = params.extras.getString(TICKET)
        job = runner
        Thread({
            try { IngestRuntime.run(runner) }
            finally { Handler(mainLooper).post {
                if (job === runner) { job = null; ticket = null; jobFinished(params, false) }
            } }
        }, "album-ingest-job").start()
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId != AlbumBackupLaunchPolicy.LONG_JOB_ID || ticket == null ||
            params.extras.getString(TICKET) != ticket) return false
        val previous = job
        previous?.stop(); job = null; ticket = null
        if (params.stopReason == JobParameters.STOP_REASON_USER && previous != null)
            AlbumIngestAutoResume.suppress(this, previous.id)
        val retry = params.stopReason != JobParameters.STOP_REASON_USER &&
            params.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP
        if (retry && previous != null) IngestRuntime.interrupted(this, previous.id,
            if (params.stopReason == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY) "WIFI_REQUIRED" else "SYSTEM_WAIT")
        return retry
    }
    override fun onDestroy() { job?.stop(); job = null; ticket = null; super.onDestroy() }
}

internal class AlbumIngestService : Service() {
    private var job: IngestRunner? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(BATCH)
        val ticket = intent?.getStringExtra(TICKET)
        val mode = AlbumBackupLaunchPolicy.serviceStart(IngestRuntime.eligibleService(id, ticket),
            job?.stopped == false)
        // An existing foreground service has already acknowledged the contract. Don't
        // demote it or publish a fresh notice for a duplicate command.
        if (mode == AlbumServiceStart.KEEP_EXISTING) return START_NOT_STICKY
        val noticeId = if (mode == AlbumServiceStart.START) JOB_ID else STALE_NOTICE_ID
        // A late, rejected start must still acknowledge Android, then remove only its
        // temporary notification; a UIDT job may already own the real progress notice.
        if (runCatching { startForeground(noticeId, IngestRuntime.initialNotice(this, id.orEmpty())) }.isFailure) {
            if (id != null && ticket != null)
                IngestRuntime.failLaunch(applicationContext, id, ticket, "SERVICE_NOT_STARTED")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val runner = if (mode == AlbumServiceStart.START && id != null && ticket != null)
            IngestRuntime.claimService(this, id, ticket) else null
        if (runner == null) {
            if (noticeId == STALE_NOTICE_ID) stopForeground(STOP_FOREGROUND_REMOVE)
            if (job?.stopped != false) stopSelf(startId)
            return START_NOT_STICKY
        }
        job?.stop()
        job = runner
        if (runner.lane == AlbumRunnerLane.TEMPORARY) Handler(mainLooper).postDelayed({
            if (job === runner && !runner.stopped) {
                runner.stopForTimeout("TEMP_BACKUP_LIMIT")
                stopSelf(startId)
            }
        }, AlbumBackupLaunchPolicy.BRIDGE_LIMIT_MS)
        Thread({
            val lock = runCatching {
                getSystemService(android.os.PowerManager::class.java)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MyThink:AlbumIngest").apply {
                        setReferenceCounted(false)
                        acquire(6L * 3600 * 1000)
                    }
            }.getOrNull()
            try { IngestRuntime.run(runner) } finally {
                runCatching { if (lock?.isHeld == true) lock.release() }
                Handler(mainLooper).post { if (job === runner) { job = null; stopSelf() } }
            }
        }, "album-ingest-service").start()
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.stopForTimeout()
        stopSelf(startId)
    }
    override fun onDestroy() {
        job?.stop()
        job = null; stopForeground(STOP_FOREGROUND_DETACH); super.onDestroy()
    }
}

internal class IngestRunner(private val c: Context, val id: String, val lane: AlbumRunnerLane,
                            val automatic: Boolean = false) {
    private val store = IngestStore.open(c)
    private val media = IngestMediaSource(c)
    @Volatile var thread: Thread? = null
    @Volatile var ownsCheckpoint = false
    @Volatile var stopped = false
        private set
    @Volatile private var remote: IngestClient? = null
    @Volatile private var currentItem: IngestPreviewItem? = null
    fun preview() = if (stopped) null else currentItem
    @Volatile private var receiver = AlbumReceiverSample()
    fun receiverSample() = receiver
    private fun phase(label: String) { receiver = receiver.copy(phase = label) }
    private fun receiverReply(offset: Long = 0, terminal: Boolean = false) {
        receiver = receiver.contact(SystemClock.elapsedRealtime(), offset, terminal)
    }
    private data class TransferWork(val media: IngestMedia, val known: IngestHash? = null,
                                    val preflight: IngestPreflightOutcome = IngestPreflightOutcome.Deferred)
    private var lastNotice = 0L
    private var autoBinding: String? = null
    private var approvedPair: AlbumPair? = null
    private val rate = AlbumTransferRate()
    private val perf = AlbumIngestPerf()
    fun performance() = perf.snapshot()
    private data class AheadHash(val media: IngestMedia, val hash: IngestHash?, val failure: IngestSource?)
    private fun <T> db(action: () -> T): T = perf.measure(IngestPerfStage.DB, action)
    @Volatile private var systemStopReason: String? = null
    fun stopForTimeout(reason: String = "SERVICE_TIME_LIMIT") { systemStopReason = reason; stop() }
    fun persistSystemStop() {
        val reason = systemStopReason ?: return
        runCatching {
            val stillQueued = lane == AlbumRunnerLane.TEMPORARY && IngestRuntime.longPending(c, id)
            if (store.snapshot(id)?.live == true)
                store.state(id, if (stillQueued) "waiting" else "blocked", reason)
            val b = store.snapshot(id) ?: return
            IngestRuntime.notice(c, id, IngestNotice.batch(b))
        }
    }
    fun cancelUnneededLong() {
        if (lane != AlbumRunnerLane.TEMPORARY || stopped || Build.VERSION.SDK_INT < 34) return
        runCatching {
            val state = store.snapshot(id)?.state
            if ((state == "finished" || state == "blocked") && IngestRuntime.longPending(c, id))
                c.getSystemService(JobScheduler::class.java).cancel(AlbumBackupLaunchPolicy.LONG_JOB_ID)
        }
    }
    fun stop() {
        stopped = true
        currentItem = null
        thread?.interrupt()
        remote?.let { Thread(it::cancel, "album-ingest-cancel").start() }
    }
    private fun check() { if (stopped || Thread.currentThread().isInterrupted) throw InterruptedIOException() }
    private fun status(state: String, code: String = "") {
        check(); store.state(id, state, code); notice(true)
    }
    private fun shouldNotify(force: Boolean = false): Boolean {
        if (stopped) return false
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotice < 1000L) return false
        lastNotice = now
        return true
    }
    private fun notice(force: Boolean = false) {
        if (!shouldNotify(force)) return
        val snapshot = db { store.snapshot(id) } ?: return
        IngestRuntime.notice(c, id, IngestNotice.batch(snapshot).copy(
            bytesPerSecond = if (snapshot.state == "running") rate.speed(SystemClock.elapsedRealtime()) else 0L)) { !stopped }
    }
    private fun scanNotice(photos: Int, videos: Int, force: Boolean = false) {
        if (!shouldNotify(force)) return
        IngestRuntime.notice(c, id, IngestNotice(photos = IngestNoticeCounts(photos),
            videos = IngestNoticeCounts(videos), state = "scanning")) { !stopped }
    }
    fun run() {
        if (automatic && !runCatching { restoreAutoCheckpoint() }.getOrDefault(false)) return
        var delay = 2000L; var waitSince: Long? = null
        val repeats = mutableMapOf<String, Int>()
        val bulkRetry = AlbumPreflightRetry()
        val options = AlbumExperimentSettings.read(c)
        var microDisabled = false
        while (!stopped) {
            // Only a single read-only look-ahead page can overlap the current upload.
            // All durable checkpoint mutations remain on the runner thread.
            val aheadWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "album-fingerprint-ahead").apply { isDaemon = true } }
            var ahead: Future<List<AheadHash>>? = null
            try {
                val b = store.snapshot(id)?.takeIf { it.live } ?: return
                // Restore confirmed counts immediately on OS restart, before connecting to Windows.
                if (b.scanned) IngestRuntime.notice(c, id, IngestNotice.batch(b)) { !stopped }
                val pair = pair(b)
                val trial = b.scope == AlbumTrial.SCOPE
                if (trial) check(b.scanned && b.total in 1..AlbumTrial.MAX_PHOTOS && b.videos.found == 0)
                // Register Window's batch early; its inventory can run during phone scanning.
                // A failed connection must not prevent the phone from building its local inventory.
                phase("连接电脑")
                status("connecting")
                val connection = runCatching {
                    val prefs = c.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
                    val target = AlbumAddress.parse(prefs.getString("endpoint", "").orEmpty())
                    val discovery = AlbumDiscovery(c, AlbumDiagnostics(), strictWifi = true)
                    val client = AlbumConnectPlan.open(null, target, false) { address, diagnose ->
                        discovery.find(pair, address, diagnose)
                    }
                    ensurePair(pair, b)
                    prefs.edit().putString("endpoint", client.endpoint.toString()).apply()
                    val api = IngestClient(perf, if (trial) AlbumIngestExperiments() else options,
                        tlsSockets = client::tlsSocketCreations) {
                        ensurePair(pair, b); client.transferConnection(it, pair)
                    }
                    remote = api
                    val limits = api.limits()
                    receiverReply()
                    try { api.batch(id) } catch (e: IngestHttp) {
                        if (e.code !in setOf("INDEX_BUILDING", "INDEX_FAILED")) throw e
                    }
                    api to limits
                }
                if (!b.scanned) {
                    check()
                    phase("盘点相册")
                    status("scanning")
                    var images = 0
                    var videos = 0
                    perf.measure(IngestPerfStage.SCAN) {
                        store.scan(id) { insert ->
                            media.scan(::check) { row ->
                                insert(row)
                                if (row.image) images++ else videos++
                                scanNotice(images, videos)
                            }
                        }
                    }
                    notice(true)
                }
                check()
                if (!trial) {
                    db { store.applyVideoSelection(id, AlbumVideoFolders(c).read(), media::currentVideoFolder, ::check) }
                    notice(true)
                }
                val (api, limits) = connection.getOrThrow()
                status("connecting")
                api.batch(id)
                receiverReply()
                status("running")
                val pending = ArrayDeque<TransferWork>()
                while (true) {
                    ensurePair(pair, b)
                    if (pending.isEmpty()) {
                        if (!trial && !bulkRetry.disabled && api.preflightSupported && limits.preflightItems > 1 && limits.preflightBytes > 0) {
                            phase("准备指纹")
                            val precomputed = ahead?.let { future ->
                                try { future.get() } catch (e: ExecutionException) {
                                    throw (e.cause as? Exception ?: IOException(e))
                                }
                            }
                            ahead = null
                            check()
                            val prepared = if (!precomputed.isNullOrEmpty()) acceptAhead(precomputed, trial)
                                else {
                                    val page = db { store.pendingPage(id, limits.preflightItems) }
                                    if (page.isEmpty()) break
                                    prepareFingerprintPage(b, pair, limits, page)
                                }
                            if (prepared.isEmpty()) continue
                            ensurePair(pair, b)
                            val excluded = prepared.map { it.media.id }
                            // While Window compares/sends this page, read hashes for the next page.
                            // The producer never writes a checkpoint or opens an HTTPS uploader.
                            ahead = aheadWorker.submit<List<AheadHash>> { prepareAhead(b, pair, limits, excluded) }
                            phase("与电脑核对指纹")
                            val outcomes = try {
                                api.preflight(id, prepared, limits).also {
                                    val receipts = it.filterIsInstance<IngestPreflightOutcome.Accepted>()
                                    if (receipts.isNotEmpty()) receiverReply(
                                        receipts.maxOf { it.receipt.offset }, receipts.any { it.receipt.done })
                                    bulkRetry.succeeded()
                                }
                            } catch (e: Exception) {
                                if (!bulkRetry.isSafeToDefer(e)) throw e
                                prepared.map { IngestPreflightOutcome.Deferred }
                            }
                            if (bulkRetry.disabled || !api.preflightSupported) {
                                ahead?.cancel(true); ahead = null
                            }
                            perf.add(IngestPerfCounter.COMPARED, outcomes.count { it !is IngestPreflightOutcome.Deferred }.toLong())
                            perf.add(IngestPerfCounter.DEFERRED, outcomes.count { it is IngestPreflightOutcome.Deferred }.toLong())
                            ensurePair(pair, b)
                            val confirmed = ArrayList<Pair<String, IngestReceipt>>()
                            for ((index, outcome) in outcomes.withIndex()) {
                                val preparedItem = prepared[index]
                                val accepted = (outcome as? IngestPreflightOutcome.Accepted)?.receipt
                                if (accepted?.done == true) confirmed.add(preparedItem.media.id to accepted)
                                else pending.addLast(TransferWork(preparedItem.media, preparedItem.hash, outcome))
                            }
                            // Checkpoint all durable results before uploading any potentially large new item.
                            db { store.applyConfirmed(id, confirmed) }
                            perf.add(IngestPerfCounter.DONE, confirmed.size.toLong())
                            perf.add(IngestPerfCounter.DUPLICATE, confirmed.count { it.second.status == "duplicate" }.toLong())
                            if (confirmed.isNotEmpty()) {
                                for ((itemId, _) in confirmed) repeats.remove(itemId)
                                delay = 2000L; waitSince = null
                            }
                            notice()
                            if (pending.isEmpty()) continue
                        } else {
                            ahead?.cancel(true); ahead = null
                            val item = db { store.next(id) } ?: break
                            pending.addLast(TransferWork(item, item.hash))
                        }
                    }
                    val cap = limits.experiments
                    if (!trial && options.microBatch && !microDisabled && cap != null && pending.size >= 2) {
                        val selected = prepareMicro(pending, cap, pair, b)
                        if (selected != null) {
                            phase("批量上传小照片")
                            val replies = try {
                                api.microbatch(id, selected)
                            } catch (_: IngestMalformed) {
                                // An untrusted or lost response is not proof of non-commit.
                                // Reoffer every selected item below using the established route.
                                microDisabled = true
                                selected.members.map { AlbumMicroResult(it.fingerprint.media.id, null) }
                            } catch (e: IngestHttp) {
                                if (e.status !in setOf(404, 405, 413, 415, 429) && e.code != "EXPERIMENT_DISABLED") throw e
                                microDisabled = true
                                selected.members.map { AlbumMicroResult(it.fingerprint.media.id, null) }
                            } finally {
                                currentItem = null
                            }
                            ensurePair(pair, b)
                            val confirmed = replies.mapNotNull { row -> row.confirmed?.let { row.id to it } }
                            // As in bulk preflight, only authoritative terminal receipts reach the database.
                            db { store.applyConfirmed(id, confirmed) }
                            for ((itemId, receipt) in confirmed) {
                                repeats.remove(itemId)
                                if (receipt.status == "uploaded") {
                                    rate.beginItem()
                                    rate.ack(0, SystemClock.elapsedRealtime())
                                    rate.ack(receipt.offset, SystemClock.elapsedRealtime())
                                    perf.add(IngestPerfCounter.ACK_BYTES, receipt.offset)
                                }
                                receiverReply(receipt.offset, terminal = true)
                            }
                            perf.add(IngestPerfCounter.DONE, confirmed.size.toLong())
                            perf.add(IngestPerfCounter.DUPLICATE, confirmed.count { it.second.status == "duplicate" }.toLong())
                            val selectedWork = List(replies.size) { pending.removeFirst() }
                            for (i in replies.indices.reversed()) if (replies[i].confirmed == null) {
                                // Force lookup rather than trusting the earlier staged offset after any
                                // mixed result, overload, or ambiguous response. Stable item IDs persist.
                                pending.addFirst(selectedWork[i].copy(preflight = IngestPreflightOutcome.Deferred))
                            }
                            if (confirmed.isNotEmpty()) {
                                delay = 2000L; waitSince = null
                            }
                            notice()
                            continue
                        }
                    }
                    val work = pending.removeFirst()
                    val item = work.media
                    var known = work.known
                    rate.beginItem(); perf.beginItem()
                    currentItem = preview(item, trial)
                    try {
                        when (val outcome = work.preflight) {
                            is IngestPreflightOutcome.Rejected -> throw IngestHttp(outcome.httpStatus, outcome.error)
                            else -> Unit
                        }
                        media.verifyFolder(item)
                        if (known == null) phase("计算文件指纹")
                        val hash = known ?: hash(item, limits.file, trial).also { db { store.digest(id, item.id, it) }; known = it }
                        if (hash.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                        val staged = (work.preflight as? IngestPreflightOutcome.Accepted)?.receipt
                        phase("上传或续传文件")
                        val reply = sendPrepared(api, item, hash, limits, trial, staged)
                        db { store.settled(id, item.id, reply.status) }
                        receiverReply(reply.offset, terminal = reply.done)
                        perf.add(IngestPerfCounter.DONE)
                        if (reply.status == "duplicate") perf.add(IngestPerfCounter.DUPLICATE)
                    } catch (e: IngestSource) {
                        settleSourceFailure(item, e, trial)
                    } catch (e: IngestHttp) {
                        val problem = itemError(e, item, known, limits, repeats, trial) ?: throw e
                        db { store.settled(id, item.id, "failed", problem) }
                        perf.add(IngestPerfCounter.DONE)
                    } finally {
                        currentItem = null
                    }
                    repeats.remove(item.id)
                    delay = 2000L; waitSince = null
                    notice()
                }
                val end = store.snapshot(id)?.takeIf { it.live } ?: return
                phase("生成备份清单")
                val report = api.report(id, end.total, store.failures(id), end.failed)
                check()
                store.state(id, "finished", report = report)
                notice(true)
                return
            } catch (e: Exception) {
                if (stopped || Thread.currentThread().isInterrupted) return
                val (why, retry) = error(e)
                val now = SystemClock.elapsedRealtime()
                val start = waitSince ?: now.also { waitSince = it }
                if (!retry || now - start >= RETRY_BUDGET) {
                    runCatching { status("blocked", why) }.onFailure {
                        // If the database disk itself is full, there is no place to persist this error.
                        if (!stopped) runCatching {
                            IngestRuntime.notice(c, id, IngestNotice(state = "blocked", reason = why)) { !stopped }
                        }
                    }
                    return
                }
                phase("等待重试")
                status("waiting", why)
                try { Thread.sleep(delay) } catch (_: InterruptedException) { return }
                delay = minOf(delay * 2, 60_000)
            } finally { ahead?.cancel(true); aheadWorker.shutdownNow(); remote = null }
        }
    }
    private fun preview(item: IngestMedia, trial: Boolean) =
        IngestPreviewItem(item.uri, item.name, item.source, item.image, trial)

    private fun prepareFingerprintPage(batch: IngestBatch, pair: AlbumPair, limits: IngestLimits,
                                       rows: List<IngestMedia>): List<IngestFingerprint> {
        val started = SystemClock.elapsedRealtime()
        val prepared = ArrayList<IngestFingerprint>()
        var scannedBytes = 0L
        for ((index, item) in rows.withIndex()) {
            if (index > 0 && (scannedBytes >= 256L * 1024 * 1024 ||
                    SystemClock.elapsedRealtime() - started >= 8_000L)) break
            ensurePair(pair, batch)
            currentItem = preview(item, false)
            try {
                media.verifyFolder(item)
                val hash = item.hash ?: hash(item, limits.file, false).also {
                    check(); db { store.digest(id, item.id, it) }; scannedBytes += it.count
                }
                if (hash.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                prepared.add(IngestFingerprint(item, hash))
            } catch (e: IngestSource) {
                settleSourceFailure(item, e, false)
            } finally { currentItem = null }
            notice()
        }
        return prepared
    }

    private fun prepareAhead(batch: IngestBatch, pair: AlbumPair, limits: IngestLimits,
                             excluded: List<String>): List<AheadHash> {
        val page = db { store.pendingPage(id, limits.preflightItems, excluded) }
        val started = SystemClock.elapsedRealtime()
        var scannedBytes = 0L
        val results = ArrayList<AheadHash>()
        for ((index, item) in page.withIndex()) {
            if (index > 0 && (scannedBytes >= 256L * 1024 * 1024 ||
                    SystemClock.elapsedRealtime() - started >= 8_000L)) break
            ensurePair(pair, batch)
            try {
                media.verifyFolder(item)
                val value = item.hash ?: hash(item, limits.file, false).also { scannedBytes += it.count }
                if (value.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                results.add(AheadHash(item, value, null))
            } catch (e: IngestSource) {
                results.add(AheadHash(item, null, e))
            }
        }
        return results
    }

    private fun acceptAhead(rows: List<AheadHash>, trial: Boolean): List<IngestFingerprint> {
        val prepared = ArrayList<IngestFingerprint>()
        for (row in rows) {
            check()
            val failure = row.failure
            if (failure != null) settleSourceFailure(row.media, failure, trial)
            else {
                try {
                    media.verifyFolder(row.media)
                    val hash = checkNotNull(row.hash)
                    if (row.media.hash == null) db { store.digest(id, row.media.id, hash) }
                    prepared.add(IngestFingerprint(row.media, hash))
                } catch (e: IngestSource) { settleSourceFailure(row.media, e, trial) }
            }
        }
        return prepared
    }

    private fun settleSourceFailure(item: IngestMedia, e: IngestSource, trial: Boolean) {
        check()
        if (e.code == "ORIGINAL_PERMISSION" || e.code == "PAIR_CHANGED" ||
            (e.code == "MEDIA_PERMISSION" && !trial && !media.scope().available)) throw e
        db { store.settled(id, item.id, "failed", e.code) }
        perf.add(IngestPerfCounter.DONE)
    }

    private fun prepareMicro(pending: ArrayDeque<TransferWork>, caps: AlbumIngestExperimentCaps,
                             pair: AlbumPair, batch: IngestBatch): AlbumMicroFrame? {
        if (caps.batchItems < 2 || caps.batchBytes <= AlbumIngestMicro.MAX_HEADER) return null
        val candidates = ArrayList<IngestFingerprint>()
        var bytes = 0L
        for (work in pending) {
            val hash = work.known ?: break
            val fp = IngestFingerprint(work.media, hash)
            if (!AlbumIngestMicro.eligible(work.preflight, fp, caps) ||
                candidates.size >= caps.batchItems ||
                bytes + hash.count + AlbumIngestMicro.MAX_HEADER > caps.batchBytes) break
            candidates.add(fp)
            bytes += hash.count
        }
        if (candidates.size < 2) return null
        val rows = ArrayList<AlbumMicroMember>()
        try {
            for (fp in candidates) {
                ensurePair(pair, batch)
                val data = try {
                    media.stream(fp.media, false).use { input ->
                        val body = IngestBytes.read(input, fp.hash.count.toInt(), ::check)
                        if (input.read() != -1) throw IngestSource("SOURCE_CHANGED")
                        body
                    }
                } catch (e: IngestSource) {
                    if (e.code in setOf("ORIGINAL_PERMISSION", "PAIR_CHANGED") ||
                        (e.code == "MEDIA_PERMISSION" && !media.scope().available)) throw e
                    // Existing single-file path will produce the normal per-item failure result.
                    return null
                } catch (e: InterruptedIOException) {
                    throw e
                } catch (_: IOException) {
                    return null
                }
                rows.add(AlbumMicroMember(fp, data))
            }
            return AlbumIngestMicro.frame(id, rows, caps)?.also { currentItem = preview(rows.first().fingerprint.media, false) }
        } catch (e: InterruptedIOException) {
            currentItem = null
            throw e
        }
    }

    private fun sendPrepared(api: IngestClient, item: IngestMedia, hash: IngestHash, limits: IngestLimits,
                             trial: Boolean, staged: IngestReceipt?): IngestReceipt =
        IngestPreflightTransfer.send(id, item, hash, limits.chunk, api, staged,
            { media.stream(item, trial) }, ::check, { rate.beginItem(); perf.beginItem() }) {
            rate.ack(it, SystemClock.elapsedRealtime()); perf.ack(it)
            db { store.progress(id, item.id, it) }
            receiverReply(it)
            notice()
        }

    private fun hash(item: IngestMedia, limit: Long, trial: Boolean): IngestHash = try {
        perf.measure(IngestPerfStage.HASH) {
            media.stream(item, trial).use { IngestBytes.hash(it, limit, ::check) }
        }.also {
            perf.add(IngestPerfCounter.HASHED)
            perf.add(IngestPerfCounter.HASH_BYTES, it.count)
        }
    } catch (e: IngestSource) { throw e }
    catch (e: InterruptedIOException) { throw e }
    catch (_: IOException) { throw IngestSource("READ_FAILED") }

    private fun itemError(e: IngestHttp, item: IngestMedia, saved: IngestHash?, limits: IngestLimits,
                          repeats: MutableMap<String, Int>, trial: Boolean): String? {
        check()
        fun bump() = (repeats[item.id] ?: 0).plus(1).also { repeats[item.id] = it }
        return when {
            e.code == "FILE_DIGEST_MISMATCH" -> {
                val now = try { hash(item, limits.file, trial) } catch (local: IngestSource) {
                    if (!trial && local.code in listOf("MEDIA_PERMISSION", "ORIGINAL_PERMISSION")) throw local
                    return local.code
                }
                if (saved != null && now != saved) "SOURCE_CHANGED" else if (bump() >= 2) e.code else null
            }
            e.code == "CHUNK_DIGEST_MISMATCH" -> if (bump() >= 3) e.code else null
            e.code == "ITEM_CONFLICT" -> "SOURCE_CHANGED"
            e.status == 400 -> "INVALID_MEDIA"
            e.status == 413 -> "FILE_TOO_LARGE"
            else -> null
        }
    }
    private fun restoreAutoCheckpoint(): Boolean {
        val approved = IngestRuntime.pair(c)
        val checkpoint = store.autoCheckpoint()?.takeIf { it.id == id && it.peer == approved?.id } ?: return false
        if (!AlbumIngestAutoResume.enabled(c, approved) || AlbumIngestAutoResume.suppressedBatch(c) == id ||
            AlbumIngestAutoResume.userStopped(c) || !AlbumIngestAutoResume.fullGrant(c) ||
            !AlbumIngestAutoResumePolicy.resumable(checkpoint.scope, checkpoint.state, checkpoint.reason)) return false
        if (AlbumIngestAutoResumePolicy.retryableBlock(checkpoint.state, checkpoint.reason) &&
            !store.retryAutoCheckpoint(checkpoint)) return false
        approvedPair = approved
        autoBinding = approved?.let(AlbumIngestAutoResume::binding)
        return true
    }

    private fun pair(batch: IngestBatch): AlbumPair {
        check()
        val current = IngestRuntime.pair(c)?.takeIf { it.id == batch.peer } ?: throw IngestSource("PAIR_CHANGED")
        if (automatic && (approvedPair?.pin != current.pin || approvedPair?.token != current.token ||
                !AlbumIngestAutoResume.allows(c, autoBinding) || !AlbumIngestAutoResume.fullGrant(c) ||
                AlbumIngestAutoResume.suppressedBatch(c) == id)) throw IngestSource("AUTO_REVOKED")
        return current
    }
    private fun ensurePair(expected: AlbumPair, batch: IngestBatch) {
        val now = pair(batch)
        if (now.pin != expected.pin || now.token != expected.token) throw IngestSource("PAIR_CHANGED")
    }
    private fun trustFailure(e: Throwable) = generateSequence(e) { it.cause }.take(10)
        .any { it is CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException }
    private fun error(e: Exception): Pair<String, Boolean> = when {
        trustFailure(e) -> "PIN_ERROR" to false
        e is IngestSource -> e.code to false
        e is android.database.sqlite.SQLiteFullException -> "PHONE_NO_SPACE" to false
        e is IngestMalformed || e is AlbumProtocolError -> "PROTOCOL_MISMATCH" to false
        e is IngestHttp -> when {
            e.status == 401 || e.status == 403 -> "AUTH_FAILED" to false
            e.code in setOf("OLD_RECEIVER", "INGEST_DISABLED", "ITEM_CONFLICT") -> e.code to false
            e.status == 507 -> "NO_SPACE" to true
            e.status >= 500 || e.status in listOf(404, 408, 429) ||
                e.code in setOf("OFFSET_MISMATCH", "FILE_DIGEST_MISMATCH", "CHUNK_DIGEST_MISMATCH") ->
                e.code.ifEmpty { "WINDOWS_UNAVAILABLE" } to true
            else -> "PROTOCOL_MISMATCH" to false
        }
        e is AlbumNoWifi -> "WIFI_REQUIRED" to true
        e is AlbumOffLink -> "PC_OFF_WIFI" to true
        e is AlbumRouteChanged || AlbumDiagnostics.bindingDenied(e) -> "WIFI_ROUTE_DENIED" to true
        e is SecurityException -> "MEDIA_PERMISSION" to false
        e is IOException -> "WINDOWS_UNAVAILABLE" to true
        else -> "LOCAL_ERROR" to false
    }
}

internal fun ingestState(state: String, error: String) = when (state) {
    "queued" -> "已保存备份任务，等待后台启动"
    "connecting" -> "正在连接电脑、登记备份批次并核对接收端"
    "scanning" -> "正在盘点已授权的照片和视频"
    "running" -> "正在备份，可以锁屏"
    "paused" -> "已暂停，已确认的内容不会重传"
    "waiting" -> ingestError(error) + "，正在后台重试"
    "blocked" -> ingestError(error) + "。进度保留，可继续"
    "finished" -> "本轮已处理完，盘点 TXT 已保存到电脑"
    else -> "尚未开始"
}

internal fun ingestError(code: String) = when (code) {
    "OLD_RECEIVER" -> "Windows 相册需要更新，当前版本不支持断点续传"
    "INGEST_DISABLED" -> "请在 Windows 相册开启手机备份并选择主相册目录"
    "INDEX_BUILDING" -> "电脑正在盘点已有素材"
    "LIBRARY_UNAVAILABLE" -> "Windows 主相册或存储盘暂不可用"
    "INGEST_RESTARTING" -> "Windows 正在重启，已确认的断点保留"
    "AUTO_REVOKED" -> "自动续传授权已关闭或照片权限已变更"
    "AUTH_FAILED" -> "电脑没有接受当前配对，请检查 Windows 端授权"
    "PIN_ERROR" -> "Windows 证书没有通过核对，未发送照片"
    "PAIR_CHANGED" -> "当前配对不是本批次的目标电脑"
    "WIFI_REQUIRED" -> "未检测到可用的物理 Wi-Fi，请连上与电脑相同的 Wi-Fi"
    "PC_OFF_WIFI" -> "电脑地址不在当前 Wi-Fi 局域网，可回电脑相册重新连接"
    "WIFI_ROUTE_DENIED" -> "系统拒绝局域网直连，请检查当前 Wi-Fi 或 VPN 的局域网权限"
    "MEDIA_PERMISSION" -> "照片或视频授权失效"
    "ORIGINAL_PERMISSION" -> "需要允许读取照片原始元数据，才能原样复制"
    "PHONE_NO_SPACE" -> "手机存储空间不足，无法保存进度"
    "NO_SPACE" -> "Windows 剩余空间不足"
    "SYSTEM_WAIT" -> "安卓暂缓了后台任务，会在条件允许时继续"
    "SCHEDULE_FAILED" -> "安卓拒绝启动备份服务和后台任务，请在本页继续"
    "SERVICE_NOT_STARTED" -> "安卓未能启动前台备份服务，请在本页继续"
    "SERVICE_TIME_LIMIT" -> "安卓后台传输已达系统时限，回本页继续"
    "TEMP_BACKUP_LIMIT" -> "临时传输已到 10 分钟，已保存断点；长时备份未接管时可继续"
    "INDEX_FAILED" -> "电脑盘点失败，正在重试"
    "SCAN_FAILED" -> "安卓未返回相册清单"
    "PROTOCOL_MISMATCH" -> "手机与电脑的同步协议不一致"
    "UNSUPPORTED_FORMAT", "INVALID_MEDIA" -> "文件格式或名称不支持"
    "FILE_TOO_LARGE" -> "文件超过单个备份上限"
    "EMPTY_FILE" -> "文件内容为空"
    "READ_FAILED" -> "读取失败"
    "SOURCE_GONE" -> "文件已移动或不可读"
    "SOURCE_FOLDER_CHANGED" -> "视频文件夹已变化或不可确认，本批未上传"
    "SOURCE_CHANGED" -> "文件在同步期间发生变化，下次新建批次再试"
    "FILE_DIGEST_MISMATCH", "CHUNK_DIGEST_MISMATCH" -> "完整性校验失败"
    "OFFSET_MISMATCH" -> "正在重新核对断点"
    "LOCAL_ERROR" -> "手机无法继续读取或保存同步进度"
    else -> "暂时连不到 Windows 相册"
}
