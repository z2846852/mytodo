package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TxtLibraryTest {
    private val revision = "3".repeat(40)
    private fun record(id: String, path: String = "txt/$id/01.txt") = JSONObject()
        .put("id", id).put("title", "合成测试 $id").put("summary", "合成简介")
        .put("chapters", JSONArray().put(JSONObject().put("title","第一章 虚构").put("path", path)))
    private fun index(vararg items: JSONObject) =
        JSONObject().put("version",1).put("books",JSONArray(items.toList())).toString()

    @Test fun tenSyntheticBooksInManifestOrder() {
        val raw = index(*(1..10).map { record("test-$it") }.toTypedArray())
        val shelf = TxtLibrary.parse(revision, "\uFEFF$raw")
        assertEquals(revision, shelf.revision)
        assertEquals((1..10).map { "合成测试 test-$it" }, shelf.books.map { it.title })
        assertEquals("合成简介",shelf.books[3].summary)
        assertEquals("txt/test-10/01.txt",TxtLibrary.pathFor(shelf,shelf.books.last().chapters.single()))
    }

    @Test fun emptyIsDifferentFromDamaged() {
        assertTrue(TxtLibrary.parse(revision,index()).books.isEmpty())
        val draft = record("sample").put("chapters",JSONArray())
        assertTrue(TxtLibrary.parse(revision,index(draft)).books.single().chapters.isEmpty())
        for (invalid in listOf("{}", "[]", "{", index().replace("1","2"),
                index(record("a").put("summary", JSONObject.NULL)),
                index(record("a").put("title", " ")),index(record("b"),record("b")))) {
            assertThrows(TxtMalformed::class.java) { TxtLibrary.parse(revision,invalid) }
        }
    }

    @Test fun unauthorizedPathsAndUnlistedChaptersRejected() {
        for (bad in listOf("abc.txt", "../abc.txt", "txt/abc/../../secret.txt","txt/abc/%2F.txt",
                "/txt/abc/01.txt", "http://example.com", "txt/def/01.txt", "txt/abc/1.txt?ref=master",
                "txt/abc/1.txt#x","txt/abc/a\\foo.txt","txt/abc/a/b.txt","txt/abc/.txt","txt/abc/1.md")) {
            assertThrows(TxtMalformed::class.java) { TxtLibrary.parse(revision,index(record("abc",bad))) }
        }
        val shelf = TxtLibrary.parse(revision,index(record("abc")))
        assertThrows(TxtMalformed::class.java) { TxtLibrary.pathFor(shelf,TxtChapter("第一章 虚构","txt/abc/02.txt")) }
        assertThrows(TxtMalformed::class.java) { TxtLibrary.parse("master",index(record("abc"))) }
        assertThrows(TxtMalformed::class.java) { TxtLibrary.parse(revision,index(record(".."))) }
    }

    @Test fun duplicatePathsAndMalformedContentDoNotLeak() {
        val book = record("abcdef")
        val entries = book.getJSONArray("chapters")
        entries.put(entries.get(0))
        val e = assertThrows(TxtMalformed::class.java) { TxtLibrary.parse(revision,index(book)) }
        assertNull(e.message)
        assertNull(e.cause)
        assertThrows(TxtMalformed::class.java) { TxtLibrary.text("\uFEFF\r\n") }
        assertThrows(TxtMalformed::class.java) { TxtLibrary.text("a\u0000b") }
        assertEquals("　甲\n\n乙\n三",TxtLibrary.text("\uFEFF　甲\r\n\r\n乙\r三"))
    }

    @Test fun outlineIsExplicitAndOptionalAtTheSameBook() {
        val shelf = TxtLibrary.parse(revision, index(
            record("legacy"),
            record("with-outline").put("outlinePath","txt/with-outline/outline.txt"),
            record("null-outline").put("outlinePath", JSONObject.NULL)
        ))
        val (legacy, outlined, nullOutline) = shelf.books
        assertThrows(TxtMissing::class.java) { TxtLibrary.outlinePathFor(shelf,legacy) }
        assertThrows(TxtMissing::class.java) { TxtLibrary.outlinePathFor(shelf,nullOutline) }
        assertEquals("txt/legacy/01.txt",TxtLibrary.pathFor(shelf,legacy.chapters.single()))
        assertEquals("txt/with-outline/outline.txt",TxtLibrary.outlinePathFor(shelf,outlined))
        assertThrows(TxtMalformed::class.java) {
            TxtLibrary.outlinePathFor(shelf,outlined.copy(id = "legacy"))
        }
    }

    @Test fun invalidOutlineCannotAuthorizeReadsOrHideOldChapters() {
        for (bad in listOf("txt/other/outline.txt","../outline.txt", "txt/sample/./outline.txt",
            "txt/sample/outline.txt?ref=master","txt/sample/01.txt","txt/sample/%6futline.txt",
            "https://example.test/outline.txt","txt/sample/Outline.txt","", 12, JSONObject())) {
            val shelf = TxtLibrary.parse(revision,index(record("sample").put("outlinePath",bad)))
            val book = shelf.books.single()
            assertEquals(TxtOutline.Invalid,book.outline)
            assertEquals("txt/sample/01.txt",TxtLibrary.pathFor(shelf,book.chapters.single()))
            assertThrows(TxtMalformed::class.java) { TxtLibrary.outlinePathFor(shelf,book) }
        }
        val existing = TxtLibrary.parse(revision,index(
            record("old","txt/old/outline.txt").put("outlinePath","txt/old/outline.txt")
        ))
        val book = existing.books.single()
        assertThrows(TxtMalformed::class.java) { TxtLibrary.outlinePathFor(existing,book) }
        assertEquals("txt/old/outline.txt",TxtLibrary.pathFor(existing,book.chapters.single()))
    }

    @Test fun enteringShelfUsesCacheEvenWhenEmptyAndRefreshIsExplicit() {
        val cached = TxtLibrary.parse(revision, index())
        val fresh = TxtLibrary.parse("4".repeat(40), index(record("fresh")))
        var snapshot: TxtShelf? = cached
        var requests = 0
        val source = object : TxtSource {
            override fun cachedShelf() = snapshot
            override fun loadShelf(): TxtShelf {
                requests++
                return fresh.also { snapshot = it }
            }
            override fun loadChapter(shelf: TxtShelf, chapter: TxtChapter) = error("not called")
            override fun loadOutline(shelf: TxtShelf, book: TxtBook) = error("not called")
        }
        assertEquals(cached, source.openShelf())
        assertEquals(cached, source.openShelf())
        assertEquals(0, requests)
        assertEquals(fresh, source.loadShelf())
        assertEquals(fresh, source.openShelf())
        assertEquals(1, requests)
        snapshot = null
        assertEquals(fresh, source.openShelf())
        assertEquals(2, requests)
    }
}
