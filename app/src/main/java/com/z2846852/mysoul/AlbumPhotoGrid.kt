package com.z2846852.mysoul

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.GridView
import kotlin.math.hypot

/** One virtualized grid for both the directory and classification views.
 * Reuse the phone album's density steps and its fine-grained side scrubber. */
internal class AlbumPhotoGrid(context: Context) : GridView(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private val scrubber = GalleryFastScroll(context)
    private var span = 0f
    private var pinching = false
    private var pinchAnchor = 0
    private var columns = GalleryBrowseLayout.COLUMNS
    var nearEnd: ((Int) -> Unit)? = null
    var hint: (Int) -> String = { "照片" }

    init {
        numColumns = columns
        horizontalSpacing = dp(3)
        verticalSpacing = dp(3)
        isVerticalScrollBarEnabled = false
        scrubber.visibility = GONE
        scrubber.onSeek = { fraction, _ ->
            val item = GalleryBrowseLayout.seekIndex(count, fraction)
            if (count > 0) {
                scrubber.hint = hint(item) + " · " + (item + 1) + "/" + count
                setSelection(item)
            }
        }
        setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                val range = (total - visible).coerceAtLeast(0)
                scrubber.visibility = if (range > 0 && visible > 0) VISIBLE else GONE
                if (total == 0 || visible == 0) return
                scrubber.update(first.toFloat() / range.coerceAtLeast(1), hint(first))
                nearEnd?.invoke(first + visible - 1)
            }
        })
    }

    val viewport = FrameLayout(context).apply {
        addView(this@AlbumPhotoGrid, FrameLayout.LayoutParams(-1, -1))
        addView(scrubber, FrameLayout.LayoutParams(dp(180), -1, Gravity.END))
    }

    fun reveal(item: Int) {
        if (item !in 0 until count) return
        val tile = getChildAt(item - firstVisiblePosition)
        if (tile == null || tile.top < 0 || tile.bottom > height)
            setSelection(item)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) pinching = false
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2 && count > 0) {
            // Capture once: GridView may report firstVisiblePosition = 0 while
            // rebuilding rows. Keep the photo between the two fingers visible.
            val x = ((event.getX(0) + event.getX(1)) / 2).toInt()
            val y = ((event.getY(0) + event.getY(1)) / 2).toInt()
            pinchAnchor = pointToPosition(x, y).takeIf { it in 0 until count }
                ?: (firstVisiblePosition + childCount / 2).coerceIn(0, count - 1)
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            pinching = true
            span = distance(event)
            return true
        }
        if (!pinching) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 2 && span > 0f) {
                val now = distance(event)
                val next = GalleryBrowseLayout.zoomColumns(columns, now / span)
                // Bound visible network-backed cells (and keep tap targets usable).
                if (columns != next && next <= 6) {
                    columns = next
                    numColumns = next
                    val anchor = pinchAnchor
                    setSelection(anchor)
                    post { if (columns == next && pinchAnchor == anchor) reveal(anchor) }
                    span = now
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> pinching = false
            MotionEvent.ACTION_POINTER_UP -> span = 0f
        }
        return true
    }

    private fun distance(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
}
