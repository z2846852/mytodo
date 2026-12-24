package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*
import com.z2846852.mykit.SecureStore
import java.util.concurrent.Executors

/** Counts only visible repositories; missing registry data is not zero pending work. */
internal data class HomeDevSummary(val total:Int,val cached:Int,val registered:Int,val pending:Int,
    val failed:Int,val running:Int,val readErrors:Int){
    companion object{
        fun from(rows:List<CachedRepo?>):HomeDevSummary{
            val known=rows.filterNotNull().map{it.overview}
            val registered=known.mapNotNull{it.requirements}
            fun states(o:RepoOverview)=listOf(DashboardStatus.runLabel(o.build,o.buildNote),DashboardStatus.runLabel(o.test,o.testNote))
            return HomeDevSummary(rows.size,known.size,registered.size,registered.sumOf{it.pending},
                known.count{"失败" in states(it)},known.count{states(it).any{s->s=="运行中"||s=="排队中"}},
                known.count{it.releaseError!=null||it.requirementsNote=="读取失败"||"读取失败" in states(it)})
        }
    }
}

class MainActivity : Activity() {
    private val colors = SoulColors
    private val prefs by lazy { getSharedPreferences("soul", MODE_PRIVATE) }
    private val vault by lazy { SecureStore(this, "soul_vault", "soul_token_v1") }
    private val updater by lazy { albumUpdater(this) }
    private val archive by lazy { Archive(this) }
    private val tasks by lazy { TodoTaskStore(prefs) }
    private val executor = Executors.newSingleThreadExecutor()
    private val txtWorker = Executors.newSingleThreadExecutor()
    private val bootApp get() = application as ThinkApp
    private lateinit var body: LinearLayout
    private var screen = 0
    @Volatile private var token = ""
    private var vaultError = false
    private var txtPage: TxtShelfPage? = null
    private var txtSource: TxtSource? = null
    private var ready = false
    private var archiving = false
    private var migrationReading = false
    private var todoHistory: AlertDialog? = null
    private var historyFilter: TodoStatus? = null
    private var actionSyncing = false
    private var actionSyncMessage = ""
    private var actionSyncSummary: TextView? = null
    private var quickDraft = ""
    private var homeScroll: ScrollView? = null
    private val qaBuild get() = packageName.endsWith(".qa")

    override fun onCreate(state: Bundle?) {
        val discard = bootApp.discardSavedState()
        super.onCreate(if (discard) null else state)
        quickDraft = if (discard) "" else state?.getString("quick_action_draft").orEmpty()
        updater.recordInstalledVersion()
        token = runCatching { vault.read("pat").orEmpty() }.getOrElse { vaultError = true; "" }
        val next = intent.getStringExtra(ThinkTabChrome.MAIN_EXTRA)?.takeIf(ThinkLastTab::valid)
        val from = intent.getStringExtra(ThinkTabChrome.SETTINGS_EXTRA)?.takeIf(ThinkLastTab::valid)
        val entry = next ?: if (from != null || discard) ThinkLastTab.main(0) else ThinkLastTab.read(this)
        show(ThinkLastTab.mainIndex(entry))
        ready = true
        bootApp.uiReady()
        syncActionHistory()
        if (entry in setOf(ThinkLastTab.BACKUP, ThinkLastTab.COMPUTER) && state == null) ThinkTabChrome.open(this, entry)
        from?.let { settings(it) }
        intent.removeExtra(ThinkTabChrome.MAIN_EXTRA)
        intent.removeExtra(ThinkTabChrome.SETTINGS_EXTRA)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(ThinkTabChrome.MAIN_EXTRA)?.takeIf(ThinkLastTab::valid)?.let {
            show(ThinkLastTab.mainIndex(it))
        }
        intent.getStringExtra(ThinkTabChrome.SETTINGS_EXTRA)?.takeIf(ThinkLastTab::valid)?.let { settings(it) }
        intent.removeExtra(ThinkTabChrome.MAIN_EXTRA)
        intent.removeExtra(ThinkTabChrome.SETTINGS_EXTRA)
    }

    // This only resumes a previously opted-in batch belonging to Todo, not a Think batch.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ready) IngestRuntime.resumeOptedIn(this) { hasWindowFocus() && !isFinishing && !isDestroyed }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (txtPage?.back() == true) return
        if (screen != 0) show(0) else super.onBackPressed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("quick_action_draft", quickDraft)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        txtPage?.close()
        txtWorker.shutdownNow()
        executor.shutdown()
        super.onDestroy()
    }

    private fun dp(n: Int) = ThinkTabChrome.dp(this, n)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun shape(fill: Int, stroke: Int = colors.line) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(14).toFloat(); setStroke(dp(1), stroke)
    }
    private fun label(p: LinearLayout, value: String, size: Float = 14f) =
        ThinkTabChrome.text(this, value, size, if (size >= 18f) colors.text else colors.muted, size >= 18f).apply {
            setPadding(0, dp(5), 0, dp(5)); p.addView(this)
        }
    private fun diaryText(value: String, size: Float, c: Int) = ThinkTabChrome.text(this, value, size, c)
    private fun diaryTap(value: String, caption: String, size: Float, action: () -> Unit) =
        ThinkTabChrome.tap(this, value, caption, action).apply { textSize = size }
    private fun button(p: LinearLayout, value: String, action: () -> Unit) =
        Button(this).apply {
            text = value; isAllCaps = false; minHeight = dp(48); setTextColor(colors.text)
            background = shape(colors.panel)
            setOnClickListener { action() }
            p.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
        }
    private fun section(p: LinearLayout, title: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(colors.panel)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            p.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            label(this, title, 18f)
        }

    private fun refreshHome() = show(0, homeScroll?.scrollY ?: 0)
    private fun show(next: Int, scrollAt: Int = 0) {
        txtPage?.close()
        txtPage = null
        actionSyncSummary = null
        screen = next.takeIf { it in listOf(0, 6, 7) } ?: 0
        ThinkLastTab.save(this, ThinkLastTab.main(screen))
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.bg) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(dp(14) + bars.left, dp(6) + bars.top, dp(14) + bars.right, dp(6) + bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(dp(14) + insets.systemWindowInsetLeft, dp(6) + insets.systemWindowInsetTop,
                    dp(14) + insets.systemWindowInsetRight, dp(6) + insets.systemWindowInsetBottom)
            }
            insets
        }
        if (screen != 7) {
            root.addView(ThinkTabChrome.header(this, if (screen == 6) "茧房" else if (qaBuild) "My Todo QA" else "My Todo",
                { settings() }, { checkUpdates() }, if (screen == 0) null else { { show(0) } }))
            root.addView(ThinkTabChrome.version(this, updater))
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (screen == 0) {
            val scroll = ScrollView(this).apply { isFillViewport = true; addView(body) }
            homeScroll = scroll
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            if (scrollAt > 0) scroll.post { if (homeScroll === scroll) scroll.scrollTo(0, scrollAt) }
        } else {
            homeScroll = null
            root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val nav = ThinkTabChrome.navigation(this, ThinkLastTab.main(screen)) { entry ->
            if (entry == ThinkLastTab.BACKUP) ThinkTabChrome.open(this, entry)
            else if (ThinkLastTab.mainIndex(entry) != screen) show(ThinkLastTab.mainIndex(entry))
        }
        root.addView(nav)
        setContentView(root)
        root.requestApplyInsets()
        when (screen) {
            6 -> horizon()
            7 -> {
                if (token.isNotBlank() && txtSource == null)
                    txtSource = DiaryRemote(applicationContext, token, bootApp.txtShelfCache.session())
                txtPage = TxtShelfPage(this, body, nav, txtSource, txtWorker, { settings() }, { show(0) }).also { it.open() }
            }
            else -> home()
        }
    }

    private fun shortcut(parent: LinearLayout, name: String, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = name; isAllCaps = false; minHeight = dp(48); setTextColor(colors.text)
            contentDescription = name; background = shape(colors.panel)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(5)) })
    }

    private fun home() {
        val daily = section(body, "待办")
        val capture = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = EditText(this).apply {
            isSingleLine = true
            hint = "记一件要做的事"
            contentDescription = "快速添加待办标题"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            filters = arrayOf(android.text.InputFilter.LengthFilter(TodoTaskList.MAX_TITLE))
            minimumHeight = dp(48)
            setText(quickDraft)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    quickDraft = s?.toString().orEmpty()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        capture.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        fun add() {
            if (title.text.toString().isBlank()) { title.error = "请输入待办标题"; return }
            runCatching { tasks.capture(title.text.toString()) }.onSuccess {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(title.windowToken, 0)
                title.setText("")
                refreshHome()
            }.onFailure { title.error = "未保存，原稿保留，请重试" }
        }
        title.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { add(); true } else false
        }
        capture.addView(ThinkTabChrome.tap(this, "添加", "添加待办") { add() }, LinearLayout.LayoutParams(dp(58), dp(48)))
        daily.addView(capture)
        val data = runCatching { tasks.state() }.getOrElse {
            label(daily, "本机清单无法读取，原内容未改动。")
            return
        }
        val open = data.tasks.filter { it.status == TodoStatus.OPEN }
        val history = data.tasks.size - open.size
        actionSyncSummary = label(daily, "待办 " + open.size + if (data.pending.isEmpty()) "" else " · " + actionStatus(data.pending.size))
        if (open.isEmpty()) label(daily, "现在没有待办。")
        open.forEach { task ->
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; minimumHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                isClickable = true; isFocusable = true
                contentDescription = "打开待办：" + task.title
                setOnClickListener { editTask(task) }
            }
            label(item, task.title, 16f)
            if(task.thinkSource!=null) label(item,if(task.sourceKind=="node")"来自 My Think 知识点" else "来自 My Think 纠偏记录",12f)
            if (task.note.isNotBlank()) label(item, task.note, 12f).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ThinkTabChrome.tap(this, "结果", "回填待办结果：" + task.title) { editTask(task) },
                LinearLayout.LayoutParams(dp(55), dp(48)))
            daily.addView(row)
        }
        button(daily, "行动历史 · " + history) { showTodoHistory() }
        val tools = section(body, "常用入口")
        val first = LinearLayout(this).also { tools.addView(it) }
        shortcut(first, "备份") { ThinkTabChrome.open(this, ThinkLastTab.BACKUP) }
        shortcut(first, "电脑相册") { ThinkTabChrome.open(this, ThinkLastTab.COMPUTER) }
        shortcut(first, "心愿") { WelfareBoard(this, prefs) { if (!isDestroyed && screen == 0) show(0) }.open() }
        val second = LinearLayout(this).also { tools.addView(it) }
        shortcut(second, "茧房") { show(6) }
        shortcut(second, "TXT") { show(7) }
        if (data.tasks.isEmpty()) button(tools, "从文件导入") { pickMigration {} }
        val wishes = section(body, "心愿与实验")
        button(wishes, "心愿待做列表") { showWants() }
        button(wishes, "研究与实验记录") { ResearchOverview.open(this, prefs, WelfareHistory.catalog(this, prefs)) {} }
        button(wishes, "查看与同步实验记录") { experimentQueue() }
    }

    private fun editTask(task: TodoTask, fromHistory: Boolean = false) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(10))
        }
        val title = EditText(this).apply {
            setSingleLine(true); setText(task.title); hint = "待办标题"
            filters = arrayOf(android.text.InputFilter.LengthFilter(TodoTaskList.MAX_TITLE))
        }
        form.addView(title)
        val states = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val buttons = TodoStatus.entries.associateWith { status ->
            RadioButton(this).apply { id = View.generateViewId(); text = status.label; minHeight = dp(48) }
                .also { states.addView(it) }
        }
        states.check(requireNotNull(buttons[task.status]).id)
        form.addView(states)
        val note = EditText(this).apply {
            hint = "备注（选填）"; setText(task.note)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2; maxLines = 5; gravity = Gravity.TOP
            filters = arrayOf(android.text.InputFilter.LengthFilter(TodoTaskList.MAX_NOTE))
        }
        form.addView(note)
        val dialog = AlertDialog.Builder(this).setTitle("回填结果")
            .setView(ScrollView(this).apply { addView(form) }).setNegativeButton("取消", null)
            .setPositiveButton("保存", null).apply {
                if (task.status == TodoStatus.OPEN) setNeutralButton("删除待办") { _, _ ->
                    AlertDialog.Builder(this@MainActivity).setTitle("删除本机待办？")
                        .setMessage("已归档的行动历史不会删除。")
                        .setNegativeButton("取消", null).setPositiveButton("删除") { _, _ ->
                            runCatching { tasks.removeOpen(task.id) }.onFailure { toast("未删除") }
                            refreshHome()
                        }.show()
                }
            }.create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (title.text.toString().isBlank()) { title.error = "请输入待办标题"; return@setOnClickListener }
            val status = buttons.entries.single { it.value.id == states.checkedRadioButtonId }.key
            runCatching { tasks.update(task.id, title.text.toString(), note.text.toString(), status) }
                .onSuccess {
                    dialog.dismiss()
                    refreshHome()
                    if (fromHistory) showTodoHistory()
                    syncActionHistory()
                }.onFailure { toast("未保存，原内容和当前输入保留") }
        }
    }

    private fun actionArchiveEnabled() = prefs.getBoolean("todo_action_history_opt_in_v1", false)
    private fun actionStatus(pending: Int): String = when {
        actionSyncing -> pending.toString() + " 待同步 · 正在同步"
        pending == 0 -> "没有待同步记录"
        qaBuild -> pending.toString() + " 待同步 · QA 版仅保留本机"
        token.isBlank() -> pending.toString() + " 待同步 · 未配置私有 My Diary"
        !actionArchiveEnabled() -> pending.toString() + " 待同步 · 尚未开启"
        actionSyncMessage.isNotBlank() -> pending.toString() + " 待同步 · " + actionSyncMessage
        else -> pending.toString() + " 待同步"
    }

    private fun showTodoHistory() {
        todoHistory?.dismiss()
        val data = runCatching { tasks.state() }.getOrElse { toast("历史暂时无法读取，原数据保留"); return }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(8))
        }
        label(panel, actionStatus(data.pending.size))
        val kinds = LinearLayout(this).also { panel.addView(it) }
        shortcut(kinds, if (historyFilter == null) "✓ 全部" else "全部") { historyFilter = null; showTodoHistory() }
        shortcut(kinds, if (historyFilter == TodoStatus.DONE) "✓ 已完成" else "已完成") {
            historyFilter = TodoStatus.DONE; showTodoHistory()
        }
        shortcut(kinds, if (historyFilter == TodoStatus.CLOSED) "✓ 未完成" else "未完成") {
            historyFilter = TodoStatus.CLOSED; showTodoHistory()
        }
        val rows = data.tasks.filter { it.status != TodoStatus.OPEN && (historyFilter == null || historyFilter == it.status) }
            .sortedByDescending { it.updatedAt ?: 0 }
        if (rows.isEmpty()) label(panel, "这个状态暂时没有记录。")
        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        rows.forEach { item ->
            val changed = item.resolvedAt?.let { date.format(java.util.Date(it)) } ?: "没有记录时间"
            val pending = if (data.pending.any { it.task.id == item.id }) " · 待同步" else ""
            button(panel, item.title + "\n" + item.status.label + " · " + changed + pending) {
                todoHistory?.dismiss()
                editTask(item, fromHistory = true)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(4)) }
        }
        if (data.pending.isNotEmpty() && !qaBuild) {
            button(panel, if (actionArchiveEnabled()) "同步私有 My Diary" else "开启行动历史同步") {
                if (actionArchiveEnabled()) {
                    if (token.isBlank()) { todoHistory?.dismiss(); settings() } else syncActionHistory()
                } else configureActionHistory()
            }
        }
        val d = AlertDialog.Builder(this).setTitle("行动历史")
            .setView(ScrollView(this).apply { addView(panel) }).setPositiveButton("关闭", null).create()
        todoHistory = d
        d.setOnDismissListener { if (todoHistory === d) todoHistory = null }
        d.show()
    }

    private fun configureActionHistory() {
        if (qaBuild) { toast("QA 版不会写入个人仓库"); return }
        val enabled = actionArchiveEnabled()
        AlertDialog.Builder(this).setTitle(if (enabled) "关闭行动历史自动同步？" else "同步行动历史到私有 My Diary？")
            .setMessage(if (enabled) "只暂停后续同步，已经保存和待同步的记录都保留。"
                else "仅同步已回填的行动结果、备注和相关状态变化，不上传待办草稿；单独存放，不混入日记正文。未联网或没有授权时先保存在本机。")
            .setNegativeButton("取消", null).setPositiveButton(if (enabled) "关闭自动同步" else "开启") { _, _ ->
                if (!prefs.edit().putBoolean("todo_action_history_opt_in_v1", !enabled).commit()) {
                    toast("设置没有保存，请重试"); return@setPositiveButton
                }
                if (screen == 0) refreshHome()
                if (todoHistory?.isShowing == true) showTodoHistory()
                if (!enabled) syncActionHistory()
            }.show()
    }

    private fun updateActionSyncSummary() {
        val data = runCatching { tasks.state() }.getOrNull() ?: return
        val extra = if (data.pending.isEmpty()) "" else " · " + actionStatus(data.pending.size)
        actionSyncSummary?.text = "待办 " + data.tasks.count { it.status == TodoStatus.OPEN } + extra
    }

    private fun syncActionHistory() {
        val credentials = token
        if (qaBuild || actionSyncing || !actionArchiveEnabled() || credentials.isBlank()) return
        val records = runCatching { tasks.state().pending.take(20) }.getOrNull().orEmpty()
        if (records.isEmpty()) return
        actionSyncing = true
        actionSyncMessage = ""
        updateActionSyncSummary()
        if (todoHistory?.isShowing == true) showTodoHistory()
        executor.execute {
            val result = runCatching {
                val remote = TodoHistoryCloud(applicationContext, credentials)
                for (record in records) {
                    if (!actionArchiveEnabled() || credentials != token) break
                    remote.append(record)
                    tasks.acknowledge(record.id)
                }
            }
            runOnUiThread {
                actionSyncing = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                actionSyncMessage = if (result.isSuccess) "" else "同步未确认，可重试"
                updateActionSyncSummary()
                if (todoHistory?.isShowing == true) showTodoHistory()
            }
        }
    }

    private fun showWants() {
        val catalog = WelfareHistory.catalog(this, prefs)
        val rows = runCatching {
            val observations = archive.entries("experiment").map { ExperimentRecord.parse(it.getJSONObject("payload")) }
            ResearchRecords.rows(catalog, WelfareSyncJobs.selected(prefs), WelfareSyncJobs.notes(prefs),
                ResearchRecords.policies(prefs), observations)
                .filter { it.state == ResearchRecords.State.WANT && it.policy.scope != ResearchRecords.Scope.DELETED }
        }.getOrElse { toast("暂时无法读取心愿，原数据未改动"); return }
        AlertDialog.Builder(this).setTitle("想要尝试 · ${rows.size} 项")
            .setItems(rows.map { it.key.title }.toTypedArray()) { _, i ->
                val item = rows[i].key
                ExperimentDialog.open(this, WelfareCatalog.Option(item.id, item.category, item.title, item.title.take(3)))
            }.setNegativeButton("关闭", null)
            .setNeutralButton("管理") { _, _ -> ResearchOverview.open(this, prefs, catalog) {} }.show()
    }

    private fun experimentQueue() {
        val rows = runCatching { archive.details(WelfareSync.REPO).filter { it.kind == "experiment" } }
            .getOrElse { toast("无法读取实验记录，原数据保留"); return }
        val pending = rows.count { !it.sent }
        val form = AlertDialog.Builder(this).setTitle("实验记录 · ${rows.size} 条")
            .setItems(rows.map { (if (it.sent) "已核验" else "本机") + " · " + it.title }.toTypedArray()) { _, i ->
                AlertDialog.Builder(this).setTitle(rows[i].title).setMessage(rows[i].description).setPositiveButton("关闭", null).show()
            }.setNegativeButton("关闭", null)
        if (pending > 0) form.setPositiveButton("上传 $pending 条") { _, _ -> uploadExperiments() }
        form.show()
    }

    private fun uploadExperiments() {
        if (archiving) return
        val credential = token
        if (credential.isBlank()) { toast("请先配置私有 mydiary 的权限"); settings(); return }
        val records = runCatching { archive.details(WelfareSync.REPO) }.getOrElse { toast("未读取到待上传记录"); return }
        if (records.any { it.kind != "experiment" && !it.sent }) { toast("有非实验数据，已停止上传"); return }
        archiving = true
        executor.execute {
            val result = runCatching { archive.sync(WelfareSync.REPO, Source(applicationContext, credential)) }
            runOnUiThread {
                archiving = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                toast(result.fold({ r -> "已确认 ${r.done} 条 · 剩余 ${r.remaining} 条；原记录保留" }, { "同步未完成，本机原记录保留" }))
            }
        }
    }

    private fun checkUpdates(menu: Boolean = false) {
        if (qaBuild) toast("这是独立 QA 版，不安装正式更新。请从测试构建重新下载。")
        else if (menu) updater.menu() else updater.checkAndUpdate()
    }

    private fun settings(returnEntry: String? = null) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        var dialog: AlertDialog? = null
        label(panel, updater.versionSummary())
        button(panel, if (qaBuild) "QA 版本说明" else "检查并更新 My Todo") { checkUpdates(menu = true) }
        button(panel, "从文件导入本地资料") {
            pickMigration {
                dialog?.setOnDismissListener(null)
                dialog?.dismiss()
            }
        }
        button(panel, "更新与本机错误日志") { bootApp.showDiagnostics(this) }
        button(panel, if (actionArchiveEnabled()) "关闭行动历史自动同步" else "开启行动历史同步") {
            dialog?.dismiss()
            configureActionHistory()
        }
        label(panel, "私有 My Diary", 18f)
        label(panel, "TXT、茧房和心愿复用原私有资料路径。Todo 不读取 Think 的凭据，需单独授权；本机待办不用登录。")
        val pat = EditText(this).apply {
            hint = "GitHub PAT"; isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        panel.addView(pat)
        if (vaultError) label(panel, "无法读取本机旧凭据，可重新设置。")
        else if (token.isNotBlank()) label(panel, "已配置。留空保存不会更改。")
        button(panel, "清除 Todo 本机凭据") {
            AlertDialog.Builder(this).setTitle("仅清除 Todo 的凭据？")
                .setMessage("待办、迁移记录和备份检查点均保留。")
                .setNegativeButton("取消", null).setPositiveButton("清除") { _, _ ->
                    if (saveCredential("")) { dialog?.dismiss(); show(screen) }
                }.show()
        }
        val d = AlertDialog.Builder(this).setTitle("设置").setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("关闭", null).setPositiveButton("保存", null).create()
        dialog = d
        d.setOnDismissListener {
            if (returnEntry in setOf(ThinkLastTab.BACKUP, ThinkLastTab.COMPUTER) && !migrationReading && !isFinishing && !isDestroyed)
                ThinkTabChrome.open(this, requireNotNull(returnEntry))
        }
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = pat.text.toString().trim()
            if (value.isEmpty() || saveCredential(value)) { d.dismiss(); show(screen); syncActionHistory() }
        }
    }

    private fun saveCredential(value: String): Boolean = runCatching {
        require(value.length <= 512 && value.none { it.isWhitespace() })
        if (value.isEmpty()) vault.delete("pat") else vault.write("pat", value)
        if (value != token) {
            txtPage?.close(); txtSource = null; bootApp.txtShelfCache.clear()
        }
        token = value; vaultError = false
    }.onFailure { toast("凭据未能保存，请重试") }.isSuccess

    private fun pickMigration(opening: () -> Unit) {
        if (migrationReading || archiving || WelfareSyncJobs.busy || horizonSyncing) {
            toast("正在处理已有资料，请稍后导入"); return
        }
        AlertDialog.Builder(this).setTitle("导入 My Think 的本地资料")
            .setMessage("选择之前导出的 My Think JSON。只导入本机记录，不删除原文，也不会自动上传。")
            .setNegativeButton("取消", null).setPositiveButton("选择导出文件") { _, _ ->
                opening()
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json"), MIGRATION_REQUEST)
            }.show()
    }

    @Deprecated("Used for Android SAF document picker.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != MIGRATION_REQUEST || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (uri.scheme != "content") return
        if (migrationReading || archiving || horizonSyncing || WelfareSyncJobs.busy) {
            toast("仍有同步操作，请等完成后再选同一文件")
            return
        }
        migrationReading = true
        val progress = AlertDialog.Builder(this).setTitle("核对并导入本机记录")
            .setMessage("原文件和云端都不会变动。").setCancelable(false).show()
        executor.execute {
            val result = runCatching {
                val raw = requireNotNull(contentResolver.openInputStream(uri)).use(TodoMigration::readJson)
                TodoMigration.importFrom(applicationContext, raw)
            }
            runOnUiThread {
                migrationReading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                result.fold({ imported ->
                    show(screen)
                    AlertDialog.Builder(this).setTitle("本机导入完成").setMessage(imported.summary())
                        .setPositiveButton("完成", null).show()
                }, { error ->
                    val message = when {
                        error.message.orEmpty().contains("冲突") -> "发现同一编号的不同记录。请先核对两端内容，保留原导出文件。"
                        error is java.io.IOException -> "无法读取或保存文件。请确认文件可读、手机有空间，再选同一份文件。"
                        else -> "文件不是可读取的 My Think 导出，或超出格式／大小限制。请选择正确的导出文件。"
                    }
                    AlertDialog.Builder(this).setTitle("本机导入未完成").setMessage(message)
                        .setPositiveButton("关闭", null).show()
                })
            }
        }
    }

    private companion object { const val MIGRATION_REQUEST = 9321 }

    private var horizonSyncing=false
    private var horizonMessage=""
    private fun syncHorizon(upload:Boolean){
        if(horizonSyncing)return
        if(token.isBlank()){toast("请先在设置里配置私有 My Diary 的 GitHub 凭据");return}
        val local=HorizonLocal(this)
        val snapshot=runCatching{local.state()}.getOrElse{
            toast("本机茧房历史无法读取，已保留原数据");return
        }
        val credentials=token
        horizonSyncing=true
        horizonMessage=if(upload)"正在上传标记…" else "正在下载卡片与标记…"
        if(screen==6)show(6)
        executor.execute{
            val result=runCatching{
                val cloud=HorizonCloud(applicationContext,credentials)
                val catalog=if(upload)null else cloud.catalog()
                val remote=if(upload)cloud.upload(snapshot.events,snapshot.remoteSeen) else cloud.read()
                require(remote.sha!=null||!snapshot.remoteSeen){"远端历史文件找不到，本机记录保留"}
                remote to catalog
            }
            runOnUiThread{
                if(isDestroyed||isFinishing)return@runOnUiThread
                horizonSyncing=false
                val merged=result.mapCatching{(remote,catalog)->
                    val latest=local.state()
                    val events=HorizonHistory.merge(latest.events,remote.events)
                    local.persist(HorizonLocal.State(events,remote.events,latest.remoteSeen||remote.sha!=null))
                    catalog?.let(local::saveCatalog)
                    if(upload)"上传已核对" else "下载完成"
                }
                horizonMessage=merged.getOrElse{
                    "同步未完成，本机保留："+(it.message?:"请重试").replace(credentials,"[凭据]").take(110)
                }
                if(screen==6)show(6)
            }
        }
    }
    private fun horizon(){
        val storage=getSharedPreferences("horizon_notes",MODE_PRIVATE)
        val local=HorizonLocal(this)
        val notes=runCatching{HorizonNotes.decode(storage.getString("notes",null)?:"[]")}.getOrElse{
            label(body,"本机记录无法读取，已保留原数据。",14f);return
        }
        val state=runCatching{local.state()}.getOrElse{
            label(body,"本机反应历史无法读取，已保留原数据。",14f);return
        }
        val facts=runCatching{local.catalog()}.getOrElse{
            label(body,"已保存的卡片无法读取，原文件保留。",14f)
            emptyList()
        }
        val byId=facts.associateBy{it.id}
        val latest=HorizonHistory.latest(state.events)
        val confirmedIds=state.confirmed.mapTo(hashSetOf()){it.id}
        val pending=state.events.count{it.id !in confirmedIds}
        val ordered=facts.map{it.asNote()}+notes
        val tools=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        body.addView(tools)
        tools.addView(diaryText("${facts.size} 条事实 · ${pending} 待上传",13f,colors.muted).apply{
            gravity=Gravity.CENTER_VERTICAL
        },LinearLayout.LayoutParams(0,dp(48),1f))
        fun choose(){
            if (ordered.isEmpty()) { toast("现在没有本机记录或已同步卡片"); return }
            AlertDialog.Builder(this).setTitle("茧房 · 全部记录")
                .setItems(ordered.map{(byId[it.id]?.topic?:it.kind.label)+" · "+it.title}.toTypedArray()){_,index->
                    val n=ordered[index];showHorizonNote(notes,n,byId[n.id])
                }.setNegativeButton("关闭",null).show()
        }
        tools.addView(diaryTap("列表","查看全部记录",13f){choose()},LinearLayout.LayoutParams(dp(46),dp(48)))
        tools.addView(diaryTap("同步","下载卡片、纠正线索和历史，或上传标记",13f){
            if(horizonSyncing)toast(horizonMessage) else AlertDialog.Builder(this).setTitle("茧房同步")
                .setItems(arrayOf("下载卡片与标记历史","上传标记历史")){_,i->syncHorizon(i==1)}
                .setNegativeButton("关闭",null).show()
        },LinearLayout.LayoutParams(dp(46),dp(48)))
        tools.addView(diaryTap("＋","新增本机记录",17f){
            val kinds=HorizonKind.entries
            AlertDialog.Builder(this).setTitle("添加哪种记录？")
                .setItems(kinds.map{it.label+"｜"+it.description}.toTypedArray()){_,index->editHorizon(notes,null,kinds[index])}
                .setNegativeButton("取消",null).show()
        },LinearLayout.LayoutParams(dp(38),dp(48)))
        if(horizonMessage.isNotBlank())label(body,horizonMessage,12f)
        if(state.events.isNotEmpty()) button(body, "标记历史 · " + state.events.size) {
            val names = ordered.associate { it.id to it.title }
            val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
            AlertDialog.Builder(this).setTitle("标记历史")
                .setItems(state.events.asReversed().map {
                    val at = if (it.time > 0) date.format(java.util.Date(it.time)) else "旧版导入"
                    at + " · " + (names[it.card] ?: "未关联卡片") + " · " + it.value.label
                }.toTypedArray(), null).setPositiveButton("关闭", null).show()
        }
        if (ordered.isEmpty()) {
            label(body, "星图暂无笔记或事实卡。", 16f)
            return
        }
        val nodes=ordered.mapIndexed{i,n->
            val marks=latest[n.id].orEmpty()
            val f=byId[n.id]
            WelfareGraphView.Node(i+1,n.title,f?.topic?:n.kind.label,
                marks.values.any{it.value.visible()},marks[HorizonAxis.ACTION]?.value==HorizonReaction.TRIED,f?.keyword.orEmpty())
        }
        var graph:WelfareGraphView?=null
        val surface=WelfareGraphView(this,nodes,nodes,explicitRelations=emptyList(),persistentSelection=true,centerSparse=true,quietOverview=true){id->
            id?.let{ordered.getOrNull(it-1)}?.let{showHorizonNote(notes,it,byId[it.id]){graph?.selectNode(null)}}
        }
        graph=surface
        surface.contentDescription="茧房星图，点击一颗星打开，缩放查看关键词；也可以用列表。"
        body.addView(surface,LinearLayout.LayoutParams(-1,0,1f))
    }
    private fun showHorizonNote(notes:List<HorizonNote>,note:HorizonNote,fact:HorizonFacts.Entry?,onClose:()->Unit={}){
        val local=HorizonLocal(this)
        val original=runCatching{local.state()}.getOrElse{toast("本机历史无法读取，未改动");return}
        val originalMarks=HorizonHistory.latest(original.events)[note.id].orEmpty()
        val view=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(8))
        }
        label(view,(fact?.topic?:note.kind.label)+"\n\n"+note.detail,16f)
        listOfNotNull(fact?.source,fact?.extraSource).forEachIndexed{i,url->
            button(view,if(fact?.extraSource==null)"查看出处" else "查看出处 ${i+1}"){
                runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)))}
                    .onFailure{toast("无法打开出处")}
            }
        }
        button(view,"把这条线索变成行动"){
            val edit=EditText(this).apply{hint="具体要学或验证什么？";setText(note.title.take(TodoTaskList.MAX_TITLE))}
            val prompt=AlertDialog.Builder(this).setTitle("新建学习或验证行动").setView(edit)
                .setNegativeButton("取消",null).setPositiveButton("加入待办",null).show()
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                val draft=edit.text.toString().trim()
                if(draft.length !in 1..TodoTaskList.MAX_TITLE){edit.error="请填 1 至 280 字";return@setOnClickListener}
                runCatching{tasks.capture(draft)}.onSuccess{prompt.dismiss();toast("已加入待办")}.onFailure{edit.error="未能保存"}
            }
        }
        val choices=HorizonAxis.entries.associateWith{axis->
            label(view,axis.label,14f)
            val previous=originalMarks[axis]?.value
            val options=HorizonReaction.choices(axis,previous==HorizonReaction.OLD_KNOWN).sortedBy{it.visible()}
            val control=android.widget.Spinner(this).apply{
                adapter=android.widget.ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,options.map{it.label})
                setSelection(options.indexOfFirst{it==previous}.coerceAtLeast(0))
                contentDescription=axis.label
                minimumHeight=dp(48)
            }
            view.addView(control,LinearLayout.LayoutParams(-1,-2))
            options to control
        }
        val entries=original.events.filter{it.card==note.id}.asReversed()
        if(entries.isNotEmpty())button(view,"看变化历史 · ${entries.size} 次"){
            val date=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
            AlertDialog.Builder(this).setTitle("标记历史")
                .setItems(entries.map{
                    (if(it.time==0L)"旧版导入" else date.format(java.util.Date(it.time)))+
                        " · "+it.value.axis.label+"："+it.value.label
                }.toTypedArray(),null).setPositiveButton("关闭",null).show()
        }
        val builder=AlertDialog.Builder(this).setTitle(note.title)
            .setView(ScrollView(this).apply{addView(view)})
            .setNegativeButton("取消",null).setPositiveButton("保存",null)
        if(fact==null)builder.setNeutralButton("编辑"){_,_->editHorizon(notes,note,note.kind)}
        val dialog=builder.create();dialog.setOnDismissListener{onClose()};dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val result=runCatching{
                val now=local.state()
                val changes=choices.mapNotNull{(axis,selection)->
                    val v=selection.first[selection.second.selectedItemPosition]
                    val before=originalMarks[axis]?.value
                    if(v==before||(before==null&&!v.visible()))null
                    else HorizonEvent(java.util.UUID.randomUUID().toString(),note.id,v,System.currentTimeMillis())
                }
                if(changes.isNotEmpty())local.persist(now.copy(events=HorizonHistory.merge(now.events,changes)))
            }
            result.onSuccess{dialog.dismiss();if(screen==6)show(6)}
                .onFailure{toast("标记未保存，原记录保留")}
        }
    }
    private fun editHorizon(current:List<HorizonNote>,old:HorizonNote?,kind:HorizonKind){
        val editor=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(8))
        }
        val title=android.widget.EditText(this).apply{
            hint="标题";setSingleLine(true);setText(old?.title.orEmpty())
            filters=arrayOf(android.text.InputFilter.LengthFilter(120))
        }
        val detail=android.widget.EditText(this).apply{
            hint=kind.prompt;gravity=Gravity.TOP;minLines=3;maxLines=6
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(old?.detail.orEmpty())
            filters=arrayOf(android.text.InputFilter.LengthFilter(2000))
        }
        editor.addView(title);editor.addView(detail)
        val dialog=AlertDialog.Builder(this).setTitle(kind.label)
            .setView(editor).setNegativeButton("取消",null).setPositiveButton("保存",null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val heading=title.text.toString().trim()
            val bodyText=detail.text.toString().trim()
            if(heading.isEmpty()){title.error="请填标题";return@setOnClickListener}
            if(bodyText.isEmpty()){detail.error="请填内容";return@setOnClickListener}
            val note=HorizonNote(old?.id?:java.util.UUID.randomUUID().toString(),kind,heading,bodyText)
            val next=HorizonNotes.upsert(current,note)
            val storage=getSharedPreferences("horizon_notes",MODE_PRIVATE)
            val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.isEnabled=false
            executor.execute{
                val saved=runCatching{storage.edit().putString("notes",HorizonNotes.encode(next)).commit()}.getOrDefault(false)
                runOnUiThread{
                    if(isDestroyed||isFinishing)return@runOnUiThread
                    if(saved){dialog.dismiss();if(screen==6)show(6)}
                    else {save.isEnabled=true;toast("保存失败，原记录未改动")}
                }
            }
        }
    }
 }
