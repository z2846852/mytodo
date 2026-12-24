package com.z2846852.mysoul

/** Read-only indexes over the actual notes, verified catalog and user's latest reactions. */
internal data class HorizonCard(
    val note: HorizonNote, val source: HorizonFacts.Entry?, val reactions: Map<HorizonAxis, HorizonEvent>
) {
    val topic get() = source?.topic ?: note.kind.label
    val labels get() = HorizonAxis.entries.mapNotNull { axis -> reactions[axis]?.value?.takeIf { it.visible() }?.label }
    val lastMark get() = reactions.values.maxOfOrNull { it.time } ?: -1L
}
internal enum class HorizonQueue(val label: String) {
    ALL("全部"), UNMARKED("未标记"), VERIFY("想核实"), PLAN("打算试试"), TRIED("已经尝试");
    fun matches(c: HorizonCard) = when(this) {
        ALL -> true
        UNMARKED -> c.labels.isEmpty()
        VERIFY -> c.reactions[HorizonAxis.BELIEF]?.value == HorizonReaction.UNSURE
        PLAN -> c.reactions[HorizonAxis.ACTION]?.value == HorizonReaction.PLAN
        TRIED -> c.reactions[HorizonAxis.ACTION]?.value == HorizonReaction.TRIED
    }
}
internal enum class HorizonOrigin(val label: String) { ANY("全部来源"), LOCAL("本机手记"), SYNC("同步卡片") }
internal data class HorizonFilter(
    val queue: HorizonQueue = HorizonQueue.ALL, val query: String = "",
    val origin: HorizonOrigin = HorizonOrigin.ANY, val recent: Boolean = false
) {
    fun scope(cards: List<HorizonCard>): List<HorizonCard> {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return cards.filter { c ->
            (origin == HorizonOrigin.ANY || ((origin == HorizonOrigin.LOCAL) == (c.source == null))) &&
                terms.all { word -> listOf(c.note.title, c.note.detail, c.topic, c.source?.keyword.orEmpty(),
                    c.source?.source.orEmpty(), c.source?.extraSource.orEmpty()).any { it.contains(word, ignoreCase = true) } }
        }
    }
    fun project(scope: List<HorizonCard>): List<HorizonCard> =
        scope.filter(queue::matches).let { if (recent) it.sortedByDescending { c -> c.lastMark } else it }
    companion object {
        fun cards(notes: List<HorizonNote>, sources: List<HorizonFacts.Entry>, events: List<HorizonEvent>): List<HorizonCard> {
            val latest = HorizonHistory.latest(events)
            return notes.map { HorizonCard(it, null, latest[it.id].orEmpty()) } +
                sources.map { HorizonCard(it.asNote(), it, latest[it.id].orEmpty()) }
        }
    }
}
