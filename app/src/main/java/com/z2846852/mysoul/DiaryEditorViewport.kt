package com.z2846852.mysoul

/** The blank tail changes only editor scroll range, never the diary text. */
internal object DiaryEditorViewport {
    fun tailSpace(viewportHeight:Int)=(viewportHeight.coerceAtLeast(0)+1)/2
    fun center(lineCenter:Int,viewportHeight:Int,maxScroll:Int)=
        (lineCenter-viewportHeight.coerceAtLeast(0)/2).coerceIn(0,maxScroll.coerceAtLeast(0))
}
