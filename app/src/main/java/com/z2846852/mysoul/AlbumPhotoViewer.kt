package com.z2846852.mysoul

import android.app.Activity
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

internal data class AlbumSlide(val id: String, val label: String)

/** Same viewer, insets and gesture recognizer as the phone album. Only the
 * source is different: paired, memory-only JPEG previews, never originals. */
internal class AlbumPhotoViewer(
    private val host: Activity,
    private val executor: ExecutorService,
    start: Int,
    private val count: () -> Int,
    private val at: (Int) -> AlbumSlide?,
    private val read: (String) -> Bitmap,
    private val onDenied: (AlbumHttpError) -> Unit,
    private val onExit: (Int) -> Unit,
    private val hasMore: () -> Boolean = { false },
    private val requestMore: (() -> Unit)? = null,
    private val total: () -> Int = count,
    private val review: ((Int) -> Unit)? = null,
    private val home: (() -> Unit)? = null
) {
    private val cursor = AlbumViewerCursor(start)
    val position get() = cursor.position
    private val dialog = GalleryViewerDialog(host)
    private val image = GalleryZoomImage(host)
    private var job: Future<*>? = null
    private var sequence = 0
    private fun dp(value: Int) = (host.resources.displayMetrics.density * value).toInt()
    private val title = TextView(host).apply {
        textSize = 14f
        setTextColor(SoulColors.text)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }
    private fun button(name: String, tap: () -> Unit) = Button(host).apply {
        text = name
        textSize = 14f
        minWidth = 0
        minimumWidth = 0
        setPadding(0, 0, 0, 0)
        setTextColor(SoulColors.text)
        setBackgroundColor(SoulColors.bg)
        setOnClickListener { tap() }
    }
    private val previous = button("上一张") { move(-1) }
    private val following = button("下一张") { move(1) }
    private val status = TextView(host).apply {
        setTextColor(SoulColors.text)
        gravity = Gravity.CENTER
        textSize = 14f
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    init {
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.toolbar.apply {
            addView(button("‹ 返回") { dismiss() }, LinearLayout.LayoutParams(dp(62), dp(48)))
            addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
            home?.let {
                addView(button("首页") { dismiss(); it() }.apply {
                    contentDescription = "直接返回 My Todo 首页"
                }, LinearLayout.LayoutParams(dp(52), dp(48)))
            }

            if (review != null) addView(button("复核") {
                val selected = position
                dismiss()
                review.invoke(selected)
            }.apply { setTextColor(SoulColors.green) }, LinearLayout.LayoutParams(dp(62), dp(48)))
        }
        image.onNavigate = ::move
        dialog.media.apply {
            addView(image, FrameLayout.LayoutParams(-1, -1))
            addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        val navigation = LinearLayout(host).apply {
            setBackgroundColor(SoulColors.bg)
            addView(previous, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(following, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        dialog.panel.addView(navigation)
        image.setOnClickListener {
            val visibility = if (navigation.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
            dialog.toolbar.visibility = visibility
            navigation.visibility = visibility
        }
        dialog.setOnDismissListener {
            release()
            onExit(position)
        }
    }

    fun show() {
        dialog.show()
        display()
    }

    private fun release() {
        sequence++
        job?.cancel(true)
        job = null
        image.setImageBitmap(null)
    }

    fun dismiss() {
        release()
        dialog.dismiss()
    }

    private fun move(by: Int) {
        if (!dialog.isShowing) return
        if (cursor.step(by, count(), hasMore())) display()
        else if (cursor.waiting) {
            buttons()
            requestMore?.invoke()
        }
    }

    fun appended() {
        if (!dialog.isShowing) return
        if (cursor.appended(count())) display() else buttons()
    }

    fun appendFailed() {
        if (!dialog.isShowing) return
        val requested = cursor.waiting
        cursor.failed()
        buttons()
        if (requested) following.text = "重试下一张"
    }

    private fun buttons() {
        val item = at(position) ?: return
        title.text = "${position + 1} / ${total()}  ·  " + item.label
        previous.isEnabled = position > 0
        following.isEnabled = !cursor.waiting && (position + 1 < count() || hasMore())
        previous.alpha = if (previous.isEnabled) 1f else .4f
        following.alpha = if (following.isEnabled) 1f else .4f
        following.text = if (cursor.waiting) "正在加载…" else "下一张"
    }

    private fun display() {
        val slide = at(position) ?: return dismiss()
        release()
        buttons()
        image.contentDescription = slide.label + " · 电脑预览图"
        status.visibility = View.VISIBLE
        status.text = "正在读取预览…"
        status.setOnClickListener(null)
        status.isClickable = false
        val ticket = sequence
        job = executor.submit {
            val result = runCatching { read(slide.id) }
            host.runOnUiThread {
                // A superseded image must not replace the current one, but its
                // authorization failure still applies throughout this scope.
                val denied = result.exceptionOrNull() as? AlbumHttpError
                if (denied != null && (denied.status == 401 || denied.status == 403)) {
                    dismiss()
                    onDenied(denied)
                    return@runOnUiThread
                }
                if (ticket != sequence || !dialog.isShowing || at(position)?.id != slide.id) return@runOnUiThread
                result.fold({
                    image.setImageBitmap(it)
                    status.visibility = View.GONE
                }, {
                    status.text = "读取失败 · 点此重试"
                    status.setPadding(dp(16), dp(16), dp(16), dp(16))
                    status.setOnClickListener { display() }
                })
            }
        }
        if (cursor.nearEnd(count()) && hasMore()) requestMore?.invoke()
    }
}
