package com.z2846852.mysoul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class AlbumIngestActivity : Activity() {
    private companion object { const val ACCESS = 4870; const val ORIGINAL = 4871; const val NOTICES = 4872; const val TRIAL = 4873 }
    private val worker = Executors.newSingleThreadExecutor()
    private val updater by lazy { albumUpdater(this) }
    private lateinit var appChrome: ThinkAlbumChrome
    private lateinit var backupList: ListView
    private val inventoryWorker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val store by lazy { IngestStore.open(this) }
    private val media by lazy { IngestMediaSource(this) }
    private val videoFolders by lazy { AlbumVideoFolders(this) }
    private var folderSheet = false
    private var showFoldersAfterGrant = false
    private var detailsExpanded = false
    private lateinit var shortCounts: TextView
    private lateinit var receiverButton: Button
    @Volatile private var visible = false
    @Volatile private var foreground = false
    private var uploadProbe: AlbumUploadProbe? = null
    private var busy = false
    private var loaded = false
    private var fullBatch: IngestBatch? = null
    private var trialBatch: IngestBatch? = null
    private var showingTrial = false
    private var requestedBatch: String? = null
    private val batch get() = if (showingTrial) trialBatch else fullBatch
    private var pendingTrial: List<Uri>? = null
    private var pendingAction: String? = null
    private var pendingPeer: String? = null
    private var permissionReady = false
    private var inventory: IngestMediaSource.Inventory? = null
    private var inventoryError = false
    private val inventoryRefresh = AlbumPhoneInventoryRefresh()
    private lateinit var phoneCount: TextView
    private lateinit var phoneInventoryRow: LinearLayout
    private lateinit var refreshPhoneCount: Button
    private lateinit var state: TextView
    private lateinit var receiverStatus: TextView
    private lateinit var preview: AlbumIngestPreview
    private lateinit var counts: TextView
    private lateinit var scope: TextView
    private lateinit var progress: ProgressBar
    private lateinit var primary: Button
    private lateinit var autoResume: Button
    private lateinit var permission: Button
    private lateinit var originals: Button
    private lateinit var notifications: Button
    private lateinit var failures: Button
    private lateinit var retry: Button
    private lateinit var replace: Button
    private lateinit var mode: Button
    private lateinit var queueTitle: TextView
    private lateinit var queueGallery: AlbumIngestQueueGallery
    private val refresh = Runnable { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showFoldersAfterGrant = savedInstanceState?.getBoolean("folders_after_grant") ?: false
        showingTrial = savedInstanceState?.getBoolean("showing_trial") ?: false
        pendingAction = savedInstanceState?.getString("pending_action")
        pendingPeer = savedInstanceState?.getString("pending_peer")
        permissionReady = savedInstanceState?.getBoolean("permission_ready") ?: false
        requestedBatch = if (savedInstanceState == null) intent.getStringExtra(INGEST_OPEN_BATCH) else null
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(SoulColors.bg) }
        val pad = (resources.displayMetrics.density * 16).toInt()
        val list = ListView(this).apply {
            setBackgroundColor(SoulColors.bg)
            divider = null
            setItemsCanFocus(true)
            setPadding(0, 0, 0, pad)
            clipToPadding = true
        }
        backupList = list
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SoulColors.bg)
        }
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val ui = AlbumDeskStyle(this)
        fun label(parent: LinearLayout, value: String, size: Float = 14f, bold: Boolean = false): TextView =
            ui.text(value, size, if (bold) SoulColors.text else SoulColors.muted, bold).also { parent.addView(it) }
        fun action(parent: LinearLayout, value: String, strong: Boolean = false, run: () -> Unit): Button =
            ui.button(value, strong, run).also { ui.add(parent, it) }
        val hero = ui.card(layout, "本次备份  /  手机 → Windows")
        state = label(hero, "", 21f, true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        shortCounts = label(hero, "")
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(SoulColors.green)
            hero.addView(this, LinearLayout.LayoutParams(-1, ui.dp(6)).apply { topMargin = ui.dp(6); bottomMargin = ui.dp(6) })
        }
        primary = action(hero, "开始备份", true) {
            if (IngestRuntime.pair(this) == null) ThinkTabChrome.open(this, ThinkLastTab.COMPUTER) else primary()
        }
        retry = action(hero, "重试可恢复的失败文件") { dispatch("retry") }
        failures = action(hero, "查看未同步文件") { showFailures() }
        val range = ui.card(layout, "备份范围")
        scope = label(range, "", 16f, true)
        if (Build.VERSION.SDK_INT >= 29) action(range, "选择视频文件夹") { openFolderRules() }
        label(range, "照片按系统授权备份。只传你勾选的视频文件夹；选择会记住，新文件夹默认不传。")
        permission = action(range, "授权或更改照片和视频范围") { requestMedia() }
        originals = action(range, "允许原样读取照片") { requestOriginal() }
        val tools = ui.card(layout, "设备与存储")
        receiverButton = action(tools, "电脑相册管理") { ThinkTabChrome.open(this, ThinkLastTab.COMPUTER) }
        action(tools, "本机存储盘点") { startActivity(Intent(this, StorageInventoryActivity::class.java)) }
        label(tools, "仅通过局域网复制。不会删除手机原件，也不会移动电脑文件。")
        val drawer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toggle = action(layout, "展开传输详情与设置") {}
        layout.addView(drawer)
        detailsExpanded = savedInstanceState?.getBoolean("backup_details") ?: false
        fun toggleDetails() {
            drawer.visibility = if (detailsExpanded) View.VISIBLE else View.GONE
            toggle.text = if (detailsExpanded) "收起传输详情与设置" else "展开传输详情与设置"
        }
        toggle.setOnClickListener { detailsExpanded = !detailsExpanded; toggleDetails() }
        toggleDetails()
        val diagnostic = ui.card(drawer, "传输详情")
        receiverStatus = label(diagnostic, "")
        preview = AlbumIngestPreview(this, main, ::currentProcessingText)
        diagnostic.addView(preview.view)
        counts = label(diagnostic, "")
        phoneInventoryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        phoneCount = ui.text("", 14f, SoulColors.muted).apply {
            phoneInventoryRow.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        refreshPhoneCount = ui.button("刷新数量") { refreshInventory() }
        phoneInventoryRow.addView(refreshPhoneCount)
        diagnostic.addView(phoneInventoryRow)
        mode = action(diagnostic, "看另一批进度") { showingTrial = !showingTrial; render() }
        autoResume = action(diagnostic, "自动续传：关") { chooseAutoResume() }
        notifications = action(diagnostic, "开启通知栏备份进度") { allowNotifications() }
        action(diagnostic, "性能诊断 · 最近 30 秒") { showPerformance() }
        action(diagnostic, "局域网测速与提速实验") { showExperiments() }
        replace = action(diagnostic, "放弃本机断点，重新盘点") { confirmReplace() }
        queueTitle = label(layout, "待传相册", 17f, true)
        list.addHeaderView(layout, null, false)
        queueGallery = AlbumIngestQueueGallery(this, list, store, main) {
            queueTitle.text = "待传相册 · 读取失败，正在重试"
        }
        appChrome = ThinkAlbumChrome(this, ThinkLastTab.BACKUP, "备份", updater, body)
        setContentView(appChrome.root)
        appChrome.root.requestApplyInsets()
        render()
    }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (::appChrome.isInitialized && ::backupList.isInitialized) appChrome.observe(event, backupList)
        return super.dispatchTouchEvent(event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::appChrome.isInitialized && appChrome.immersive) { appChrome.showBars(); return }
        super.onBackPressed()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("folders_after_grant", showFoldersAfterGrant)
        outState.putBoolean("backup_details", detailsExpanded)
        outState.putBoolean("showing_trial", showingTrial)
        outState.putString("pending_action", pendingAction)
        outState.putString("pending_peer", pendingPeer)
        outState.putBoolean("permission_ready", permissionReady)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedBatch = intent.getStringExtra(INGEST_OPEN_BATCH)
        load()
    }

    override fun onStart() { super.onStart(); visible = true; refreshInventory(renewAfterActive = true); load() }
    override fun onPostResume() {
        super.onPostResume()
        foreground = true
        ThinkLastTab.save(this, ThinkLastTab.BACKUP)
        if (::appChrome.isInitialized) appChrome.showBars()
        preview.start()
        queueGallery.start()
        render()
        continueAfterPermission()
        resumeFolderSelection()
        maybeResume()
    }
    override fun onPause() { foreground = false; preview.stop(); queueGallery.stop(); super.onPause() }
    override fun onStop() { visible = false; uploadProbe?.cancel(); main.removeCallbacks(refresh); super.onStop() }
    override fun onDestroy() { preview.close(); queueGallery.close(); worker.shutdown(); inventoryWorker.shutdownNow(); super.onDestroy() }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == ACCESS) {
            refreshInventory(renewAfterActive = true)
            if (!media.scope().available) showFoldersAfterGrant = false
            else resumeFolderSelection()
        }
        if (requestCode in setOf(ACCESS, ORIGINAL) && pendingAction != null) {
            val allowed = if (requestCode == ACCESS) media.scope().available else media.originals()
            if (allowed) { permissionReady = true; continueAfterPermission() }
            else {
                clearPending()
                Toast.makeText(this, "未授权，备份没有开始。授权后可继续。", Toast.LENGTH_LONG).show()
            }
        }
        render()
    }

    private fun clearPending() {
        pendingAction = null; pendingPeer = null; permissionReady = false
    }

    private fun continueAfterPermission() {
        val action = pendingAction ?: return
        if (!permissionReady || !visible || !loaded || busy || isDestroyed) return
        val peer = pendingPeer
        clearPending()
        if (IngestRuntime.pair(this)?.id != peer || showingTrial) {
            Toast.makeText(this, "目标或备份范围已变，请重新点击备份。", Toast.LENGTH_LONG).show()
            return
        }
        dispatch(action)
    }

    private fun refreshInventory(renewAfterActive: Boolean = false) {
        if (isDestroyed || !inventoryRefresh.begin(renewAfterActive)) return
        inventory = null
        inventoryError = false
        if (!media.scope().available) { inventoryRefresh.complete(); render(); return }
        render()
        inventoryWorker.execute {
            val result = runCatching { media.count() }
            main.post {
                if (isDestroyed) return@post
                // A new lifecycle/permission callback may invalidate the old read. Never enqueue
                // parallel counts or publish an obsolete result over a requested fresh snapshot.
                if (inventoryRefresh.complete() && visible) { refreshInventory(); return@post }
                if (!visible) return@post
                inventory = result.getOrNull()
                inventoryError = result.isFailure
                render()
            }
        }
    }

    private fun currentProcessingText(): AlbumProcessingText? {
        if (!visible || !foreground || busy || isDestroyed) return null
        val current = batch?.takeIf { it.live && it.peer == IngestRuntime.pair(this)?.id &&
            IngestRuntime.executing(it.id) } ?: return null
        val item = IngestRuntime.currentPreview(current.id)
        val authorized = if (item == null) false else if (item.trial) {
            checkUriPermission(Uri.parse(item.uri), android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        } else {
            // Partial-selection access cannot be inferred for a stored URI without querying
            // the provider. Use a generic processing caption instead of a filename.
            val grant = media.scope()
            if (item.image) grant.images else grant.videos
        }
        return AlbumProcessingText.from(item, true, authorized)
    }

    private fun render() {
        preview.refresh()
        val b = batch
        val running = b?.live == true && IngestRuntime.scheduled(this, b.id)
        val executing = b?.let { IngestRuntime.executing(it.id) } == true
        val anyScheduled = IngestRuntime.scheduled(this)
        val anotherRunning = anyScheduled && !running
        val live = b?.let { IngestRuntime.currentNotice(it.id) }
        val paired = IngestRuntime.pair(this)
        receiverButton.text = if (paired == null) "连接电脑与配对" else "管理已配对的电脑"
        val current = b?.takeIf { it.peer == paired?.id }
        val optedIn = AlbumIngestAutoResume.enabled(this, paired)
        autoResume.text = if (optedIn) "自动续传：开" else "自动续传：关"
        autoResume.visibility = if (!showingTrial && Build.VERSION.SDK_INT >= 34) View.VISIBLE else View.GONE
        autoResume.isEnabled = !busy && paired != null
        receiverStatus.visibility = if (current == null) View.GONE else View.VISIBLE
        if (current != null) {
            val sample = IngestRuntime.receiverSample(current.id)
                ?: AlbumReceiverSample(phase = "等待安卓启动")
            receiverStatus.text = sample.text(android.os.SystemClock.elapsedRealtime(), running,
                current.state == "paused", current.sent, current.duplicate)
        }
        val grant = media.scope()
        val queueBatch = b?.takeIf { it.peer == paired?.id && it.scanned &&
            (showingTrial || grant.available) }
        val remaining = queueBatch?.let { AlbumIngestQueueWindow.pending(it.total, it.sent, it.duplicate, it.failed) } ?: 0
        queueTitle.text = when {
            queueBatch != null && remaining > 0 -> "待传相册 · $remaining 项"
            queueBatch != null -> "待传相册 · 无待处理项"
            b?.scanned == false -> "待传相册 · 盘点完成后显示"
            else -> "待传相册 · 开始备份后显示"
        }
        queueGallery.show(queueBatch?.id, remaining, showingTrial, grant)
        notifications.visibility = if (IngestRuntime.noticeVisible(this)) View.GONE else View.VISIBLE
        scope.text = if (showingTrial) "当前：试传 · 只复制手动选的照片，盘点 TXT 标为“手动试传”"
            else {
                val selected = videoFolders.read().size
                if (!grant.available) "当前：${grant.label}"
                else if (selected == 0) "当前：仅备份已授权照片 · 视频未选择"
                else "当前：照片照旧 · 视频已选 $selected 个文件夹"
            }
        phoneInventoryRow.visibility = if (showingTrial) View.GONE else View.VISIBLE
        refreshPhoneCount.isEnabled = grant.available && !inventoryRefresh.active
        refreshPhoneCount.text = if (inventoryRefresh.active) "刷新中…" else "刷新数量"
        phoneCount.text = when {
            !grant.available -> "手机照片和视频：未授权，无法统计"
            inventoryRefresh.active -> "正在统计手机照片和视频…"
            inventoryError -> "手机相册统计失败，可点刷新数量重试"
            inventory?.scope == grant.code -> inventory?.let { "手机授权范围：${it.photos} 张照片 · ${it.videos} 段视频（含未选目录）" }.orEmpty()
            else -> "手机照片和视频：等待统计"
        }
        permission.visibility = if (showingTrial || grant.code == 3) View.GONE else View.VISIBLE
        originals.visibility = if (!showingTrial && !media.originals() && (grant.images || grant.selected)) View.VISIBLE else View.GONE
        mode.text = if (showingTrial) "查看全量备份进度" else "查看试传进度"
        mode.visibility = if (showingTrial || trialBatch != null) View.VISIBLE else View.GONE
        mode.isEnabled = !busy && pendingAction == null
        state.text = when {
            busy -> "正在保存操作…"
            !loaded -> "正在读取备份进度…"
            paired == null -> "还没有连接电脑"
            anotherRunning -> if (showingTrial) "全量备份正在运行" else "试传正在运行"
            b?.live == true && !running -> live?.takeIf { it.state == "blocked" }?.let { ingestState(it.state, it.reason) }
                ?: "后台任务未运行，点继续可从断点恢复"
            b == null -> "尚未开始"
            running && !executing -> IngestRuntime.queueMessage(this, b.id, foreground)
            else -> if (running) {
                val detail = live?.let { ingestState(it.state, it.reason) } ?: ingestState(b.state, b.reason)
                when (IngestRuntime.lane(b.id)) {
                    AlbumRunnerLane.UIDT -> detail + " · Android 长时备份"
                    AlbumRunnerLane.TEMPORARY -> detail + " · 临时传输，最多 10 分钟"
                    else -> detail
                }
            }
                else ingestState(b.state, b.reason)
        }
        primary.text = when {
            paired == null -> "配对电脑"
            running -> if (showingTrial) "暂停试传" else "暂停备份"
            showingTrial -> "继续试传"
            b == null || b.state == "finished" -> "开始新一轮备份"
            else -> "继续备份"
        }
        val peerChanged = b != null && paired != null && b.peer != paired.id
        if (peerChanged && !busy) state.text = "此批次属于另一台电脑，不会继续向当前电脑传送"
        primary.isEnabled = loaded && !busy && pendingAction == null && !anotherRunning &&
            (running || paired == null || !peerChanged || b?.state == "finished")
        primary.visibility = if (showingTrial && AlbumTrial.mayStart(b?.state)) View.GONE else View.VISIBLE
        retry.visibility = if (b?.state == "finished" && b.failed > 0 && !peerChanged) View.VISIBLE else View.GONE
        retry.isEnabled = !busy && !anyScheduled
        failures.visibility = if (b != null && b.failed > 0) View.VISIBLE else View.GONE
        failures.isEnabled = !busy
        replace.text = if (showingTrial) "仅放弃本次试传" else "放弃全量断点，重新盘点"
        replace.visibility = if (b != null && !anyScheduled && b.state != "finished" && paired != null) View.VISIBLE else View.GONE
        replace.isEnabled = !busy
        progress.visibility = if (b?.scanned == true || running) View.VISIBLE else View.GONE
        progress.isIndeterminate = b?.scanned != true
        if (b?.scanned == true) {
            progress.max = b.total.coerceAtLeast(1); progress.progress = b.sent + b.duplicate + b.failed
        }
        shortCounts.text = when {
            paired == null -> "手机和电脑连同一 Wi-Fi，在电脑打开相册接收端。"
            peerChanged -> "当前电脑与该批次不同。原批次的记录仍保留。"
            b?.scanned == true -> "已备份 ${b.sent}  ·  已有 ${b.duplicate}  ·  剩余 ${(b.total-b.sent-b.duplicate-b.failed).coerceAtLeast(0)}" +
                (if (b.failed > 0) "  ·  失败 ${b.failed}" else "")
            b == null -> "先选视频文件夹，再开始备份。只备份照片也可以。"
            else -> "正在准备本批次，已有断点会保留。"
        }
        counts.text = if (b?.scanned != true) {
            if (live != null && live.state == "scanning")
                "正在盘点：已发现 ${live.photos.found} 张照片 · ${live.videos.found} 段视频（总数待扫描完成）"
            else ""
        } else buildString {
            append("本批范围：").append(if (b.folderFiltered) "照片照旧 / 视频按所选文件夹 · " else "")
                .append(IngestMediaSource.Scope.label(b.scope))
            append("\n本轮照片 ").append(b.photos.synced).append("/").append(b.photos.found)
                .append(" · 视频 ").append(b.videos.synced).append("/").append(b.videos.found)
            append("\n共 ").append(b.total).append(" 项 · 新备份 ").append(b.sent).append(" · 已有相同内容 ")
                .append(b.duplicate).append(" · 失败 ").append(b.failed)
                .append(" · 待处理 ").append((b.total - b.sent - b.duplicate - b.failed).coerceAtLeast(0))
            if (b.heldVideos > 0) append("\n未选文件夹：跳过 ").append(b.heldVideos).append(" 段视频")
            if (running && live != null && live.state == "running" && live.bytesPerSecond > 0)
                append("\n实际传输速度：").append("%.2f MiB/s".format(live.bytesPerSecond / (1024.0 * 1024)))
            append("\n本轮已计算指纹：").append(b.fingerprinted).append("/").append(b.total).append(" 项")
            if (b.preparedPending > 0 && b.state != "finished") {
                val mb = 1024.0 * 1024
                append("\n待处理中指纹已就绪：").append(b.preparedPending).append(" 项 · ")
                    .append("%.1f MiB".format(b.size / mb))
                append("\n上述待处理文件已确认分块：").append("%.1f MiB".format(b.offset / mb))
            }
            if (b.state == "finished" && b.report.isNotEmpty()) append("\n电脑盘点文件：").append(b.report)
        }
    }
    private fun load() {
        if (!visible || busy) return
        worker.execute {
            val next = runCatching { store.snapshot(false) to store.snapshot(true) }
            main.post {
                if (!visible || isDestroyed) return@post
                next.onSuccess {
                    loaded = true
                    fullBatch = it.first; trialBatch = it.second
                    requestedBatch?.let { id ->
                        if (id == trialBatch?.id) showingTrial = true
                        else if (id == fullBatch?.id) showingTrial = false
                    }
                    requestedBatch = null
                    if (showingTrial && trialBatch == null) showingTrial = false
                    render()
                    pendingTrial?.let { rows -> pendingTrial = null; dispatch("trial", rows) }
                    continueAfterPermission()
                    maybeResume()
                }.onFailure {
                    loaded = false; render(); state.text = "无法读取手机的本地备份进度"
                }
                main.removeCallbacks(refresh)
                main.postDelayed(refresh, 1500)
            }
        }
    }
    private fun requestMedia() {
        val list = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        requestPermissions(list, ACCESS)
    }
    private fun requestOriginal() {
        if (Build.VERSION.SDK_INT < 29 || media.originals()) return
        AlertDialog.Builder(this).setTitle("原样备份照片")
            .setMessage("安卓把读取照片原始字节和位置元数据放在同一权限里。允许后才能与电脑文件做精确去重；不会提取或上传位置信息到云端。")
            .setNegativeButton("稍后") { _, _ -> clearPending(); render() }
            .setPositiveButton("继续") { _, _ -> requestPermissions(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION), ORIGINAL) }
            .setOnCancelListener { clearPending(); render() }
            .show()
    }
    private fun allowNotifications() {
        val tips = getSharedPreferences("album_notice_ui", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!tips.getBoolean("asked", false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            tips.edit().putBoolean("asked", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTICES)
            return
        }
        val channel = IngestRuntime.channelCreated(this)
        val intent = Intent(if (channel) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        if (channel) intent.putExtra(Settings.EXTRA_CHANNEL_ID, INGEST_NOTICE_CHANNEL)
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "可在系统设置中允许 My Todo 的相册备份通知。", Toast.LENGTH_LONG).show()
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != TRIAL || resultCode != RESULT_OK || data == null || busy) return
        val clip = data.clipData
        val size = clip?.itemCount ?: if (data.data != null) 1 else 0
        if (size !in 1..AlbumTrial.MAX_PHOTOS) {
            Toast.makeText(this, "试传只选 1–5 张照片，没有上传。", Toast.LENGTH_LONG).show()
            return
        }
        val rows = if (clip == null) listOfNotNull(data.data) else
            List(size) { clip.getItemAt(it).uri }.filterNotNull()
        if (rows.size != size || !AlbumTrial.acceptsSelection(rows)) return
        if (loaded) dispatch("trial", rows)
        else { pendingTrial = rows; load() }
    }
    private fun primary() {
        val b = batch
        if (b?.live == true && IngestRuntime.scheduled(this, b.id)) dispatch("pause")
        else if (showingTrial && AlbumTrial.mayStart(b?.state)) return
        else if (b == null || b.state == "finished") dispatch("new")
        else dispatch("resume")
    }
    private fun maybeResume() {
        IngestRuntime.resumeOptedIn(this) {
            visible && foreground && loaded && !busy && !showingTrial &&
                pendingAction == null && pendingTrial == null && !folderSheet && !isDestroyed
        }
    }

    private fun chooseAutoResume() {
        val pair = IngestRuntime.pair(this) ?: return
        if (AlbumIngestAutoResume.enabled(this, pair)) {
            if (AlbumIngestAutoResume.set(this, pair, false)) {
                IngestRuntime.cancelAutomatic(this)
                render()
            } else Toast.makeText(this, "未能保存设置，请检查手机存储。", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("自动续传未完成的备份")
            .setMessage("从已配对电脑的断点继续。仅全量授权、同一 Wi-Fi，不用移动数据；不会自动新建备份。Android 可能让原任务继续，未续上时打开 My Todo 会尝试恢复。手动暂停或系统明确停止后，需要点继续。")
            .setNegativeButton("取消", null).setPositiveButton("允许自动续传") { _, _ ->
                val current = IngestRuntime.pair(this)
                if (current?.id == pair.id && current.pin == pair.pin && current.token == pair.token &&
                    AlbumIngestAutoResume.set(this, pair, true)) {
                    render()
                    maybeResume()
                } else Toast.makeText(this, "设置未保存，请检查配对或手机存储。", Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun confirmReplace() {
        val isTrial = showingTrial
        val action = if (isTrial) "仅放弃本次试传" else "重新盘点"
        AlertDialog.Builder(this).setTitle("$action？")
            .setMessage(if (isTrial) "只丢弃本次试传断点，不影响全量备份和任何原件。"
                else "只放弃全量这一批的继续位置。电脑已确认的文件和手机原件都会保留。")
            .setNegativeButton("取消", null)
            .setPositiveButton(action) { _, _ -> dispatch(if (isTrial) "discard_trial" else "new") }.show()
    }
    private fun samePair(a: AlbumPair?, b: AlbumPair?): Boolean =
        a != null && b != null && a.id == b.id && a.pin == b.pin && a.token == b.token

    private fun dispatch(action: String, trialPhotos: List<Uri> = emptyList(), folders: Set<String>? = null,
                         reviewedScope: Int? = null, reviewedBatch: String? = null, reviewedPair: AlbumPair? = null) {
        if (busy || !loaded || (action == "new" && !foreground)) return
        val existing = if (action == "trial" || action == "discard_trial") trialBatch else batch
        val pair = IngestRuntime.pair(this) ?: return
        val grant = media.scope()
        val trialScope = action == "trial" || (action != "new" && existing?.scope == AlbumTrial.SCOPE)
        if (action == "new" && folders != null && (grant.code != reviewedScope || !samePair(pair, reviewedPair) ||
                existing?.id != reviewedBatch || showingTrial)) {
            Toast.makeText(this, "授权、配对或批次已变化，请重新确认文件夹。", Toast.LENGTH_LONG).show()
            return
        }
        if (action == "trial" && !AlbumTrial.mayStart(existing?.state)) {
            Toast.makeText(this, "先完成上一批；试传不会覆盖它的断点。", Toast.LENGTH_LONG).show()
            return
        }
        if (action != "pause" && (IngestRuntime.scheduled(this) || IngestRuntime.benchmarkRunning())) return
        if (action !in setOf("pause","discard_trial") && !trialScope) {
            if (!grant.available || ((grant.images || grant.selected) && !media.originals())) {
                pendingAction = action; pendingPeer = pair.id; permissionReady = false
                if (!grant.available) requestMedia() else requestOriginal()
                render()
                return
            }
        }
        if (action == "new" && folders == null) {
            dispatch("new", folders = videoFolders.read(), reviewedScope = grant.code,
                reviewedBatch = existing?.id, reviewedPair = pair)
            return
        }
        busy = true; render()
        worker.execute {
            val saved = runCatching {
                when (action) {
                    "new" -> {
                        check(!IngestRuntime.scheduled(this))
                        check(folders != null)
                        store.new(pair.id, grant.code.toString(), existing?.id, folders) { emit ->
                            fun stillAllowed() {
                                if (!visible || !foreground || !samePair(IngestRuntime.pair(this), pair) ||
                                    IngestRuntime.scheduled(this) || IngestRuntime.benchmarkRunning())
                                    throw IngestSource("PAIR_CHANGED")
                            }
                            var checked = 0
                            stillAllowed()
                            media.scanForBackup({ if (++checked % 128 == 0) stillAllowed() }, Build.VERSION.SDK_INT >= 29, emit)
                                .also { stillAllowed() }
                        }
                    }
                    "trial" -> {
                        check(!IngestRuntime.scheduled(this))
                        IngestTrialAccess(applicationContext).prepare(trialPhotos) { rows ->
                            store.newTrial(pair.id, existing?.id, rows)
                        }
                    }
                    "discard_trial" -> checkNotNull(existing).id.also {
                        check(!IngestRuntime.scheduled(this))
                        store.discardTrial(it)
                        IngestTrialAccess(applicationContext).clear()
                    }
                    "pause" -> checkNotNull(existing).id.also {
                        // Persist the user's intent before canceling the OS job. A relaunched
                        // job must see the paused checkpoint, even if the process died here.
                        store.state(it, "paused")
                        if (!trialScope) AlbumIngestAutoResume.suppress(this, it)
                        IngestRuntime.stop(this)
                    }
                    "retry" -> checkNotNull(existing).id.also { store.retry(it) }
                    else -> checkNotNull(existing).id.also { store.state(it, "queued") }
                }
            }
            if (saved.isSuccess && !trialScope && action in setOf("new", "retry", "resume"))
                AlbumIngestAutoResume.userContinued(this)
            val snapshot = saved.getOrNull()?.let { id -> runCatching { store.snapshot(id) }.getOrNull() }
            main.post {
                busy = false
                saved.onSuccess { id ->
                    if (action == "discard_trial") {
                        trialBatch = null
                        IngestRuntime.stop(this)
                    } else if (action == "pause") {
                        if (trialScope) trialBatch = snapshot else fullBatch = snapshot
                        val info = snapshot?.let(IngestNotice::batch) ?: IngestNotice(state = "paused")
                        IngestRuntime.notice(applicationContext, id, info)
                    } else {
                        if (action == "trial") { showingTrial = true; trialBatch = snapshot }
                        else if (trialScope) trialBatch = snapshot else fullBatch = snapshot
                        val info = snapshot?.let(IngestNotice::batch) ?: IngestNotice()
                        IngestRuntime.notice(applicationContext, id, info)
                        // The command is durable before start; if Android rejects the request, retain the exact checkpoint.
                        if (!foreground || !IngestRuntime.start(this, id, trialScope)) {
                            IngestRuntime.notice(applicationContext, id, info.copy(state = "blocked", reason = "SCHEDULE_FAILED"))
                            Thread { runCatching { store.state(id, "blocked", "SCHEDULE_FAILED") } }.start()
                        }
                    }
                }.onFailure { error ->
                    if (visible) Toast.makeText(this, when {
                        action == "trial" -> "试传未启动。请选择可读的本机照片，且先完成上一批。"
                        error is IngestSource && error.code == "NO_SELECTED_FOLDERS" -> "没有可备份的照片或已选视频，未替换原批次。"
                        action == "new" -> "没有创建新批次；原断点保留，请重新确认文件夹。"
                        else -> "未保存操作，请检查手机存储空间。"
                    }, Toast.LENGTH_LONG).show()
                }
                if (!isDestroyed) { render(); load() }
            }
        }
    }
    private fun folderHint(row: AlbumFolderSize): String = buildString {
        append(AlbumFolderKey.label(row.key)).append(" · ").append(row.videos).append(" 段视频 · ")
        append(android.text.format.Formatter.formatFileSize(this@AlbumIngestActivity, row.bytes))
        if (row.unknown != 0) append(" + ").append(row.unknown).append(" 项大小未知")
    }

    private fun readFolderInventory(done: (AlbumFolderInventory) -> Unit) {
        if (busy || folderSheet || !foreground) return
        if (!media.scope().available) { requestMedia(); return }
        busy = true; render()
        worker.execute {
            val value = runCatching { media.folderInventory {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
            } }
            main.post {
                busy = false
                if (isDestroyed || !visible || !foreground) return@post
                render()
                value.onSuccess(done).onFailure {
                    Toast.makeText(this, "未能读取视频文件夹清单，当前批次不受影响。", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun resumeFolderSelection() {
        if (!showFoldersAfterGrant || !foreground || busy) return
        showFoldersAfterGrant = false
        val access = media.scope()
        if (access.videos || access.selected) readFolderInventory(::showVideoFolders)
        else Toast.makeText(this, "尚未授权任何视频，可以仅备份照片。", Toast.LENGTH_SHORT).show()
    }

    private fun openFolderRules() {
        if (IngestRuntime.scheduled(this)) {
            Toast.makeText(this, "先暂停备份，再调整视频文件夹。", Toast.LENGTH_SHORT).show()
            return
        }
        val access = media.scope()
        if (!access.videos && !access.selected) {
            showFoldersAfterGrant = true
            requestMedia()
            return
        }
        readFolderInventory(::showVideoFolders)
    }

    private fun showVideoFolders(inventory: AlbumFolderInventory) {
        if (Build.VERSION.SDK_INT < 29 || !foreground || isDestroyed || folderSheet || inventory.scope != media.scope().code) return
        if (inventory.folders.isEmpty()) {
            Toast.makeText(this, "当前授权范围没有可选视频。可在系统设置中增加视频，照片备份不受影响。", Toast.LENGTH_SHORT).show()
            return
        }
        val visibleKeys = inventory.folders.mapTo(hashSetOf()) { it.key }
        val old = videoFolders.read()
        val chosen = old.toMutableSet()
        val thumbnails = android.util.LruCache<String, android.graphics.Bitmap>(40)
        val waiting = hashSetOf<String>()
        val preview = Executors.newSingleThreadExecutor()
        val density = resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val ui = AlbumDeskStyle(this)
        val sheet = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), 0) }
        val summary = ui.text("", 14f, SoulColors.muted)
        val query = android.widget.EditText(this).apply { hint = "搜索文件夹"; contentDescription = "按文件夹名称或路径查找"; setSingleLine(true) }
        val sort = ui.button("排序：已选优先") {}
        var largest = false
        var listing = AlbumFolderBrowser.visible(inventory.folders, "", old, largest)
        val items = ListView(this)
        var open = true
        val unavailable = hashSetOf<String>()
        fun updateSummary() {
            val n = visibleKeys.count { it in chosen }
            val rest = (chosen.size - n).coerceAtLeast(0)
            summary.text = "已选 $n / ${visibleKeys.size} 个可见文件夹" +
                (if (rest == 0) "" else " · 另保留 $rest 个暂不可见的选择") +
                (if (inventory.unknown == 0) "" else " · ${inventory.unknown} 段视频无法归类，不上传") +
                "。保存后一直有效，新目录默认不选。" + (if (listing.isEmpty()) " 没有匹配结果。" else "")
        }
        val adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = listing.size
            override fun getItem(position: Int) = listing[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, recycled: View?, parent: android.view.ViewGroup): View {
                val row = getItem(position)
                val cell = (recycled as? LinearLayout) ?: LinearLayout(this@AlbumIngestActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    addView(android.widget.ImageView(context).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(76), dp(54)))
                    addView(android.widget.CheckBox(context).apply { setPadding(dp(8), 0, 0, 0) },
                        LinearLayout.LayoutParams(0, -2, 1f))
                }
                val image = cell.getChildAt(0) as android.widget.ImageView
                val check = cell.getChildAt(1) as android.widget.CheckBox
                image.tag = row.key
                val bitmap = thumbnails.get(row.key)
                image.setImageBitmap(bitmap)
                image.setBackgroundColor(0x22338888)
                if (bitmap == null) row.previewUri?.let { uri ->
                    if (row.key !in unavailable && waiting.add(row.key)) preview.execute {
                        val value = runCatching { contentResolver.loadThumbnail(Uri.parse(uri),
                            android.util.Size(dp(96), dp(68)), null) }.getOrNull()
                        main.post {
                            waiting.remove(row.key)
                            if (!open) return@post
                            if (value != null) thumbnails.put(row.key, value) else unavailable.add(row.key)
                            if (value != null && folderSheet && image.tag == row.key) image.setImageBitmap(value)
                        }
                    }
                }
                check.setOnCheckedChangeListener(null)
                check.text = folderHint(row)
                check.isChecked = row.key in chosen
                check.setOnCheckedChangeListener { _, on ->
                    if (on) chosen.add(row.key) else chosen.remove(row.key)
                    updateSummary()
                }
                cell.setOnClickListener { check.toggle() }
                return cell
            }
        }
        items.adapter = adapter
        fun filterFolders() {
            listing = AlbumFolderBrowser.visible(inventory.folders, query.text.toString(), chosen, largest)
            adapter.notifyDataSetChanged()
            updateSummary()
        }
        sort.setOnClickListener { largest = !largest; sort.text = if (largest) "排序：大小优先" else "排序：已选优先"; filterFolders() }
        query.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filterFolders()
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        sheet.isFocusableInTouchMode = true
        sheet.addView(summary)
        val search = LinearLayout(this)
        search.addView(query, LinearLayout.LayoutParams(0, -2, 1f)); search.addView(sort)
        sheet.addView(search); sheet.addView(items, LinearLayout.LayoutParams(-1, 0, 1f))
        updateSummary()
        folderSheet = true
        val dialog = AlertDialog.Builder(this).setTitle("选择要备份的视频文件夹")
            .setView(sheet).setNegativeButton("取消", null).setPositiveButton("保存选择", null).create()
        dialog.setOnDismissListener { open = false; folderSheet = false; preview.shutdownNow(); thumbnails.evictAll() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        dialog.window?.setLayout(-1, (resources.displayMetrics.heightPixels * 0.80f).toInt())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (inventory.scope != media.scope().code || IngestRuntime.scheduled(this)) {
                Toast.makeText(this, "备份状态已变化，请暂停后重选。", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                return@setOnClickListener
            }
            val selection = AlbumVideoSelection.saveVisible(old, visibleKeys, chosen)
            val id = fullBatch?.takeIf { it.state != "finished" && it.peer == IngestRuntime.pair(this)?.id }?.id
            dialog.dismiss()
            busy = true
            render()
            worker.execute {
                val saved = runCatching {
                    check(videoFolders.save(selection)) { "selection_not_saved" }
                    if (id != null && !IngestRuntime.scheduled(this))
                        store.applyVideoSelection(id, selection, media::currentVideoFolder) {}
                }
                main.post {
                    busy = false
                    if (!isDestroyed) {
                        Toast.makeText(this, if (saved.isSuccess)
                            "已保存 ${selection.size} 个视频文件夹，照片照旧。"
                            else if (saved.exceptionOrNull()?.message == "selection_not_saved") "选择没有保存；原来的范围仍然有效。"
                            else "选择已保存；继续备份时会重新应用到待传队列。", Toast.LENGTH_SHORT).show()
                        render()
                        load()
                    }
                }
            }
        }
    }
    private fun showExperiments() {
        if (IngestRuntime.scheduled(this) || IngestRuntime.benchmarkRunning() || busy) {
            Toast.makeText(this, "先暂停备份或等待测速结束。不会同时运行。", Toast.LENGTH_LONG).show()
            return
        }
        val saved = AlbumExperimentSettings.read(this)
        val pad = (resources.displayMetrics.density * 16).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(message: String) = TextView(this).apply { text = message; content.addView(this) }
        text("试验设置只对下次继续/开始的全量备份生效。电脑未支持时保留原方式，试传不变。")
        val keep = android.widget.CheckBox(this).apply {
            text = "尝试复用 HTTPS 连接"; isChecked = saved.keepAlive; content.addView(this)
        }
        text("分块大小（断点仍按电脑已确认的字节）")
        val sizes = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@AlbumIngestActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("普通（最多 2 MiB）", "1 MiB 对照", "4 MiB 对照"))
            setSelection(AlbumIngestExperiments.CHUNK_CHOICES.indexOf(saved.chunkBytes).coerceAtLeast(0))
            content.addView(this)
        }
        val micro = android.widget.CheckBox(this).apply {
            text = "上传 ≤1 MiB 的照片时试用微批"; isChecked = saved.microBatch; content.addView(this)
        }
        text("测速只向已配对电脑发送随机数据，最长 30 秒，不读照片、不写电脑。测速可以比较开关连接复用，临时选择不会自动保存。")
        fun selected() = AlbumIngestExperiments(keep.isChecked,
            AlbumIngestExperiments.CHUNK_CHOICES.getOrElse(sizes.selectedItemPosition) { 0 }, micro.isChecked)
        AlertDialog.Builder(this).setTitle("局域网与备份实验")
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setNegativeButton("取消", null)
            .setPositiveButton("保存实验配置") { _, _ ->
                if (!IngestRuntime.scheduled(this) && !IngestRuntime.benchmarkRunning())
                    AlbumExperimentSettings.save(this, selected())
                else Toast.makeText(this, "备份已开始，设置未改动。", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("运行 30 秒测速") { _, _ -> benchmark(selected()) }
            .show()
    }

    private fun benchmark(options: AlbumIngestExperiments) {
        if (!foreground || busy || isDestroyed) return
        val lease = IngestRuntime.beginBenchmark(this) ?: return
        val probe = AlbumUploadProbe(applicationContext, options)
        uploadProbe = probe
        val pad = (resources.displayMetrics.density * 16).toInt()
        val output = TextView(this).apply {
            text = "正在核对已配对电脑与 Wi‑Fi…"
            setPadding(pad, pad, pad, pad)
            setTextIsSelectable(true)
        }
        val dialog = AlertDialog.Builder(this).setTitle("局域网上传测速")
            .setView(output).setNegativeButton("停止", null).setPositiveButton("复制", null).create()
        dialog.setOnDismissListener { probe.cancel() }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("局域网上传测速", output.text))
                Toast.makeText(this, "测量结果已复制", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
        Thread({
            try {
                val result = probe.run { row ->
                    main.post { if (dialog.isShowing && !isDestroyed) output.text = "正在测速…\n" + row.text() }
                }
                main.post {
                    if (dialog.isShowing && !isDestroyed) {
                        output.text = result.text()
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text = "关闭"
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    }
                }
            } finally {
                IngestRuntime.endBenchmark(lease)
                main.post {
                    if (uploadProbe === probe) uploadProbe = null
                    if (!isDestroyed) render()
                }
            }
        }, "album-lan-upload-probe").start()
    }

    private fun showPerformance() {
        val selected = batch?.id
        val output = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
            setTextColor(SoulColors.text)
            val pad = (resources.displayMetrics.density * 16).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val scroller = android.widget.ScrollView(this).apply {
            setBackgroundColor(SoulColors.bg)
            addView(output)
        }
        val dialog = AlertDialog.Builder(this).setTitle("备份性能诊断")
            .setView(scroller).setPositiveButton("关闭", null).setNeutralButton("复制", null).create()
        val tick = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || isDestroyed) return
                val measured = selected?.let(IngestRuntime::performance)
                val text = measured?.text() ?: "尚无本次运行样本。开始或继续备份后自动采集。旧版 Window 只显示手机阶段。"
                if (output.text.toString() != text) output.text = text
                main.postDelayed(this, 1_000L)
            }
        }
        dialog.setOnDismissListener { main.removeCallbacks(tick) }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("备份性能诊断", output.text))
                Toast.makeText(this, "性能诊断已复制", Toast.LENGTH_SHORT).show()
            }
            tick.run()
        }
        dialog.show()
    }

    private fun showFailures() {
        val b = batch ?: return
        worker.execute {
            val rows = runCatching { store.failures(b.id).take(50) }.getOrDefault(emptyList())
            main.post {
                if (!visible || isDestroyed) return@post
                val text = rows.joinToString("\n\n") { it.source + "\n" + ingestError(it.reason) } +
                    if (b.failed > rows.size) "\n\n仅显示前 50 条。完成后可在 Windows 查看盘点 TXT。" else ""
                AlertDialog.Builder(this).setTitle("未同步文件 · " + b.failed).setMessage(text)
                    .setPositiveButton("关闭", null).show()
            }
        }
    }
}
