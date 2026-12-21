package com.z2846852.mysoul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** The landing view needs metadata only. No photo is decoded until a group is opened. */
internal class ReviewOverview(
    context: Context, private val data: ReviewIndex, private val choose: (ReviewBucket) -> Unit
) : LinearLayout(context) {
    private val colors = SoulColors
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun label(value: String, size: Float, ink: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        setTextColor(ink)
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = false
    }

    init {
        orientation = VERTICAL
        setPadding(0, dp(5), 0, dp(10))
        addView(object : View(context) {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val h = height.toFloat()
                val w = width.toFloat()
                brush.color = colors.line
                canvas.drawRoundRect(0f, 0f, w, h, h/2, h/2, brush)
                brush.color = colors.green
                if (data.done > 0) canvas.drawRoundRect(0f, 0f, w * data.done / data.items.size, h, h/2, h/2, brush)
            }
        }, LayoutParams(-1, dp(4)).apply { setMargins(dp(5), 0, dp(5), dp(12)) })

        val buckets = ReviewBucket.groups.filter { it != ReviewBucket.UNKNOWN || data.rows(it).isNotEmpty() }
        val priority = data.items.count { !it.done && (it.draft.group == null || it.draft.group == ReviewGroup.PRIVATE) }
        if (priority > 0) {
            val hint = if (ReviewBucket.UNKNOWN in buckets) "先看前两类" else "先看疑似私密"
            addView(label(hint + " · $priority 组待确认", 14f, colors.muted).apply {
                setPadding(dp(5), 0, dp(5), dp(6))
            })
        }
        buckets.chunked(2).forEach { pair ->
            addView(LinearLayout(context).apply {
                pair.forEach { bucket ->
                    addView(card(bucket), LayoutParams(0, -1, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                }
            })
        }
        val files = data.items.sumOf { it.numbers.size.coerceAtLeast(1) }
        if (files > data.items.size) {
            addView(label("$files 张照片 · 合并重复后 " + data.items.size + " 组", 13f, colors.muted).apply {
                setPadding(dp(6), dp(10), dp(6), dp(2))
            })
        }
        if (data.items.isEmpty()) {
            addView(label("共享范围内暂无可分类照片", 14f, colors.muted).apply { gravity = Gravity.CENTER })
        }
    }

    private fun tint(ink: Int): Int {
        fun channel(shift: Int) = (((colors.panel ushr shift) and 255) * 7 + ((ink ushr shift) and 255)) / 8
        return android.graphics.Color.rgb(channel(16), channel(8), channel(0))
    }

    private fun card(bucket: ReviewBucket): View {
        val entries = data.rows(bucket)
        val count = entries.size
        val confirmed = entries.count { it.done }
        val caption = if (bucket == ReviewBucket.UNKNOWN) "无明确初标" else
            "AI 初标 " + (count - confirmed) + " · 人工 " + confirmed
        val ink = when (bucket) {
            ReviewBucket.UNKNOWN -> colors.amber
            ReviewBucket.PRIVATE -> colors.purple
            ReviewBucket.ORDINARY -> colors.blue
            else -> colors.green
        }
        return LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(14))
            contentDescription = bucket.title + " " + count + "，" + caption
            isFocusable = true
            background = RippleDrawable(android.content.res.ColorStateList.valueOf(colors.line),
                GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(tint(ink), colors.panel)).apply {
                    cornerRadius = dp(18).toFloat()
                }, null)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(bucket.title, 16f, ink, true), LayoutParams(0, -2, 1f))
                addView(Emblem(context, bucket, ink), LayoutParams(dp(25), dp(25)))
            })
            addView(label(count.toString(), 30f, colors.text, true).apply {
                setPadding(0, dp(8), 0, dp(5))
            })
            addView(label(caption, 12f, colors.muted))
            setOnClickListener { choose(bucket) }
        }
    }

    private class Emblem(context: Context, val bucket: ReviewBucket, ink: Int) : View(context) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            strokeWidth = 1.65f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            canvas.save()
            canvas.scale(width / 24f, height / 24f)
            path.reset()
            when (bucket) {
                ReviewBucket.UNKNOWN -> {
                    canvas.drawCircle(12f, 12f, 9f, line)
                    path.moveTo(9f, 9f)
                    path.cubicTo(9f, 5f, 16f, 5f, 15f, 9.5f)
                    path.cubicTo(14.6f, 11.5f, 12f, 11f, 12f, 14f)
                    canvas.drawPoint(12f, 17f, line)
                }
                ReviewBucket.PRIVATE -> {
                    canvas.drawRoundRect(5f, 10f, 19f, 21f, 2f, 2f, line)
                    canvas.drawArc(8f, 3f, 16f, 14f, 180f, 180f, false, line)
                    canvas.drawLine(8f, 8.5f, 8f, 10f, line)
                    canvas.drawLine(16f, 8.5f, 16f, 10f, line)
                    canvas.drawLine(12f, 14f, 12f, 16f, line)
                }
                ReviewBucket.ORDINARY -> {
                    canvas.drawCircle(12f, 7f, 4f, line)
                    path.moveTo(4f, 20f)
                    path.cubicTo(4f, 12f, 20f, 12f, 20f, 20f)
                }
                else -> {
                    canvas.drawRoundRect(2f, 4f, 22f, 20f, 3f, 3f, line)
                    canvas.drawCircle(8f, 9f, 1.5f, line)
                    path.moveTo(3f, 18f)
                    path.lineTo(8f, 13f)
                    path.lineTo(11f, 16f)
                    path.lineTo(16f, 10f)
                    path.lineTo(22f, 16f)
                }
            }
            canvas.drawPath(path, line)
            canvas.restore()
        }
    }
}
