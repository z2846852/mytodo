package com.z2846852.mysoul

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class ComputerAlbumTest {
    private val id = "7".repeat(32)
    private val pin = "a".repeat(64)
    private val secret = "t".repeat(36)
    private fun address(value: String) = InetAddress.getByName(value) as Inet4Address

    @Test fun discoveryUsesPacketSourceAndRejectsBogusReplies() {
        val local = address("192.168.4.5")
        val reply = """{"v":1,"id":"$id","port":8123,"url":"https://example.com"}"""
        assertEquals(AlbumHost(id, local, 8123), AlbumHost.fromUdp(local, reply))
        listOf("127.0.0.1", "169.254.2.2", "8.8.8.8").forEach {
            assertNull(AlbumHost.fromUdp(address(it), reply))
        }
        listOf("oops", reply.replace("8123", "0"), reply.replace("8123", "65536"),
            reply.replace(id, "../file"), reply.replace(":1,", ":2,")).forEach {
            assertNull(AlbumHost.fromUdp(local, it))
        }
    }

    @Test fun noHostOutsidePhysicalLanOrOnOwnIp() {
        val local = address("192.168.2.135")
        assertTrue(AlbumHost.sameLan(local, 25, address("192.168.2.200")))
        assertFalse(AlbumHost.sameLan(local, 25, address("192.168.2.12")))
        assertFalse(AlbumHost.sameLan(local, 24, address("192.168.3.135")))
        assertFalse(AlbumHost.sameLan(local, 24, local))
        assertFalse(AlbumHost.sameLan(local, 0, address("10.0.0.8")))
    }

    @Test fun comparisonBindsCertificateAndFreshClientNonce() {
        val nonce = "f".repeat(32)
        assertEquals("5B702D26", AlbumPair.checkCode(pin, nonce))
        assertNotEquals("5B702D26", AlbumPair.checkCode("c".repeat(64), nonce))
        assertNotEquals("5B702D26", AlbumPair.checkCode(pin, "e".repeat(32)))
        assertTrue(AlbumPair.nonce().matches(Regex("[a-f0-9]{32}")))
    }

    @Test fun privateCredentialRoundTrip() {
        val original = AlbumPair(id, pin, secret)
        val copy = checkNotNull(AlbumPair.decode(original.encode()))
        assertEquals(id, copy.id)
        assertEquals(pin, copy.pin)
        assertEquals(secret, copy.token)
        assertFalse(copy.toString().contains(secret))
        assertNull(AlbumPair.decode(null))
        assertNull(AlbumPair.decode(original.encode().replace(secret, "oops")))
    }

    @Test fun noCredentialForwardingOrPathTraversalEvenBeforeOpeningSocket() {
        val host = AlbumHost(id, address("192.168.2.8"), 8081)
        val blocked = AlbumClient(host, { fail("unexpected socket"); error("blocked") }, null)
        val pinned = AlbumClient(host, { fail("unexpected socket"); error("blocked") }, pin)
        val pair = AlbumPair(id, pin, secret)
        assertThrows(IllegalArgumentException::class.java) { blocked.page(pair, null) }
        assertThrows(IllegalArgumentException::class.java) { pinned.thumbnail(pair, "../original") }
        assertThrows(IllegalArgumentException::class.java) { pinned.page(AlbumPair("2".repeat(32), pin, secret), null) }
        assertThrows(IllegalArgumentException::class.java) { pinned.page(AlbumPair(id, "c".repeat(64), secret), null) }
    }

    @Test fun saneCursorAndPhotoBoundaries() {
        val first = """{"items":[{"id":"xyz-01","date":"2026-10-08"}],"next":"abc==","total":2}"""
        assertEquals(AlbumPage(listOf(PcPhoto("xyz-01","2026-10-08")), "abc==", 2), AlbumPage.parse(first, null))
        assertNull(AlbumPage.parse("""{"items":[],"next":null,"total":0}""",null).next)
        assertThrows(IllegalArgumentException::class.java) { AlbumPage.parse(first,"abc==") }
        assertThrows(IllegalArgumentException::class.java) { AlbumPage.parse(first.replace("xyz-01","../full"),null) }
        assertThrows(IllegalArgumentException::class.java) { AlbumPage.parse("""{"items":[],"next":"x","total":1}""",null) }
    }

    @Test fun emptyIndexingFailureAndSuccessDoNotLookTheSame() {
        fun read(extra: String) = AlbumPage.parse("""{"items":[],"total":0,"next":null$extra}""", null)
        val empty = read("")
        val pending = read(""","indexing":true,"indexed":12""")
        val failure = read(""","indexError":true,"indexing":false""")
        assertTrue(empty.summary(0).contains("0 张"))
        assertTrue(pending.indexing && pending.summary(0).contains("已发现 12 张"))
        assertTrue(failure.indexError && failure.summary(0).contains("索引失败"))
        assertTrue(listOf(empty, pending, failure).all { it.summary(0).startsWith("已配对") })
        val actual = AlbumPage.parse(
            """{"items":[{"id":"secretPath"}],"total":7,"next":"secretCursor","indexing":false}""", null)
        assertTrue(actual.summary(1).contains("1 / 7"))
        assertTrue(actual.countLog(true).contains("GET /v1/photos 首屏 HTTP 200"))
        assertTrue(actual.countLog(true).contains("本页 1 / 总数 7"))
        assertFalse(actual.countLog(true).contains("secret"))
        assertThrows(IllegalArgumentException::class.java) { read(""","indexing":true,"indexError":true""") }
        assertThrows(IllegalArgumentException::class.java) { read(""","indexing":true,"indexed":-1""") }
    }

    @Test fun strictPrivateEndpointAcceptsOnlyOriginOrInfoAndRejectsHostConfusion() {
        val host = AlbumAddress(address("192.168.8.22"), 44321)
        listOf("192.168.8.22", "192.168.8.22:44321", "https://192.168.8.22:44321",
            " https://192.168.8.22:44321/v1/info ", "HTTPS://192.168.8.22:44321/").forEach {
            assertEquals(host, AlbumAddress.parse(it))
        }
        listOf("", "127.0.0.1", "169.254.1.8", "192.168.1.000", "10.0.0.256", "192.168.256.42",
            "172.32.1.10", "127.1", "1.1.1.1:44321", "localhost", "10.0.0.1:0",
            "10.0.0.1:99999", "10.0.0.1:-1", "https://10.0.0.1@gallery", "https://guest@10.0.0.1",
            "http://192.168.3.2", "10.0.0.1/v1/pair", "10.0.0.1?token=secret", "10.0.0.1#info",
            "10.0.0.1\nHost:x", "https://10.0.0.1/%2e%2e", "172.16.1.1.example.com").forEach {
            assertNull(it, AlbumAddress.parse(it))
        }
        val local = address("192.168.2.135")
        assertFalse(AlbumHost.sameLan(local, 25, address("192.168.2.128")))
        assertFalse(AlbumHost.sameLan(local, 25, address("192.168.2.255")))
    }

    @Test fun qrOnlyAcceptsPrivateHttpsAndRetainsOnlyNormalizedEndpoint() {
        val target = "192.168.8.22:44321"
        for (value in listOf("https://$target", "https://$target/", "HTTPS://$target/v1/info")) {
            val address = checkNotNull(AlbumAddress.fromQr(value))
            assertEquals(target, address.toString())
            assertEquals(address, AlbumAddress.parse(address.toString()))
        }
        for (invalid in listOf(null, "", target, "http://$target", "https://8.8.8.8:44321",
            "https://$target/v1/pair", "https://$target?token=unsafe", "https://$target@host.test",
            "https://$target#pin", "intent://external", "https://$target\nfoo")) {
            assertNull(AlbumAddress.fromQr(invalid))
        }
    }

    @Test fun diagnosticsClassifyAndNeverIncludeExternalErrorBodies() {
        val log = AlbumDiagnostics()
        val raw = "Bearer $secret /private/test.jpg hello 4321ABCD"
        val items = listOf(
            AlbumHttpError(401) to "401", AlbumHttpError(403) to "403", AlbumHttpError(408) to "408",
            java.net.ConnectException("ECONNREFUSED $raw") to "拒绝",
            java.net.SocketTimeoutException(raw) to "超时",
            java.net.NoRouteToHostException(raw) to "路由",
            javax.net.ssl.SSLHandshakeException(raw) to "握手",
            javax.net.ssl.SSLHandshakeException(raw).apply { initCause(AlbumPinError()) } to "指纹",
            java.io.IOException(raw) to "异常", AlbumNoWifi() to "Wi-Fi", AlbumOffLink() to "子网"
        )
        items.forEach { (e, expected) ->
            assertTrue(AlbumDiagnostics.reason(e).contains(expected))
            assertSame(e, runCatching { log.step<Unit>("TCP") { throw e } }.exceptionOrNull())
        }
        assertTrue(log.report().contains("ms"))
        listOf(secret, "Bearer", "/private/", "4321ABCD").forEach { assertFalse(log.report().contains(it)) }
        repeat(100) { log.add("测试") }
        assertEquals(60, log.report().lines().size)
    }

    @Test fun onlyExplicitPermissionErrorsCanTriggerRouteRetry() {
        val denied = java.net.ConnectException("connect failed: EACCES (Permission denied)")
        val wrapped = java.io.IOException("connect").apply { initCause(denied) }
        for (e in listOf(denied, wrapped, java.net.SocketException("connect failed: EPERM"),
            java.net.SocketException("Operation not permitted"), SecurityException("Permission denied"))) {
            assertTrue(AlbumDiagnostics.bindingDenied(e))
        }
        for (e in listOf(SecurityException("unrelated"), AlbumHttpError(401), AlbumHttpError(403),
            AlbumPinError(), AlbumProtocolError(), java.net.ConnectException("ECONNREFUSED"),
            java.net.SocketException("not_EPERM"), java.net.SocketTimeoutException("timeout"),
            javax.net.ssl.SSLHandshakeException("handshake failed").apply { initCause(denied) },
            java.security.cert.CertificateException("EPERM"), java.net.NoRouteToHostException("EACCES"),
            AlbumHttpError(401).apply { initCause(denied) })) {
            assertFalse(AlbumDiagnostics.bindingDenied(e))
        }
        assertTrue(AlbumDiagnostics.reason(AlbumRouteChanged()).contains("刷新"))
    }

    @Test fun rejectConflictingDiscoveryIdentityBeforeSocket() {
        val endpoint = AlbumAddress(address("192.168.2.8"), 44321)
        val prior = AlbumPair("a".repeat(32), pin, secret)
        assertThrows(AlbumPinError::class.java) {
            AlbumClient.open(endpoint, id, prior, { error("unexpected socket") }, AlbumDiagnostics())
        }
    }
}
