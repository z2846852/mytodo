package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Common edge-to-edge host for local media and authorized PC previews. */
internal class GalleryViewerDialog(activity: Activity) :
    Dialog(activity, android.R.style.Theme_Material_NoActionBar) {
    val toolbar = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(SoulColors.bg)
    }
    val media = FrameLayout(activity)
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
    }

    init {
        panel.addView(toolbar)
        panel.addView(media, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(panel)
    }

    override fun show() {
        super.show()
        window?.setLayout(-1, -1)
        panel.requestApplyInsets()
    }
}
