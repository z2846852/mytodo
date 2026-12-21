package com.z2846852.mysoul

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.z2846852.mykit.GitHubClient
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Deliberately separate from diary editing, timelines, archives and the upload queue. */
internal class TxtShelfPage(
    private val activity: Activity,
    private val body: LinearLayout,
    private val nav: View,
    private val source: TxtSource?,
    private val worker: ExecutorService,
    private val settings: () -> Unit,
    private val home: (() -> Unit)? = null
) {
    private val colors = SoulColors
    private val accents = listOf(colors.purple, colors.green, colors.amber, colors.blue, colors.red)
    private val appearance = DiaryPageAppearance(activity.getSharedPreferences("soul", Activity.MODE_PRIVATE))
    private var version = 0
    private var request: Future<*>? = null
    private var swipe: SwipeRefreshLayout? = null
    private var refreshing = false
    private var shelf: TxtShelf? = null
    private var book: TxtBook? = null
    private var reading = false
    private var shelfY = 0
    private enum class Tab(val label: String) { SUMMARY("简介"), OUTLINE("大纲") }
    private enum class Loading(val label: String) { SHELF("书架"), CHAPTER("章节"), OUTLINE("大纲") }
    private var tab = Tab.SUMMARY
    private val detailY = IntArray(Tab.entries.size)
    private var cachedOutline: Pair<TxtBook, String?>? = null
    private var lastChapter: Pair<TxtChapter, String>? = null
    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n).toInt()
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun size(w: Int = -1, h: Int = -2, weight: Float = 0f) = LinearLayout.LayoutParams(w,h,weight)
    private fun text(value: String, sp: Int, color: Int, bold: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = sp.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun View.tap(description: String, action: () -> Unit) {
        contentDescription = description
        isFocusable = true
        minimumHeight = dp(48)
        val style = android.util.TypedValue()
        if (activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true) && style.resourceId != 0)
            foreground = activity.getDrawable(style.resourceId)
        setOnClickListener { action() }
    }
    private fun action(value: String, description: String = value, color: Int = colors.blue, block: () -> Unit) =
        text(value, 15, color, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            minimumWidth = dp(48)
            tap(description, block)
        }

    fun close() {
        version++
        request?.cancel(true)
        request = null
        refreshing = false
        swipe?.isRefreshing = false
    }

    /** Called by both the system back button and the page toolbar. */
    fun back(): Boolean {
        val current = book ?: return false
        if (reading) detail(current) else library()
        return true
    }

    private fun page(title: String, back: String? = null, end: View? = null, reader: Boolean = false, belowTitle: View? = null, pullToRefresh: (() -> Unit)? = null) {
        close()
        reading = reader
        nav.visibility = if (reader) View.GONE else View.VISIBLE
        body.removeAllViews()
        body.setPadding(0,0,0,0)
        val head = row()
        if (back != null) head.addView(action("‹", back) { this@TxtShelfPage.back() }, size(-2))
        head.addView(text(title, if (back == null) 22 else 17, colors.text, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            minimumHeight = dp(48)
        }, size(0,-2,1f))
        if (end != null) head.addView(end, size(-2))
        home?.let { head.addView(action("首页", "直接返回 My Todo 首页", block = it), size(-2)) }
        body.addView(head)
        belowTitle?.let { body.addView(it) }
        list = column()
        scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(list)
        }
        swipe = if (pullToRefresh != null) SwipeRefreshLayout(activity).apply {
            setColorSchemeColors(colors.blue)
            addView(scroll)
            setOnRefreshListener { pullToRefresh() }
        } else null
        body.addView(swipe ?: scroll, size(-1,0,1f))
    }

    private fun restore(y: Int) {
        if (y > 0) scroll.run { post { scrollTo(0,y) } }
    }

    private fun <T> load(
        kind: Loading, read: () -> T, retry: () -> Unit,
        container: LinearLayout = list, success: (T) -> Unit
    ) {
        val expected = version
        container.addView(row().apply {
            addView(ProgressBar(activity), size(dp(24),dp(24)))
            addView(text("正在读取${kind.label}…",15,colors.muted), size(-2).apply { marginStart = dp(12) })
        }, size(-1,dp(84)))
        request = worker.submit {
            val result = runCatching(read)
            activity.runOnUiThread {
                if (version != expected || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                container.removeAllViews()
                result.fold(success) { error ->
                    val message = when (error) {
                        is TxtMissing -> when (kind) {
                            Loading.CHAPTER -> "没有找到这章，返回书架刷新后再试。"
                            Loading.SHELF -> "My Diary 中还没有 txt/index.json。"
                            Loading.OUTLINE -> "暂无大纲"
                        }
                        is TxtMalformed -> "${kind.label}格式不正确，请检查 My Diary 中的文件。"
                        is GitHubClient.HttpError -> "无法访问 My Diary，请检查 PAT 权限或稍后再试。"
                        else -> "${kind.label}加载失败，请检查网络和 My Diary 访问权限。"
                    }
                    note(message, container)
                    container.addView(action("重试", block = retry))
                    if (kind == Loading.SHELF) {
                        container.addView(action("设置", block = settings))
                        if (shelf != null) container.addView(action("返回上次书架") { library() })
                    }
                }
            }
        }
    }

    private fun note(value: String, container: LinearLayout = list) {
        container.addView(text(value,15,colors.muted).apply { setPadding(0,dp(20),0,dp(16)) })
    }

    fun open() {
        book = null
        page("TXT 书架")
        if (source == null) {
            note("请在设置里填写可读取 My Diary 的 GitHub PAT。")
            list.addView(action("设置", block = settings))
            return
        }
        source.peekCachedShelf()?.let {
            shelf = it
            library()
            return
        }
        load(Loading.SHELF, source::openShelf, ::open) {
            shelf = it
            library()
        }
    }

    /** Explicit refresh never hides a usable shelf; failed requests keep the last snapshot. */
    private fun refresh() {
        val remote = source ?: return
        if (refreshing) return
        refreshing = true
        swipe?.isRefreshing = true
        val expected = version
        request = worker.submit {
            val result = runCatching { remote.loadShelf() }
            activity.runOnUiThread {
                if (version != expected || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                refreshing = false
                swipe?.isRefreshing = false
                request = null
                result.fold({ next ->
                    shelfY = scroll.scrollY
                    val changed = shelf?.revision != next.revision
                    shelf = next
                    if (changed) {
                        lastChapter = null
                        cachedOutline = null
                    }
                    library()
                    Toast.makeText(activity, if (changed) "书架已刷新" else "书架无变化", Toast.LENGTH_SHORT).show()
                }, {
                    Toast.makeText(activity, "刷新失败，保留上次书架", Toast.LENGTH_SHORT).show()
                })
            }
        }
    }

    private fun library() {
        val books = shelf?.books ?: return
        book = null
        page("TXT 书架", end = action("刷新", "刷新书架", block = ::refresh), pullToRefresh = ::refresh)
        if (books.isEmpty()) {
            note("书架还是空的。")
            return
        }
        list.addView(text("共 ${books.size} 本",13,colors.muted), size().apply { bottomMargin = dp(12) })
        val config = activity.resources.configuration
        val columns = when {
            config.fontScale > 1.25f || config.screenWidthDp < 320 -> 1
            config.screenWidthDp >= 600 -> 3
            else -> 2
        }
        books.chunked(columns).forEachIndexed { line, group ->
            val strip = row()
            repeat(columns) { col ->
                val item = group.getOrNull(col)
                val tile = if (item == null) View(activity) else cover(item, line * columns + col)
                strip.addView(tile, size(0,-1,1f).apply { if (col > 0) marginStart = dp(10) })
            }
            list.addView(strip, size().apply { bottomMargin = dp(12) })
        }
        restore(shelfY)
    }

    private fun cover(item: TxtBook, index: Int): View {
        val accent = accents[index % accents.size]
        val card = column().apply {
            background = GradientDrawable().apply { setColor(SoulColors.panel); cornerRadius = dp(12).toFloat() }
            setPadding(dp(14),dp(12),dp(12),dp(12))
            tap(item.title) {
                shelfY = scroll.scrollY
                tab = Tab.SUMMARY
                detailY.fill(0)
                detail(item)
            }
        }
        val mark = row()
        mark.addView(text((index+1).toString().padStart(2,'0'),13,accent,true),size(0,-2,1f))
        mark.addView(View(activity).apply { setBackgroundColor(accent) },size(dp(16),dp(3)))
        card.addView(mark)
        card.addView(text(item.title,18,colors.text,true).apply {
            minLines = 2
            setPadding(0,dp(12),0,dp(12))
        },size(-1,-2,1f))
        card.addView(text("${item.chapters.size} 章",13,colors.muted))
        return card
    }

    private fun startReading(chapter: TxtChapter) {
        detailY[tab.ordinal] = scroll.scrollY
        read(chapter)
    }

    private fun detail(item: TxtBook) {
        book = item
        val controls = column()
        val tabs = row()
        Tab.entries.forEach { option ->
            val selected = tab == option
            val tabButton = action(option.label, color = if (selected) colors.purple else colors.muted) {
                if (option != tab) {
                    detailY[tab.ordinal] = scroll.scrollY
                    tab = option
                    detail(item)
                }
            }.apply {
                isSelected = selected
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(if (selected) SoulColors.selected else SoulColors.panel)
                    if (selected) setStroke(dp(1), SoulColors.purple)
                }
            }
            tabs.addView(tabButton, size(0,-2,1f).apply { if (option != Tab.SUMMARY) marginStart = dp(8) })
        }
        controls.addView(tabs)
        val first = item.chapters.firstOrNull()
        if (first != null) {
            val readButton = action("阅读", color = colors.bg) { startReading(first) }.apply {
                background = GradientDrawable().apply { setColor(SoulColors.blue); cornerRadius = dp(10).toFloat() }
            }
            controls.addView(readButton,size().apply { topMargin = dp(10) })
        }
        page(item.title,"返回书架",belowTitle = controls)

        val description = column()
        list.addView(description)
        list.addView(text("目录 · ${item.chapters.size} 章",14,colors.purple,true))
        if (first == null) note("暂时没有可读章节。")
        item.chapters.forEach { chapter ->
            val entry = row().apply {
                setPadding(0,dp(12),0,dp(12))
                addView(text(chapter.title,17,colors.text),size(0,-2,1f))
                addView(text("›",22,colors.muted),size(-2))
                tap(chapter.title) { startReading(chapter) }
            }
            list.addView(entry)
            list.addView(View(activity).apply { setBackgroundColor(colors.line) },size(-1,dp(1)))
        }

        fun renderDescription(raw: String) {
            description.addView(text(raw,16,colors.text).apply {
                setLineSpacing(dp(5).toFloat(),1f)
                setTextIsSelectable(true)
                setPadding(0,dp(14),0,dp(24))
            })
            restore(detailY[tab.ordinal])
        }

        fun renderOutline(raw: String?) {
            if (raw != null) renderDescription(raw)
            else {
                note("暂无大纲", description)
                restore(detailY[Tab.OUTLINE.ordinal])
            }
        }

        if (tab == Tab.SUMMARY) {
            renderDescription(item.summary)
        } else {
            val snapshot = shelf ?: return
            val remote = source ?: return
            val cache = cachedOutline
            when {
                item.outline == TxtOutline.Absent -> renderOutline(null)
                item.outline == TxtOutline.Invalid -> {
                    note("大纲格式不正确，请检查 My Diary 中的文件。", description)
                    restore(detailY[Tab.OUTLINE.ordinal])
                }
                cache != null && cache.first == item -> renderOutline(cache.second)
                else -> load(Loading.OUTLINE, {
                    try { remote.loadOutline(snapshot,item) } catch (_: TxtMissing) { null }
                }, { detail(item) }, description) { raw ->
                    cachedOutline = item to raw
                    renderOutline(raw)
                }
            }
        }
    }

    private fun read(chapter: TxtChapter) {
        val snapshot = shelf ?: return
        val remote = source ?: return
        val title = book?.title ?: return
        page(title,"返回书籍详情",reader = true)
        fun render(raw: String) {
            lastChapter = chapter to raw
            val chapterText = if (raw.substringBefore('\n').trim() == chapter.title && '\n' in raw)
                raw.substringAfter('\n').trimStart('\n') else raw
            val heading = text(chapter.title,22,colors.text,true)
            val content = text("",18,colors.text).apply { setTextIsSelectable(true) }
            fun style() {
                val font = appearance.get()
                val margin = dp((font.margin - 16).coerceAtLeast(4))
                scroll.setBackgroundColor(font.background)
                list.setPadding(margin,dp(18),margin,dp(28))
                heading.setTextColor(font.foreground)
                content.apply {
                    setTextColor(font.foreground)
                    textSize = font.size.toFloat()
                    typeface = Typeface.create(font.family,if (font.bold) Typeface.BOLD else Typeface.NORMAL)
                    letterSpacing = font.letterSpacing
                    setLineSpacing(dp(font.lineExtra).toFloat(),1f)
                    text = DiaryPageAppearance.readingText(chapterText,textSize,font.indent,dp(font.paragraphExtra))
                }
            }
            page(title,"返回书籍详情",action("Aa","阅读与字体设置") { appearance.settings(activity) { style() } },reader = true)
            list.addView(heading,size().apply { bottomMargin = dp(16) })
            list.addView(content)
            style()
        }
        val cached = lastChapter
        if (cached != null && cached.first == chapter) render(cached.second)
        else load(Loading.CHAPTER, { remote.loadChapter(snapshot,chapter) }, { read(chapter) }, success = ::render)
    }
}
