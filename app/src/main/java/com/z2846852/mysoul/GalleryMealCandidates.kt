package com.z2846852.mysoul

import java.util.Locale

/** Base ML Kit labels are broad hints, never permission to upload. */
internal object GalleryMealCandidates {
    private val strong=setOf("food","meal","cuisine","fast food","cheeseburger","pizza","sushi","bread","cake","vegetable","fruit","coffee")
    fun score(labels: List<Pair<String,Float>>, screenshot: Boolean): Float {
        if(screenshot)return 0f
        return labels.filter{ it.first.trim().lowercase(Locale.ROOT) in strong }.maxOfOrNull{it.second} ?: 0f
    }
    const val THRESHOLD=0.54f
}
