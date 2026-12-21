package com.z2846852.mysoul

import java.util.Locale

internal enum class IngestPerfStage(val label: String) {
    SCAN("手机盘点"), HASH("手机指纹计算"), DB("手机数据库"),
    PREFLIGHT("批量指纹比对"), OFFER("单项登记/比对"), CHUNK("分块上传请求"),
    COMPLETE("完成校验请求"), CONTROL("连接/控制请求"),
    MICRO("小照片微批请求"), BENCHMARK("局域网上传测速请求"),
    CLIENT_ROUTE("手机固定路由检查/创建请求"), CLIENT_CONNECT("Android HTTPS connect()"),
    CLIENT_SEND("手机写入请求体"), CLIENT_ACK("等 HTTP 状态/回执头"),
    CLIENT_FIRST_READ("回执体首批读取（头后）"), CLIENT_READ_REST("回执体剩余读取/关闭"),
    CLIENT_PARSE("回执 UTF-8/JSON 解析"), CHUNK_HASH("手机分块 SHA-256"),
    WINDOW("Window 处理总耗时"), BODY("Window 接收请求体"), LOCK("Window 等锁"),
    VERIFY("Window 文件读取/哈希"), WRITE("Window 数据写入/flush"),
    FSYNC("Window fsync"), SQLITE("Window SQLite 调用/提交"),
    SQL_COMMIT("Window SQLite 实际提交（属于 SQLite）"), CHUNK_VERIFY("Window 请求内容校验"),
    EXTRA("客户端与往返剩余耗时（估计）")
}

internal enum class IngestPerfCounter {
    HASHED, HASH_BYTES, ACK_BYTES, DONE, DUPLICATE, COMPARED, DEFERRED, REQUESTS, ERRORS, SERVER_SAMPLES, FSYNCS,
    KEEP_RESPONSES, TLS_HTTP_SAMPLES, NEW_TLS_SOCKETS, NO_NEW_TLS
}

internal enum class IngestWireBucket(val label: String) {
    CHUNK_TINY("块 ≤64 KiB"), CHUNK_1("块 >64 KiB–1 MiB"), CHUNK_2("块 >1–2 MiB"),
    CHUNK_4("块 >2–4 MiB"), MICRO("小照片微批"), BENCHMARK("测速"), CONTROL("指纹/控制/完成");
    companion object {
        fun key(stage: IngestPerfStage, bytes: Int) = when (stage) {
            IngestPerfStage.CHUNK -> when {
                bytes <= 64 * 1024 -> CHUNK_TINY
                bytes <= 1024 * 1024 -> CHUNK_1
                bytes <= 2 * 1024 * 1024 -> CHUNK_2
                else -> CHUNK_4
            }
            IngestPerfStage.MICRO -> MICRO
            IngestPerfStage.BENCHMARK -> BENCHMARK
            else -> CONTROL
        }
    }
}

internal data class IngestWireStat(val count: Long, val bytes: Long, val ns: Long, val maxNs: Long,
                                   val bodySamples: Long, val bodyUs: Long)
internal data class IngestExperimentState(val requested: Boolean, val keep: Boolean, val chunk: Int,
                                          val micro: Boolean, val unavailable: Boolean)


internal data class IngestPerfStat(val count: Long, val ns: Long, val maxNs: Long)

internal data class AlbumIngestPerfSnapshot(
    val seconds: Double, val stages: List<IngestPerfStat>, val counters: List<Long>,
    val active: List<Pair<IngestPerfStage, Long>>, val indexState: String?, val indexRows: Long?,
    val wire: List<IngestWireStat> = emptyList(), val experiment: IngestExperimentState? = null
) {
    private fun counter(c: IngestPerfCounter) = counters[c.ordinal]
    private fun num(n: Double) = String.format(Locale.ROOT, "%.2f", n)
    fun text(): String = buildString {
        val secs = seconds.coerceAtLeast(1.0)
        append("最近 ").append(num(seconds)).append(" 秒 · 本次运行内存统计\n")
        append("确认传输 ").append(num(counter(IngestPerfCounter.ACK_BYTES) / 1048576.0 / secs)).append(" MiB/s")
        append(" · 处理 ").append(num(counter(IngestPerfCounter.DONE) / secs)).append(" 项/s\n")
        append("指纹新算 ").append(counter(IngestPerfCounter.HASHED)).append(" 项 / ")
            .append(num(counter(IngestPerfCounter.HASH_BYTES) / 1048576.0)).append(" MiB\n")
        append("批量比对已回应 ").append(counter(IngestPerfCounter.COMPARED)).append(" 项 · 延后 ")
            .append(counter(IngestPerfCounter.DEFERRED)).append(" 项 · 去重确认 ")
            .append(counter(IngestPerfCounter.DUPLICATE)).append(" 项\n")
        append("HTTPS 请求 ").append(counter(IngestPerfCounter.REQUESTS)).append(" 次 · 失败 ")
            .append(counter(IngestPerfCounter.ERRORS)).append(" 次\n")
        append("电脑指纹索引：").append(when (indexState) {
            "snapshot" -> indexRows?.let { "$it 条原始图片指纹缓存记录（不等于全部有效文件）" } ?: "快照已识别，条数未知"
            "inventory" -> "接收端本机盘点索引"
            "unavailable" -> "配置的图片快照不可用"
            else -> "未取得索引诊断（旧版 Window 或尚未连接）"
        })
        experiment?.takeIf { it.requested }?.let {
            append("\n实验模式：")
            if (it.unavailable) append("电脑未支持，使用普通备份")
            else append("分块 ").append(num(it.chunk / 1048576.0)).append(" MiB · 复用 ")
                .append(if (it.keep) "允许协商" else "未启用").append(" · 微批 ")
                .append(if (it.micro) "可用" else "未启用或不支持")
        }
        if (counter(IngestPerfCounter.TLS_HTTP_SAMPLES) > 0) {
            append("\n新 TLS 套接字构造尝试 ").append(counter(IngestPerfCounter.NEW_TLS_SOCKETS))
                .append(" · 未构造新套接字的成功请求 ").append(counter(IngestPerfCounter.NO_NEW_TLS))
                .append(" · 允许保留连接的回执 ").append(counter(IngestPerfCounter.KEEP_RESPONSES))
        }
        if (active.isNotEmpty()) {
            append("\n\n正在执行\n")
            for ((stage, ns) in active) append(stage.label).append(" ").append(num(ns / 1e9)).append(" s\n")
        }
        append("\n\n阶段耗时（最近窗口内完成的操作；并行可重叠）")
        for (stage in IngestPerfStage.values().take(IngestPerfStage.WINDOW.ordinal)) {
            val v = stages[stage.ordinal]
            if (v.count > 0) append("\n").append(stage.label).append(" · ").append(num(v.ns / 1e9))
                .append(" s / ").append(v.count).append(" 次，最长 ").append(num(v.maxNs / 1e6)).append(" ms")
        }
        if (counter(IngestPerfCounter.SERVER_SAMPLES) == 0L) {
            append("\n\nWindow 细分耗时：最近未收到数据（接收端未更新、无成功请求或离线）")
        } else {
            append("\n\nWindow 细分 · ").append(counter(IngestPerfCounter.SERVER_SAMPLES)).append(" 次成功请求")
            for (stage in IngestPerfStage.values().drop(IngestPerfStage.WINDOW.ordinal)) {
                val v = stages[stage.ordinal]
                append("\n").append(stage.label).append(" · ").append(num(v.ns / 1e9)).append(" s")
            }
            append("\nfsync ").append(counter(IngestPerfCounter.FSYNCS)).append(" 次")
            append("\n接收请求体包含网络等待；SQLite 只统计语句调用/事务，非完整查询遍历。")
        }
        if (wire.any { it.count > 0 }) {
            append("\n\n成功请求按类型/请求体分组（手机计时）")
            for ((i, v) in wire.withIndex()) if (v.count > 0) {
                append("\n").append(IngestWireBucket.values()[i].label).append(" · ")
                    .append(v.count).append(" 次 / ").append(num(v.bytes / 1048576.0)).append(" MiB")
                    .append(" · 平均 ").append(num(v.ns / v.count / 1e6)).append(" ms")
                    .append("，最长 ").append(num(v.maxNs / 1e6)).append(" ms")
                if (v.bodySamples > 0) append("；电脑收请求体平均 ")
                    .append(num(v.bodyUs / v.bodySamples / 1e3)).append(" ms（").append(v.bodySamples).append(" 次）")
            }
        }
        append("\n\nconnect() 是系统可观察阶段，并非单独 TCP 或 TLS；手机写体与电脑收体可重叠。")
        if (stages[IngestPerfStage.CLIENT_FIRST_READ.ordinal].count > 0)
            append("\n回执体首读从 HTTP 头返回后开始（可能已被系统缓冲），不等于链路首字节；剩余读取包含 EOF/关闭。")
        append("\n不含文件名、路径、证书、凭据；不写磁盘。")
    }
}

/** Bounded 30-second ring, safe across a fingerprint worker and the sender. */
internal class AlbumIngestPerf(private val clock: () -> Long = System::nanoTime) {
    internal class Ticket(val stage: IngestPerfStage, val start: Long)
    private class Bucket(val second: Long) {
        val count = LongArray(IngestPerfStage.values().size)
        val ns = LongArray(count.size)
        val max = LongArray(count.size)
        val counters = LongArray(IngestPerfCounter.values().size)
        val wire = Array(IngestWireBucket.values().size) { LongArray(6) }
        fun stage(s: IngestPerfStage, duration: Long) {
            val i = s.ordinal
            count[i]++; ns[i] += duration; max[i] = maxOf(max[i], duration)
        }
    }
    private val started = clock()
    private val buckets = arrayOfNulls<Bucket>(30)
    private val active = mutableSetOf<Ticket>()
    private var previousOffset: Long? = null
    private var indexState: String? = null
    private var indexRows: Long? = null
    private var experiment: IngestExperimentState? = null

    private fun bucket(now: Long): Bucket {
        val second = (now - started).coerceAtLeast(0) / 1_000_000_000L
        val pos = (second % buckets.size).toInt()
        return buckets[pos]?.takeIf { it.second == second } ?: Bucket(second).also { buckets[pos] = it }
    }

    @Synchronized fun begin(stage: IngestPerfStage) = Ticket(stage, clock()).also { active.add(it) }

    @Synchronized fun end(ticket: Ticket): Long {
        if (!active.remove(ticket)) return 0
        val now = clock()
        val elapsed = (now - ticket.start).coerceAtLeast(0)
        bucket(now).stage(ticket.stage, elapsed)
        return elapsed
    }

    fun <T> measure(stage: IngestPerfStage, action: () -> T): T {
        val ticket = begin(stage)
        return try { action() } finally { end(ticket) }
    }

    @Synchronized fun add(counter: IngestPerfCounter, amount: Long = 1L) {
        if (amount >= 0) bucket(clock()).counters[counter.ordinal] += amount
    }

    @Synchronized fun beginItem() { previousOffset = null }
    @Synchronized fun ack(offset: Long) {
        val prior = previousOffset
        previousOffset = offset
        if (prior != null && offset > prior) add(IngestPerfCounter.ACK_BYTES, offset - prior)
    }

    @Synchronized fun index(state: String?, rows: Long?) {
        indexState = state?.takeIf { it in setOf("snapshot", "inventory", "unavailable") }
        indexRows = rows?.takeIf { it >= 0 }
    }

    @Synchronized fun experiment(requested: Boolean, keep: Boolean, chunk: Int, micro: Boolean, unavailable: Boolean) {
        experiment = IngestExperimentState(requested, keep, chunk, micro, unavailable)
    }

    @Synchronized fun requestEnd(ticket: Ticket, ok: Boolean, serverUs: Map<IngestPerfStage, Long>?, fsyncs: Long,
                                 payload: Int = 0, retained: Boolean = false, tlsSockets: Long? = null) {
        val elapsed = end(ticket)
        val now = clock()
        val b = bucket(now)
        b.counters[IngestPerfCounter.REQUESTS.ordinal]++
        if (!ok) b.counters[IngestPerfCounter.ERRORS.ordinal]++
        if (tlsSockets != null) {
            b.counters[IngestPerfCounter.TLS_HTTP_SAMPLES.ordinal]++
            b.counters[IngestPerfCounter.NEW_TLS_SOCKETS.ordinal] += tlsSockets.coerceIn(0, 1000)
            if (ok && tlsSockets == 0L) b.counters[IngestPerfCounter.NO_NEW_TLS.ordinal]++
        }
        if (retained && ok) b.counters[IngestPerfCounter.KEEP_RESPONSES.ordinal]++
        if (!ok) return
        val row = b.wire[IngestWireBucket.key(ticket.stage, payload).ordinal]
        row[0]++; row[1] += payload.coerceAtLeast(0); row[2] += elapsed; row[3] = maxOf(row[3], elapsed)
        serverUs?.get(IngestPerfStage.BODY)?.takeIf { it in 0..1_800_000_000L }?.let { row[4]++; row[5] += it }
        if (serverUs == null || IngestPerfStage.WINDOW !in serverUs) return
        b.counters[IngestPerfCounter.SERVER_SAMPLES.ordinal]++
        b.counters[IngestPerfCounter.FSYNCS.ordinal] += fsyncs.coerceIn(0, 1_000_000)
        for ((stage, us) in serverUs) if (us in 0..1_800_000_000L) b.stage(stage, us * 1000)
        val server = serverUs[IngestPerfStage.WINDOW] ?: 0
        b.stage(IngestPerfStage.EXTRA, (elapsed - server * 1000).coerceAtLeast(0))
    }

    @Synchronized fun snapshot(): AlbumIngestPerfSnapshot {
        val now = clock()
        val elapsed = (now - started).coerceAtLeast(0)
        val second = elapsed / 1_000_000_000L
        val recent = buckets.filterNotNull().filter { it.second in (second - 29)..second }
        val stages = IngestPerfStage.values().map { s ->
            val i = s.ordinal
            IngestPerfStat(recent.sumOf { it.count[i] }, recent.sumOf { it.ns[i] }, recent.maxOfOrNull { it.max[i] } ?: 0)
        }
        return AlbumIngestPerfSnapshot(minOf(elapsed / 1e9, 30.0), stages,
            IngestPerfCounter.values().map { c -> recent.sumOf { it.counters[c.ordinal] } },
            active.map { it.stage to (now - it.start).coerceAtLeast(0) }, indexState, indexRows,
            IngestWireBucket.values().map { k ->
                val row = recent.map { it.wire[k.ordinal] }
                IngestWireStat(row.sumOf { it[0] }, row.sumOf { it[1] }, row.sumOf { it[2] },
                    row.maxOfOrNull { it[3] } ?: 0, row.sumOf { it[4] }, row.sumOf { it[5] })
            }, experiment)
    }
}
