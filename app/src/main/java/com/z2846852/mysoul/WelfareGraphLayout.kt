package com.z2846852.mysoul

/** Keep overview positions independent of selection and filter. */
internal object WelfareGraphLayout {
    data class Point(val x: Float, val y: Float)
    data class Star(val id: Int, val group: Int, val point: Point)
    data class Relation(val id: Int, val crossCategory: Boolean)
    data class Edge(val from: Int, val to: Int, val crossCategory: Boolean)

    /** Keep links stable under filtering and deduplicate undirected pairs. */
    fun litRelations(all: List<Star>, visible: Set<Int>, lit: Set<Int>, bridges: List<Pair<Int, Int>>): List<Edge> =
        lit.sorted().filter { it in visible }.flatMap { id ->
            relations(id, all, bridges).filter { it.id in visible }.map {
                Edge(minOf(id, it.id), maxOf(id, it.id), it.crossCategory)
            }
        }.distinctBy { it.from to it.to }

    fun center(group: Int) = Point(250f + group % 2 * 500f, 143f + group / 2 * 267f)

    fun position(group: Int, index: Int, count: Int): Point {
        val (x, y) = center(group)
        val lane = index / 5
        val slot = index % 5
        val lanes = (count + 4) / 5
        val gap = minOf(92f, 120f / (lanes - 1).coerceAtLeast(1))
        val dx = (slot - 2) * 94f + if (lane % 2 == 0) -6f else 6f
        val dy = (lane - (lanes - 1) / 2f) * gap + ((slot + group) % 3 - 1) * 6f
        return Point(x + dx, y + dy)
    }

    fun relations(focus: Int?, visible: List<Star>, bridges: List<Pair<Int, Int>>): List<Relation> {
        val picked = visible.firstOrNull { it.id == focus } ?: return emptyList()
        val visibleIds = visible.mapTo(hashSetOf()) { it.id }
        val sharedIds = bridges.mapNotNull { (from, to) ->
            when (picked.id) {
                from -> to
                to -> from
                else -> null
            }?.takeIf { it != picked.id && it in visibleIds }
        }.distinct()
        val nearby = visible.asSequence().filter { it.id != picked.id && it.group == picked.group && it.id !in sharedIds }
            .sortedWith(compareBy<Star> {
                val dx = picked.point.x - it.point.x
                val dy = picked.point.y - it.point.y
                dx * dx + dy * dy
            }.thenBy { it.id })
            .take(3)
            .map { Relation(it.id, crossCategory = false) }
            .toList()
        return sharedIds.map { Relation(it, crossCategory = true) } + nearby
    }
}
