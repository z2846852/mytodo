package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class AlbumReviewTest {
    private val id = "b".repeat(32)
    private val data = """{
        "items":[{"id":"$id","revision":0,"numbers":[1,7],"category":null,"labels":[],
          "draftCategory":"ordinary","draftLabels":["A"],"status":"pending"}],
        "labels":[{"key":"A","name":"甲"},{"key":"B","name":"乙"}],
        "counts":{"all":25,"pending":24,"done":1,"ordinary":0,"none":1,"private":0,"unavailable":2},
        "next":"more+/=","total":24
    }"""
    private fun page(value: String = data, filter: ReviewFilter = ReviewFilter.PENDING) =
        ReviewPage.parse(value, null, filter)
    private val first get() = page().items.single()

    @Test fun draftIsNotADecisionAndCategoriesUseConfirmedRowsOnly() {
        val queue = page()
        val item = queue.items.single()
        assertEquals(listOf(1,7), item.numbers)
        assertTrue(item.hasDraft)
        assertFalse(item.done)
        assertEquals(ReviewGroup.ORDINARY, item.draft.group)
        assertEquals("AI 初标 · 普通部位", item.badge)
        assertEquals("已确认 1 / 25 · 待确认 24 · 不可用 2", queue.summary)
        assertThrows(IllegalArgumentException::class.java) { page(filter = ReviewFilter.ORDINARY) }
        val none = data.replace("\"category\":null", "\"category\":\"none\"")
            .replace("\"pending\"}", "\"done\"}")
        assertEquals("已确认 · 未检出", page(none, ReviewFilter.NONE).items.single().badge)
        assertThrows(IllegalArgumentException::class.java) { page(none) }
    }

    @Test fun explicitChoiceHasOneCategoryAndIndependentMultipleLabels() {
        val edit = ReviewEdit(first)
        assertFalse(edit.canConfirm)
        assertThrows(IllegalArgumentException::class.java) { edit.request(page().names) }
        edit.selected = edit.item.draft.toggle("B")
        assertTrue(edit.canConfirm)
        edit.selected = edit.selected.copy(group = ReviewGroup.PRIVATE)
        val json = JSONObject(edit.request(page().names).toString(Charsets.UTF_8))
        assertEquals("private", json.getString("category"))
        assertEquals(2, json.getJSONArray("labels").length())
        assertTrue(json.getBoolean("confirmed"))
        assertEquals(0L, json.getLong("revision"))
        assertEquals(setOf("category","revision","labels","confirmed"), json.keySet())
        edit.selected = edit.selected.toggle("B").toggle("A")
        assertEquals(0, JSONObject(edit.request(page().names).toString(Charsets.UTF_8)).getJSONArray("labels").length())
        edit.selected = edit.selected.toggle("unknown")
        assertThrows(IllegalArgumentException::class.java) { edit.request(page().names) }
    }

    @Test fun draftRefreshNeverReplacesAnEditAndConflictingWritesNeedExplicitResolution() {
        val edit = ReviewEdit(first)
        val picked = ReviewChoice(ReviewGroup.NONE, emptySet())
        edit.selected = picked
        edit.update(first.copy(draft = ReviewChoice(ReviewGroup.PRIVATE, setOf("B"))))
        assertEquals(picked, edit.selected)
        assertEquals(ReviewGroup.PRIVATE, edit.item.draft.group)
        assertTrue(edit.canConfirm)
        edit.uncertain = true
        assertFalse(edit.canConfirm)
        val remote = first.copy(revision = 12345678901L, human = first.draft)
        edit.update(remote)
        assertEquals(remote, edit.conflict)
        assertFalse(edit.canConfirm)
        assertEquals(picked, edit.selected)
        assertThrows(IllegalArgumentException::class.java) { edit.request(page().names) }
        edit.loadLatest(keepMine = true)
        assertTrue(edit.dirty)
        assertTrue(edit.canConfirm)
        assertEquals(picked, edit.selected)
        edit.update(remote.copy(revision = remote.revision + 1L))
        edit.loadLatest()
        assertFalse(edit.dirty)
        assertEquals(remote.human, edit.selected)
        edit.selected = picked
        assertEquals(remote.revision + 1L, JSONObject(edit.request(page().names).toString(Charsets.UTF_8)).getLong("revision"))
    }

    @Test fun cleanRefreshReflectsEditsAndNoDraftStillNeedsConfirmation() {
        val edit = ReviewEdit(first)
        val local = first.copy(human = first.draft, revision = 1)
        edit.update(local)
        assertEquals(local.human, edit.selected)
        assertFalse(edit.canConfirm)
        assertFalse(edit.dirty)
        val noDraft = page(data.replace("\"ordinary\",\"draftLabels\":[\"A\"]", "null,\"draftLabels\":[]")).items.single()
        assertEquals("待判断", noDraft.badge)
        assertFalse(noDraft.hasDraft)
        assertFalse(ReviewEdit(noDraft).canConfirm)
    }

    @Test fun reviewRequestsCannotTraverseRoutesOrSendAnUnpinnedCredential() {
        val host = AlbumHost(id, InetAddress.getByName("192.168.2.8") as Inet4Address, 44321)
        val pair = AlbumPair(id, "a".repeat(64), "s".repeat(32))
        val client = AlbumClient(host, { error("unexpected connection") }, null)
        assertThrows(IllegalArgumentException::class.java) { client.reviewPage(pair, ReviewFilter.ALL, null) }
        assertThrows(IllegalArgumentException::class.java) { client.reviewThumb(pair, "../photos") }
        assertThrows(IllegalArgumentException::class.java) { client.reviewDetail(pair, "a?token", page().names) }
        assertThrows(IllegalArgumentException::class.java) {
            client.confirmReview(pair, id, page().names, byteArrayOf(0))
        }
        assertEquals("/v1/review/thumb/$id", ReviewItem.path(id, true))
        assertEquals("/v1/review?limit=24&category=none&status=all&cursor=more%2B%2F%3D",
            ReviewFilter.NONE.path(page().next))
        assertThrows(IllegalArgumentException::class.java) {
            ReviewPage.parse(data, "more+/=", ReviewFilter.PENDING)
        }
        assertThrows(IllegalArgumentException::class.java) { page(data.replace(id, "../../original")) }
        assertThrows(IllegalArgumentException::class.java) { page(data.replace("[\"A\"]", "[\"Z\"]")) }
        assertThrows(IllegalArgumentException::class.java) { page(data.replace("\"revision\":0", "\"revision\":-1")) }
        assertThrows(AlbumProtocolError::class.java) { page(data.replace("\"ordinary\",", "\"unset\",")) }
    }

    @Test fun legacyAndRevokedAndConflictAndIndexingAreDistinct() {
        for ((code, text) in mapOf(401 to "失效", 403 to "授权", 404 to "更新", 409 to "最新", 503 to "正在准备")) {
            assertTrue(reviewFailure(AlbumHttpError(code)).contains(text))
        }
    }

    @Test fun landingGroupsUseDraftsUntilHumanOverridesWithoutHidingUnknowns() {
        val sample = first
        val entries = (0 until 487).map { n ->
            val bucket = when (n % 4) {
                0 -> null
                1 -> ReviewGroup.PRIVATE
                2 -> ReviewGroup.ORDINARY
                else -> ReviewGroup.NONE
            }
            sample.copy(id = n.toString(16).padStart(32, '0'), draft = ReviewChoice(bucket, emptySet()))
        }
        val requests = mutableListOf<String?>()
        val groups = ReviewIndex.collect { cursor ->
            requests.add(cursor)
            val offset = cursor?.toInt() ?: 0
            page().copy(items = entries.drop(offset).take(100), counts = mapOf("all" to 487),
                next = (offset + 100).takeIf { it < entries.size }?.toString())
        }
        assertEquals(listOf(null, "100", "200", "300", "400"), requests)
        assertEquals(listOf(122, 122, 122, 121), ReviewBucket.groups.map { groups.rows(it).size })
        assertEquals(0, groups.done)
        assertEquals(487, groups.rows(ReviewBucket.PENDING).size)
        assertTrue(groups.rows(ReviewBucket.PRIVATE).all { !it.done && it.hasDraft })
        val changed = groups.update(entries[25].copy(human = ReviewChoice(ReviewGroup.NONE, emptySet()), revision = 1))
        assertEquals(listOf(122, 121, 122, 122), ReviewBucket.groups.map { changed.rows(it).size })
        assertEquals(1, changed.done)
        assertEquals(486, changed.rows(ReviewBucket.PENDING).size)
        assertEquals(ReviewGroup.PRIVATE, changed.rows(ReviewBucket.DONE).single().draft.group)
        assertEquals(487, ReviewBucket.groups.flatMap { changed.rows(it) }.map { it.id }.toSet().size)
    }

    @Test fun incompleteOrRepeatedIndexIsNeverShownAsTheWholeAlbum() {
        val initial = page()
        assertThrows(IllegalArgumentException::class.java) { ReviewIndex.collect { initial.copy(next = null) } }
        assertThrows(IllegalArgumentException::class.java) { ReviewIndex.collect { initial } }
        assertThrows(IllegalArgumentException::class.java) {
            ReviewIndex.collect { initial.copy(counts = mapOf("all" to 5001)) }
        }
        assertThrows(AlbumHttpError::class.java) {
            ReviewIndex.collect { if (it == null) initial else initial.copy(counts = mapOf("all" to 2)) }
        }
        assertEquals("/v1/review?limit=100&category=all&status=all", ReviewFilter.ALL.path(null, ReviewIndex.LIMIT))
    }
}
