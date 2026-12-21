package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal class WelfareBoard(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val onClose: () -> Unit
) {
    private enum class Mode(val title: String) { STARS("星图"), GRID("相册"), LIST("列表") }
    private var catalog = localCatalog()
    private var selected = WelfareSyncJobs.selected(prefs)
    private var notes = WelfareSyncJobs.notes(prefs)
    private var mode = Mode.values().firstOrNull { it.name == prefs.getString("welfare_mode", null) } ?: Mode.STARS
    private var columns = prefs.getInt("welfare_columns", 3).coerceIn(2, 6)
    private var selectedOnly = false
    private var category: String? = null
    private val bg = Color.rgb(13, 17, 31)
    private val panel = Color.rgb(29, 34, 56)
    private val line = Color.rgb(62, 70, 107)
    private val ink = Color.rgb(240, 241, 255)
    private val muted = Color.rgb(186, 195, 225)
    private val lavender = Color.rgb(192, 175, 255)
    private lateinit var dialog: Dialog
    private lateinit var host: LinearLayout
    private lateinit var status: TextView
    private lateinit var syncStatus: TextView
    private lateinit var actions: LinearLayout
    private var graph: WelfareGraphView? = null
    private var starTitle: TextView? = null
    private var starMeta: TextView? = null
    private var starEdit: TextView? = null
    private var scroll: ScrollView? = null
    private var listContent: LinearLayout? = null
    private val syncObserver = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!::dialog.isInitialized || !dialog.isShowing) return@OnSharedPreferenceChangeListener
        if (key == WelfareSyncJobs.STATUS) showSyncStatus()
        if (key == WelfareSyncJobs.REFRESH) {
            val fresh = localCatalog()
            val changedCatalog = catalog != fresh
            catalog = fresh
            selected = WelfareSyncJobs.selected(prefs)
            notes = WelfareSyncJobs.notes(prefs)
            if (category?.let { it !in categories() } == true) category = null
            if (changedCatalog) redraw() else refreshContent()
            showSyncStatus()
        }
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
    private fun round(color: Int, border: Int = line) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(13).toFloat(); setStroke(dp(1), border)
    }
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float, tone: Int = ink) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(tone)
    }
    private fun button(value: String, active: Boolean = false, onClick: () -> Unit) =
        text(value, 14f, if (active) ink else muted).apply {
            minHeight = dp(44); gravity = Gravity.CENTER; setPadding(dp(6), 0, dp(6), 0)
            background = round(if (active) Color.rgb(65, 51, 111) else panel)
            isSelected = active
            setOnClickListener { onClick() }
        }
    private fun addButton(row: LinearLayout, button: View) =
        row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })

    fun open() {
        dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val outer = column().apply { setBackgroundColor(bg) }
        val header = column().apply { setPadding(dp(12), dp(8), dp(12), dp(6)) }
        outer.addView(header)
        val headline = row()
        header.addView(headline)
        headline.addView(button("返回") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(63), -2))
        headline.addView(text("我的福利星球", 22f).apply {
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        headline.addView(button("首页") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(54), -2))
        status = text("", 13f, lavender)
        headline.addView(status)
        actions = column()
        header.addView(actions)
        val syncRow = row()
        header.addView(syncRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        addButton(syncRow, button("拉取") { synchronize(upload = false) })
        addButton(syncRow, button("上传") { synchronize(upload = true) })
        addButton(syncRow, button("历史星图") { openHistory() })
        addButton(syncRow, button("资料总览") { openResearch() })
        syncStatus = text("", 11f, muted).apply { setPadding(dp(3), dp(4), dp(3), 0) }
        header.addView(syncStatus)
        host = column()
        outer.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(outer)
        dialog.setOnDismissListener {
            prefs.unregisterOnSharedPreferenceChangeListener(syncObserver)
            onClose()
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        prefs.registerOnSharedPreferenceChangeListener(syncObserver)
        WelfareHistory.capture(activity, prefs)
        redraw()
        showSyncStatus()
        WelfareSyncJobs.prepareBoard(activity)
    }

    private fun localCatalog(): List<WelfareCatalog.Option> =
        WelfareSync(activity.applicationContext, prefs, "").cachedCatalog()?.map {
            WelfareCatalog.Option(it.id, it.category, it.title, it.keyword?.take(3)?.takeIf(String::isNotBlank) ?: it.title.take(3))
        } ?: WelfareCatalog.options

    private fun categories() = catalog.map { it.category }.distinct()
    private fun updateStatus() { status.text = "已点亮 ${selected.size}/${catalog.size}" }
    private fun options() = catalog.filter { (category == null || it.category == category) && (!selectedOnly || it.id in selected) }
    private fun note(id: Int) = notes[id].orEmpty()
    private fun asStar(item: WelfareCatalog.Option) =
        WelfareGraphView.Node(item.id, item.title, item.category, item.id in selected, note(item.id).isNotBlank(), item.keyword)
    private fun stars() = options().map(::asStar)

    private fun showSyncStatus() {
        syncStatus.text = prefs.getString(WelfareSyncJobs.STATUS, null)
            ?: "私有 mydiary · 编辑先保存在本机"
    }

    private fun synchronize(upload: Boolean) {
        if (!WelfareSyncJobs.run(activity, upload, manual = true)) busyMessage()
    }

    private fun busyMessage() {
        android.widget.Toast.makeText(activity, "正在同步，请稍后再改", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun openGitHub() {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://github.com/z2846852/mydiary/blob/master/data/mythink/welfare.json"))
        runCatching { activity.startActivity(intent) }
    }

    private fun controls() {
        updateStatus()
        actions.removeAllViews()
        val modes = row()
        actions.addView(modes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        for (option in Mode.values()) addButton(modes, button(option.title, option == mode) {
            if (mode != option) {
                mode = option
                prefs.edit().putString("welfare_mode", mode.name).apply()
                redraw()
            }
        })
        val filters = row()
        actions.addView(filters, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        addButton(filters, button((category ?: "全部分类") + " ▾") { chooseCategory() })
        addButton(filters, button(if (selectedOnly) "✓ 只看点亮" else "只看点亮", selectedOnly) {
            selectedOnly = !selectedOnly
            refreshContent()
            graph?.fit()
        })
        if (mode == Mode.STARS) {
            addButton(filters, button("回到全图") { graph?.fit() })
        } else if (mode == Mode.GRID) {
            addButton(filters, button("小图", columns == 6) { resize(6) })
            addButton(filters, button("大图", columns == 2) { resize(2) })
        }
        actions.addView(text(when (mode) {
            Mode.STARS -> "单击看关联 · 双击选状态 · 双指缩放"
            Mode.GRID -> "双指缩放切换 2–6 列，点卡片写一句备注。"
            Mode.LIST -> "勾选表示点亮；点击项目可记录实验和反馈。"
        }, 12f, muted).apply { setPadding(dp(3), dp(7), dp(3), dp(3)) })
    }

    private fun chooseCategory() {
        val groups = listOf("全部分类") + categories()
        AlertDialog.Builder(activity).setTitle("福利分类").setSingleChoiceItems(
            groups.toTypedArray(), groups.indexOf(category ?: "全部分类")
        ) { picker, index ->
            category = groups[index].takeIf { index != 0 }
            picker.dismiss()
            refreshContent()
            graph?.fit()
        }.setNegativeButton("取消", null).show()
    }

    private fun redraw() {
        controls()
        host.removeAllViews()
        graph = null; scroll = null; listContent = null
        starTitle = null; starMeta = null; starEdit = null
        if (mode == Mode.STARS) {
            if (options().isEmpty()) {
                host.addView(text("这里还没有符合条件的点亮项。", 15f, muted).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(-1, 0, 1f))
            } else {
                val surface = WelfareGraphView(activity, stars(), catalog.map(::asStar), onToggle = ::toggleStar) { showStarFocus() }
                graph = surface
                host.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
                addStarInspector()
            }
            return
        }
        val surface = ZoomScroll()
        val content = column().apply { setPadding(dp(10), dp(2), dp(10), dp(16)) }
        surface.addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
        host.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll = surface; listContent = content
        renderRows()
    }

    private fun refreshContent() {
        if (mode == Mode.STARS) {
            val current = graph
            if (current == null || options().isEmpty()) redraw()
            else { controls(); current.updateNodes(stars()); showStarFocus() }
        } else {
            controls()
            renderRows()
        }
    }

    private fun addStarInspector() {
        val inspector = row().apply {
            setPadding(dp(12), dp(3), dp(7), dp(3))
            background = round(panel)
        }
        host.addView(inspector, LinearLayout.LayoutParams(-1, dp(74)).apply {
            setMargins(dp(12), dp(6), dp(12), dp(8))
        })
        val labels = column()
        inspector.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        starTitle = text("", 14f).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            labels.addView(this)
        }
        starMeta = text("", 11f, muted).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            labels.addView(this)
        }
        starEdit = button("编辑 ›", active = true) { graph?.focusedId?.let(::edit) }.apply {
            inspector.addView(this, LinearLayout.LayoutParams(dp(68), -2).apply { marginStart = dp(6) })
        }
        showStarFocus()
    }

    private fun showStarFocus() {
        val surface = graph ?: return
        val item = surface.focusedId?.let { id -> catalog.firstOrNull { it.id == id } }
        starTitle?.text = item?.title ?: "点一颗星，看看它和什么有关"
        starMeta?.text = if (item == null) "亮环：已点亮 · 金点：有备注" else {
            val count = surface.relationCount()
            listOfNotNull(
                item.category,
                if (count > 0) "当前关联 $count 项" else "当前无关联",
                if (item.id in selected) "已点亮" else "未点亮",
                if (note(item.id).isNotBlank()) "有备注" else null
            ).joinToString(" · ")
        }
        starEdit?.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
    }

    private fun openHistory() {
        WelfareHistory.capture(activity, prefs)
        val snapshots = WelfareHistory.read(prefs)
        if (snapshots.isEmpty()) return
        val history = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        val root = column().apply { setBackgroundColor(bg); setPadding(dp(10), dp(8), dp(10), dp(8)) }
        val header = row()
        root.addView(header)
        addButton(header, button("返回") { history.dismiss() })
        val title = text("", 15f)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 2f))
        val nav = row()
        root.addView(nav)
        val diffLabel = text("", 12f, muted).apply { setPadding(dp(5), dp(5), dp(5), dp(5)) }
        root.addView(diffLabel)
        val map = column()
        root.addView(map, LinearLayout.LayoutParams(-1, 0, 1f))
        val detail = text("单击星星查看历史详情；历史图只读", 13f, muted)
        root.addView(detail)
        var index = snapshots.lastIndex
        val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
        fun render() {
            val current = snapshots[index]
            title.text = "${index + 1}/${snapshots.size} · ${date.format(java.util.Date(current.time))}"
            val change = if (index > 0) WelfareHistory.diff(snapshots[index - 1], current) else null
            diffLabel.text = if (change == null) "初始快照 · 点亮 ${current.lit.size} 项（旧版已选沿用）" else
                "点亮 ${current.lit.size} 项 · 新亮 ${change.on.size} · 熄灭 ${change.off.size}" +
                    if (change.catalogChanged) " · 星图已更新" else ""
            diffLabel.setOnClickListener {
                if (change != null) AlertDialog.Builder(activity).setTitle("与上一快照对比")
                    .setMessage("点亮：${change.on.joinToString("、").ifBlank { "无" }}\n熄灭：${change.off.joinToString("、").ifBlank { "无" }}")
                    .setPositiveButton("关闭", null).show()
            }
            detail.text = "单击星星查看历史详情；历史图只读"
            map.removeAllViews()
            val nodes = current.catalog.map { WelfareGraphView.Node(it.id, it.title, it.category, it.id in current.lit, current.notes[it.id].orEmpty().isNotBlank(), it.keyword) }
            val surface = WelfareGraphView(activity, nodes, nodes, persistentSelection = true) { id ->
                val item = current.catalog.firstOrNull { it.id == id }
                detail.text = if (item == null) "单击星星查看历史详情；历史图只读" else
                    item.title + (if (item.id in current.lit) " · 已点亮" else " · 未点亮") +
                        current.notes[item.id].orEmpty().let { if (it.isBlank()) "" else " · $it" }
            }
            map.addView(surface, LinearLayout.LayoutParams(-1, -1))
        }
        addButton(nav, button("上一张") { if (index > 0) { index--; render() } })
        addButton(nav, button("选择日期") {
            val labels = snapshots.map { date.format(java.util.Date(it.time)) + " · 点亮 " + it.lit.size }
            AlertDialog.Builder(activity).setTitle("历史星图").setSingleChoiceItems(labels.toTypedArray(), index) { picker, which ->
                index = which; picker.dismiss(); render()
            }.setNegativeButton("取消", null).show()
        })
        addButton(nav, button("下一张") { if (index < snapshots.lastIndex) { index++; render() } })
        history.setContentView(root)
        history.show()
        history.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        render()
    }

    private fun resize(value: Int) {
        val newValue = value.coerceIn(2, 6)
        if (newValue == columns) return
        val surface = scroll
        val content = listContent
        val oldRange = if (surface == null || content == null) 0 else (content.height - surface.height).coerceAtLeast(0)
        val position = if (oldRange > 0 && surface != null) surface.scrollY.toFloat() / oldRange else 0f
        columns = newValue
        prefs.edit().putInt("welfare_columns", columns).apply()
        controls()
        renderRows()
        if (surface != null && content != null) surface.post {
            surface.scrollTo(0, ((content.height - surface.height).coerceAtLeast(0) * position).toInt())
        }
    }

    private inner class ZoomScroll : ScrollView(activity) {
        private var pinching = false
        private var factor = 1f
        private var desired = columns
        private var startingColumns = columns
        private val gestures = ScaleGestureDetector(activity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { factor = 1f; startingColumns = columns; desired = columns; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                factor *= detector.scaleFactor
                desired = when {
                    factor >= 1.7f -> startingColumns - 2
                    factor >= 1.16f -> startingColumns - 1
                    factor <= .59f -> startingColumns + 2
                    factor <= .86f -> startingColumns + 1
                    else -> startingColumns
                }
                resize(desired)
                return true
            }
        }).apply { isQuickScaleEnabled = false }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (mode != Mode.GRID) return super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !pinching) {
                pinching = true
                desired = columns
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            gestures.onTouchEvent(event)
            if (pinching) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    pinching = false
                    if (event.actionMasked == MotionEvent.ACTION_UP) resize(desired)
                }
                return true
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private fun renderRows() {
        val root = listContent ?: return
        root.removeAllViews()
        val rows = options()
        if (rows.isEmpty()) {
            root.addView(text("这里还没有符合条件的点亮项。", 15f, muted).apply { setPadding(dp(5), dp(14), 0, 0) })
            return
        }
        rows.groupBy { it.category }.forEach { (name, entries) ->
            root.addView(text(name, 15f, lavender).apply { setPadding(dp(4), dp(11), 0, dp(4)) })
            val count = if (mode == Mode.LIST) 1 else columns
            entries.chunked(count).forEach { section ->
                val lane = row().apply { gravity = Gravity.TOP }
                root.addView(lane, LinearLayout.LayoutParams(-1, -2))
                for (entry in section) lane.addView(tile(entry), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(3))
                })
                repeat(count - section.size) { lane.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }) }
            }
        }
    }

    private fun tile(option: WelfareCatalog.Option): View {
        val id = option.id
        val chosen = id in selected
        val compact = mode == Mode.GRID && columns >= 4
        val box = column().apply {
            setPadding(dp(if (compact) 5 else 9), dp(5), dp(if (compact) 5 else 9), dp(5))
            background = round(if (chosen) Color.rgb(48, 40, 82) else panel, if (chosen) lavender else line)
            minimumHeight = dp(if (mode == Mode.LIST) 55 else if (compact) 70 else 98)
            setOnClickListener { edit(id) }
        }
        val top = row()
        box.addView(top)
        if (!compact) {
            val mark = CheckBox(activity).apply {
                contentDescription = "点亮" + option.title
                buttonTintList = ColorStateList.valueOf(lavender)
                isChecked = chosen
            }
            top.addView(mark, LinearLayout.LayoutParams(dp(46), dp(48)))
            mark.setOnCheckedChangeListener { _, checked ->
                if (!setSelected(id, checked)) {
                    busyMessage()
                    box.post { renderRows() }
                    return@setOnCheckedChangeListener
                }
                if (selectedOnly) refreshContent()
                else { updateStatus(); box.background = round(if (checked) Color.rgb(48, 40, 82) else panel, if (checked) lavender else line) }
            }
        }
        val heading = if (!compact) option.title else if (chosen) "✓ ${option.keyword}" else option.keyword
        top.addView(text(heading, if (compact) 11f else 15f).apply {
            maxLines = if (compact) 3 else 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val saved = note(id)
        if (saved.isNotBlank() || !compact) box.addView(text(
            if (saved.isNotBlank()) { if (compact) "有备注" else saved } else "＋ 备注",
            if (compact) 10f else 12f, muted
        ).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        return box
    }

    private fun openResearch() {
        ResearchOverview.open(activity,prefs,catalog){refreshContent()}
    }

    private fun toggleStar(id: Int) {
        val option=catalog.firstOrNull{it.id==id}?:return
        val key=ResearchRecords.Key(id,option.title,option.category)
        val policy=runCatching{ResearchRecords.policies(prefs)[key]?:ResearchRecords.Policy()}.getOrElse{
            android.widget.Toast.makeText(activity,"研究资料读取失败",android.widget.Toast.LENGTH_SHORT).show();return
        }
        val state=policy.state?:if(id in selected)ResearchRecords.State.EXPERIENCED else ResearchRecords.State.UNEXPLORED
        val choices=ResearchRecords.State.values()
        val form=column()
        val scope=CheckBox(activity).apply{text="纳入长期 AI 研究（同项目继承）";isChecked=policy.scope==ResearchRecords.Scope.RESEARCH}
        form.addView(scope)
        val group=android.widget.RadioGroup(activity)
        form.addView(group)
        choices.forEachIndexed{index,s->group.addView(android.widget.RadioButton(activity).apply{
            this.id=index+1000;text=s.label;isChecked=s==state
        })}
        val d=AlertDialog.Builder(activity).setTitle(option.title).setView(form).setNegativeButton("取消",null).create()
        fun save(s:ResearchRecords.State){
            if(WelfareSyncJobs.busy){busyMessage();return}
            val target=if(scope.isChecked)ResearchRecords.Scope.RESEARCH else ResearchRecords.Scope.MISC
            runCatching{ResearchRecords.save(prefs,mapOf(key to policy.copy(state=s,scope=target)))}
                .onSuccess{setSelected(id,s.lit);d.dismiss();refreshContent()}
                .onFailure{android.widget.Toast.makeText(activity,"保存失败："+it.message,android.widget.Toast.LENGTH_LONG).show()}
        }
        group.check(choices.indexOf(state)+1000)
        d.setButton(AlertDialog.BUTTON_POSITIVE,"保存"){_,_->save(choices[(group.checkedRadioButtonId-1000).coerceIn(0,choices.lastIndex)])}
        group.setOnCheckedChangeListener{_,checked->if(checked in 1000..1000+choices.lastIndex)save(choices[checked-1000])}
        d.show()
    }

    private fun setSelected(id: Int, checked: Boolean): Boolean {
        val next = if (checked) selected + id else selected - id
        if (!WelfareSyncJobs.saveLocal(activity, next, notes)) return false
        selected = next
        return true
    }

    private fun edit(id: Int) {
        if (WelfareSyncJobs.busy) { busyMessage(); return }
        val option = catalog.firstOrNull { it.id == id } ?: return
        val form = column().apply { setPadding(dp(20), dp(5), dp(20), dp(8)) }
        val initialPicked = id in selected
        val initialNote = note(id)
        val check = CheckBox(activity).apply { text = "已点亮（已体验）"; isChecked = initialPicked }
        form.addView(check)
        val entry = EditText(activity).apply {
            hint = "一句话记下做了什么、花了多少"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2; maxLines = 5
            filters = arrayOf(android.text.InputFilter.LengthFilter(500))
            setText(initialNote)
        }
        form.addView(entry)
        form.addView(button("选择状态 / 研究范围") { toggleStar(id) })
        form.addView(button("记录实验 / 查看反馈") { ExperimentDialog.open(activity, option) })
        val editor = AlertDialog.Builder(activity).setTitle(option.title).setView(form)
            .setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        editor.show()
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = entry.text.toString().trim()
            if (note(id) != initialNote && value != initialNote && value != note(id)) {
                entry.error = "GitHub 已更新这条备注。请先复制草稿，再重新打开核对。"
                return@setOnClickListener
            }
            val nextNotes = when {
                value == initialNote -> notes
                value.isBlank() -> notes - id
                else -> notes + (id to value)
            }
            val nextSelected = when {
                check.isChecked == initialPicked -> selected
                check.isChecked -> selected + id
                else -> selected - id
            }
            if (!WelfareSyncJobs.saveLocal(activity, nextSelected, nextNotes)) {
                busyMessage()
                return@setOnClickListener
            }
            notes = nextNotes
            selected = nextSelected
            editor.dismiss()
            refreshContent()
        }
    }
}
