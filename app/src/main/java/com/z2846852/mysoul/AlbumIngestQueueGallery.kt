package com.z2846852.mysoul

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class IngestQueueTile(val rowId: Long, val uri: String, val image: Boolean)

/** The gallery has a virtual row count, but only one small SQL window and bounded bitmaps. */
internal object AlbumIngestQueueWindow {
    const val COLUMNS = 4
    const val PAGE_ITEMS = 128
    private const val BEFORE_ROWS = 8

    fun pending(total: Int, sent: Int, duplicate: Int, failed: Int) =
        (total - sent - duplicate - failed).coerceAtLeast(0)

    fun rows(items: Int) = (items.coerceAtLeast(0) + COLUMNS - 1) / COLUMNS

    fun firstItem(firstRow: Int) = (firstRow - BEFORE_ROWS).coerceAtLeast(0) * COLUMNS

    fun covers(start: Int, total: Int, firstRow: Int, visibleRows: Int): Boolean {
        val first = firstRow * COLUMNS
        val end = minOf(total, (firstRow + visibleRows + 2) * COLUMNS)
        return first >= start && end <= start + PAGE_ITEMS
    }
}

/**
 * Read-only local pending queue. This ListView shares the page's existing controls as a header,
 * so the grid can scroll to the last pending file without nested scrolling or eager image decode.
 * Neither of the gallery executors is used by the backup runner.
 */
internal class AlbumIngestQueueGallery(
    private val activity: Activity, private val list: ListView,
    private val store: IngestStore, private val main: Handler,
    private val onReadError: () -> Unit
) {
    private data class Target(val id: String, val count: Int, val trial: Boolean,
                              val scope: IngestMediaSource.Scope)
    private data class Window(val start: Int, val tiles: List<IngestQueueTile>) {
        fun tile(index: Int) = tiles.getOrNull(index - start)
    }
    private data class ReadResult(val window: Window, val anchorRow: Int?)
    private class ThumbnailTask(val cancel: CancellationSignal) { var future: Future<*>? = null }

    private val query = Executors.newSingleThreadExecutor()
    private val decoder = ThreadPoolExecutor(3, 3, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(64), ThreadPoolExecutor.AbortPolicy())
    private val cache = object : LruCache<IngestQueueTile, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: IngestQueueTile, value: Bitmap) = value.allocationByteCount
    }
    private val tasks = mutableMapOf<TileView, ThumbnailTask>()
    private var target: Target? = null
    private var window: Window? = null
    private var count = 0
    private var generation = 0L
    private var reading = false
    private var resumed = false
    private var closed = false
    private var scrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE
    private val adapter = object : BaseAdapter() {
        override fun getCount() = AlbumIngestQueueWindow.rows(this@AlbumIngestQueueGallery.count)
        override fun getItem(position: Int) = window?.tile(position * AlbumIngestQueueWindow.COLUMNS)
        override fun getItemId(position: Int) = position.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = false
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? TileRow ?: TileRow()
            row.bind(position)
            return row
        }
    }

    init {
        list.adapter = adapter
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                scrollState = state
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) pump()
            }
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) { pump() }
        })
    }

    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density + 0.5f).toInt()
    private fun firstRow() = (list.firstVisiblePosition - list.headerViewsCount).coerceAtLeast(0)

    fun start() {
        if (closed || resumed) return
        resumed = true
        pump()
    }

    fun stop() {
        resumed = false
        generation++
        window = null
        clearThumbnails()
        adapter.notifyDataSetChanged()
    }

    fun close() {
        if (closed) return
        stop()
        closed = true
        query.shutdownNow()
        decoder.shutdownNow()
    }

    fun show(id: String?, remaining: Int, trial: Boolean, scope: IngestMediaSource.Scope) {
        val next = id?.let { Target(it, remaining, trial, scope) }
        val old = target
        target = next
        if (old?.id != next?.id || old?.trial != next?.trial || old?.scope != next?.scope) {
            generation++
            window = null
            count = next?.count ?: 0
            clearThumbnails()
            adapter.notifyDataSetChanged()
        } else if (remaining == 0 && count != 0) {
            // Last confirmation, or the batch is discarded. Never leave old thumbnails behind.
            generation++
            count = 0
            window = null
            clearThumbnails()
            adapter.notifyDataSetChanged()
        }
        pump()
    }

    private fun pump() {
        if (!resumed || closed || reading) return
        val t = target ?: return
        if (t.count == 0) return
        val first = firstRow().coerceAtMost(AlbumIngestQueueWindow.rows(t.count) - 1)
        val visibleRows = (list.lastVisiblePosition - list.firstVisiblePosition + 1).coerceIn(5, 20)
        val oldWindow = window
        val changed = count != t.count
        if (!changed && oldWindow != null &&
            AlbumIngestQueueWindow.covers(oldWindow.start, t.count, first, visibleRows)) return
        // When the user is looking deep in the queue, preserve a real row identity rather than
        // jumping downwards every time completed files disappear above it.
        val oldPosition = list.firstVisiblePosition
        val oldTop = (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop
        val anchor = if (changed && first > 0 && scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE)
            oldWindow?.tile(first * AlbumIngestQueueWindow.COLUMNS)?.rowId else null
        val ticket = generation
        reading = true
        query.execute {
            val result = runCatching {
                val anchored = anchor?.let {
                    (store.pendingPreviewRank(t.id, it) / AlbumIngestQueueWindow.COLUMNS)
                        .coerceAtMost(AlbumIngestQueueWindow.rows(t.count) - 1)
                }
                val start = AlbumIngestQueueWindow.firstItem(anchored ?: first)
                ReadResult(Window(start, store.pendingPreviewPage(t.id, start, AlbumIngestQueueWindow.PAGE_ITEMS)), anchored)
            }
            main.post {
                reading = false
                if (closed || !resumed) return@post
                if (ticket != generation) { pump(); return@post }
                result.onSuccess { fetched ->
                    val restore = fetched.anchorRow != null && oldPosition == list.firstVisiblePosition &&
                        scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                    count = t.count
                    window = fetched.window
                    adapter.notifyDataSetChanged()
                    if (restore && fetched.anchorRow != first) {
                        list.setSelectionFromTop(list.headerViewsCount + checkNotNull(fetched.anchorRow), oldTop)
                    }
                    // A scroll or a new snapshot may have arrived while reading.
                    pump()
                }.onFailure { onReadError() }
                // A transient DB error is retried on the next 1.5 s progress refresh or scroll.
            }
        }
    }

    private inner class TileRow : LinearLayout(activity) {
        private val cells = List(AlbumIngestQueueWindow.COLUMNS) { TileView() }
        init {
            orientation = HORIZONTAL
            for (cell in cells) addView(cell, LayoutParams(0, -1, 1f).apply {
                leftMargin = dp(1); rightMargin = dp(1); topMargin = dp(1); bottomMargin = dp(1)
            })
        }
        fun bind(row: Int) {
            val available = (list.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels) -
                list.paddingLeft - list.paddingRight
            layoutParams = AbsListView.LayoutParams(-1, (available / AlbumIngestQueueWindow.COLUMNS).coerceAtLeast(dp(48)))
            for ((column, cell) in cells.withIndex()) {
                val index = row * AlbumIngestQueueWindow.COLUMNS + column
                cell.bind(if (resumed) window?.tile(index) else null, index < count)
            }
        }
        fun clear() { cells.forEach { it.bind(null, false) } }
    }

    private inner class TileView : FrameLayout(activity) {
        private val placeholder = TextView(activity).apply {
            textSize = 11f; setTextColor(SoulColors.muted); gravity = Gravity.CENTER
        }
        private val picture = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val video = TextView(activity).apply {
            text = "视频"; textSize = 10f; setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0xAA000000.toInt()); setPadding(dp(4), dp(1), dp(4), dp(1))
            visibility = View.GONE
        }
        private var item: IngestQueueTile? = null
        private var inRange = false
        private var boundGeneration = -1L
        init {
            setBackgroundColor(SoulColors.panel)
            addView(placeholder, LayoutParams(-1, -1))
            addView(picture, LayoutParams(-1, -1))
            addView(video, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
        }

        fun bind(next: IngestQueueTile?, present: Boolean) {
            if (item == next && inRange == present && boundGeneration == generation) return
            boundGeneration = generation
            cancel(this)
            item = next
            inRange = present
            picture.setImageDrawable(null)
            video.visibility = View.GONE
            placeholder.visibility = View.VISIBLE
            visibility = if (present) View.VISIBLE else View.INVISIBLE
            contentDescription = if (present) "待传媒体" else null
            placeholder.text = if (next == null) "加载中…" else if (next.image) "照片" else "视频"
            if (!present || next == null || !resumed) return
            val t = target ?: return
            val uri = Uri.parse(next.uri)
            if (!permitted(t, next, uri)) { placeholder.text = "无法预览"; return }
            cache.get(next)?.let { display(next, it); return }
            if (Build.VERSION.SDK_INT < 29) return
            val ticket = generation
            val request = ThumbnailTask(CancellationSignal())
            tasks[this] = request
            try {
                request.future = decoder.submit {
                    val edge = dp(100).coerceIn(96, 220)
                    val bitmap = runCatching {
                        activity.contentResolver.loadThumbnail(uri, Size(edge, edge), request.cancel)
                    }.getOrNull()
                    main.post {
                        if (tasks[this] !== request) return@post
                        tasks.remove(this)
                        if (!resumed || closed || ticket != generation || item != next || request.cancel.isCanceled) return@post
                        if (bitmap == null) placeholder.text = "无法预览"
                        else {
                            cache.put(next, bitmap)
                            display(next, bitmap)
                        }
                    }
                }
            } catch (_: RejectedExecutionException) {
                tasks.remove(this)
                // Fast flings cannot build an unbounded thumbnail queue.
                item = null
            }
        }

        private fun display(tile: IngestQueueTile, bitmap: Bitmap) {
            picture.setImageBitmap(bitmap)
            placeholder.visibility = View.GONE
            video.visibility = if (tile.image) View.GONE else View.VISIBLE
            contentDescription = if (tile.image) "待传照片" else "待传视频"
        }
    }

    private fun permitted(t: Target, tile: IngestQueueTile, uri: Uri): Boolean {
        if (uri.scheme != "content" || uri.authority !in setOf(MediaStore.AUTHORITY,
                "com.android.providers.media.documents", "com.android.externalstorage.documents",
                "com.android.providers.downloads.documents")) return false
        return if (t.trial) activity.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        else t.scope.selected || if (tile.image) t.scope.images else t.scope.videos
    }

    private fun cancel(cell: TileView) {
        tasks.remove(cell)?.let { request ->
            request.cancel.cancel()
            request.future?.cancel(true)
            decoder.purge()
        }
    }

    private fun clearThumbnails() {
        tasks.keys.toList().forEach(::cancel)
        for (i in 0 until list.childCount) (list.getChildAt(i) as? TileRow)?.clear()
        cache.evictAll()
    }
}
