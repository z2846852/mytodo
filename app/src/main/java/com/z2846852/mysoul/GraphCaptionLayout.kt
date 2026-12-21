package com.z2846852.mysoul

/** Work in viewport pixels, independently of the graph's layout coordinates. */
internal object GraphCaptionLayout {
    data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
        fun contains(other: Bounds) = other.left >= left && other.right <= right &&
            other.top >= top && other.bottom <= bottom
        fun overlaps(other: Bounds, gap: Float) = left < other.right + gap &&
            right + gap > other.left && top < other.bottom + gap && bottom + gap > other.top
    }

    data class Candidate(val key: Int, val priority: Int, val placements: List<Bounds>)
    data class Placed(val key: Int, val bounds: Bounds)

    fun place(
        viewport: Bounds,
        candidates: List<Candidate>,
        protectedPoints: List<Bounds>,
        gap: Float
    ): List<Placed> {
        val selected = mutableListOf<Placed>()
        candidates.sortedWith(compareByDescending<Candidate> { it.priority }.thenBy { it.key })
            .forEach { candidate ->
                val rect = candidate.placements.firstOrNull { option ->
                    viewport.contains(option) &&
                        protectedPoints.none { it.overlaps(option, gap) } &&
                        selected.none { it.bounds.overlaps(option, gap) }
                }
                if (rect != null) selected += Placed(candidate.key, rect)
            }
        return selected
    }

    /** A skipped (not drawn) caption has no touch target. */
    fun labelAt(placed: List<Placed>, x: Float, y: Float): Int? =
        placed.firstOrNull { it.bounds.contains(x, y) }?.key
}
