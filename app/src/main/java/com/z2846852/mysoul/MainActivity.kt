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
    private val tasks by lazy { TodoTaskStore(this) }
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
    private var openStart=0
    private var actionLane=PlanLane.ALL
    private var openSearch=""
    private var historySearch=""
    private var historyStart=0
    private var historyFilter: TodoStatus? = null
    private var historyScrollY=0
    private var actionSyncing = false
    private var actionSyncMessage = ""
    private var actionSyncSummary: TextView? = null
    private val toolbox by lazy { TodoToolbox(this, ::openTool) }
    private var quickDraft = ""
    private var homeScroll: ScrollView? = null
    private val qaBuild get() = packageName.endsWith(".qa")

    override fun onCreate(state: Bundle?) {
        val discard = bootApp.discardSavedState()
        super.onCreate(if (discard) null else state)
        quickDraft = if (discard) "" else state?.getString("quick_action_draft").orEmpty()
        toolbox.query = if(discard) "" else state?.getString("tool_query").orEmpty()
        toolbox.group = if(discard) null else state?.getString("tool_group")?.let{v -> TodoToolCatalog.Group.values().firstOrNull{it.name==v}}
        toolbox.onlyPins = !discard && state?.getBoolean("tool_pins") == true
        if (!discard && state!=null) {
            actionLane=PlanLane.entries.find { it.name==state.getString("action_lane") } ?: PlanLane.ALL
            openSearch=state.getString("action_query").orEmpty()
            openStart=state.getInt("action_start",0).coerceAtLeast(0)
        }
        updater.recordInstalledVersion()
        token = runCatching { vault.read("pat").orEmpty() }.getOrElse { vaultError = true; "" }
        val next = intent.getStringExtra(ThinkTabChrome.MAIN_EXTRA)?.takeIf(ThinkLastTab::valid)
        val from = intent.getStringExtra(ThinkTabChrome.SETTINGS_EXTRA)?.takeIf(ThinkLastTab::valid)
        val entry = next ?: if (from != null || discard) ThinkLastTab.main(0) else ThinkLastTab.read(this)
        show(ThinkLastTab.mainIndex(entry))
        if(!discard && state!=null)restoreActionSurface(state)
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
        saveActionSurface(outState)
        outState.putString("quick_action_draft", quickDraft)
        outState.putString("tool_query", toolbox.query)
        outState.putString("tool_group", toolbox.group?.name)
        outState.putBoolean("tool_pins", toolbox.onlyPins)
        outState.putString("action_lane",actionLane.name)
        outState.putString("action_query",openSearch)
        outState.putInt("action_start",openStart)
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
        screen = next.takeIf { it in listOf(0, 6, 7, 8) } ?: 0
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
            root.addView(ThinkTabChrome.header(this, if (qaBuild) "My Todo QA" else "My Todo",
                { settings() }, { checkUpdates() }, if (screen == 0) null else { { show(0) } }))
            // The installed/previous versions remain available together in Settings.
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (screen == 0 || screen == 8) {
            val scroll = ScrollView(this).apply { isFillViewport = true; addView(body) }
            homeScroll = if(screen==0) scroll else null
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
            8 -> {
                TodoDesign.mast(this, body, "MY TODO   /   工具", "工具箱", "找一个工具，或把常用的固定下来。")
                toolbox.render(body)
            }
            else -> {
                val date=java.text.SimpleDateFormat("M 月 d 日 · EEEE", java.util.Locale.SIMPLIFIED_CHINESE).format(java.util.Date())
                TodoDesign.mast(this, body, date, "今天", "")
                home()
            }
        }
    }

    private fun openTool(target:TodoToolCatalog.Target) {
        when(target){
            TodoToolCatalog.Target.TODAY -> show(0)
            TodoToolCatalog.Target.HISTORY -> { historyStart=0; showTodoHistory() }
            TodoToolCatalog.Target.WISHES -> WelfareBoard(this,prefs) {}.open()
            TodoToolCatalog.Target.WANTS -> showWants()
            TodoToolCatalog.Target.EXPERIMENTS -> ResearchOverview.open(this,prefs,WelfareHistory.catalog(this,prefs)) {}
            TodoToolCatalog.Target.EXPERIMENT_LOG -> experimentQueue()
            TodoToolCatalog.Target.COCOON -> show(6)
            TodoToolCatalog.Target.BOOKS -> show(7)
            TodoToolCatalog.Target.BACKUP -> ThinkTabChrome.open(this,ThinkLastTab.BACKUP)
            TodoToolCatalog.Target.COMPUTER -> ThinkTabChrome.open(this,ThinkLastTab.COMPUTER)
            TodoToolCatalog.Target.STORAGE -> startActivity(Intent(this,StorageInventoryActivity::class.java))
            TodoToolCatalog.Target.IMPORT -> pickMigration {}
            TodoToolCatalog.Target.SETTINGS -> settings()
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
        val ui=ActionListViews(this)
        val today=java.time.LocalDate.now()
        val inbox=ui.box(body)
        inbox.addView(ui.text("快速记录",18f,colors.text,true))
        inbox.addView(ui.text(when(actionLane){PlanLane.TODAY -> "记到今天；不需要先填细节。";PlanLane.UPCOMING -> "记到明天；之后可选其他日期。";else -> "先记下来，想好哪天做再安排。"},13f,colors.muted))
        ui.spacer(inbox,7)
        val capture=ui.row().apply { background=ui.surface(colors.bg,14,colors.line);setPadding(dp(8),0,dp(3),0) }
        inbox.addView(capture)
        val title = EditText(this).apply {
            isSingleLine=true;hint="记一件要做的事";contentDescription="快速添加待办标题"
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            filters=arrayOf(android.text.InputFilter.LengthFilter(TodoTaskList.MAX_TITLE))
            background=null;setTextColor(colors.text);setHintTextColor(colors.muted);textSize=16f;minimumHeight=dp(52)
            setText(quickDraft)
            addTextChangedListener(object:android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,a:Int){}
                override fun onTextChanged(s:CharSequence?,st:Int,b:Int,c:Int){quickDraft=s?.toString().orEmpty()}
                override fun afterTextChanged(s:android.text.Editable?){}
            })
        }
        capture.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        fun add(){
            val value=title.text.toString().trim()
            if(value.isEmpty()){title.error="请输入待办标题";return}
            runCatching { tasks.capture(value, when(actionLane){PlanLane.TODAY -> java.time.LocalDate.now().toString();PlanLane.UPCOMING -> java.time.LocalDate.now().plusDays(1).toString();else -> null}) }
                .onSuccess {
                    getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(title.windowToken,0)
                    title.setText("");openStart=0;openSearch=""
                    refreshHome()
                    body.announceForAccessibility("已记入待办："+value)
                }.onFailure { title.error="未保存，原稿保留，请重试" }
        }
        title.setOnEditorActionListener{_,action,_->if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){add();true}else false}
        capture.addView(ui.ctl("添加","添加待办",colors.green,colors.bg){add()},LinearLayout.LayoutParams(-2,-2))
        val daily=ui.box(body)
        val data=runCatching{tasks.counts()}.getOrElse{label(daily,"本机清单无法读取，原内容未改动。");return}
        val toolbar=ui.row();daily.addView(toolbar)
        toolbar.addView(ui.text("行动清单",19f,colors.text,true),LinearLayout.LayoutParams(0,-2,1f))
        toolbar.addView(ui.ctl("搜索","搜索待办",colors.panel,colors.green){ui.search("待办",openSearch){openSearch=it;openStart=0;refreshHome()}})
        toolbar.addView(ui.ctl("历史","打开行动历史",colors.panel,colors.muted){historyStart=0;historyScrollY=0;showTodoHistory()})
        ui.lanes(daily,actionLane){actionLane=it;openStart=0;refreshHome()}
        val total=tasks.matching(actionLane,null,openSearch,today)
        openStart=pageStart(openStart,total)
        val entries=tasks.plannedPage(actionLane,null,openSearch,today,openStart)
        if(openSearch.isNotEmpty()){
            daily.addView(ui.ctl("「"+openSearch+"」 · 清除搜索","清除待办搜索",colors.selected,colors.green){
                openSearch="";openStart=0;refreshHome()})
        }
        val explanation=when(actionLane){
            PlanLane.ALL -> "全部待办"
            PlanLane.TODAY -> "今天和之前没做完的计划"
            PlanLane.UPCOMING -> "从明天起，按计划日期排列"
            PlanLane.INBOX -> "还没有定日期的事"
        }
        daily.addView(ui.text(explanation+" · "+total,12f,colors.muted).apply {setPadding(0,dp(12),0,dp(6))})
        if(entries.isEmpty()){
            val empty=when {
                openSearch.isNotEmpty()->"没有匹配的待办。"
                actionLane==PlanLane.TODAY->"今天还没有计划。"
                actionLane==PlanLane.UPCOMING->"还没有以后要做的计划。"
                actionLane==PlanLane.INBOX->"没有未安排的待办。"
                else->"现在没有待办。"
            }
            daily.addView(ui.text(empty,16f,colors.text,true))
            daily.addView(ui.text(when {
                openSearch.isNotEmpty()->"可清除搜索，或换一个标题、备注中的词。"
                actionLane==PlanLane.TODAY->"在上面记一件，或到「全部」给已有待办选今天。"
                actionLane==PlanLane.UPCOMING->"点开一条待办，在「计划日期」选明天或其他日期。"
                else->"哪怕只写几个字，也可以先存到本机。"
            },13f,colors.muted).apply{setPadding(0,dp(4),0,dp(10))})
        }
        entries.forEach{entry->ui.actionRow(daily,entry,today){editTask(entry.task)}}
        pageControls(daily,total,openStart){openStart=it;show(0)}
        val history=ui.box(body)
        history.addView(ui.ctl("行动历史 · "+data.history,"行动历史 · "+data.history,colors.bg,colors.text){
            historyStart=0;historyScrollY=0;showTodoHistory()})
        actionSyncSummary=ui.text(actionFooter(data.pending),12f,colors.muted).also{it.setPadding(0,dp(8),0,0);history.addView(it)}
    }

    private fun actionFooter(pending:Int):String = when {
        pending>0 && actionArchiveEnabled() && !qaBuild -> "结果已存本机 · "+actionStatus(pending)
        else -> "完成、没做和备注都保存在本机。"
    }

    private var editorTask:TodoTask?=null
    private var editorIsHistory=false
    private var editorView:TodoTaskEditor?=null

    private fun clearActiveEditor(){editorTask=null;editorIsHistory=false;editorView=null}

    private fun saveActionSurface(out:Bundle){
        out.putInt("outcome_start",historyStart);out.putInt("outcome_scroll",historyScrollY)
        out.putString("outcome_filter",historyFilter?.name);out.putString("outcome_query",historySearch)
        out.putBoolean("outcome_show",todoHistory?.isShowing==true)
        editorView?.draft()?.let { draft ->
            editorTask?.let { out.putString("outcome_base",TodoTaskList.json(it).toString());out.putBundle("outcome_draft",draft)
                out.putBoolean("outcome_return",editorIsHistory) }
        }
    }

    private fun restoreActionSurface(state:Bundle){
        historyStart=state.getInt("outcome_start",0).coerceAtLeast(0);historyScrollY=state.getInt("outcome_scroll",0).coerceAtLeast(0)
        historyFilter=TodoStatus.entries.find{it!=TodoStatus.OPEN && it.name==state.getString("outcome_filter")}
        historySearch=state.getString("outcome_query").orEmpty()
        val original=state.getString("outcome_base")?.let { runCatching{TodoTaskList.task(org.json.JSONObject(it))}.getOrNull() }
        if(original!=null && state.getBundle("outcome_draft")!=null){
            // Use the ORIGINAL pre-edit value: restoring a draft over a newer external update must fail, not overwrite.
            editTask(original,state.getBoolean("outcome_return"),state.getBundle("outcome_draft"))
        }else if(state.getBoolean("outcome_show"))showTodoHistory()
    }

    private fun editTask(task:TodoTask, fromHistory:Boolean=false, draft:Bundle?=null) {
        editorTask=task;editorIsHistory=fromHistory
        val editor=TodoTaskEditor(this,tasks,task);editorView=editor
        editor.open(draft,
            afterSave={clearActiveEditor();if(screen==0)refreshHome();if(fromHistory)showTodoHistory();syncActionHistory()},
            afterCancel={clearActiveEditor();if(fromHistory)showTodoHistory()},
            deleteOpen={ val entered=editor.draft();AlertDialog.Builder(this).setTitle("删除本机待办？").setMessage("已归档的行动历史不会删除。")
                .setNegativeButton("取消"){_,_->editTask(task,fromHistory,entered)}.setOnCancelListener{editTask(task,fromHistory,entered)}.setPositiveButton("删除"){_,_->
                    clearActiveEditor();runCatching{tasks.removeOpen(task.id,task)}.onFailure{toast("行动已变动，未删除")};if(screen==0)refreshHome()
                }.show() })
    }

    private fun pageStart(start:Int,total:Int)=start.coerceIn(0,(total-1).coerceAtLeast(0)/TodoTaskStore.PAGE*TodoTaskStore.PAGE)
    private fun pageControls(panel:LinearLayout,total:Int,at:Int,go:(Int)->Unit) {
        if(total<=TodoTaskStore.PAGE)return
        val nav=LinearLayout(this).also{panel.addView(it)}
        if(at>0) shortcut(nav,"上一页"){go((at-TodoTaskStore.PAGE).coerceAtLeast(0))}
        label(nav,"${at+1}–${(at+TodoTaskStore.PAGE).coerceAtMost(total)} / $total")
        if(total-at>TodoTaskStore.PAGE) shortcut(nav,"下一页"){go(at+TodoTaskStore.PAGE)}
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
        val data = runCatching { tasks.counts() }.getOrElse { toast("历史暂时无法读取，原数据保留"); return }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(8))
        }
        label(panel, actionFooter(data.pending))
        val kinds = LinearLayout(this).also { panel.addView(it) }
        shortcut(kinds, if (historyFilter == null) "✓ 全部" else "全部") { historyStart=0; historyScrollY=0; historyFilter = null; showTodoHistory() }
        shortcut(kinds, if (historyFilter == TodoStatus.DONE) "✓ 已完成" else "已完成") {
            historyStart=0; historyScrollY=0; historyFilter = TodoStatus.DONE; showTodoHistory()
        }
        shortcut(kinds, if (historyFilter == TodoStatus.CLOSED) "✓ 未完成" else "未完成") {
            historyStart=0; historyScrollY=0; historyFilter = TodoStatus.CLOSED; showTodoHistory()
        }
        val ui=ActionListViews(this)
        panel.addView(ui.ctl(if(historySearch.isBlank())"搜索历史标题或备注" else "关键词 · "+historySearch,"搜索行动历史",colors.panel,colors.green){
            ui.search("历史",historySearch){historySearch=it;historyStart=0;historyScrollY=0;showTodoHistory()}
        })
        val today=java.time.LocalDate.now()
        val total=tasks.matching(null,historyFilter,historySearch,today)
        historyStart=pageStart(historyStart,total)
        val rows=tasks.plannedPage(null,historyFilter,historySearch,today,historyStart)
        if (rows.isEmpty()) label(panel, "这个状态暂时没有记录。")
        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        rows.forEach { (item,_,waiting) ->
            val changed = item.resolvedAt?.let { date.format(java.util.Date(it)) } ?: "没有记录时间"
            val pending = if (waiting && actionArchiveEnabled() && !qaBuild) " · 待同步" else ""
            button(panel, item.title + "\n" + item.status.label + " · " + changed + pending + (if(item.note.isBlank()) "" else "\n"+item.note)) {
                todoHistory?.dismiss()
                editTask(item, fromHistory = true)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(4)) }
        }
        pageControls(panel,total,historyStart){historyStart=it;historyScrollY=0;showTodoHistory()}
        if (data.pending!=0 && !qaBuild) {
            button(panel, if (actionArchiveEnabled()) "同步私有 My Diary" else "开启行动历史同步") {
                if (actionArchiveEnabled()) {
                    if (token.isBlank()) { todoHistory?.dismiss(); settings() } else syncActionHistory()
                } else configureActionHistory()
            }
        }
        val scroller=ScrollView(this).apply{addView(panel)}
        val restore=historyScrollY
        val d = AlertDialog.Builder(this).setTitle("行动历史")
            .setView(scroller).setPositiveButton("关闭",null).create()
        todoHistory = d
        d.setOnDismissListener { if (todoHistory === d) todoHistory = null }
        d.show()
        scroller.post { if(todoHistory===d){ scroller.scrollTo(0,restore);scroller.setOnScrollChangeListener { _,_,y,_,_->historyScrollY=y } } }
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
        val data = runCatching { tasks.counts() }.getOrNull() ?: return
        actionSyncSummary?.text = actionFooter(data.pending)
    }

    private fun syncActionHistory() {
        val credentials = token
        if (qaBuild || actionSyncing || !actionArchiveEnabled() || credentials.isBlank()) return
        val pending = runCatching { tasks.counts().pending }.getOrDefault(0)
        if (pending==0) return
        actionSyncing = true
        actionSyncMessage = ""
        updateActionSyncSummary()
        if (todoHistory?.isShowing == true) showTodoHistory()
        executor.execute {
            val result = runCatching {
                val remote = TodoHistoryCloud(applicationContext, credentials)
                LinkedResultSync.drain(tasks,remote){actionArchiveEnabled() && credentials==token}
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
        fun records():List<ResearchRecords.Row> {
            val observations=archive.entries("experiment").map{ExperimentRecord.parse(it.getJSONObject("payload"))}
            return ResearchRecords.rows(WelfareHistory.catalog(this,prefs),WelfareSyncJobs.selected(prefs),
                WelfareSyncJobs.notes(prefs),ResearchRecords.policies(prefs),observations)
                .filter{it.policy.scope != ResearchRecords.Scope.DELETED}
        }
        val page=DiscoveryQueue(this)
        var wanted=emptyMap<String,ResearchRecords.Row>()
        fun selectNew(then:()->Unit) {
            var options=emptyMap<String,ResearchRecords.Row>()
            page.show("心愿 / 发现","挑选心愿","这里是可选目录，不是你已许下的心愿。只有亲自加入的项目才会进入待尝试。",
                "搜标题或分类","没有尚未探索的候选。已处理的项目保留在心愿星图。",{
                    options=records().filter{it.state==ResearchRecords.State.UNEXPLORED}.associateBy{it.key.stable}
                    options.map{(id,r)-> DiscoveryQueue.Card(id,r.key.title,r.key.category,r.note,r.key.category)}
                },{emptyList()}){card,reload->
                    val r=options[card.identity] ?: return@show
                    AlertDialog.Builder(this).setTitle(r.key.title).setMessage("加入「想要尝试」？这不会点亮星星，也不会把它记成已体验。")
                        .setNegativeButton("取消",null).setPositiveButton("加入心愿"){_,_->
                            runCatching {
                                val current=records().firstOrNull{it.key==r.key && it.state==ResearchRecords.State.UNEXPLORED}
                                    ?: error("changed")
                                ResearchRecords.save(prefs,mapOf(current.key to current.policy.copy(state=ResearchRecords.State.WANT)))
                            }.onSuccess{then();reload();toast("已加入想要尝试")}
                                .onFailure{toast("内容已变更或保存失败，请重新选择");reload()}
                        }.show()
                }
        }
        page.show("探索 / 心愿","想要尝试","先收藏感兴趣的事。准备行动时，点开心愿写下假设；尝试后再补实际结果。",
            "搜心愿、分类或备注","还没有待尝试的心愿。点「挑选心愿」，从目录加入你真正想试的项目。",{
                wanted=records().filter{it.state==ResearchRecords.State.WANT}.associateBy{it.key.stable}
                wanted.map{(id,r)->DiscoveryQueue.Card(id,r.key.title,r.key.category,
                    r.note.ifBlank { if(r.experiments.isEmpty()) "尚无实验 · 点开记录第一次尝试" else "已有 ${r.experiments.size} 条实验 · 点开继续记录" },r.key.category)}
            },{
                listOf(DiscoveryQueue.Command("挑选心愿"){done->selectNew(done)},
                    DiscoveryQueue.Command("心愿星图"){done->WelfareBoard(this,prefs,done).open()},
                    DiscoveryQueue.Command("管理记录"){done->ResearchOverview.open(this,prefs,WelfareHistory.catalog(this,prefs),done)})
            }){card,reload->
                val item=wanted[card.identity]?.key ?: return@show
                ExperimentDialog.open(this,WelfareCatalog.Option(item.id,item.category,item.title,item.title.take(3)),reload)
            }
    }

    private fun experimentQueue() {
        DiscoveryQueue(this).show("探索 / 实验","实验记录","这里并排保留待验证的假设和实际结果。记录先存在本机，只有点上传才会发送到私人 My Diary。",
            "搜实验、日期或结果","还没有实验记录。打开心愿，选一个想尝试的项目，就可以先写假设。",{
                archive.details(WelfareSync.REPO).filter{it.kind=="experiment"}.map{record->
                    val group=if(record.sent)"已核验" else "待上传"
                    DiscoveryQueue.Card(record.path,record.title.ifBlank{"未命名记录"},
                        "$group · ${record.capturedAt.take(10)}",record.description,group)
                }
            },{rows->
                val pending=rows.count{it.group=="待上传"}
                buildList{
                    add(DiscoveryQueue.Command("去看心愿"){showWants()})
                    if(pending>0)add(DiscoveryQueue.Command("上传 $pending 条"){done->uploadExperiments(done)})
                }
            }){card,_->
                val detail=runCatching{archive.preview(card.identity)}.getOrElse{"无法读取这条记录，原文保留。"}
                AlertDialog.Builder(this).setTitle(card.title).setMessage(detail).setPositiveButton("关闭",null).show()
            }
    }

    private fun uploadExperiments(onUpdated:()->Unit = {}) {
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
                onUpdated()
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
        button(panel, "数据与权限说明") { TodoDataGuide.show(this) }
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
    private val horizonDeskState = HorizonDesk.State()
    private fun horizon() {
        val storage = getSharedPreferences("horizon_notes", MODE_PRIVATE)
        val local = HorizonLocal(this)
        val notes = runCatching { HorizonNotes.decode(storage.getString("notes", null) ?: "[]") }.getOrElse {
            label(body, "本机记录无法读取，已保留原数据。", 14f); return
        }
        val state = runCatching { local.state() }.getOrElse {
            label(body, "本机标记历史无法读取，已保留原数据。", 14f); return
        }
        val catalog = runCatching { local.catalog() }
        val cards = HorizonFilter.cards(notes, catalog.getOrDefault(emptyList()), state.events)
        val confirmed = state.confirmed.mapTo(hashSetOf()) { it.id }
        val message = if (catalog.isFailure) "已保存的同步卡片未能读取，本机手记仍可查看。原数据保留。" else horizonMessage
        HorizonDesk(this, body, horizonDeskState, cards, state.events,
            state.events.count { it.id !in confirmed }, message, horizonSyncing,
            add = {
                val kinds = HorizonKind.entries
                AlertDialog.Builder(this).setTitle("这条线索属于哪一类？")
                    .setItems(kinds.map { it.label + "｜" + it.description }.toTypedArray()) { _, i -> editHorizon(notes, null, kinds[i]) }
                    .setNegativeButton("取消", null).show()
            },
            sync = ::syncHorizon,
            open = { card, close -> showHorizonNote(notes, card.note, card.source, close) }
        ).render()
    }

    private fun showHorizonNote(notes:List<HorizonNote>,note:HorizonNote,fact:HorizonFacts.Entry?,onClose:()->Unit={}){
        val local=HorizonLocal(this)
        val original=runCatching{local.state()}.getOrElse{toast("本机历史无法读取，未改动");return}
        val originalMarks=HorizonHistory.latest(original.events)[note.id].orEmpty()
        val view=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(8))
        }
        label(view, (if (fact == null) "本机手记" else "同步卡片") + "  /  " + (fact?.topic ?: note.kind.label), 14f)
        label(view, note.detail, 18f)
        label(view, "来源可以打开核对。下面的标记只代表你自己的判断，不会改写卡片。", 13f)
        listOfNotNull(fact?.source,fact?.extraSource).forEachIndexed{i,url->
            button(view,if(fact?.extraSource==null)"查看出处" else "查看出处 ${i+1}"){
                runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)))}
                    .onFailure{toast("无法打开出处")}
            }
        }
        val actionButton=Button(this).apply {
            fun linked()=tasks.find(TodoTaskList.cocoonId(note.id))
            fun caption(){text=if(linked()!=null) "打开这条线索的行动" else "把这条线索变成行动"}
            caption();isAllCaps=false
            setOnClickListener {
                val task=linked()
                if(task!=null) TodoTaskEditor(this@MainActivity,tasks,task).open(afterSave={caption();syncActionHistory()})
                else {
                    val edit=EditText(this@MainActivity).apply{hint="具体要学或验证什么？";setText(note.title.take(TodoTaskList.MAX_TITLE))}
                    val prompt=AlertDialog.Builder(this@MainActivity).setTitle("新建学习或验证行动").setView(edit)
                        .setNegativeButton("取消",null).setPositiveButton("加入待办",null).show()
                    prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener save@{
                        val draft=edit.text.toString().trim()
                        if(draft.length !in 1..TodoTaskList.MAX_TITLE){edit.error="请填 1 至 280 字";return@save}
                        runCatching{tasks.captureCocoon(note.id,draft)}.onSuccess{prompt.dismiss();caption();toast("行动已保存")}
                            .onFailure{edit.error="未能保存"}
                    }
                }
            }
        }
        view.addView(actionButton)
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
            // Re-read in the write operation; an open card must not overwrite a newer note.
            val storage=getSharedPreferences("horizon_notes",MODE_PRIVATE)
            val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.isEnabled=false
            executor.execute{
                val saved=runCatching{
                    val latest=HorizonNotes.decode(storage.getString("notes",null)?:"[]")
                    if (old != null && latest.find { it.id == old.id } != old) return@runCatching false
                    storage.edit().putString("notes",HorizonNotes.encode(HorizonNotes.upsert(latest,note))).commit()
                }.getOrDefault(false)
                runOnUiThread{
                    if(isDestroyed||isFinishing)return@runOnUiThread
                    if(saved){dialog.dismiss();if(screen==6)show(6)}
                    else {save.isEnabled=true;toast("保存失败，原记录未改动")}
                }
            }
        }
    }
 }
