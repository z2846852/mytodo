package com.z2846852.mysoul

import org.json.JSONObject
import java.io.IOException

/** A snapshot and its chapters must use the same commit, even across a diary sync. */
internal data class TxtChapter(val title: String, val path: String)
internal data class TxtBook(
    val id: String, val title: String, val summary: String,
    val chapters: List<TxtChapter>, val outline: TxtOutline = TxtOutline.Absent
)
internal sealed interface TxtOutline {
    data object Absent : TxtOutline
    data object Invalid : TxtOutline
    data class File(val path: String) : TxtOutline
}
internal data class TxtShelf(val revision: String, val books: List<TxtBook>)

internal interface TxtSource {
    fun peekCachedShelf(): TxtShelf? = null
    fun cachedShelf(): TxtShelf? = null
    fun loadShelf(): TxtShelf
    fun loadChapter(shelf: TxtShelf, chapter: TxtChapter): String
    fun loadOutline(shelf: TxtShelf, book: TxtBook): String
}

internal fun TxtSource.openShelf(): TxtShelf = cachedShelf() ?: loadShelf()

internal class TxtMissing : IOException()
internal class TxtMalformed : IOException()

internal object TxtLibrary {
    const val INDEX = "txt/index.json"
    const val MAX_BYTES = 512 * 1024
    private val slug = Regex("[A-Za-z0-9_-]{1,80}")
    private val file = Regex("""[\p{L}\p{N}_-]{1,100}\.txt""")

    private fun JSONObject.required(key: String, max: Int): String =
        (get(key) as String).trim().also { require(it.length in 1..max && '\u0000' !in it) }

    fun parse(revision: String, raw: String): TxtShelf {
        try {
            require(revision.matches(Regex("[0-9a-f]{40}")))
            val root = JSONObject(raw.removePrefix("\uFEFF"))
            require(root.get("version") == 1)
            val ids = mutableSetOf<String>()
            val books = root.getJSONArray("books")
            require(books.length() <= 1000)
            return TxtShelf(revision, List(books.length()) { i ->
                val book = books.getJSONObject(i)
                val id = book.required("id", 80)
                require(slug.matches(id) && ids.add(id))
                val paths = mutableSetOf<String>()
                val entries = book.getJSONArray("chapters")
                require(entries.length() <= 5000)
                val chapters = List(entries.length()) { j ->
                    val entry = entries.getJSONObject(j)
                    val path = entry.required("path", 200)
                    require(path.startsWith("txt/$id/") && file.matches(path.substringAfter("txt/$id/")) && paths.add(path))
                    TxtChapter(entry.required("title", 180), path)
                }
                // A bad optional outline must not hide the book, summary, or chapters.
                val canonical = "txt/$id/outline.txt"
                val outline = when {
                    book.isNull("outlinePath") -> TxtOutline.Absent
                    book.opt("outlinePath") == canonical && canonical !in paths -> TxtOutline.File(canonical)
                    else -> TxtOutline.Invalid
                }
                TxtBook(id, book.required("title", 120), book.required("summary", 4096), chapters, outline)
            })
        } catch (_: Exception) {
            // Never echo malformed JSON, file names or private text in diagnostics.
            throw TxtMalformed()
        }
    }

    /** Authorize the parsed entry, not a caller-supplied path or URL. */
    fun pathFor(shelf: TxtShelf, chapter: TxtChapter): String {
        val id = chapter.path.split('/').getOrNull(1) ?: throw TxtMalformed()
        if (!slug.matches(id) || !chapter.path.startsWith("txt/$id/") ||
            !file.matches(chapter.path.substringAfter("txt/$id/")) ||
            shelf.books.none { it.id == id && chapter in it.chapters }) throw TxtMalformed()
        return chapter.path
    }

    fun outlinePathFor(shelf: TxtShelf, book: TxtBook): String {
        if (!slug.matches(book.id) || book !in shelf.books) throw TxtMalformed()
        val ref = book.outline
        if (ref == TxtOutline.Absent) throw TxtMissing()
        val path = "txt/${book.id}/outline.txt"
        if (ref !is TxtOutline.File || ref.path != path || book.chapters.any { it.path == path })
            throw TxtMalformed()
        return path
    }

    fun text(raw: String): String {
        val body = raw.removePrefix("\uFEFF").replace("\r\n","\n").replace('\r','\n')
        if (body.isBlank() || '\u0000' in body) throw TxtMalformed()
        return body
    }
}
