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
    private val home: (() -> Unit)? = null,
    private val feedbackToken: () -> String = { "" }
) {
    private val colors = SoulColors
    private val accents = listOf(colors.purple, colors.green, colors.amber, colors.blue, colors.red)
    private val appearance = DiaryPageAppearance(activity.getSharedPreferences("soul", Activity.MODE_PRIVATE))
    private val feedback = TxtFeedbackStore(activity.applicationContext)
    private var feedbackSyncing = false
    private var version = 0
    private var request: Future<*>? = null
    private var swipe: SwipeRefreshLayout? = null
    private var refreshing = false
    private var shelf: TxtShelf? = null
    private var book: TxtBook? = null
    private var reading = false
    private val marks = ReadingMarks(activity.getSharedPreferences("txt_reading_positions_v1", Activity.MODE_PRIVATE))
    private var filter = ReadingDesk.Filter.ALL
    private var query = ""
    private var flushPosition: (() -> Unit)? = null
    private var booksVisible = 0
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
        flushPosition?.invoke()
        flushPosition = null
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
            list.addView(text("私人阅读  /  TXT",12,colors.green,true))
            list.addView(text("我的阅读角",29,colors.text,true))
            note("连接 My Diary 后，这里只显示你自己的书。试读简介、单独看大纲，或直接接着上次停下的那一段读。")
            list.addView(action("连接私人书架", block = settings))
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

    private fun background(fill:Int, border:Int=fill, radius:Int=14) = GradientDrawable().apply {
        setColor(fill); cornerRadius=dp(radius).toFloat(); setStroke(dp(1),border)
    }
    private fun padded(box:LinearLayout, amount:Int) {
        val m=dp(amount); box.setPadding(m,m,m,m)
    }
    private fun library() {
        val books = shelf?.books ?: return
        book = null
        page("TXT 书架", end = action("刷新", "刷新书架", block = ::refresh), pullToRefresh = ::refresh)
        list.isFocusableInTouchMode = true
        list.setPadding(dp(4), dp(8), dp(4), dp(22))
        val history = books.mapNotNull { b -> marks.load(b.id)?.let { b.id to it } }.toMap()
        val recent = ReadingDesk.latest(books, history)
        val hero = column().apply {
            background = background(colors.panel,colors.line)
            padded(this,16)
            addView(text(if (recent == null) "私人阅读  /  TXT" else "上次读到",12,colors.green,true))
            addView(text(recent?.title ?: "我的阅读角",24,colors.text,true).apply { setPadding(0,dp(6),0,dp(6)) })
            if (recent != null) {
                val i = ReadingDesk.index(recent,history[recent.id])
                addView(text("第 ${i+1} 章 · ${recent.chapters[i].title}",15,colors.muted))
                addView(action("继续阅读  ›", "继续阅读 ${recent.title}", colors.green) {
                    shelfY = scroll.scrollY; detailY.fill(0); tab=Tab.SUMMARY; book=recent; read(recent.chapters[i])
                })
            } else addView(text(if(books.isEmpty()) "书架已连接，还没有收录书籍。请在 My Diary 的 txt/index.json 添加后刷新。"
                    else "共 ${books.size} 本 · 读过的书会在这里记住位置。",14,colors.muted))
        }
        list.addView(hero, size().apply { bottomMargin = dp(10) })
        val syncButton=action(syncCaption(), "同步 TXT 评分") {}
        syncButton.setOnClickListener { syncFeedback { syncButton.text=syncCaption() } }
        list.addView(syncButton)
        if (books.isEmpty()) return
        val search = android.widget.EditText(activity).apply {
            isSingleLine=true; hint="搜书名或简介"; contentDescription=hint
            setTextColor(colors.text); setHintTextColor(colors.muted)
            background=background(colors.panel,colors.line,12); minimumHeight=dp(48)
            setPadding(dp(14),0,dp(14),0); textSize=15f; setText(query)
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        list.addView(search)
        val chips = row()
        val results = column()
        val count = text("",12,colors.muted,true).apply { setPadding(0,dp(8),0,dp(8)) }
        list.addView(chips); list.addView(count); list.addView(results)
        fun render() {
            results.removeAllViews(); chips.removeAllViews()
            ReadingDesk.Filter.entries.forEach { f ->
                val selected=f==filter
                chips.addView(action(f.label, "${f.label}书籍", if(selected) colors.green else colors.muted) {
                    filter=f; booksVisible=0; render()
                }.apply {
                    isSelected=selected; background=background(if(selected) colors.selected else colors.bg, if(selected) colors.green else colors.bg,11)
                    setPadding(dp(2),0,dp(2),0)
                },size(0,-2,1f).apply { topMargin=dp(8); marginEnd=dp(3) })
            }
            val filtered = ReadingDesk.select(books,history,filter,query)
            count.text="${filter.label} · ${filtered.size} 本"
            if(filtered.isEmpty()) {
                note(if(query.isNotBlank()) "没有找到匹配的书。试试书名或简介里的另一个词。" else
                    when(filter) {
                        ReadingDesk.Filter.ACTIVE -> "还没有在读的书。打开任意一章，阅读位置会自动保留在本机。"
                        ReadingDesk.Filter.FINISHED -> "还没有标为读完的书。最后一章末尾可以标记读完。"
                        else -> "这里暂时没有书。"
                    },results)
                results.addView(action("查看全部书籍") { filter=ReadingDesk.Filter.ALL; query=""; search.setText(""); render() })
                return
            }
            val config=activity.resources.configuration
            val columns=when {
                config.fontScale>1.25f || config.screenWidthDp<350 -> 1
                config.screenWidthDp>=650 -> 3
                else -> 2
            }
            var limit=0
            fun more(count:Int = columns*12) {
                val batch=filtered.drop(limit).take(count)
                limit+=batch.size
                booksVisible=limit
                batch.chunked(columns).forEach { group ->
                    val strip=row()
                    repeat(columns) { i ->
                        val item=group.getOrNull(i)
                        val tile=if(item==null) View(activity) else cover(item, history[item.id])
                        strip.addView(tile,size(0,-1,1f).apply { if(i>0) marginStart=dp(8) })
                    }
                    results.addView(strip,size().apply { bottomMargin=dp(8) })
                }
                if(limit<filtered.size) {
                    lateinit var next:View
                    next=action("显示更多 · 还有 ${filtered.size-limit} 本") { results.removeView(next); more() }
                    results.addView(next)
                }
            }
            more(booksVisible.coerceAtLeast(columns*12))
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { query=s?.toString().orEmpty(); booksVisible=0; render() }
            override fun afterTextChanged(s:android.text.Editable?) {}
        })
        render()
        restore(shelfY)
    }

    private fun cover(item: TxtBook, mark: ReadingDesk.Mark?): View {
        val accent = accents[Math.floorMod(item.id.hashCode(), accents.size)]
        val state = ReadingDesk.state(item,mark)
        val card = column().apply {
            background=background(colors.panel,colors.line)
            padded(this,14)
            tap("${item.title}，${state.label}，查看简介和目录") {
                shelfY=scroll.scrollY; tab=Tab.SUMMARY; detailY.fill(0); detail(item)
            }
        }
        val marker = row()
        marker.addView(View(activity).apply { background=background(accent) },size(dp(22),dp(4)))
        marker.addView(text(state.label,12,accent,true).apply { gravity=Gravity.END },size(0,-2,1f))
        card.addView(marker)
        card.addView(text(item.title,18,colors.text,true).apply {
            minLines=2; maxLines=3; ellipsize=android.text.TextUtils.TruncateAt.END
            setPadding(0,dp(12),0,dp(4))
        })
        card.addView(text(item.summary,13,colors.muted).apply {
            maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END
        },size(-1,-2,1f))
        val progress=if(state==ReadingDesk.Filter.ACTIVE) "读到第 ${ReadingDesk.index(item,mark)+1} 章" else "${item.chapters.size} 章"
        card.addView(text(progress,12,accent).apply { setPadding(0,dp(12),0,0) })
        feedback.latest(item.id,null)?.let{ card.addView(text("评分 "+it.score+"/10",12,colors.green)) }
        return card
    }

    private fun syncCaption():String {
        val n=feedback.pending().size
        return if(n==0) "评分已同步或暂无评分" else "同步评分 · $n 条待同步"
    }
    private fun syncFeedback(done:()->Unit = {}) {
        if(feedbackSyncing)return
        val pending=feedback.pending()
        if(pending.isEmpty()){Toast.makeText(activity,"暂无待同步评分",Toast.LENGTH_SHORT).show();return}
        val token=feedbackToken()
        if(token.isBlank() || activity.packageName.endsWith(".qa")){
            Toast.makeText(activity,"评分已保存本机；连接正式私仓后可再同步",Toast.LENGTH_LONG).show();return
        }
        feedbackSyncing=true
        worker.execute {
            val count=runCatching{
                val cloud=TodoHistoryCloud(activity.applicationContext,token)
                var saved=0
                for(event in pending){
                    if(feedbackToken()!=token)break
                    cloud.appendFeedback(event)
                    if(!feedback.sent(event))break
                    saved++
                }
                saved
            }.getOrDefault(0)
            activity.runOnUiThread {
                feedbackSyncing=false
                if(!activity.isDestroyed){
                    Toast.makeText(activity,"已同步 "+count+" 条，剩余 "+feedback.pending().size+" 条",Toast.LENGTH_LONG).show()
                    done()
                }
            }
        }
    }
    private fun ratingAction(item:TxtBook,chapter:TxtChapter?):TextView {
        fun caption():String{
            val label=if(chapter==null)"全书评分" else "本章评分"
            return feedback.latest(item.id,chapter?.path)?.let{label+" · "+it.score+"/10"} ?: (label+" · 未评分")
        }
        val button=action(caption(),if(chapter==null)"给全书评分" else "给本章评分"){}
        button.setOnClickListener {
            val snapshot=shelf?:return@setOnClickListener
            val previous=feedback.latest(item.id,chapter?.path)
            val content=column().apply{padded(this,16)}
            content.addView(text("0–10 分 · 可以重复评价，旧评价保留",13,colors.muted))
            val score=android.widget.Spinner(activity).apply{
                adapter=android.widget.ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,listOf("请选择评分")+(0..10).map{it.toString()+" 分"})
                setSelection(previous?.score?.plus(1)?:0)
                contentDescription="评分"
            }
            content.addView(score)
            fun field(hint:String,value:String)=android.widget.EditText(activity).apply{
                this.hint=hint;setText(value);minLines=2;maxLines=5;textSize=15f
                inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                filters=arrayOf(android.text.InputFilter.LengthFilter(1000))
            }
            val like=field("喜欢的地方（选填）",previous?.liked.orEmpty())
            val improve=field("不喜欢 / 希望 AI 怎样改进（选填）",previous?.improve.orEmpty())
            content.addView(like);content.addView(improve)
            val wrap=ScrollView(activity).apply{addView(content)}
            val dialog=android.app.AlertDialog.Builder(activity).setTitle(chapter?.title?:item.title)
                .setView(wrap).setNegativeButton("取消",null)
                .setNeutralButton("同步待传评分"){_,_->syncFeedback()}
                .setPositiveButton("保存并同步",null).create()
            dialog.setOnShowListener{
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                    if(score.selectedItemPosition==0){Toast.makeText(activity,"请先选择评分",Toast.LENGTH_SHORT).show();return@setOnClickListener}
                    val event=runCatching{TxtFeedback.create(snapshot,item,chapter,score.selectedItemPosition-1,like.text.toString(),improve.text.toString())}.getOrNull()
                    if(event==null || !feedback.save(event)){
                        Toast.makeText(activity,"保存失败，内容未关闭，请重试",Toast.LENGTH_LONG).show();return@setOnClickListener
                    }
                    button.text=caption();dialog.dismiss();syncFeedback()
                }
            }
            dialog.show()
        }
        return button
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
            val mark = marks.load(item.id)
            val idx = ReadingDesk.index(item,mark)
            val cursor = item.chapters.getOrNull(idx) ?: first
            val readButton = action(if(idx < 0) "开始阅读" else "继续阅读 · 第 ${idx+1} 章", color = colors.bg) { startReading(cursor) }.apply {
                background = GradientDrawable().apply { setColor(SoulColors.blue); cornerRadius = dp(10).toFloat() }
            }
            controls.addView(readButton,size().apply { topMargin = dp(10) })
        }
        controls.addView(ratingAction(item,null))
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
        val current = book ?: return
        val title = current.title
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
            list.addView(ratingAction(current,chapter),size().apply { topMargin=dp(16) })
            val i=current.chapters.indexOf(chapter)
            val prev = current.chapters.getOrNull(i-1)
            val next = current.chapters.getOrNull(i+1)
            val progress = marks.load(current.id)
            val same = progress?.path==chapter.path
            val startFraction=if(same) progress?.fraction ?: 0 else 0
            var done = progress?.finishedAt?.takeIf { it == current.chapters.size } ?: 0
            val footer=row()
            prev?.let { footer.addView(action("上一章") { read(it) },size(0,-2,1f)) }
            if(next!=null) footer.addView(action("下一章") { read(next) },size(0,-2,1f))
            else footer.addView(action(if(done>0) "已读完 · 回书架" else "标记读完") {
                done=current.chapters.size; marks.write(current.id,ReadingDesk.Mark(chapter.path,1000,System.currentTimeMillis(),done))
                flushPosition=null; library()
            },size(0,-2,1f))
            list.addView(footer,size().apply { topMargin=dp(20) })
            style()
            val scroller=scroll
            val stamp=version
            var ready=false
            var savedFraction=startFraction
            fun persist(fraction:Int) {
                marks.write(current.id,ReadingDesk.Mark(chapter.path,fraction,System.currentTimeMillis(),done))
                savedFraction=fraction
            }
            fun stash() {
                if(!ready) return
                val span=(scroller.getChildAt(0).height-scroller.height).coerceAtLeast(0)
                val fraction=if(span<=0) 0 else ((scroller.scrollY.toLong()*1000)/span).toInt().coerceIn(0,1000)
                if(fraction!=savedFraction) persist(fraction)
            }
            persist(startFraction)
            val save=Runnable { if(version==stamp) stash() }
            flushPosition={ scroller.removeCallbacks(save); stash() }
            scroller.addOnLayoutChangeListener(object: View.OnLayoutChangeListener {
                override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,orr:Int,ob:Int) {
                    if(b<=t || version!=stamp) return
                    scroller.removeOnLayoutChangeListener(this)
                    scroller.post {
                        if(version!=stamp) return@post
                        val span=(scroller.getChildAt(0).height-scroller.height).coerceAtLeast(0)
                        scroller.scrollTo(0,(span.toLong()*startFraction/1000).toInt())
                        ready=true
                    }
                }
            })
            scroller.setOnScrollChangeListener { _:View, _:Int, _:Int, _:Int, _:Int ->
                if(ready) { scroller.removeCallbacks(save); scroller.postDelayed(save,200L) }
            }
        }
        val cached = lastChapter
        if (cached != null && cached.first == chapter) render(cached.second)
        else load(Loading.CHAPTER, { remote.loadChapter(snapshot,chapter) }, { read(chapter) }, success = ::render)
    }
}
