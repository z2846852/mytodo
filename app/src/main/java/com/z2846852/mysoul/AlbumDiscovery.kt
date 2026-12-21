package com.z2846852.mysoul

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection

/** Discovery stays on Wi-Fi. Only an on-link address may retry via an allowed OS route. */
@Suppress("DEPRECATION")
internal class AlbumDiscovery(
    context: Context,
    private val log: AlbumDiagnostics,
    private val strictWifi: Boolean = false,
    private val systemOpen: (URL) -> HttpsURLConnection = { it.openConnection(Proxy.NO_PROXY) as HttpsURLConnection }
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val nsd = context.getSystemService(NsdManager::class.java)

    private data class Link(
        val network: Network, val ip: Inet4Address, val bits: Int, val device: String?,
        val defaultNetwork: Network?
    ) {
        fun accepts(address: AlbumAddress) = AlbumHost.sameLan(ip, bits, address.ip)
    }

    private fun wifi(target: AlbumAddress?): Link {
        val cm = connectivity ?: throw AlbumNoWifi()
        val active = cm.activeNetwork
        val caps = active?.let(cm::getNetworkCapabilities)
        val default = when {
            caps == null -> "不可见"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
            else -> "其他"
        }
        val networks = cm.allNetworks.associateWith(cm::getNetworkCapabilities)
        val vpn = networks.values.any { it?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        log.add("Android "+Build.VERSION.SDK_INT+" · 默认网络 "+default+" · VPN "+if (vpn) "可见" else "未见")
        val links = networks.keys.sortedBy { it != active }.flatMap { network ->
            val c = networks[network] ?: return@flatMap emptyList()
            if (!c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return@flatMap emptyList()
            val props = cm.getLinkProperties(network) ?: return@flatMap emptyList()
            props.linkAddresses.mapNotNull {
                val ip = it.address as? Inet4Address ?: return@mapNotNull null
                if (!ip.isSiteLocalAddress || it.prefixLength !in 1..30) return@mapNotNull null
                log.add("Wi-Fi：" + ip.hostAddress + "/" + it.prefixLength)
                Link(network, ip, it.prefixLength, props.interfaceName, active)
            }
        }
        if (links.isEmpty()) throw AlbumNoWifi()
        return links.firstOrNull { target == null || it.accepts(target) } ?: links.first()
    }

    /** Read-only diagnostics for the queue UI; no probe, request, credentials, or address in output. */
    fun backupWifiEvidence(target: AlbumAddress?): AlbumWifiEvidence = try {
        val link = wifi(target)
        when {
            target == null -> AlbumWifiEvidence.NO_ENDPOINT
            link.accepts(target) -> AlbumWifiEvidence.READY
            else -> AlbumWifiEvidence.NOT_ON_LINK
        }
    } catch (_: AlbumNoWifi) {
        AlbumWifiEvidence.MISSING
    } catch (_: Exception) {
        AlbumWifiEvidence.UNKNOWN
    }

    fun find(previous: AlbumPair?, target: AlbumAddress?, diagnose: Boolean,
             onLocalTarget: (AlbumAddress) -> Unit = {}): AlbumClient {
        log.add(if (previous == null) "配对：无保存凭据，不会自动申请" else "配对：已有凭据，先核对证书")
        target?.let { log.add("直连目标："+it) }
        val link = log.step("检查 Wi-Fi 路由") { wifi(target) }
        if (target != null) {
            if (!link.accepts(target)) throw AlbumOffLink()
            onLocalTarget(target)
            if (!diagnose) return verify(link, target, null, previous, false)
        }
        return discover(link, previous, target, diagnose)
    }

    private fun verify(link: Link, address: AlbumAddress, id: String?, previous: AlbumPair?,
                       diagnose: Boolean): AlbumClient {
        if (!link.accepts(address)) throw AlbumOffLink()
        log.add("同网段："+link.ip.hostAddress+" → "+address+"（绑定 Wi-Fi）")
        if (diagnose) {
            val iface = runCatching { link.device?.let(NetworkInterface::getByName) }.getOrNull()
            if (iface == null || !runCatching { iface.inetAddresses.toList().contains(link.ip) }.getOrDefault(false)) {
                log.add("Ping：无可用 Wi-Fi 接口，跳过")
            } else {
                // isReachable may fall back to a TCP echo, so this does not prove ICMP availability.
                val start = SystemClock.elapsedRealtime()
                val reachable = runCatching { address.ip.isReachable(iface, 1, 1200) }
                val message = reachable.fold({ if (it) "有回应" else "无回应，不代表离线" },
                    { "系统未完成探测" })
                log.add("Ping（尽力探测，非纯 ICMP）："+message+"（"+(SystemClock.elapsedRealtime()-start)+" ms）")
            }
            // A filtered or failed echo/TCP probe must not suppress the actual HTTPS test.
            runCatching {
                log.step("TCP（绑定 Wi-Fi）"+address) {
                    link.network.socketFactory.createSocket().use {
                        it.connect(InetSocketAddress(address.ip, address.port), 3500)
                    }
                }
            }
        }
        try {
            return AlbumClient.open(address, id, previous, { url ->
                if (strictWifi && !validPhysicalLink(link, address)) throw AlbumRouteChanged()
                link.network.openConnection(url, Proxy.NO_PROXY) as HttpsURLConnection
            }, log)
        } catch (e: Exception) {
            // Retry only anonymous /info. Never replay authenticated requests or relax a certificate.
            // A discovered endpoint still presents the advertised certificate ID and needs first-time confirmation.
            // A known paired PC can use the app's VPN default only while its bearer is Wi-Fi.
            // Explicitly advertised/discovered endpoints never get that exception.
            val pinnedVpnRoute = strictWifi && previous != null && id == null &&
                canUseDefault(link, address, allowPinnedVpn = true)
            if (!AlbumConnectPlan.defaultRouteRetry(e, strictWifi, id, previous?.id,
                    link.defaultNetwork == link.network, pinnedVpnRoute)) throw e
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
        }
        val route = if (link.defaultNetwork == link.network) "同一 Wi-Fi 的系统默认路由" else "当前系统路由（保留 VPN）"
        log.add("绑定 Wi-Fi 被系统拒绝；仅向同一地址重试 TCP / HTTPS：" + route)
        return AlbumClient.open(address, id, previous, { url ->
            // Check again before every request, including pair, page and thumbnail.
            if (!canUseDefault(link, address, allowPinnedVpn = strictWifi && previous != null && id == null))
                throw AlbumRouteChanged()
            systemOpen(url)
        }, log).also { log.add("系统默认路由：TCP / HTTPS 成功，后续沿用本次路由") }
    }

    private fun canUseDefault(link: Link, address: AlbumAddress, allowPinnedVpn: Boolean = false): Boolean {
        val cm = connectivity ?: return false
        val active = cm.activeNetwork ?: return false
        if (active != link.defaultNetwork || !link.accepts(address)) return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        if (active != link.network && !vpn) return false
        if (cellular && !wifi) return false
        if (strictWifi && active != link.network &&
            (!allowPinnedVpn || !AlbumConnectPlan.allowsPinnedVpnDefault(vpn, wifi, cellular))) return false
        return validPhysicalLink(link, address)
    }

    private fun validPhysicalLink(link: Link, address: AlbumAddress): Boolean {
        val cm = connectivity ?: return false
        if (!link.accepts(address)) return false
        val physical = cm.getNetworkCapabilities(link.network) ?: return false
        if (!physical.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            !physical.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return false
        return cm.getLinkProperties(link.network)?.linkAddresses?.any {
            it.address == link.ip && it.prefixLength == link.bits
        } == true
    }

    private fun discover(link: Link, previous: AlbumPair?, target: AlbumAddress?, diagnose: Boolean): AlbumClient {
        val broadcast = InetAddress.getByAddress(link.ip.address.also { bytes ->
            for (bit in link.bits until 32) {
                val i = bit / 8
                bytes[i] = (bytes[i].toInt() or (128 shr (bit % 8))).toByte()
            }
        })
        val queue = ArrayBlockingQueue<AlbumHost>(8)
        val mdns = AtomicInteger()
        var responses = 0
        var sent = 0
        fun consider(source: String, candidate: AlbumHost?) {
            when {
                candidate == null -> log.add(source+"：回复无效或非 IPv4", true)
                previous != null && candidate.id != previous.id -> log.add(source+"：不是已配对的电脑", true)
                !AlbumHost.sameLan(link.ip, link.bits, candidate.ip) -> log.add(source+"：忽略非本机子网地址", true)
                else -> {
                    log.add(source+"：收到有效回复", true)
                    queue.offer(candidate)
                }
            }
        }
        val watch = nsd?.let { manager ->
            DiscoveryListener(manager, log) { mdns.incrementAndGet(); consider("mDNS", it) }
        }
        val active = watch != null && runCatching {
            nsd?.discoverServices(AlbumHost.TYPE, NsdManager.PROTOCOL_DNS_SD, watch)
        }.onFailure { log.add("mDNS：启动失败，"+AlbumDiagnostics.reason(it)) }.isSuccess
        if (watch == null) log.add("mDNS：系统服务不可用")
        val attempted = hashSetOf<AlbumHost>()
        var failure: Exception? = null
        var found: AlbumHost? = null
        val deadline = SystemClock.elapsedRealtime() + if (diagnose) 4500 else 16000
        var socket: DatagramSocket? = null
        try {
            try {
                val s = DatagramSocket()
                socket = s
                link.network.bindSocket(s)
                s.soTimeout = 240
                s.broadcast = true
                log.add("UDP：广播 "+broadcast.hostAddress+":"+AlbumHost.DISCOVERY_PORT)
            } catch (e: Exception) {
                socket?.close()
                socket = null
                log.add("UDP：初始化失败，"+AlbumDiagnostics.reason(e))
            }
            val data = AlbumHost.PROBE.toByteArray(Charsets.US_ASCII)
            val reply = ByteArray(512)
            var nextSend = 0L
            while (SystemClock.elapsedRealtime() < deadline) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val s = socket
                if (s != null) {
                    if (SystemClock.elapsedRealtime() >= nextSend) {
                        nextSend = SystemClock.elapsedRealtime() + 1100
                        try {
                            s.send(DatagramPacket(data, data.size, broadcast, AlbumHost.DISCOVERY_PORT))
                            sent++
                        } catch (e: Exception) {
                            log.add("UDP：发送失败，"+AlbumDiagnostics.reason(e), true)
                        }
                    }
                    try {
                        val packet = DatagramPacket(reply, reply.size)
                        s.receive(packet)
                        responses++
                        consider("UDP", AlbumHost.fromUdp(packet.address, String(reply, 0, packet.length, Charsets.UTF_8)))
                    } catch (_: SocketTimeoutException) {
                        // Drain mDNS candidates even if broadcasts are filtered.
                    } catch (e: Exception) {
                        log.add("UDP：接收失败，"+AlbumDiagnostics.reason(e))
                        s.close()
                        socket = null
                    }
                } else if (active) Thread.sleep(150) else break
                val peer = queue.poll() ?: continue
                if (diagnose) {
                    if (found == null) found = peer
                    if (mdns.get() > 0 && responses > 0) break
                    continue
                }
                if (!attempted.add(peer)) continue
                try {
                    return verify(link, AlbumAddress(peer.ip, peer.port), peer.id, previous, false)
                } catch (e: Exception) {
                    if (failure == null || e is AlbumPinError) failure = e
                    if (previous != null) break
                }
            }
        } finally {
            socket?.close()
            if (active) {
                watch.closed.set(true)
                runCatching { nsd?.stopServiceDiscovery(watch) }
            }
            log.add("mDNS：解析 "+mdns.get()+" 次；UDP：发 "+sent+"，收 "+responses)
        }
        if (diagnose) {
            if (target != null) return verify(link, target, null, previous, true)
            found?.let { return verify(link, AlbumAddress(it.ip, it.port), it.id, previous, true) }
            log.add("Ping、TCP、HTTPS：没有已知目标。请扫码或粘贴电脑地址后再诊断。")
        }
        throw failure ?: AlbumNotFound()
    }

    private class DiscoveryListener(
        private val manager: NsdManager,
        private val log: AlbumDiagnostics,
        private val emit: (AlbumHost?) -> Unit
    ) : NsdManager.DiscoveryListener {
        val closed = AtomicBoolean(false)
        override fun onDiscoveryStarted(type: String) { if (!closed.get()) log.add("mDNS：已启动") }
        override fun onDiscoveryStopped(type: String) {}
        override fun onStopDiscoveryFailed(type: String, code: Int) { log.add("mDNS：停止失败 "+code) }
        override fun onStartDiscoveryFailed(type: String, code: Int) { log.add("mDNS：启动失败 "+code) }
        override fun onServiceLost(service: NsdServiceInfo) {}
        override fun onServiceFound(service: NsdServiceInfo) {
            if (closed.get()) return
            log.add("mDNS：发现服务，解析中", true)
            runCatching {
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, code: Int) {
                        if (!closed.get()) log.add("mDNS：解析失败 "+code, true)
                    }
                    override fun onServiceResolved(service: NsdServiceInfo) {
                        if (closed.get()) return
                        emit(runCatching {
                            val txt = service.attributes
                            require(txt["v"]?.toString(Charsets.US_ASCII) == "1")
                            AlbumHost(checkNotNull(txt["id"]).toString(Charsets.US_ASCII),
                                service.host as Inet4Address, service.port)
                        }.getOrNull())
                    }
                })
            }.onFailure { log.add("mDNS：解析无法开始，"+AlbumDiagnostics.reason(it), true) }
        }
    }
}
