package com.z2846852.mysoul

/** Shelf layout decisions stay independent from the UI and never change the library manifest. */
internal object ReadingDesk {
    enum class Filter(val label: String) { ALL("全部"), ACTIVE("在读"), NEW("待读"), FINISHED("读完") }
    data class Mark(val path: String, val fraction: Int, val time: Long, val finishedAt: Int = 0)
    fun index(book: TxtBook, mark: Mark?) = book.chapters.indexOfFirst { it.path == mark?.path }
    fun state(book: TxtBook, mark: Mark?): Filter {
        val i = index(book, mark)
        if (mark == null || i < 0) return Filter.NEW
        return if (mark.finishedAt == book.chapters.size && book.chapters.isNotEmpty()) Filter.FINISHED else Filter.ACTIVE
    }
    fun select(books: List<TxtBook>, marks: Map<String, Mark>, filter: Filter, query: String): List<TxtBook> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return books.filter { book ->
            (filter == Filter.ALL || state(book, marks[book.id]) == filter) &&
                words.all { word -> book.title.contains(word, true) || book.summary.contains(word, true) }
        }
    }
    fun latest(books: List<TxtBook>, marks: Map<String, Mark>): TxtBook? =
        books.filter { state(it, marks[it.id]) == Filter.ACTIVE }.maxByOrNull { marks.getValue(it.id).time }
}

internal class ReadingMarks(private val prefs: android.content.SharedPreferences) {
    fun load(id: String): ReadingDesk.Mark? {
        val raw = prefs.getString(id, null) ?: return null
        // Manifest paths cannot contain tabs. Malformed preference state never blocks reading.
        val p = raw.split('\t')
        if (p.size != 4) return null
        return ReadingDesk.Mark(p[0], p[1].toIntOrNull()?.coerceIn(0,1000) ?: return null,
            p[2].toLongOrNull() ?: return null, p[3].toIntOrNull() ?: return null)
    }
    fun write(id: String, value: ReadingDesk.Mark) {
        prefs.edit().putString(id,listOf(value.path,value.fraction.coerceIn(0,1000),value.time,value.finishedAt).joinToString("\t")).apply()
    }
}
