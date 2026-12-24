package com.z2846852.mysoul

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import com.z2846852.mykit.UpdateManager
import kotlin.math.abs

/** One set of app-level controls: diary and album pages use the same implementation. */
internal object ThinkTabChrome {
    const val MAIN_EXTRA = "think_main_tab"
    const val SETTINGS_EXTRA = "think_settings_from_tab"
    data class Tab(val entry: String, val title: String, val symbol: String)
    val tabs = listOf(
        Tab(ThinkLastTab.main(0), "今天", "TODAY"),
        Tab(ThinkLastTab.BACKUP, "备份", "BACKUP"),
        Tab(ThinkLastTab.main(6), "茧房", "COCOON"),
        Tab(ThinkLastTab.main(7), "书架", "BOOKS"),
        Tab(ThinkLastTab.main(8), "工具箱", "TOOLS")
    )
    fun selected(entry: String) = if (entry == ThinkLastTab.COMPUTER) ThinkLastTab.BACKUP else entry
    fun dp(a: Activity, value: Int) = (a.resources.displayMetrics.density * value + .5f).toInt()
    private fun shape(a: Activity, fill: Int, radius: Int, stroke: Int? = null) =
        GradientDrawable().apply {
            setColor(fill); cornerRadius = dp(a, radius).toFloat()
            if (stroke != null) setStroke(dp(a, 1), stroke)
        }
    fun text(a: Activity, value: String, size: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    fun tap(a: Activity, value: String, description: String, action: () -> Unit) =
        text(a, value, 14f, SoulColors.blue).apply {
            gravity = Gravity.CENTER; minHeight = dp(a, 48); contentDescription = description
            isClickable = true; isFocusable = true
            val v = TypedValue()
            if (a.theme.resolveAttribute(android.R.attr.selectableItemBackground, v, true) && v.resourceId != 0)
                setBackgroundResource(v.resourceId)
            setOnClickListener { action() }
        }
    fun header(a: Activity, title: String, settings: () -> Unit, update: () -> Unit, home: (() -> Unit)? = null) =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TodoDesign.emblem(a,"TODAY",SoulColors.green),LinearLayout.LayoutParams(dp(a,30),dp(a,30)).apply{marginEnd=dp(a,8)})
            addView(text(a, title, 19f, SoulColors.text, true).apply { gravity = Gravity.CENTER_VERTICAL },
                LinearLayout.LayoutParams(0, dp(a, 48), 1f))
            home?.let { openHome ->
                addView(tap(a, "首页", "直接返回 My Todo 首页", openHome), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
            }
            addView(tap(a, "设置", "设置", settings), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
            if (a.packageName.endsWith(".qa")) {
                addView(tap(a, "QA", "仅供测试的独立安装包") {
                    android.widget.Toast.makeText(a, "QA 版不安装正式更新", android.widget.Toast.LENGTH_SHORT).show()
                }, LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
            } else addView(tap(a, "更新", "检查并更新 My Todo", update), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
        }
    fun version(a: Activity, updater: UpdateManager) = text(a,
        updater.versionSummary().replace("（尚无本机记录）", "").replace("版本：", " "),
        11f, SoulColors.muted).apply {
        setPadding(dp(a, 6), dp(a, 1), dp(a, 6), dp(a, 6)); maxLines = 2
    }
    fun navigation(a: Activity, active: String, open: (String) -> Unit) = LinearLayout(a).apply {
        background = shape(a, SoulColors.panel, 22, SoulColors.line)
        setPadding(dp(a, 4), dp(a, 5), dp(a, 4), dp(a, 5))
        val selected = selected(active)
        for (tab in tabs) {
            val activeTab = tab.entry == selected
            val caption = tab.title
            val item = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(a, 6), 0, dp(a, 6))
                minimumHeight = dp(a, 48)
                isFocusable = true; isClickable = true; contentDescription = when(tab.entry){ ThinkLastTab.main(0)->"首页"; ThinkLastTab.main(7)->"TXT"; else->caption }; isSelected = activeTab
                background = TodoDesign.touch(a,if(activeTab) SoulColors.selected else SoulColors.panel,if(activeTab) SoulColors.selected else SoulColors.panel,16)
                setOnClickListener { open(tab.entry) }
            }
            item.addView(TodoGlyph(a,tab.symbol,if(activeTab)SoulColors.green else SoulColors.muted),LinearLayout.LayoutParams(dp(a,25),dp(a,25)))
            item.addView(text(a, caption, 11f, if (activeTab) SoulColors.green else SoulColors.muted).apply {
                gravity = Gravity.CENTER; maxLines = 1
                // Keep the system font scale: each label is only two or three characters.
            })
            addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }
    /** Existing native activities retain their permission, viewer and transfer lifecycles. */
    fun open(a: Activity, entry: String) {
        if (!ThinkLastTab.valid(entry)) return
        val target = when (entry) {
            ThinkLastTab.COMPUTER -> ComputerAlbumActivity::class.java
            ThinkLastTab.BACKUP -> AlbumIngestActivity::class.java
            else -> MainActivity::class.java
        }
        val stack = if (entry == ThinkLastTab.main(0))
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        else Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        val intent = Intent(a, target).addFlags(stack or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (target == MainActivity::class.java) intent.putExtra(MAIN_EXTRA, entry)
        ThinkLastTab.save(a, entry)
        a.startActivity(intent)
    }
    fun settings(a: Activity, from: String) {
        a.startActivity(Intent(a, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(SETTINGS_EXTRA, from))
    }
}

/** Finger up enters immersive mode; finger down restores the controls. */
internal object ThinkImmersiveGesture {
    fun target(dx: Float, dy: Float, threshold: Float): Boolean? =
        if (abs(dy) < threshold || abs(dy) <= abs(dx) * 1.3f) null else dy < 0
}

/** A shared fixed header/version and bottom nav around the existing activity content. */
internal class ThinkAlbumChrome(
    private val activity: Activity, private val entry: String, title: String,
    updater: UpdateManager, content: View, private val localTools: View? = null,
    private val leaveGuard: ((() -> Unit) -> Unit)? = null
) {
    private fun navigate(action: () -> Unit) {
        leaveGuard?.invoke(action) ?: action()
    }
    private fun dp(n: Int) = ThinkTabChrome.dp(activity, n)
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(SoulColors.bg)
        setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val side = dp(if (immersive) 0 else 16)
                val vertical = dp(if (immersive) 0 else 8)
                v.setPadding(side + b.left, vertical + b.top, side + b.right, vertical + b.bottom)
            } else {
                val side = dp(if (immersive) 0 else 16)
                val vertical = dp(if (immersive) 0 else 8)
                @Suppress("DEPRECATION")
                v.setPadding(side + insets.systemWindowInsetLeft, vertical + insets.systemWindowInsetTop,
                    side + insets.systemWindowInsetRight, vertical + insets.systemWindowInsetBottom)
            }
            insets
        }
    }
    private val top = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        updater.recordInstalledVersion()
        addView(ThinkTabChrome.header(activity, title, { navigate { ThinkTabChrome.settings(activity, entry) } },
            { navigate { updater.checkAndUpdate() } },
            { navigate { ThinkTabChrome.open(activity, ThinkLastTab.main(0)) } }))
        addView(ThinkTabChrome.version(activity, updater), LinearLayout.LayoutParams(-1, -2))
    }
    private val nav = ThinkTabChrome.navigation(activity, entry) { next ->
        if (entry == ThinkLastTab.COMPUTER && next == ThinkLastTab.BACKUP) {
            navigate {
                ThinkTabChrome.open(activity, next)
                activity.finish()
            }
        } else if (next != ThinkTabChrome.selected(entry)) navigate { ThinkTabChrome.open(activity, next) }
    }
    var immersive = false
        private set
    private var tracking = false
    private var startX = 0f
    private var startY = 0f
    init {
        root.addView(top)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(nav)
    }
    fun showBars() = setImmersive(false)
    private fun setImmersive(value: Boolean) {
        if (immersive == value) return
        immersive = value
        val visibility = if (value) View.GONE else View.VISIBLE
        top.visibility = visibility
        nav.visibility = visibility
        localTools?.visibility = visibility
        root.requestApplyInsets()
    }
    fun observe(event: MotionEvent, scrolling: View?, enabled: Boolean = true) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pos = IntArray(2)
                scrolling?.getLocationOnScreen(pos)
                tracking = enabled && scrolling != null && scrolling.isShown &&
                    event.rawX >= pos[0] && event.rawX < pos[0] + scrolling.width &&
                    event.rawY >= pos[1] && event.rawY < pos[1] + scrolling.height
                startX = event.rawX; startY = event.rawY
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
            MotionEvent.ACTION_UP -> {
                if (tracking && enabled) {
                    val target = ThinkImmersiveGesture.target(event.rawX - startX, event.rawY - startY, dp(44).toFloat())
                    if (target != null) root.post { setImmersive(target) }
                }
                tracking = false
            }
        }
    }
}
