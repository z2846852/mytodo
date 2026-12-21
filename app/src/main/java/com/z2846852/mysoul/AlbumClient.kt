package com.z2846852.mysoul

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** No hostnames, paths or full photo URLs come from discovery or the picture index. */
internal data class AlbumHost(val id: String, val ip: Inet4Address, val port: Int) {
    init {
        require(id.matches(Regex("[a-f0-9]{32}")))
        require(ip.isSiteLocalAddress && port in 1..65535)
    }

    companion object {
        const val TYPE = "_mythink-album._tcp."
        const val DISCOVERY_PORT = 42736
        const val PROBE = "MYTHINK_ALBUM_DISCOVER_V1"

        fun fromUdp(source: InetAddress, body: String): AlbumHost? = runCatching {
            val reply = JSONObject(body)
            require(reply.getInt("v") == 1)
            AlbumHost(reply.getString("id"), source as Inet4Address, reply.getInt("port"))
        }.getOrNull()

        fun sameLan(local: Inet4Address, length: Int, peer: Inet4Address): Boolean {
            if (!local.isSiteLocalAddress || !peer.isSiteLocalAddress || peer == local || length !in 1..30) return false
            val suffix = (length until 32).map { bit ->
                peer.address[bit / 8].toInt() and (128 shr (bit % 8)) != 0
            }
            if (suffix.all { it } || suffix.none { it }) return false
            return (0 until length).all { bit ->
                val mask = 128 shr (bit % 8)
                (local.address[bit / 8].toInt() xor peer.address[bit / 8].toInt()) and mask == 0
            }
        }
    }
}

internal class AlbumPair(val id: String, val pin: String, val token: String) {
    init {
        require(id.matches(Regex("[a-f0-9]{32}")) && pin.matches(Regex("[a-f0-9]{64}")))
        require(token.matches(Regex("[a-zA-Z0-9.=_~+/-]{24,512}")))
    }
    fun encode(): String = JSONObject().put("id", id).put("pin", pin).put("token", token).toString()

    companion object {
        fun decode(value: String?): AlbumPair? = runCatching {
            val j = JSONObject(value ?: return null)
            AlbumPair(j.getString("id"), j.getString("pin"), j.getString("token"))
        }.getOrNull()
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
        fun sha(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
        fun nonce() = hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
        fun checkCode(pin: String, nonce: String) =
            sha((pin + nonce).toByteArray(Charsets.US_ASCII)).take(8).uppercase(Locale.ROOT)
    }
}

internal data class PcPhoto(val id: String, val date: String)
internal data class AlbumPage(
    val items: List<PcPhoto>, val next: String?, val total: Int,
    val indexing: Boolean = false, val indexed: Int = 0, val indexError: Boolean = false
) {
    fun summary(loaded: Int): String = when {
        indexing -> "已配对 · 电脑正在整理照片，已发现 " + indexed + " 张。完成后自动显示。"
        indexError -> "已配对 · 电脑索引失败。请检查共享文件夹权限，稍后重试。"
        total == 0 -> "已配对 · 电脑返回 0 张。请检查共享文件夹，或在电脑上刷新索引。"
        else -> "已配对 · 只读 · 已加载 " + loaded + " / " + total + " 张"
    }

    fun countLog(first: Boolean): String {
        val endpoint = if (first) "首屏" else "下一页"
        val state = when {
            indexing -> "索引中，已发现 " + indexed + " 张"
            indexError -> "电脑索引失败"
            total == 0 -> "无结果，请检查共享范围或索引"
            else -> "已返回列表"
        }
        return "GET /v1/photos " + endpoint + " HTTP 200 · 本页 " + items.size + " / 总数 " + total + " · " + state
    }

    companion object {
        const val LIMIT = 60
        val photoId = Regex("[A-Za-z0-9_-]{1,180}")
        fun parse(text: String, cursor: String?, filters: AlbumFilters = AlbumFilters.NONE): AlbumPage {
            val j = JSONObject(text)
            filters.verify(j)
            val array = j.getJSONArray("items")
            require(array.length() <= LIMIT)
            val items = List(array.length()) { i ->
                val item = array.getJSONObject(i)
                val id = item.getString("id")
                require(id.matches(photoId))
                PcPhoto(id, item.optString("date").takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }.orEmpty())
            }
            val next = if (j.isNull("next")) null else j.getString("next")
            require(next == null || (next.length in 1..1024 && next != cursor && items.isNotEmpty()))
            val total = j.getInt("total")
            require(total >= items.size && (items.isNotEmpty() || total == 0 || cursor != null))
            // Older desktops have no index state. A pending/error response is never an empty album.
            val pending = j.optBoolean("indexing")
            val failed = j.optBoolean("indexError")
            val indexed = j.optInt("indexed", 0)
            require(indexed >= 0 && !(pending && failed))
            if (pending || failed) require(cursor == null && total == 0 && items.isEmpty() && next == null)
            return AlbumPage(items, next, total, pending, indexed, failed)
        }
    }
}

internal class AlbumHttpError(val status: Int) : IOException()
internal class AlbumPinError : CertificateException()

/**
 * The only unpinned request is anonymous GET /v1/info. Pairing is bound to that leaf
 * and a fresh client nonce. An existing credential must never be sent before pinning,
 * even if another computer advertises the same service ID.
 */
internal class AlbumClient private constructor(
    val endpoint: AlbumAddress,
    private val serverId: String?,
    private val connect: (URL) -> HttpsURLConnection,
    private val expectedPin: String?,
    private val log: AlbumDiagnostics?
) {
    constructor(host: AlbumHost, connect: (URL) -> HttpsURLConnection, expectedPin: String?) :
        this(AlbumAddress(host.ip, host.port), host.id, connect, expectedPin, null)

    companion object {
        /** A manually entered address supplies no identity. /info must prove that its id
         * is derived from the same certificate before we can even offer pairing. */
        fun open(address: AlbumAddress, advertisedId: String?, previous: AlbumPair?,
                 connect: (URL) -> HttpsURLConnection, log: AlbumDiagnostics): AlbumClient {
            if (advertisedId != null && previous != null && advertisedId != previous.id) throw AlbumPinError()
            val probe = AlbumClient(address, previous?.id ?: advertisedId, connect, previous?.pin, log)
            val pin = log.step("HTTPS /v1/info") { probe.info() }
            return AlbumClient(address, pin.take(32), connect, pin, null)
        }
    }

    @Volatile private var observed: String? = null
    private val tlsSockets = java.util.concurrent.atomic.AtomicLong()
    internal fun tlsSocketCreations(): Long = tlsSockets.get()
    private val pinnedSocketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException()
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull() ?: throw CertificateException()
                leaf.checkValidity()
                val pin = AlbumPair.sha(leaf.encoded)
                if ((serverId != null && pin.take(32) != serverId) || (expectedPin != null && pin != expectedPin)) {
                    log?.add("TLS：电脑证书指纹不符")
                    throw AlbumPinError()
                }
                if (expectedPin == null) leaf.verify(leaf.publicKey)
                observed = pin
                log?.add("TLS：SHA-256 " + pin.take(12) +
                    if (expectedPin == null) "…（新证书，待核对）" else "…（已匹配）")
            }
        }), null)
    }.socketFactory
    // Observe socket construction without modifying socket configuration, trust, or hostname verification.
    // Keep one factory identity per pinned endpoint so Android's HTTPS pool can use the same key.
    private val socketFactory = object : javax.net.ssl.SSLSocketFactory() {
        override fun getDefaultCipherSuites() = pinnedSocketFactory.defaultCipherSuites
        override fun getSupportedCipherSuites() = pinnedSocketFactory.supportedCipherSuites
        private inline fun created(make: () -> java.net.Socket): java.net.Socket {
            tlsSockets.incrementAndGet()
            return make()
        }
        override fun createSocket() = created { pinnedSocketFactory.createSocket() }
        override fun createSocket(s: java.net.Socket, host: String, port: Int, autoClose: Boolean) =
            created { pinnedSocketFactory.createSocket(s, host, port, autoClose) }
        override fun createSocket(host: String, port: Int) = created { pinnedSocketFactory.createSocket(host, port) }
        override fun createSocket(host: String, port: Int, local: java.net.InetAddress, localPort: Int) =
            created { pinnedSocketFactory.createSocket(host, port, local, localPort) }
        override fun createSocket(host: java.net.InetAddress, port: Int) =
            created { pinnedSocketFactory.createSocket(host, port) }
        override fun createSocket(host: java.net.InetAddress, port: Int, local: java.net.InetAddress, localPort: Int) =
            created { pinnedSocketFactory.createSocket(host, port, local, localPort) }
    }

    private val transferPeerVerifier = javax.net.ssl.HostnameVerifier { _, session ->
        runCatching { AlbumPair.sha(session.peerCertificates.first().encoded) == expectedPin }.getOrDefault(false)
    }

    internal fun transferConnection(path: String, pair: AlbumPair): javax.net.ssl.HttpsURLConnection {
        require(path == "/v1/transfer" || path.startsWith("/v1/transfer/") ||
            path == "/v1/album-ingest" || path.startsWith("/v1/album-ingest/"))
        require(pair.id == serverId && pair.pin == expectedPin)
        return connect(URL("https://$endpoint$path")).apply {
            sslSocketFactory = socketFactory
            hostnameVerifier = transferPeerVerifier
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 5000
            readTimeout = 20000
            setRequestProperty("Authorization", "Bearer " + pair.token)
            setRequestProperty("Accept-Encoding", "identity")
        }
    }

    private fun request(
        path: String, pair: AlbumPair? = null, post: ByteArray? = null, thumb: Boolean = false
    ): ByteArray {
        require(expectedPin != null || (path == "/v1/info" && pair == null && post == null))
        require(pair == null || (pair.id == serverId && pair.pin == expectedPin))
        val connection = connect(URL("https://$endpoint$path"))
        try {
            connection.sslSocketFactory = pinnedSocketFactory
            connection.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, session ->
                runCatching {
                    AlbumPair.sha(session.peerCertificates.first().encoded) == (expectedPin ?: observed)
                }.getOrDefault(false)
            }
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 3500
            connection.readTimeout = when {
                path == TodoManagementPair.ROUTE -> 55000
                path == "/v1/info" -> 3500
                else -> 12000
            }
            connection.setRequestProperty("Accept", if (thumb) "image/jpeg" else "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (pair != null) connection.setRequestProperty("Authorization", "Bearer " + pair.token)
            if (post != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(post.size)
                connection.outputStream.use { it.write(post) }
            }
            val status = connection.responseCode
            if (status != 200) throw AlbumHttpError(status)
            if (thumb && connection.contentType?.substringBefore(';') != "image/jpeg") throw IOException()
            val cap = when {
                thumb -> 2 * 1024 * 1024
                path.endsWith("/facets") -> AlbumFacets.MAX_BYTES
                else -> 128 * 1024
            }
            if (connection.contentLengthLong > cap) throw IOException()
            return connection.inputStream.use { it.readBounded(cap) }
        } finally {
            connection.disconnect()
        }
    }

    private fun infoDocument(): Pair<String, JSONObject> {
        val body = request("/v1/info")
        val pin = expectedPin ?: checkNotNull(observed)
        val info = try { JSONObject(body.toString(Charsets.UTF_8)) }
            catch (_: Exception) { throw AlbumProtocolError() }
        val valid = runCatching { info.getInt("v") == 1 && info.getString("id") == pin.take(32) }.getOrDefault(false)
        if (!valid) throw AlbumProtocolError()
        return pin to info
    }

    fun info(): String = infoDocument().first

    fun supportsTodoManagement() = TodoManagementPair.supported(infoDocument().second)

    fun mayReviewClassification(pair: AlbumPair): Boolean = try {
        val json = JSONObject(request(TodoManagementPair.PERMISSIONS_ROUTE, pair).toString(Charsets.UTF_8))
        TodoManagementPair.classificationAllowed(json)
    } catch (_: Exception) {
        // Optional UI must never infer permission from an unavailable, old, or malformed response.
        false
    }

    fun code(nonce: String): String = AlbumPair.checkCode(checkNotNull(expectedPin), nonce)

    fun pair(nonce: String): AlbumPair {
        val pin = checkNotNull(expectedPin)
        require(supportsTodoManagement()) { "需要支持独立管理配对的 Window 版本" }
        val body = JSONObject().put("name", "My Todo").put("nonce", nonce).toString().toByteArray(Charsets.UTF_8)
        val json = JSONObject(request(TodoManagementPair.ROUTE, post = body).toString(Charsets.UTF_8))
        return AlbumPair(checkNotNull(serverId), pin, TodoManagementPair.token(json))
    }

    fun folders(pair: AlbumPair): List<AlbumFolder> = try {
        AlbumFolder.parse(request("/v1/folders", pair).toString(Charsets.UTF_8))
    } catch (error: AlbumHttpError) {
        if (error.status != 404) throw error
        emptyList()
    }

    fun semantic(pair: AlbumPair, folder: AlbumFolder, query: String): Triple<AlbumPage, Int, Int> {
        require(query.length in 1..128)
        val data = JSONObject().put("query", query).toString().toByteArray(Charsets.UTF_8)
        val raw = request("/v1/folders/${folder.id}/search", pair, data).toString(Charsets.UTF_8)
        val page = AlbumPage.parse(raw, null)
        val obj = JSONObject(raw)
        val covered = obj.getInt("covered")
        val available = obj.getInt("available")
        require(page.next == null && page.total == page.items.size && page.total <= 20 &&
                page.total <= covered && covered <= available && !page.indexing && !page.indexError)
        return Triple(page, covered, available)
    }

    fun facets(pair: AlbumPair, folder: AlbumFolder?): AlbumFacets? = try {
        val path = (folder?.prefix ?: "/v1") + "/facets"
        AlbumFacets.parse(request(path, pair).toString(Charsets.UTF_8))
    } catch (error: AlbumHttpError) {
        if (error.status != 404) throw error
        null // Older Windows: ordinary pages and thumbnails still work unchanged.
    }

    fun page(pair: AlbumPair, cursor: String?, folder: AlbumFolder? = null,
             filters: AlbumFilters = AlbumFilters.NONE): AlbumPage {
        val suffix = cursor?.let { "&cursor=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val path = (folder?.prefix ?: "/v1") + "/photos?limit=" + AlbumPage.LIMIT + suffix + filters.query()
        return AlbumPage.parse(request(path, pair).toString(Charsets.UTF_8), cursor, filters)
    }

    fun reviewPage(pair: AlbumPair, filter: ReviewFilter, cursor: String?): ReviewPage =
        ReviewPage.parse(request(filter.path(cursor), pair).toString(Charsets.UTF_8), cursor, filter)

    // The desktop's category filter only covers human decisions. Fetch the bounded
    // metadata, not the photos, to also group drafts from the original desktop API.
    fun reviewIndex(pair: AlbumPair) = ReviewIndex.collect { cursor ->
        val path = ReviewFilter.ALL.path(cursor, ReviewIndex.LIMIT)
        ReviewPage.parse(request(path, pair).toString(Charsets.UTF_8), cursor, ReviewFilter.ALL, ReviewIndex.LIMIT)
    }

    fun reviewDetail(pair: AlbumPair, id: String, names: Map<String, String>): ReviewItem {
        val body = request(ReviewItem.path(id), pair).toString(Charsets.UTF_8)
        return ReviewItem.parse(JSONObject(body), names, id)
    }

    fun reviewThumb(pair: AlbumPair, id: String) = request(ReviewItem.path(id, true), pair, thumb = true)

    fun confirmReview(pair: AlbumPair, id: String, names: Map<String, String>, payload: ByteArray): ReviewItem {
        val body = request(ReviewItem.path(id), pair, post = payload).toString(Charsets.UTF_8)
        return ReviewItem.parse(JSONObject(body), names, id)
    }

    fun thumbnail(pair: AlbumPair, id: String, folder: AlbumFolder? = null): ByteArray {
        require(id.matches(AlbumPage.photoId))
        return request((folder?.prefix ?: "/v1") + "/thumb/" + id, pair, thumb = true)
    }
}

private fun InputStream.readBounded(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) return out.toByteArray()
        if (out.size() + count > limit) throw IOException()
        out.write(buffer, 0, count)
    }
}
