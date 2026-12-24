package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanOptions
import android.text.InputType
import android.text.TextUtils
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Toast
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Scoped Window album and backup management with independently granted classification review. */
class ComputerAlbumActivity : Activity() {
    private val updater by lazy { albumUpdater(this) }
    private lateinit var appChrome: ThinkAlbumChrome
    private companion object { const val SCAN_ADDRESS = 4310 }
    private var scanning = false
    private val preferences by lazy { getSharedPreferences("computer_album_v1", MODE_PRIVATE) }
    private val control = Executors.newFixedThreadPool(2)
    private val images = ThreadPoolExecutor(3, 3, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(80), ThreadPoolExecutor.DiscardOldestPolicy())
    private val cache = object : LruCache<String, Bitmap>(18 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private lateinit var foldersBar: android.widget.HorizontalScrollView
    private lateinit var browseActions: LinearLayout
    private lateinit var connectTools: LinearLayout
    private lateinit var searchButton: Button
    private lateinit var reviewButton: Button
    private lateinit var filterButton: Button
    private lateinit var activeFilters: LinearLayout
    private var filters = AlbumFilters.NONE
    private var filterMenu: AlbumFilterDialog? = null
    private var facetTask: Future<*>? = null
    private var preview: AlbumPhotoViewer? = null
    private var totalPhotos = 0
    // Revision changes on a new query, epoch changes when the folder/grant changes.
    @Volatile private var revision = 0
    private var folder: AlbumFolder? = null
    private val photos = mutableListOf<PcPhoto>()
    private val ids = hashSetOf<String>()
    private var client: AlbumClient? = null
    private var pair: AlbumPair? = null
    private var next: String? = null
    private var queuedCursor: String? = null
    private var busy = false
    private var retryNeeded = false
    @Volatile private var epoch = 0
    private var pending: Future<*>? = null
    private lateinit var state: TextView
    private lateinit var action: Button
    private lateinit var forget: Button
    private lateinit var spinner: ProgressBar
    private lateinit var grid: AlbumPhotoGrid
    private lateinit var hostInput: EditText
    private var log = AlbumDiagnostics()
    private var manual: AlbumAddress? = null
    private var report: AlertDialog? = null
    private var indexPoll: Runnable? = null
    private lateinit var pairingHelp: LinearLayout
    private lateinit var shell: LinearLayout
    private lateinit var gallery: LinearLayout
    private var review: AlbumReviewPanel? = null

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
    private fun chip(label: String, onTap: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        setSingleLine()
        setTextColor(SoulColors.text)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(6), 0, dp(6), 0)
        background = GradientDrawable().apply {
            setColor(SoulColors.panel)
            cornerRadius = dp(12).toFloat()
        }
        setOnClickListener { onTap() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scanning = savedInstanceState?.getBoolean("scanning") == true
        shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SoulColors.bg)
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gallery = root
        shell.addView(root, LinearLayout.LayoutParams(-1, -1))
        val fixedTools = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(fixedTools)
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(chip("返回备份") { ThinkTabChrome.open(this, ThinkLastTab.BACKUP); finish() },
            LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(chip("扫码连接") { scanAddress() }.apply { contentDescription = "扫描电脑相册二维码" },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(4) })
        forget = chip("⋯") { connectionMenu() }
        bar.addView(forget, LinearLayout.LayoutParams(dp(44), dp(46)).apply { marginStart = dp(4) })
        fixedTools.addView(bar)
        foldersBar = android.widget.HorizontalScrollView(this).apply { visibility = View.GONE }
        fixedTools.addView(foldersBar, LinearLayout.LayoutParams(-1, dp(48)))
        browseActions = LinearLayout(this).apply { visibility = View.GONE }
        fun mode(button: Button, weight: Float = 1f): Button {
            button.setPadding(dp(2), 0, dp(2), 0)
            button.ellipsize = TextUtils.TruncateAt.END
            browseActions.addView(button, LinearLayout.LayoutParams(0, dp(46), weight).apply {
                if (browseActions.childCount > 0) marginStart = dp(4)
            })
            return button
        }
        filterButton = mode(chip("筛选") { openFilters() }.apply {
            setTextColor(SoulColors.bg)
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(SoulColors.green)
                cornerRadius = dp(12).toFloat()
            }
        })
        searchButton = mode(chip("搜照片") { searchComputer() })
        reviewButton = mode(chip("按分类看") { enterClassification() }).apply { visibility = View.GONE }
        fixedTools.addView(browseActions)
        activeFilters = LinearLayout(this).apply { visibility = View.GONE }
        fixedTools.addView(activeFilters)
        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        connectTools = tools
        hostInput = EditText(this).apply {
            hint = "可粘贴电脑地址"
            setSingleLine()
            setHintTextColor(SoulColors.muted)
            setTextColor(SoulColors.text)
            setTextSize(14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(lastAddress()?.toString().orEmpty())
        }
        tools.addView(hostInput, LinearLayout.LayoutParams(0, dp(48), 1f))
        fun tool(label: String, tap: () -> Unit) = tools.addView(
            chip(label, tap), LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(3) }
        )
        tool("连接") { fromInput(false) }
        fixedTools.addView(tools)
        val info = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(8), dp(5), dp(8))
        }
        spinner = ProgressBar(this)
        info.addView(spinner, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        state = TextView(this).apply {
            textSize = 14f
            setOnClickListener { grid.setSelection(0) }
            setTextColor(SoulColors.muted)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        info.addView(state, LinearLayout.LayoutParams(0, -2, 1f))
        action = chip("") {}
        info.addView(action, LinearLayout.LayoutParams(-2, dp(46)).apply { marginStart = dp(6) })
        fixedTools.addView(info)
        val ui = AlbumDeskStyle(this)
        pairingHelp = ui.card(root, "首次连接")
        pairingHelp.addView(ui.text("让电脑成为备份接收端", 20f, SoulColors.text, true))
        pairingHelp.addView(ui.text("1. 电脑打开 Windows 相册接收端，与手机连同一 Wi-Fi。\n2. 在手机扫码或搜索电脑，在电脑核对并允许配对。\n3. 返回备份，选择视频文件夹后开始。", 14f, SoulColors.muted))
        ui.add(pairingHelp, ui.button("连接不上？查看诊断") { startSearch(lastAddress(), diagnose = true) })
        pairingHelp.visibility = View.GONE
        grid = AlbumPhotoGrid(this).apply {
            hint = { photos.getOrNull(it)?.date?.ifEmpty { null } ?: "电脑相册" }
            nearEnd = ::offerNext
            adapter = tiles
            setOnItemClickListener { _, _, position, _ -> openPhoto(position) }
        }
        root.addView(grid.viewport, LinearLayout.LayoutParams(-1, 0, 1f))
        appChrome = ThinkAlbumChrome(this, ThinkLastTab.COMPUTER, "电脑相册", updater, shell, fixedTools) { action ->
            review?.requestNavigation(action) ?: action()
        }
        setContentView(appChrome.root)
        appChrome.root.requestApplyInsets()
    }

    private fun openPhoto(position: Int) {
        val current = client ?: return
        val credential = pair ?: return
        val scope = folder
        if (position !in photos.indices || preview != null) return
        val generation = revision
        preview = AlbumPhotoViewer(
            this, control, position,
            count = { photos.size },
            at = { i -> photos.getOrNull(i)?.let { AlbumSlide(it.id, it.date.ifEmpty { "电脑预览" }) } },
            // A tap requests the best preview granted by the PC, even if the grid
            // tile hasn't loaded. Never send a remote id to the phone's MediaStore.
            read = { decode(current.thumbnail(credential, it, scope), 2048) },
            onDenied = { if (generation == revision) denied(it) },
            onExit = { last ->
                if (generation == revision) {
                    preview = null
                    grid.reveal(last)
                }
            },
            hasMore = { next != null },
            requestMore = {
                if (generation == revision && !busy) next?.let {
                    retryNeeded = false
                    loadPage(it)
                }
            },
            total = { maxOf(photos.size, totalPhotos) },
            home = { ThinkTabChrome.open(this, ThinkLastTab.main(0)) }
        ).also { it.show() }
    }

    private fun denied(error: AlbumHttpError) {
        if (error.status == 401) showError(error)
        else revokeFolder()
    }

    override fun onStart() {
        super.onStart()
        if (!scanning && !busy && review == null) connectionEntry(reconnect = true)
    }

    override fun onResume() {
        super.onResume()
        ThinkLastTab.save(this, ThinkLastTab.COMPUTER)
        if (::appChrome.isInitialized) appChrome.showBars()
        review?.resumeReview()
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (::appChrome.isInitialized && ::grid.isInitialized) appChrome.observe(event, grid.viewport,
            review == null)
        return super.dispatchTouchEvent(event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::appChrome.isInitialized && appChrome.immersive) { appChrome.showBars(); return }
        review?.goBack() ?: super.onBackPressed()
    }

    private fun enterClassification() {
        if (reviewButton.visibility != View.VISIBLE || busy) return
        val current = client ?: return
        val credential = pair ?: return
        val previouslyVisible = state.text
        work("正在核对 Windows 分类复核授权…", { current.mayReviewClassification(credential) }, { allowed ->
            if (allowed) openReview(current, credential)
            else {
                reviewButton.visibility = View.GONE
                status(previouslyVisible.toString())
                showClassificationHelp()
            }
        }, {
            reviewButton.visibility = View.GONE
            status(previouslyVisible.toString())
            showClassificationHelp()
        })
    }

    private fun showClassificationHelp() {
        AlertDialog.Builder(this).setTitle("分类复核需单独授权")
            .setMessage("请在 Windows 中启用对应复核样本，并允许 My Todo 分类复核。此授权不影响普通查看或备份。")
            .setPositiveButton("知道了", null).show()
    }

    private fun openReview(current: AlbumClient, credential: AlbumPair) {
        if (review != null) return
        appChrome.showBars()
        reset()
        report?.dismiss()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        gallery.visibility = View.GONE
        val panel = AlbumReviewPanel(this, current, credential, control, images, ::decode) { exit ->
            review?.pauseReview()
            shell.removeView(review)
            review = null
            gallery.visibility = View.VISIBLE
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            if (exit == ReviewExit.EXPIRED) {
                preferences.edit().remove("folder").remove("pair").remove(TodoManagementPair.PREF_ROLE).remove("review").remove("albumView").apply()
                Toast.makeText(this, "配对已失效，请重新连接。", Toast.LENGTH_LONG).show()
                startSearch()
            } else {
                // An older or ungranted server falls back only for this session.
                if (exit == ReviewExit.BROWSE) preferences.edit().putString("albumView", "photos").apply()
                client = current
                pair = credential
                connected(current, credential, browse = true)
            }
        }
        review = panel
        shell.addView(panel, LinearLayout.LayoutParams(-1, -1))
        panel.resumeReview()
    }

    private fun connected(current: AlbumClient, credential: AlbumPair, browse: Boolean = false,
                          revoked: Boolean = false) {
        work("正在读取已授权目录…", {
            current.folders(credential) to current.mayReviewClassification(credential)
        }, { (rows, mayReview) ->
            val saved = preferences.getString("folder", null)
            val selected = AlbumFolder.resolve(rows, saved)
            val missing = revoked || (saved != null && selected == null)
            if (rows.isNotEmpty()) {
                val strip = LinearLayout(this)
                foldersBar.removeAllViews()
                foldersBar.addView(strip)
                val generation = epoch
                foldersBar.isFillViewport = true
                rows.forEach { row ->
                    val label = if (rows.count { it.name == row.name } > 1)
                        row.name + " · " + row.id.take(6) else row.name
                    val button = chip(label) {
                        if (epoch == generation && (missing || row != folder)) {
                            reset()
                            preferences.edit().putString("folder", row.id).putString("albumView", "photos").apply()
                            client = current
                            pair = credential
                            connected(current, credential, browse = true)
                        }
                    }
                    button.ellipsize = TextUtils.TruncateAt.MIDDLE
                    val params = if (rows.size <= 2) LinearLayout.LayoutParams(0, dp(46), 1f)
                        else LinearLayout.LayoutParams(-2, dp(46))
                    strip.addView(button, params.apply { marginEnd = dp(4) })
                    if (!missing && row == selected) {
                        button.isSelected = true
                        button.text = "✓ $label"
                        button.setTextColor(SoulColors.green)
                        button.post {
                            if (epoch == generation) foldersBar.scrollTo(if (rows.size <= 2) 0 else button.left, 0)
                        }
                    }
                }
                foldersBar.visibility = View.VISIBLE
            }
            if (missing) {
                if (rows.isEmpty()) {
                    status("电脑只支持默认目录。", "打开默认目录") {
                        preferences.edit().remove("folder").apply()
                        startSearch(manual)
                    }
                } else status("目录授权已变化，请在上方重新选择。")
            } else {
                folder = selected
                browseActions.visibility = View.VISIBLE
                connectTools.visibility = View.GONE
                reviewButton.visibility = if (mayReview) View.VISIBLE else View.GONE
                searchButton.visibility = if (selected == null) View.GONE else View.VISIBLE
                loadPage(null)
            }
        }, ::showError)
    }

    private fun revokeFolder() {
        val current = client ?: return
        val credential = pair ?: return
        reset()
        client = current
        pair = credential
        connected(current, credential, revoked = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("scanning", scanning)
        super.onSaveInstanceState(outState)
    }

    // The embedded, non-exported camera activity handles permission only after a tap.
    // Never open a scanned URL, store a frame, or interpret the QR as a credential.
    private fun scanAddress() {
        if (scanning) return
        val intent = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setOrientationLocked(false)
            .setPrompt("请对准 Windows 相册的二维码")
            .setBeepEnabled(false)
            .setBarcodeImageEnabled(false)
            .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)
            .createScanIntent(this)
        scanning = true
        try {
            startActivityForResult(intent, SCAN_ADDRESS)
        } catch (_: RuntimeException) {
            scanning = false
            Toast.makeText(this, "无法启动扫码，可粘贴电脑地址。", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != SCAN_ADDRESS) return
        scanning = false
        if (resultCode == RESULT_OK) {
            val address = AlbumAddress.fromQr(data?.getStringExtra(Intents.Scan.RESULT))
            if (address != null) {
                hostInput.error = null
                hostInput.setText(address.toString())
                startSearch(address, pairNow = true)
                return
            }
            Toast.makeText(this, "不是电脑相册的局域网地址，原地址未变。", Toast.LENGTH_LONG).show()
        } else if (data?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            Toast.makeText(this, "未授权相机，仍可粘贴地址或自动发现电脑。", Toast.LENGTH_LONG).show()
        }
        connectionEntry(reconnect = true)
    }

    override fun onStop() {
        review?.pauseReview() ?: reset()
        report?.dismiss()
        super.onStop()
    }

    override fun onDestroy() {
        control.shutdownNow()
        images.shutdownNow()
        super.onDestroy()
    }

    private fun reset() {
        epoch++
        foldersBar.visibility = View.GONE
        foldersBar.removeAllViews()
        browseActions.visibility = View.GONE
        reviewButton.visibility = View.GONE
        connectTools.visibility = View.GONE
        folder = null
        state.keepScreenOn = false
        client = null
        pair = null
        cache.evictAll()
        clearResults()
    }

    // A cursor, preview, image job or late callback must not survive its query.
    private fun clearResults() {
        revision++
        indexPoll?.let { state.removeCallbacks(it) }
        indexPoll = null
        pending?.cancel(true)
        pending = null
        facetTask?.cancel(true)
        facetTask = null
        filterMenu?.dismiss()
        filterMenu = null
        preview?.dismiss()
        preview = null
        images.queue.clear()
        next = null
        queuedCursor = null
        busy = false
        retryNeeded = false
        photos.clear()
        totalPhotos = 0
        ids.clear()
        tiles.notifyDataSetChanged()
        grid.setSelection(0)
        filters = AlbumFilters.NONE
        options = null
        activeFilters.removeAllViews()
        activeFilters.visibility = View.GONE
        filterButton.text = "筛选"
    }

    private fun connectionEntry(reconnect: Boolean = false) {
        val address = lastAddress()
        val paired = savedPair()
        if (reconnect && paired != null && address != null) {
            startSearch()
            return
        }
        status(if (address == null) "电脑打开 Windows 相册，手机连同一 Wi-Fi。"
            else "已记住这台电脑。连上同一 Wi-Fi 后即可连接。", "一键连接") { startSearch(pairNow = true) }
    }

    private fun connectionMenu() {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (client != null && pair != null && browseActions.visibility == View.VISIBLE) {
            actions += "刷新电脑相册" to { if (filters.active) browse(filters) else startSearch() }
            if (reviewButton.visibility != View.VISIBLE) actions += "如何开启分类复核" to { showClassificationHelp() }
        }
        actions += "手动输入地址" to {
            connectTools.visibility = View.VISIBLE
            pairingHelp.visibility = View.GONE
            hostInput.requestFocus()
            hostInput.selectAll()
        }
        actions += "一键诊断" to { startSearch(lastAddress(), diagnose = true) }
        actions += "查看连接日志" to { showReport() }
        if (savedPair() != null) actions += "解除配对" to { confirmForget(false) }
        if (lastAddress() != null) actions += "忘记电脑地址" to { confirmForget(true) }
        AlertDialog.Builder(this).setItems(actions.map { it.first }.toTypedArray()) { _, which ->
            actions[which].second.invoke()
        }.show()
    }

    private fun confirmForget(forgetAddress: Boolean) {
        val label = if (forgetAddress) "忘记电脑地址" else "解除配对"
        AlertDialog.Builder(this).setTitle(label + "？")
            .setMessage(if (forgetAddress) "清除地址和当前配对。下次可扫码或在局域网重新发现。"
                else "只清除这台电脑的连接凭据，保留上次地址。下次仍需在电脑核对并允许。")
            .setNegativeButton("取消", null)
            .setPositiveButton(label) { _, _ ->
                IngestRuntime.stop(this)
                reset()
                val editor = preferences.edit().remove("folder").remove("pair").remove(TodoManagementPair.PREF_ROLE).remove("review").remove("albumView")
                if (forgetAddress) editor.remove("endpoint")
                editor.apply()
                hostInput.error = null
                hostInput.setText(lastAddress()?.toString().orEmpty())
                connectionEntry()
            }.show()
    }
    private fun status(message: String, button: String? = null, tap: () -> Unit = {}) {
        if (::pairingHelp.isInitialized) pairingHelp.visibility =
            if (!busy && client == null && savedPair() == null && connectTools.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        spinner.visibility = if (busy) View.VISIBLE else View.GONE
        state.text = message
        action.visibility = if (button == null) View.GONE else View.VISIBLE
        action.text = button.orEmpty()
        action.setOnClickListener { tap() }
        updateForget()
    }

    private fun lastAddress() = AlbumAddress.parse(preferences.getString("endpoint", "").orEmpty())

    private fun savedPair() = IngestRuntime.pair(this)

    private fun updateForget() {
        forget.contentDescription = "连接选项"
    }

    private fun remember(address: AlbumAddress) {
        preferences.edit().putString("endpoint", address.toString()).apply()
        if (!hostInput.hasFocus()) hostInput.setText(address.toString())
        updateForget()
    }

    private fun <T> work(message: String, run: () -> T, ok: (T) -> Unit, fail: (Throwable) -> Unit) {
        val generation = revision
        busy = true
        status(message)
        pending = control.submit {
            val result = runCatching(run)
            runOnUiThread {
                if (generation == revision) {
                    busy = false
                    result.fold(ok, fail)
                }
            }
        }
    }

    private fun fromInput(diagnose: Boolean) {
        val text = hostInput.text.toString().trim()
        val address = AlbumAddress.parse(text)
        if (address == null && (text.isNotEmpty() || !diagnose)) {
            hostInput.error = "请用电脑的私网 IPv4:端口或 HTTPS 地址"
            return
        }
        // A discovery-only candidate is not a user-selected address, even during diagnostics.
        startSearch(address, diagnose, pairNow = !diagnose)
    }

    private fun showReport() {
        report?.dismiss()
        val current = log
        val label = TextView(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
            setTextIsSelectable(true)
            textSize = 14f
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("连接诊断 · 仅本次")
            .setView(ScrollView(this).apply { addView(label) })
            .setNegativeButton("关闭", null)
            .setPositiveButton("复制日志") { _, _ ->
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText("电脑相册连接诊断", current.report()))
                Toast.makeText(this, "已复制，含局域网地址", Toast.LENGTH_SHORT).show()
            }.show()
        report = dialog
        fun refresh() {
            if (!dialog.isShowing || current !== log) return
            val text = current.report()
            if (label.text.toString() != text) label.text = text
            label.postDelayed({ refresh() }, 300)
        }
        refresh()
    }

    private fun startSearch(address: AlbumAddress? = null, diagnose: Boolean = false, pairNow: Boolean = false) {
        reset()
        log = AlbumDiagnostics()
        val trace = log
        trace.add("My Todo · " + if (diagnose) "一键诊断" else if (address == null) "一键连接" else "已指定地址")
        manual = address
        val saved = savedPair()
        val last = lastAddress()
        pair = saved
        state.isFocusableInTouchMode = true
        state.requestFocus()
        val message = when {
            diagnose -> "正在诊断局域网连接…"
            address != null -> "正在连接电脑 " + address + "…"
            else -> "正在连接电脑…"
        }
        work(message, {
            val discovery = AlbumDiscovery(applicationContext, trace)
            AlbumConnectPlan.open(address, last, diagnose, {
                trace.add("上次地址未连通，继续在同一 Wi-Fi 查找：" + AlbumDiagnostics.reason(it))
            }) { target, diagnostic -> discovery.find(saved, target, diagnostic) }
        }, { found ->
            client = found
            // Never replace the remembered shortcut until the HTTPS identity endpoint has responded.
            remember(found.endpoint)
            when {
                saved != null -> connected(found, saved, browse = true)
                pairNow && !diagnose -> verifyPairCapability(found, proceed = true)
                else -> verifyPairCapability(found, proceed = false)
            }
        }, ::showError)
        if (diagnose) showReport()
    }

    private fun verifyPairCapability(found: AlbumClient, proceed: Boolean) {
        work("正在核对 Window 是否支持独立管理配对…", { found.supportsTodoManagement() }, { supported ->
            when {
                !supported -> status("此版本 Window 不支持独立管理配对。请先更新电脑端；没有改动 My Think 的浏览授权。")
                proceed -> requestPair(found)
                else -> status("已找到支持独立管理配对的 Window。", "开始配对") { requestPair(found) }
            }
        }, ::showError)
    }

    private fun requestPair(found: AlbumClient) {
        AlertDialog.Builder(this).setTitle("给 My Todo 授权管理和备份")
            .setMessage("My Think 保留原有查看授权。若旧版还在备份，先完成或暂停；旧批次与断点不跨应用。请核对电脑上的接收目录和参与去重的目录，新批次会重新盘点。已存照片不移动、不删除。")
            .setNegativeButton("取消") { _, _ -> connectionEntry() }
            .setOnCancelListener { connectionEntry() }
            .setPositiveButton("继续去电脑核对") { _, _ -> requestPairConfirmed(found) }.show()
    }

    private fun requestPairConfirmed(found: AlbumClient) {
        val nonce = AlbumPair.nonce()
        val code = found.code(nonce)
        val trace = log
        state.keepScreenOn = true
        work("核对码  " + code + "\n请在 Windows 相册上核对、选目录并允许（45 秒内）。", {
            trace.step("POST ${TodoManagementPair.ROUTE} 申请配对") { found.pair(nonce) }
        }, { token ->
            state.keepScreenOn = false
            val stored = preferences.edit().remove("folder").putString("pair", token.encode())
                .putString(TodoManagementPair.PREF_ROLE, TodoManagementPair.ROLE)
                .putString("endpoint", found.endpoint.toString()).commit()
            if (!stored) { status("配对已被电脑允许，但手机未保存。原照片没有变。"); return@work }
            pair = token
            trace.add("已配对：手机已收到并保存电脑授权")
            if (!hostInput.hasFocus()) hostInput.setText(found.endpoint.toString())
            connected(found, token, browse = true)
        }, ::showError)
    }

    private fun showError(error: Throwable) {
        state.keepScreenOn = false
        val expired = error is AlbumHttpError && error.status == 401
        val stage = if (client != null && pair != null && !expired) "已保存配对 · 读取失败：" else ""
        val message = stage + AlbumDiagnostics.reason(error)
        log.add("结果（" + error.javaClass.simpleName + "）：" + message, true)
        retryNeeded = true
        if (expired) {
            reset()
            preferences.edit().remove("folder").remove("pair").remove(TodoManagementPair.PREF_ROLE).remove("review").remove("albumView").apply()
            status(message, "一键连接") { startSearch(manual, pairNow = true) }
        } else status(message, "一键连接") { startSearch(manual, pairNow = true) }
    }

    private fun waitForIndex(page: AlbumPage, started: Long, poll: Int) {
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        if (elapsed >= 300_000) {
            log.add("索引仍未结束：已停止本次自动刷新，配对保留")
            status("已配对 · 电脑仍在整理照片，自动刷新已暂停。", "刷新") { loadPage(null) }
            return
        }
        val generation = revision
        busy = true
        status(page.summary(0))
        val task = Runnable {
            if (generation != revision) return@Runnable
            indexPoll = null
            busy = false
            loadPage(null, started, poll + 1)
        }
        indexPoll = task
        state.postDelayed(task, (poll + 1L).coerceAtMost(5L) * 1000L)
    }

    private fun filterTitle() = if (filters.active) "筛选 · " + filters.values.size else "筛选"

    private fun openFilters() {
        val current = client ?: return
        val credential = pair ?: return
        val scope = folder
        if (facetTask != null || filterMenu?.isShowing == true) return
        val generation = revision
        filterButton.text = "读取中"
        facetTask = control.submit {
            val result = runCatching { current.facets(credential, scope) }
            runOnUiThread {
                if (generation != revision || isFinishing || isDestroyed) return@runOnUiThread
                facetTask = null
                filterButton.text = filterTitle()
                fun hint(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
                result.fold({ catalog ->
                    when {
                        catalog == null -> hint("电脑端版本不支持筛选，请更新 Window。仍可浏览照片。")
                        catalog.indexing -> hint("电脑正在整理照片，完成后再筛选。")
                        catalog.indexError -> hint("电脑索引失败，请检查共享目录后刷新。")
                        catalog.facets.isEmpty() -> hint("当前目录暂无可用筛选项。")
                        else -> {
                            val initial = runCatching { catalog.select(filters.values) }.getOrNull()
                            if (initial == null) hint("目录选项已变化，请重新选择条件。")
                            filterMenu = AlbumFilterDialog(this, scope?.name ?: "电脑相册",
                                catalog, initial ?: AlbumFilters.NONE) { chosen ->
                                if (generation == revision) browse(chosen, catalog)
                            }.also { it.show() }
                        }
                    }
                }, { error ->
                    when ((error as? AlbumHttpError)?.status) {
                        401 -> showError(error)
                        403 -> revokeFolder()
                        else -> hint("筛选项读取失败 · " + AlbumDiagnostics.reason(error))
                    }
                })
            }
        }
    }

    private var options: AlbumFacets? = null

    private fun browse(chosen: AlbumFilters = AlbumFilters.NONE, catalog: AlbumFacets? = options) {
        clearResults()
        filters = chosen
        options = if (chosen.active) catalog else null
        filterButton.text = filterTitle()
        if (chosen.active && catalog != null) {
            val generation = revision
            val chips = LinearLayout(this)
            catalog.facets.forEach { facet ->
                val id = chosen.values[facet.key] ?: return@forEach
                val label = facet.options.first { it.id == id }.label
                val remove = chip("$label ×") {
                    if (generation == revision) browse(catalog.select(chosen.values - facet.key), catalog)
                }
                remove.contentDescription = "移除" + facet.label + "：" + label
                remove.setTextColor(SoulColors.blue)
                chips.addView(remove, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(4) })
            }
            activeFilters.addView(android.widget.HorizontalScrollView(this).apply { addView(chips) },
                LinearLayout.LayoutParams(0, dp(42), 1f))
            activeFilters.addView(chip("清空") { if (generation == revision) browse() },
                LinearLayout.LayoutParams(dp(54), dp(42)))
            activeFilters.visibility = View.VISIBLE
        }
        loadPage(null)
    }

    private fun searchComputer() {
        val current = client ?: return
        val credential = pair ?: return
        val selected = folder ?: return
        if (busy || indexPoll != null) { Toast.makeText(this, "目录还在加载，请稍后再试", Toast.LENGTH_SHORT).show(); return }
        val generation = epoch
        val field = EditText(this).apply {
            hint = "描述照片内容"
            setSingleLine()
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        AlertDialog.Builder(this).setTitle("语义预览 · " + selected.name)
            .setMessage("仅把这次输入的查询发给已配对电脑，只查当前目录已建索引的描述。" +
                if (filters.active) "开始搜索会清空筛选条件。" else "")
            .setView(field).setNegativeButton("取消", null)
            .setPositiveButton("语义预览") { _, _ ->
                val q=field.text.toString().trim()
                if (generation != epoch || folder != selected || busy) return@setPositiveButton
                if (q.length !in 1..128) {
                    Toast.makeText(this, "请输入 1–128 字", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                clearResults()
                work("正在搜索当前目录…", {current.semantic(credential, selected, q)}, { (page, covered, available) ->
                    photos.addAll(page.items)
                    ids.addAll(page.items.map { it.id })
                    tiles.notifyDataSetChanged()
                    grid.setSelection(0)
                    status(if(covered==0) "尚无已索引的描述，请在电脑上添加" else if(photos.isEmpty()) "无相近结果 · 描述覆盖 $covered / $available" else "描述覆盖 $covered / $available 张 · 相近 ${photos.size} 张", "全部照片") {
                        browse()
                    }
                }, { error ->
                    when ((error as? AlbumHttpError)?.status) {
                        403 -> revokeFolder()
                        404, 503 -> status("电脑语义索引未就绪或版本不支持", "全部照片") { loadPage(null) }
                        else -> showError(error)
                    }
                })
            }.show()
    }

    private fun loadPage(cursor: String?, started: Long = android.os.SystemClock.elapsedRealtime(), poll: Int = 0) {
        val current = client ?: return
        val credential = pair ?: return
        if (busy) return
        val trace = log
        val scope = folder
        val label = if (cursor == null) "GET /v1/photos 首屏" else "GET /v1/photos 下一页"
        val selection = filters
        val message = when {
            poll > 0 -> state.text.toString()
            selection.active -> "正在筛选当前目录…"
            else -> "已保存配对 · 正在读取相册…"
        }
        work(message, {
            val page = if (poll == 0) trace.step(label) { current.page(credential, cursor, scope, selection) }
                else current.page(credential, null, scope, selection)
            // Keep the original connection and pairing evidence in the bounded diagnostic log.
            if (!page.indexing || poll % 5 == 0) trace.add(page.countLog(cursor == null))
            page
        }, { page ->
            if (cursor != null && (page.indexing || page.indexError)) {
                // The PC started a new index. Discard the old paging session,
                // including an outstanding swipe, but retain the filter.
                browse(selection)
                return@work
            }
            next = page.next
            totalPhotos = page.total
            if (page.indexing) {
                waitForIndex(page, started, poll)
            } else if (selection.active && !page.indexError && cursor == null && page.total == 0) {
                status("没有同时符合条件的照片", "修改筛选") { openFilters() }
            } else if (page.indexError || (cursor == null && page.total == 0)) {
                status(page.summary(0), if (page.indexError) "重试" else "刷新") { loadPage(null) }
            } else {
                val fresh = page.items.filter { ids.add(it.id) }
                if (fresh.isEmpty() && next != null) {
                    next = null
                    preview?.appendFailed()
                    showError(AlbumHttpError(409))
                } else {
                    photos.addAll(fresh)
                    status(if (selection.active) "符合 " + page.total + " 张 · 已加载 " + photos.size
                        else page.summary(photos.size))
                    tiles.notifyDataSetChanged()
                    preview?.appended()
                }
            }
        }, { failure ->
            preview?.appendFailed()
            if (failure is AlbumHttpError && failure.status == 403) revokeFolder()
            else if (cursor != null && failure is AlbumHttpError && failure.status == 409) browse(selection)
            else if (selection.active && failure is AlbumHttpError && failure.status in listOf(400, 404)) {
                retryNeeded = true
                status("电脑筛选项已变化，请重新选择。", "重新筛选") { openFilters() }
            }
            else {
                trace.add(label + " 失败：" + AlbumDiagnostics.reason(failure), true)
                if (cursor != null && (failure as? AlbumHttpError)?.status != 401) {
                    retryNeeded = true
                    status("暂时无法继续加载", "重试") {
                        retryNeeded = false
                        loadPage(cursor)
                    }
                } else showError(failure)
            }
        })
    }

    // Some GridView position changes bind the final cells without an onScroll callback.
    // Merge both hints and wait until the layout pass is finished before changing status.
    private fun offerNext(position: Int) {
        val cursor = next ?: return
        val threshold = photos.lastIndex - 4 * grid.numColumns.coerceIn(2, 6)
        if (busy || retryNeeded || queuedCursor == cursor || position < threshold) return
        val generation = revision
        queuedCursor = cursor
        grid.post {
            if (generation != revision) return@post
            queuedCursor = null
            if (!busy && !retryNeeded && cursor == next && grid.lastVisiblePosition >= threshold)
                loadPage(cursor)
        }
    }

    private val tiles = object : BaseAdapter() {
        override fun getCount() = photos.size
        override fun getItem(position: Int) = photos[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled as? ImageView ?: ImageView(this@ComputerAlbumActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(SoulColors.panel)
            }
            view.layoutParams = AbsListView.LayoutParams(-1, grid.columnWidth.coerceAtLeast(1))
            bind(view, photos[position])
            offerNext(position)
            return view
        }
    }

    private fun bind(view: ImageView, photo: PcPhoto) {
        val current = client ?: return
        val credential = pair ?: return
        val generation = revision
        val scope = folder
        val key = photo.id
        val cached = cache.get(key)
        view.contentDescription = photo.date + " 缩略图"
        view.tag = key
        view.setImageBitmap(cached)
        if (cached != null) return
        images.execute {
            if (revision != generation) return@execute
            val result = runCatching {
                cache.get(key) ?: decode(current.thumbnail(credential, key, scope))
            }
            runOnUiThread {
                if (generation != revision) return@runOnUiThread
                result.onSuccess {
                    log.add("缩略图：已收到并解码", true)
                    cache.put(key, it)
                    if (view.tag == key) view.setImageBitmap(it)
                }.onFailure {
                    log.add("缩略图：" + AlbumDiagnostics.reason(it), true)
                    if (it is AlbumHttpError && it.status in listOf(401, 403)) denied(it)
                    else if (view.tag == key) {
                        view.contentDescription = "缩略图不可用，点击重试"
                        view.setImageResource(android.R.drawable.ic_menu_rotate)
                        if (it !is AlbumHttpError && !busy) showError(it)
                    }
                }
            }
        }
    }

    private fun decode(bytes: ByteArray, maxEdge: Int = 600): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth in 1..2048 && options.outHeight in 1..2048)
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > maxEdge) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    }
}
