package com.z2846852.mysoul

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Shared visual grammar for the local backup and read-only storage desks. */
internal class AlbumDeskStyle(private val context: Context) {
    fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
    private fun shape(fill: Int, border: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), border)
    }
    fun text(value: String, size: Float, color: Int = SoulColors.text, bold: Boolean = false) =
        TextView(context).apply {
            text = value; textSize = size; setTextColor(color); includeFontPadding = true
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(2))
        }
    fun card(host: LinearLayout, eyebrow: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(SoulColors.panel, SoulColors.line, 18)
        setPadding(dp(14), dp(10), dp(14), dp(12))
        host.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        addView(text(eyebrow, 12f, SoulColors.green, true).apply { letterSpacing = .04f })
    }
    fun button(title: String, primary: Boolean = false, tap: () -> Unit) = Button(context).apply {
        text = title; textSize = 15f; isAllCaps = false
        val ink = if (primary) SoulColors.bg else SoulColors.text
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(SoulColors.muted, ink)))
        val face = if (primary) SoulColors.green else SoulColors.bg
        val stroke = if (primary) face else SoulColors.line
        val bg = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(SoulColors.panel, SoulColors.line, 12))
            addState(intArrayOf(), shape(face, stroke, 12))
        }
        backgroundTintList = null
        background = RippleDrawable(ColorStateList.valueOf(0x4488ccbe), bg, null)
        stateListAnimator = null
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        gravity = Gravity.CENTER; setPadding(dp(8), dp(4), dp(8), dp(4)); setOnClickListener { tap() }
    }
    fun add(parent: LinearLayout, button: Button) {
        parent.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
    }
}
