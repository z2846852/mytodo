package com.z2846852.mysoul

import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** Numeric only: never let the system resolve a hostname, scheme, redirect or path. */
internal data class AlbumAddress(val ip: Inet4Address, val port: Int) {
    init { require(ip.isSiteLocalAddress && port in 1..65535) }
    override fun toString() = checkNotNull(ip.hostAddress) + ":" + port

    companion object {
        private val form = Regex(
            """(?:https://)?([0-9]{1,3}(?:\.[0-9]{1,3}){3})(?::([1-9][0-9]{0,4}))?(?:/v1/info)?/?""",
            RegexOption.IGNORE_CASE
        )
        fun fromQr(value: String?): AlbumAddress? {
            val text = value?.trim() ?: return null
            if (!text.startsWith("https://", ignoreCase = true)) return null
            return parse(text)
        }
        fun parse(value: String): AlbumAddress? {
            val m = form.matchEntire(value.trim()) ?: return null
            val octets = m.groupValues[1].split(".").map {
                if (it.toInt() > 255 || (it.length > 1 && it.startsWith("0"))) return null
                it.toInt().toByte()
            }.toByteArray()
            val ip = InetAddress.getByAddress(octets) as Inet4Address
            val port = m.groupValues[2].toIntOrNull() ?: 44321
            return if (ip.isSiteLocalAddress && port in 1..65535) AlbumAddress(ip, port) else null
        }
    }
}

internal class AlbumNoWifi : IOException()
internal class AlbumOffLink : IOException()
internal class AlbumRouteChanged : IOException()
internal class AlbumNotFound : IOException()
internal class AlbumProtocolError : IOException()

/** Only fixed labels, validated private endpoints and counters. No raw exceptions, IDs,
 * URLs, response bodies, tokens, pairing codes or filenames. Never persisted or sent. */
internal class AlbumDiagnostics {
    private val start = System.nanoTime()
    private val lines = ArrayDeque<String>()
    private val events = hashSetOf<String>()

    @Synchronized fun add(text: String, once: Boolean = false) {
        if (once && !events.add(text)) return
        if (lines.size >= 60) lines.removeFirst()
        lines.addLast("+${(System.nanoTime() - start) / 1_000_000} ms  $text")
    }

    @Synchronized fun report(): String = lines.joinToString("\n")

    fun <T> step(name: String, work: () -> T): T {
        add("$name：开始")
        val at = System.nanoTime()
        try {
            return work().also { add("$name：成功（${(System.nanoTime() - at) / 1_000_000} ms）") }
        } catch (e: Exception) {
            add("$name：${reason(e)}")
            throw e
        }
    }

    companion object {
        // Android can wrap errno in ConnectException, SocketException or SecurityException.
        // Never change routes in response to a handshake, HTTP, protocol or timeout failure.
        fun bindingDenied(e: Throwable): Boolean {
            val causes = generateSequence(e) { it.cause }.take(8).toList()
            if (causes.any { it is SSLException || it is CertificateException || it is AlbumHttpError ||
                it is AlbumProtocolError || it is SocketTimeoutException || it is NoRouteToHostException }) return false
            return causes.any { cause ->
                val text = cause.message.orEmpty()
                (cause is IOException || cause is SecurityException || cause.javaClass.name == "android.system.ErrnoException") &&
                    (deniedErrno.containsMatchIn(text) || text.contains("operation not permitted", true) ||
                        text.contains("permission denied", true))
            }
        }
        private val deniedErrno = Regex("""\b(EPERM|EACCES)\b""", RegexOption.IGNORE_CASE)

        fun reason(e: Throwable): String {
            val causes = generateSequence(e) { it.cause }.take(8).toList()
            val status = causes.filterIsInstance<AlbumHttpError>().firstOrNull()?.status
            return when {
                causes.any { it is org.json.JSONException || it is IllegalArgumentException } ->
                    "相册响应格式异常，请检查电脑相册版本。"
                causes.any { it is AlbumPinError } -> "TLS 证书指纹不符，未连接。请核对电脑身份，勿直接解除配对。"
                causes.any { it is AlbumNoWifi } -> "没有可用的私网 Wi-Fi IPv4，请检查 Wi-Fi 和 VPN 的局域网权限。"
                causes.any { it is AlbumRouteChanged } -> "当前路由无法确认仍在原 Wi-Fi 下，已停止连接。请确认 Wi-Fi 和 VPN 状态后刷新。"
                causes.any { it is AlbumOffLink } -> "目标不在本机 Wi-Fi 子网，或地址不可用。请核对电脑地址。"
                causes.any { it is AlbumNotFound } -> "未发现电脑。请确认 Windows 相册已打开，或试手动直连。"
                bindingDenied(e) || causes.any { it is SecurityException } -> "系统拒绝访问，请检查本地网络及 VPN 的局域网权限。"
                causes.any { it is SocketTimeoutException } -> "连接或读取超时，请检查地址、防火墙与 VPN 的局域网规则。"
                causes.any { it is NoRouteToHostException } -> "没有到电脑的路由，请检查 Wi-Fi 隔离与 VPN 的局域网规则。"
                causes.any { it is ConnectException || it is SocketException } -> when {
                    causes.any { it.message.orEmpty().contains("ETIMEDOUT", true) } -> "连接超时，请核对防火墙和 VPN 规则。"
                    causes.any { it.message.orEmpty().contains("ECONNREFUSED", true) ||
                        it.message.orEmpty().contains("refused", true) } -> "连接被拒绝，请检查 Windows 相册是否已启动、端口是否正确。"
                    causes.any { it.message.orEmpty().contains("ENETUNREACH", true) ||
                        it.message.orEmpty().contains("EHOSTUNREACH", true) } -> "网络不可达，请检查 Wi-Fi 隔离与 VPN 的局域网规则。"
                    else -> "连接失败，请检查电脑端口和本机的局域网访问权限。"
                }
                causes.any { it is SSLException || it is CertificateException } -> "TLS 握手失败，请检查设备时间与电脑证书。"
                status != null -> when (status) {
                    401 -> "HTTP 401：配对已失效，请重新配对。"
                    403 -> "HTTP 403：电脑未允许本次连接。"
                    408 -> "HTTP 408：配对超时，请重试并在 45 秒内选好目录、点允许。"
                    409 -> "HTTP 409：电脑正忙或相册有变化，请刷新。"
                    429 -> "HTTP 429：配对请求过于频繁，请稍后重试。"
                    else -> "HTTP $status：电脑相册暂不可用。"
                }
                e is AlbumProtocolError -> "电脑返回的信息不符合相册协议，请检查地址与版本。"
                else -> "连接中断或响应异常，请查看连接诊断。"
            }
        }
    }
}
