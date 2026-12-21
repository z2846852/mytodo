package com.z2846852.mysoul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.hypot
import kotlin.random.Random

/** Deterministic, offline visual map. Gesture coordinates are in viewport pixels. */
internal class WelfareGraphView(
    context: Context,
    nodes: List<Node>,
    catalog: List<Node>,
    private val explicitRelations: List<Pair<Int, Int>>? = null,
    private val onToggle: ((Int) -> Unit)? = null,
    private val persistentSelection: Boolean = onToggle != null,
    private val centerSparse: Boolean = false,
    private val quietOverview: Boolean = false,
    private val onFocusChanged: (Int?) -> Unit
) : View(context) {
    data class Node(val id: Int, val title: String, val category: String, val selected: Boolean, val hasNote: Boolean, val keyword: String)
    private data class Star(val id: Int, val position: PointF, val color: Int, val group: Int)
    private data class Cluster(val name: String, val center: PointF, val color: Int, val members: List<Star>, val glow: RadialGradient)
    private data class Spark(val x: Float, val y: Float, val radius: Float, val alpha: Int)
    private data class Caption(
        val starId: Int?, val text: String, val bold: Boolean, val color: Int,
        val pixelSize: Float, val baselineInset: Float, val candidate: GraphCaptionLayout.Candidate
    )

    private val density = resources.displayMetrics.density
    private val worldWidth = 1000f
    private val worldHeight = maxOf(if(explicitRelations==null)1360f else 390f, ((catalog.map { it.category }.distinct().size + 1) / 2) * 267f + 25f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val captionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    // The tap targets come from the last rendered frame, never from suppressed labels.
    private var renderedCaptions = emptyList<GraphCaptionLayout.Placed>()
    private var renderedCaptionOwners = emptyMap<Int, Int>()
    private var renderedLabelState: List<Float>? = null
    private val titleFace = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val normalFace = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val palette = listOf("#7AEBD4", "#72B8FF", "#AEA0FF", "#EA96EF", "#FF9CB5", "#FDB78A", "#F9DA7F", "#AFF0A0", "#77E1FF", "#98A8FF").map { Color.parseColor(it) }
    private var dataById = nodes.associateBy { it.id }
    private val sparse = centerSparse && catalog.map { it.category }.distinct().size == 1 && catalog.size <= 5
    private val clusters = place(catalog)
    private val starsById = clusters.flatMap { it.members }.associateBy { it.id }
    private var visibleStars = starsById.values.filter { it.id in dataById }
    private var visibleClusters = clusters.filter { cluster -> cluster.members.any { it.id in dataById } }
    private var activeRelations = emptyList<Pair<Star, Boolean>>()
    private var litRelations = emptyList<WelfareGraphLayout.Edge>()
    private var doubleTapId: Int? = null
    private var scale = 1f
    private var baseScale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var hadMultiplePointers = false
    var focusedId: Int? = null
        private set
    private var sky: LinearGradient? = null

    // Connect concrete pairs with shared activities; same-category lines are drawn separately.
    private val bridges = listOf(
        1 to 56, 5 to 13, 10 to 95, 12 to 51, 14 to 88, 16 to 98, 20 to 59,
        23 to 61, 24 to 65, 27 to 36, 28 to 87, 33 to 49, 34 to 54, 35 to 92,
        36 to 62, 38 to 67, 47 to 89, 50 to 97, 53 to 80, 58 to 69, 60 to 93,
        68 to 83, 72 to 95, 76 to 86, 77 to 90, 81 to 82, 85 to 86, 93 to 99
    )

    private val sparks = Random(2048).let { random ->
        List(130) {
            Spark(random.nextFloat() * worldWidth, random.nextFloat() * worldHeight,
                0.7f + random.nextFloat() * 1.6f, 24 + random.nextInt(70))
        }
    }

    init {
        contentDescription = if (onToggle != null) "福利星图，单击查看关联，双击星星点亮或熄灭，双指缩放，拖动平移。读屏操作请切到列表。" else "星图，双指缩放，拖动平移；点一颗星显示关联。"
        updateLitRelations()
        isClickable = true
    }

    /** Update preferences without resetting zoom or re-laying the constellation. */
    fun updateNodes(nodes: List<Node>) {
        val next = nodes.associateBy { it.id }
        val filterChanged = next.keys != dataById.keys
        dataById = next
        if (filterChanged) {
            visibleStars = starsById.values.filter { it.id in next }
            visibleClusters = clusters.filter { cluster -> cluster.members.any { it.id in next } }
            if (focusedId?.let { it !in next } == true) focus(null)
            else updateRelations()
        }
        updateLitRelations()
        invalidate()
    }

    private fun updateLitRelations() {
        if (!persistentSelection) return
        val all = starsById.values.map { WelfareGraphLayout.Star(it.id, it.group, WelfareGraphLayout.Point(it.position.x, it.position.y)) }
        litRelations = if(explicitRelations!=null)emptyList() else WelfareGraphLayout.litRelations(all, dataById.keys, dataById.values.filter { it.selected }.mapTo(hashSetOf()) { it.id }, bridges)
    }

    private fun place(nodes: List<Node>): List<Cluster> {
        return nodes.sortedBy { it.id }.groupBy { it.category }.entries.mapIndexed { index, (category, items) ->
            // Freeze the positions from the complete catalog, never from a filter or a selection.
            val (x, y) = if(sparse) WelfareGraphLayout.Point(500f,195f) else WelfareGraphLayout.center(index)
            val center = PointF(x, y)
            val color = palette[index % palette.size]
            val members = items.mapIndexed { i, node ->
                val (px, py) = if(sparse) WelfareGraphLayout.Point(x+(i-(items.size-1)/2f)*158f,
                    y+if(i%2==0)24f else -18f) else WelfareGraphLayout.position(index, i, items.size)
                Star(node.id, PointF(px, py), color, index)
            }
            val glow = RadialGradient(x, y, 175f, intArrayOf(
                alpha(color, 44), alpha(color, 20), alpha(color, 0)
            ), null, Shader.TileMode.CLAMP)
            Cluster(category, center, color, members, glow)
        }
    }

    private fun focus(id: Int?) {
        if (focusedId == id) return
        focusedId = id
        updateRelations()
        invalidate()
        onFocusChanged(id)
    }

    fun selectNode(id:Int?) { if (id == null || id in dataById) focus(id) }

    fun relationCount(): Int = activeRelations.size

    private fun updateRelations() {
        val visible = visibleStars.map {
            WelfareGraphLayout.Star(it.id, it.group, WelfareGraphLayout.Point(it.position.x, it.position.y))
        }
        if (explicitRelations != null) {
            val picked = focusedId
            val visibleIds = dataById.keys
            activeRelations = explicitRelations.mapNotNull { (from, to) ->
                val next = when (picked) { from -> to; to -> from; else -> null }
                if (next == null || next !in visibleIds) null else starsById[next]?.let { it to true }
            }.distinctBy { it.first.id }
            return
        }
        activeRelations = WelfareGraphLayout.relations(focusedId, visible, bridges).mapNotNull { relation ->
            starsById[relation.id]?.let { it to relation.crossCategory }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            sky = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(Color.rgb(10, 18, 38), Color.rgb(16, 16, 38), Color.rgb(8, 12, 25)),
                null, Shader.TileMode.CLAMP)
            fit()
        }
    }

    /** Fits all 100 stars; the selected star remains selected. */
    fun fit() {
        if (width <= 0 || height <= 0) return
        val inset = 12 * density
        baseScale = minOf((width - inset * 2) / worldWidth, (height - inset * 2) / worldHeight).coerceAtLeast(0.01f)
        scale = baseScale
        offsetX = (width - worldWidth * scale) / 2f
        offsetY = (height - worldHeight * scale) / 2f
        invalidate()
    }

    private fun alpha(color: Int, amount: Int): Int = (color and 0xFFFFFF) or (amount.coerceIn(0, 255) shl 24)
    private fun circle(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, outline: Float = 0f) {
        paint.color = color
        paint.style = if (outline > 0) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = outline
        canvas.drawCircle(x, y, radius, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.style = Paint.Style.FILL
        paint.shader = sky
        paint.color = Color.WHITE
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)
        sparks.forEach { circle(canvas, it.x, it.y, it.radius, alpha(0xAFC8FF, it.alpha)) }
        visibleClusters.forEach { cluster ->
            val (x, y) = cluster.center.let { it.x to it.y }
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.shader = cluster.glow
            canvas.drawCircle(x, y, 175f, paint)
            paint.shader = null
        }
        litRelations.forEach { edge ->
            val from = starsById.getValue(edge.from)
            val to = starsById.getValue(edge.to)
            line(canvas, from, to, edge.crossCategory, if (dataById[from.id]?.selected == true && dataById[to.id]?.selected == true) 1f else .62f)
        }
        val focused = focusedId?.let(starsById::get)
        if (focused != null) activeRelations.forEach { (neighbor, shared) -> line(canvas, focused, neighbor, shared) }
        visibleStars.forEach { star ->
            val node = dataById[star.id] ?: return@forEach
            val p = star.position
            val highlighted = node.selected || (!persistentSelection && star.id == focusedId)
            val r = if (highlighted) 11.5f else 7.5f + (star.id % 3)
            if (highlighted) {
                circle(canvas, p.x, p.y, r + 13f, alpha(star.color, 32))
                circle(canvas, p.x, p.y, r + 6f, alpha(star.color, 172), 2f)
            }
            if (persistentSelection && star.id == focusedId) circle(canvas, p.x, p.y, r + 10f, alpha(Color.WHITE, 210), 1.5f)
            circle(canvas, p.x, p.y, r, alpha(star.color, if (highlighted) 255 else if (persistentSelection) 118 else 222))
            circle(canvas, p.x - 2f, p.y - 2f, r * 0.32f, alpha(Color.WHITE, if (highlighted || !persistentSelection) 194 else 85))
            if (node.hasNote) {
                circle(canvas, p.x + r + 6f, p.y - r - 5f, 4.2f, Color.rgb(255, 215, 141))
            }
        }
        canvas.restore()
        drawCaptions(canvas)
    }

    private fun drawCaptions(canvas: Canvas) {
        val edge = 6f * density
        val pixelWidth = width - edge * 2
        if (pixelWidth <= 0 || height <= edge * 2) return
        val viewport = GraphCaptionLayout.Bounds(edge, edge, width - edge, height - edge)
        val zoom = scale / baseScale
        val fontScale = resources.configuration.fontScale.coerceIn(1f, 1.45f)
        val gap = 2f * density
        val captions = mutableListOf<Caption>()

        fun add(value: String, starId: Int?, x: Float, anchors: List<Float>, priority: Int,
                size: Float, bold: Boolean, color: Int, maxWidth: Float) {
            captionPaint.typeface = if (bold) titleFace else normalFace
            captionPaint.textSize = size * density * fontScale
            val padding = 3f * density
            val room = minOf(pixelWidth, maxWidth * density) - padding * 2
            if (room <= 0f) return
            val title = TextUtils.ellipsize(value, captionPaint, room, TextUtils.TruncateAt.END).toString()
            if (title.isBlank() || title == "…") return
            val pixelSize = captionPaint.textSize
            val metrics = captionPaint.fontMetrics
            val halfWidth = (captionPaint.measureText(title) / 2f + padding).coerceAtMost(pixelWidth / 2)
            val center = x.coerceIn(edge + halfWidth, width - edge - halfWidth)
            val height = metrics.descent - metrics.ascent + padding * 2f
            val placements = anchors.map { top ->
                GraphCaptionLayout.Bounds(center - halfWidth, top, center + halfWidth, top + height)
            }
            captions += Caption(starId, title, bold, color, pixelSize, padding - metrics.ascent,
                GraphCaptionLayout.Candidate(captions.size, priority, placements))
        }

        visibleClusters.forEach { cluster ->
            val x = cluster.center.x * scale + offsetX
            val y = (cluster.center.y - 114f) * scale + offsetY
            if (x in 0f..width.toFloat() && y in -20f * density..height.toFloat()) {
                add(cluster.name, null, x, listOf(y, y - 19f * density, y + 18f * density),
                    priority = 30, size = 13f, bold = true, color = cluster.color, maxWidth = 142f)
            }
        }
        val protectedPoints = mutableListOf<GraphCaptionLayout.Bounds>()
        visibleStars.forEach { star ->
            val node = dataById.getValue(star.id)
            val x = star.position.x * scale + offsetX
            val y = star.position.y * scale + offsetY
            if (x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return@forEach
            // Guard the point and note badge, not the translucent halo.
            val r = maxOf(3f * density, (if (node.selected || star.id == focusedId) 13f else 10f) * scale)
            val badge = if (node.hasNote) 14f * scale else 0f
            protectedPoints += GraphCaptionLayout.Bounds(x - r, y - r - badge, x + r + badge, y + r)
            val focused = star.id == focusedId
            if (!focused && (node.keyword.isBlank() || (quietOverview && zoom < 1.65f))) return@forEach
            val title = (if (focused || zoom >= 2.35f) node.title else node.keyword).ifBlank { node.keyword }
            val color = if (focused || node.selected) star.color else soften(star.color)
            val below = y + r + gap
            val size = if (focused) 14f else if (zoom >= 1.65f) 13f else 12f
            val above = y - r - gap - 24f * density * fontScale
            val anchors = if (focused) listOf(below, above) else listOf(below)
            add(title, star.id, x, anchors, priority = if (focused) 40 else if (node.selected) 20 else 10,
                size = size, bold = focused || node.selected, color = color,
                maxWidth = if (focused) 242f else if (zoom >= 2.35f) 142f else 106f)
        }
        val placed = GraphCaptionLayout.place(viewport, captions.map { it.candidate }, protectedPoints, gap)
        renderedCaptions = placed
        renderedCaptionOwners = captions.mapNotNull { c -> c.starId?.let { c.candidate.key to it } }.toMap()
        renderedLabelState = listOf(scale, offsetX, offsetY)
        placed.forEach { item ->
            val c = captions[item.key]
            val bounds = item.bounds
            caption(canvas, c.text, (bounds.left + bounds.right) / 2f, bounds.top + c.baselineInset,
                c.pixelSize, c.color, c.bold)
        }
    }

    private fun soften(color: Int): Int {
        fun lift(channel: Int) = channel + (255 - channel) * 21 / 100
        return Color.rgb(lift(Color.red(color)), lift(Color.green(color)), lift(Color.blue(color)))
    }

    private fun line(canvas: Canvas, from: Star, to: Star, shared: Boolean, strength: Float = 1f) {
        paint.shader = LinearGradient(from.position.x, from.position.y, to.position.x, to.position.y,
            alpha(from.color, ((if (shared) 224 else 176) * strength).toInt()), alpha(to.color, ((if (shared) 196 else 140) * strength).toInt()),
            Shader.TileMode.CLAMP)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (shared) 3.6f else 2.6f
        paint.alpha = 255
        canvas.drawLine(from.position.x, from.position.y, to.position.x, to.position.y, paint)
        paint.shader = null
    }

    private fun caption(canvas: Canvas, title: String, x: Float, baseline: Float, size: Float, color: Int, bold: Boolean) {
        paint.typeface = if (bold) titleFace else normalFace
        paint.textSize = size
        paint.textAlign = Paint.Align.CENTER
        paint.color = alpha(0x090F21, 232)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.5f * density
        canvas.drawText(title, x, baseline, paint)
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawText(title, x, baseline, paint)
    }

    private fun clampViewport() {
        val pad = 34f * density
        val gridWidth = worldWidth * scale
        val gridHeight = worldHeight * scale
        offsetX = if (gridWidth <= width) (width - gridWidth) / 2f
            else offsetX.coerceIn(width - gridWidth - pad, pad)
        offsetY = if (gridHeight <= height) (height - gridHeight) / 2f
            else offsetY.coerceIn(height - gridHeight - pad, pad)
    }

    private fun zoomAt(px: Float, py: Float, factor: Float) {
        val next = (scale * factor).coerceIn(baseScale, baseScale * 10f)
        val ratio = next / scale
        offsetX = px - (px - offsetX) * ratio
        offsetY = py - (py - offsetY) * ratio
        scale = next
        clampViewport()
        invalidate()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAt(detector.focusX, detector.focusY, detector.scaleFactor)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (hadMultiplePointers || pinch.isInProgress) return false
            offsetX -= distanceX
            offsetY -= distanceY
            clampViewport()
            invalidate()
            return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hadMultiplePointers) return false
            focus(hitStar(e)?.takeUnless { it == focusedId })
            performClick()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (hadMultiplePointers) return false
            doubleTapId = if (onToggle != null) hitStar(e) else null
            if (doubleTapId == null) {
                if (scale >= baseScale * 8f) fit() else zoomAt(e.x, e.y, 1.85f)
            }
            return true
        }
        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val id = doubleTapId
                doubleTapId = null
                if (!hadMultiplePointers && id != null && id == hitStar(e)) {
                    focus(id)
                    onToggle?.invoke(id)
                    performClick()
                }
            } else if (e.actionMasked == MotionEvent.ACTION_CANCEL) doubleTapId = null
            return true
        }
    })

    private fun hitStar(e: MotionEvent): Int? {
        val worldX = (e.x - offsetX) / scale
        val worldY = (e.y - offsetY) / scale
        val nearest = visibleStars.asSequence().map { star ->
            star to hypot(worldX - star.position.x, worldY - star.position.y)
        }.minByOrNull { it.second }
        if (nearest != null && nearest.second <= 14f) return nearest.first.id
        if (renderedLabelState == listOf(scale, offsetX, offsetY)) {
            val label = GraphCaptionLayout.labelAt(renderedCaptions, e.x, e.y)
            if (label != null) return renderedCaptionOwners[label]?.takeIf { it in dataById }
        }
        val hitRadius = maxOf(17f * density / scale, 16f)
        return nearest?.takeIf { it.second <= hitRadius }?.first?.id
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            hadMultiplePointers = false
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.pointerCount > 1) hadMultiplePointers = true
        pinch.onTouchEvent(event)
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
