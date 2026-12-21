package com.z2846852.mysoul

import android.content.Context
import android.os.Handler
import android.text.TextUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Text only: all local thumbnail work belongs to the bottom pending gallery. */
internal class AlbumIngestPreview(
    private val context: Context, private val main: Handler, private val current: () -> AlbumProcessingText?
) {
    private var resumed = false
    private var destroyed = false
    private var last: AlbumProcessingText? = null
    private val folder = caption(14f, SoulColors.text, TextUtils.TruncateAt.START)
    private val file = caption(13f, SoulColors.muted, TextUtils.TruncateAt.END)
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(4), dp(8), dp(4))
        setBackgroundColor(SoulColors.panel)
        addView(folder)
        addView(file)
        visibility = View.GONE
    }
    private val poll: Runnable = object : Runnable {
        override fun run() {
            refresh()
            if (resumed) main.postDelayed(this, 400L)
        }
    }

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
    private fun caption(sp: Float, color: Int, where: TextUtils.TruncateAt) = TextView(context).apply {
        textSize = sp
        setTextColor(color)
        setSingleLine(true)
        ellipsize = where
    }

    fun start() {
        if (destroyed || resumed) return
        resumed = true
        poll.run()
    }

    fun stop() {
        resumed = false
        main.removeCallbacks(poll)
        render(null)
    }

    fun close() {
        stop()
        destroyed = true
    }

    fun refresh() {
        if (!destroyed) render(if (resumed) current() else null)
    }

    private fun render(next: AlbumProcessingText?) {
        if (next == last) return
        last = next
        folder.text = next?.folder.orEmpty()
        file.text = next?.file.orEmpty()
        // Keep a stable two-line region while the runner is active, including between files.
        view.visibility = if (next == null) View.GONE else View.VISIBLE
    }
}
