package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection

class AlbumFacetsTest {
    private val month = """{"key":"month","label":"月份·拍摄优先","options":[{"id":"2026-12","label":"2026年12月","count":56},{"id":"unknown","label":"未知","count":3}]}"""
    private val device = """{"key":"device","label":"拍摄设备","options":[{"id":"a_1","label":"测试机","count":90}]}"""
    private fun body(keys: String = "$month,$device") =
        """{"total":125,"indexing":false,"indexError":false,"facets":[$keys]}"""
    private val query = mapOf("device" to "a_1", "month" to "2026-12")
    private val filter = AlbumFacets.parse(body()).select(query)
    private val echo = """"appliedFilters":{"device":"a_1","month":"2026-12"}"""
    private val empty = """{"items":[],"next":null,"total":0}"""
    private val photo = """{"items":[{"id":"unique_photo","date":"2026-12-01"}],"total":1,$echo}"""
    private val id = "c".repeat(32)
    private val host = AlbumHost(id, InetAddress.getByName("192.168.0.2") as Inet4Address, 44001)
    private val pair = AlbumPair(id, id + id, "a".repeat(40))
    private val extra = AlbumFolder("1".repeat(32), "其他", false)
    private val primary = AlbumFolder("2".repeat(32), "默认", true)

    private class Response(url: URL, val body: String, val http: Int = 200) : HttpsURLConnection(url) {
        var closed = false
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate>? = null
        override fun getResponseCode() = http
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getContentLengthLong() = body.toByteArray().size.toLong()
        override fun getContentType() = if (url.path.contains("/thumb/")) "image/jpeg" else "application/json"
    }

    @Test fun onlyNonemptyKnownDimensionsAndCurrentDirectoryChoices() {
        val list = AlbumFacets.parse(body("$month,$device," + month.replace("\"month\"", "\"gps\"")))
        assertEquals(125, list.total)
        assertEquals(listOf("month", "device"), list.facets.map { it.key })
        assertEquals("月份·拍摄优先", list.facets.first().label)
        assertEquals("未知", list.facets.first().options.last().label)
        assertEquals("&month=2026-12&device=a_1", list.select(query).query())
        assertEquals("&month=unknown", list.select(mapOf("month" to "unknown")).query())
        assertEquals("", list.select(emptyMap()).query())
        assertTrue(AlbumFacets.parse(body(device.replace("90", "0"))).facets.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { AlbumFacets.parse(body(month)).select(query) }
        assertThrows(IllegalArgumentException::class.java) { list.select(mapOf("month" to "2020-01")) }
    }

    @Test fun malformedIdsTypesCountsAndDuplicatesNeverBecomeOptions() {
        listOf(body("$month,$month"), body().replace("a_1", "p&q=1"),
            body().replace("unknown", "2026-12"), body().replace("90", "126"),
            body().replace("90", "-1"), body().replace("90", "\"1\""),
            body().replace("90", "1.2"), body().replace("测试机", "x".repeat(65)),
            body().replace("测试机", "\u202e"), body().replace("false", "\"false\""),
            body().replace("false", "true")).forEach { invalid ->
            assertTrue(runCatching { AlbumFacets.parse(invalid) }.isFailure)
        }
        for (key in listOf("path", "limit", "cursor", "token", "latitude", "notes", "person", "tag"))
            assertThrows(IllegalArgumentException::class.java) { AlbumFilters(mapOf(key to "value")) }
        assertThrows(IllegalArgumentException::class.java) { AlbumFilters(mapOf("format" to "../probe")) }
    }

    @Test fun preserveDifferentEmptyPendingAndFailedStates() {
        val zero = """{"items":[],"total":0,$echo}"""
        assertFalse(AlbumPage.parse(zero, null, filter).indexing)
        assertTrue(AlbumPage.parse(zero.replace(echo, "$echo,\"indexing\":true"), null, filter).indexing)
        assertTrue(AlbumFacets.parse(body("").replace("indexing\":false", "indexing\":true")).indexing)
        assertTrue(AlbumFacets.parse(body("").replace("indexError\":false", "indexError\":true")).indexError)
        assertTrue(AlbumFacets.parse(body("")).facets.isEmpty())
    }

    @Test fun everyPageMustProveTheExactFiltersIncludingEmptyAndCursorResponses() {
        for (cursor in listOf(null, "next")) {
            for (invalid in listOf(photo.replace("2026-12\"", "2025-12\""),
                photo.replace("a_1", "different"), photo.replace(",$echo", ""),
                photo.replace(",$echo", ""","appliedFilters":{"month":"2026-12"}"""),
                photo.replace(",$echo", ""","appliedFilters":null"""), empty)) {
                assertThrows(AlbumProtocolError::class.java) { AlbumPage.parse(invalid, cursor, filter) }
            }
            assertEquals(1, AlbumPage.parse(photo, cursor, filter).total)
            assertThrows(AlbumProtocolError::class.java) { AlbumPage.parse(photo, cursor) }
        }
    }

    @Test fun authenticatedFirstNextThumbnailAndClearUseOnlyCurrentScope() {
        for (folder in listOf(primary, extra)) {
            val calls = mutableListOf<Response>()
            val first = photo.replace("unique_photo", "first").replace("\"total\":1", "\"total\":2,\"next\":\"p+q=1\"")
            val replies = listOf(body(), first, photo.replace("\"total\":1", "\"total\":2"), "jpeg", empty).iterator()
            val client = AlbumClient(host, { url -> Response(url, replies.next()).also { calls += it } }, pair.pin)
            val selected = client.facets(pair, folder)!!.select(query)
            val page1 = client.page(pair, null, folder, selected)
            val page2 = client.page(pair, page1.next, folder, selected)
            assertEquals("jpeg", String(client.thumbnail(pair, page2.items.single().id, folder)))
            assertEquals(0, client.page(pair, null, folder).total)
            val prefix = if (folder.primary) "/v1" else "/v1/folders/" + folder.id
            assertEquals(listOf("$prefix/facets", "$prefix/photos?limit=60&month=2026-12&device=a_1",
                "$prefix/photos?limit=60&cursor=p%2Bq%3D1&month=2026-12&device=a_1",
                "$prefix/thumb/unique_photo", "$prefix/photos?limit=60"), calls.map { it.url.file })
            calls.forEach {
                assertEquals("Bearer " + pair.token, it.getRequestProperty("Authorization"))
                assertTrue(it.closed)
                assertFalse(it.instanceFollowRedirects)
            }
        }
    }

    @Test fun only404MeansLegacyAndNoUnknownFallback() {
        val legacy = AlbumClient(host, { u -> if (u.path.endsWith("/facets")) Response(u, "", 404)
            else Response(u, empty) }, pair.pin)
        assertNull(legacy.facets(pair, null))
        assertEquals(0, legacy.page(pair, null).total)
        for (code in listOf(401, 403, 500)) {
            val client = AlbumClient(host, { url -> Response(url, "", code) }, pair.pin)
            assertEquals(code, assertThrows(AlbumHttpError::class.java) { client.facets(pair, extra) }.status)
        }
        val blocked = AlbumClient(host, { error("unexpected request") }, null)
        assertThrows(IllegalArgumentException::class.java) { blocked.facets(pair, primary) }
        val huge = AlbumClient(host, { Response(it, "a".repeat(AlbumFacets.MAX_BYTES + 1)) }, pair.pin)
        assertThrows(IOException::class.java) { huge.facets(pair, extra) }
    }
}
