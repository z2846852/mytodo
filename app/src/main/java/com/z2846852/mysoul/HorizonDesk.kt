package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*

/** Offline reading queue. Filtering only changes this projection, never the user's records. */
internal class HorizonDesk(
    private val a: Activity, private val host: LinearLayout, private val state: State,
    private val cards: List<HorizonCard>, private val events: List<HorizonEvent>, private val pending: Int,
    private val status: String, private val busy: Boolean,
    private val add: () -> Unit, private val sync: (Boolean) -> Unit,
    private val open: (HorizonCard, () -> Unit) -> Unit
) {
    class State(var filter: HorizonFilter = HorizonFilter(), var first: Int = 0, var top: Int = 0)
    private val c = SoulColors
    private fun dp(n: Int) = (n * a.resources.displayMetrics.density + .5f).toInt()
    private fun round(fill: Int, line: Int, r: Int = 14) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(r).toFloat(); setStroke(dp(1), line)
    }
    private fun hit(fill: Int, line: Int, radius: Int) = RippleDrawable(
        ColorStateList.valueOf(Color.argb(50, 155, 246, 209)), round(fill, line, radius), null)
    private fun stack() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private fun text(value: String, sp: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        text = value; textSize = sp; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = false
    }
    private fun space(layout: LinearLayout, height: Int) = layout.addView(View(a), 1, dp(height))
    private fun btn(label: String, emphasis: Boolean = false, click: () -> Unit) = Button(a).apply {
        text = label; isAllCaps = false; textSize = 14f; isSingleLine = false
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        gravity = Gravity.CENTER; setPadding(dp(9), dp(5), dp(9), dp(5)); setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (emphasis) c.bg else c.text)
        background = hit(if (emphasis) c.green else c.panel, if (emphasis) c.green else c.line, 14)
        setOnClickListener { click() }
    }
    private fun row(layout: LinearLayout, vararg controls: View) {
        val r = LinearLayout(a)
        controls.forEachIndexed { i, child -> r.addView(child, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (i > 0) leftMargin = dp(6)
        }) }
        layout.addView(r, -1, -2)
    }
    private fun refilter(filter: HorizonFilter) {
        state.first = 0; state.top = 0; state.filter = filter; render()
    }
    fun render() {
        host.removeAllViews()
        val filter = state.filter
        val scope = filter.scope(cards)
        val rows = filter.project(scope)
        val list = ListView(a).apply {
            divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT); dividerHeight = dp(6)
            cacheColorHint = Color.TRANSPARENT; isVerticalScrollBarEnabled = false
        }
        val header = stack().apply { setPadding(0, dp(8), 0, dp(4)) }
        list.addHeaderView(header, null, false)
        val key = text("FIELD NOTES   /   探索手记", 11f, c.green, true).apply { letterSpacing = .08f }
        header.addView(key)
        space(header, 8)
        header.addView(text("值得追一追的线索", 24f, c.text, true))
        space(header, 5)
        header.addView(text("把不懂、想核实或值得一试的事留在这里。打开一条，就能记下判断或转为行动。", 14f, c.muted))
        space(header, 12)
        row(header, btn("记线索", true, add).apply { contentDescription = if (cards.isEmpty()) "记第一条线索" else "记线索" },
            btn("筛选搜索") { filters() }, btn("更多") { menu(rows) })
        if (filter.query.isNotBlank() || filter.origin != HorizonOrigin.ANY || filter.recent) {
            space(header, 7)
            header.addView(text(listOfNotNull(filter.query.ifBlank { null }?.let { "搜索：$it" },
                filter.origin.label.takeIf { filter.origin != HorizonOrigin.ANY },
                "按最近标记".takeIf { filter.recent }).joinToString("  ·  "), 13f, c.green))
        }
        if (status.isNotBlank()) {
            space(header, 7); header.addView(text(status, 13f, c.amber))
        }
        space(header, 12)
        val rail = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false }
        val tabs = LinearLayout(a); rail.addView(tabs)
        HorizonQueue.entries.forEachIndexed { i, mode ->
            val count = scope.count(mode::matches)
            val on = filter.queue == mode
            val t = btn(mode.label + " " + count) { if (!on) refilter(filter.copy(queue = mode)) }.apply {
                textSize = 13f; isSelected = on; setTextColor(if (on) c.green else c.muted)
                background = hit(if (on) c.panel else c.bg, if (on) c.green else c.line, 22)
                contentDescription = mode.label + "，" + count + " 条" + if (on) "，已选" else ""
            }
            tabs.addView(t, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) leftMargin = dp(5) })
            if (on) rail.post { rail.scrollTo((t.left - dp(16)).coerceAtLeast(0), 0) }
        }
        header.addView(rail)
        space(header, 12)
        if (rows.isEmpty()) {
            val empty = stack().apply { background = round(c.panel, c.line, 18); setPadding(dp(18), dp(20), dp(18), dp(20)) }
            if (cards.isEmpty()) {
                empty.addView(text("还没有线索", 20f, c.text, true)); space(empty, 8)
                empty.addView(text("不用先配置账号。记下一个你想弄明白的问题就能开始；已有的私有卡片可在「更多」里手动下载。", 15f, c.muted))
            } else {
                empty.addView(text("这里暂时没有匹配的线索", 17f, c.text, true)); space(empty, 8)
                empty.addView(text("当前筛选只影响显示，原记录和标记没有改变。", 14f, c.muted)); space(empty, 10)
                empty.addView(btn("查看全部线索") { refilter(HorizonFilter()) })
            }
            header.addView(empty)
        } else {
            val modes = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
            modes.addView(text(if (filter.recent) "最近标记优先  ·  ${rows.size} 条" else "线索列表  ·  ${rows.size} 条",
                12f, c.muted, true), LinearLayout.LayoutParams(0, -2, 1f))
            modes.addView(btn("看星图") { graph(rows) }.apply { contentDescription = "查看当前筛选的线索星图" })
            header.addView(modes)
        }
        list.adapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val cell = (convertView as? CardCell) ?: CardCell()
                cell.bind(getItem(position)); return cell
            }
        }
        // Header is position zero. Preserve the actual viewport before any passive data refresh.
        val anchor = state.first.coerceIn(0, rows.size); val offset = state.top
        list.setOnItemClickListener { _, _, at, _ ->
            rows.getOrNull(at - list.headerViewsCount)?.let { open(it) {} }
        }
        host.addView(list, LinearLayout.LayoutParams(-1, -1))
        list.setSelectionFromTop(anchor, offset)
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, stateCode: Int) {}
            override fun onScroll(v: AbsListView, first: Int, visible: Int, total: Int) {
                if (list.parent === host && list.childCount > 0) {
                    state.first = first; state.top = list.getChildAt(0).top
                }
            }
        })
    }
    private inner class CardCell : LinearLayout(a) {
        private val inner = stack()
        private val meta = text("", 12f, c.green, true)
        private val title = text("", 18f, c.text, true)
        private val excerpt = text("", 14f, c.muted)
        private val marks = text("", 13f, c.amber)
        init {
            orientation = VERTICAL
            inner.background = round(c.panel, c.line, 15)
            inner.setPadding(dp(14), dp(12), dp(14), dp(13))
            addView(inner, -1, -2)
            inner.addView(meta); space(inner, 6); inner.addView(title); space(inner, 4); inner.addView(excerpt)
            title.maxLines = 2; title.ellipsize = TextUtils.TruncateAt.END
            excerpt.maxLines = 2; excerpt.ellipsize = TextUtils.TruncateAt.END
            marks.setPadding(0, dp(7), 0, 0); inner.addView(marks)
        }
        fun bind(card: HorizonCard) {
            meta.text = (if (card.source == null) "本机手记" else "同步卡片") + "  /  " + card.topic
            meta.setTextColor(if (card.source == null) c.green else c.blue)
            title.text = card.note.title; excerpt.text = card.note.detail
            val tags = card.labels
            marks.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE
            marks.text = tags.joinToString("  ·  ")
        }
    }
    private fun filters() {
        val current = state.filter
        val box = stack().apply { setPadding(dp(20), dp(10), dp(20), 0) }
        val query = EditText(a).apply {
            hint = "搜标题、正文、领域或出处"; setSingleLine(true); setText(current.query)
            setSelection(text.length); contentDescription = "搜索线索"
        }
        box.addView(query); space(box, 12)
        box.addView(text("来源", 14f, c.muted, true))
        val group = RadioGroup(a)
        val choices = HorizonOrigin.entries.associateWith { origin -> RadioButton(a).apply {
            id = View.generateViewId(); text = origin.label; minHeight = dp(48); group.addView(this)
        } }
        group.check(choices.getValue(current.origin).id); box.addView(group)
        val recent = CheckBox(a).apply { text = "最近标记过的排在前面"; isChecked = current.recent; minHeight = dp(48) }
        box.addView(recent)
        AlertDialog.Builder(a).setTitle("筛选线索").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("应用筛选") { _, _ ->
                refilter(current.copy(query = query.text.toString().trim(), origin = choices.entries.first { it.value.isChecked }.key, recent = recent.isChecked))
            }.setNegativeButton("取消", null).setNeutralButton("清空筛选") { _, _ -> refilter(HorizonFilter()) }.show()
    }
    private fun menu(rows: List<HorizonCard>) {
        val labels = mutableListOf<String>(); val actions = mutableListOf<() -> Unit>()
        fun option(label: String, action: () -> Unit) { labels.add(label); actions.add(action) }
        if (rows.isNotEmpty()) option("星图浏览 · 当前 ${rows.size} 条") { graph(rows) }
        option("查看标记历史 · ${events.size} 条") { history() }
        if (!busy) {
            option("从私有资料库下载卡片与标记") { sync(false) }
            option("上传标记历史 · ${pending} 条待上传") { sync(true) }
        }
        AlertDialog.Builder(a).setTitle("探索手记工具").setItems(labels.toTypedArray()) { _, i -> actions[i]() }
            .setNegativeButton("返回", null).show()
    }
    private fun history() {
        if (events.isEmpty()) {
            AlertDialog.Builder(a).setTitle("还没有标记历史").setMessage("在卡片里保存熟悉度、判断或行动标记后，可以在这里查看变化。")
                .setPositiveButton("知道了", null).show(); return
        }
        val titles = cards.associate { it.note.id to it.note.title }
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        AlertDialog.Builder(a).setTitle("标记历史").setItems(events.asReversed().map {
            val time = if (it.time > 0) fmt.format(java.util.Date(it.time)) else "旧版导入"
            time + " · " + (titles[it.card] ?: "原卡片未载入") + " · " + it.value.label
        }.toTypedArray(), null).setPositiveButton("关闭", null).show()
    }
    private fun graph(rows: List<HorizonCard>) {
        val nodes = rows.mapIndexed { i, r ->
            WelfareGraphView.Node(i + 1, r.note.title, r.topic, r.labels.isNotEmpty(),
                r.reactions[HorizonAxis.ACTION]?.value == HorizonReaction.TRIED, r.source?.keyword.orEmpty())
        }
        var surface: WelfareGraphView? = null
        val g = WelfareGraphView(a, nodes, nodes, explicitRelations = emptyList(), persistentSelection = true,
            centerSparse = true, quietOverview = true) { id ->
            if (id != null) rows.getOrNull(id - 1)?.let { card -> open(card) { surface?.selectNode(null) } }
        }
        surface = g
        g.contentDescription = "线索星图。点选星点打开卡片；拖动平移，双指缩放。"
        val screen = stack().apply {
            setBackgroundColor(c.bg); setPadding(dp(12), dp(10), dp(12), dp(8))
            addView(text("当前筛选 · ${rows.size} 条线索", 16f, c.text, true)); space(this, 4)
            addView(text("按主题聚集，不代表因果关系。点星点查看，双指缩放。", 13f, c.muted))
            addView(g, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val d = AlertDialog.Builder(a).setTitle("线索星图").setView(screen).setPositiveButton("返回列表", null).show()
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
            (a.resources.displayMetrics.heightPixels * .85f).toInt())
    }
}
