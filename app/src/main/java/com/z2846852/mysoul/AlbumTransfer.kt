package com.z2846852.mysoul

import java.io.*
import java.net.URLEncoder
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal const val transferCap = 536870912L
internal data class OfferedFile(val id: String, val name: String, val size: Long, val sha256: String) {
    init {
        require(id.matches(Regex("[a-f0-9]{32}")) && size in 0..transferCap)
        require(sha256.matches(Regex("[a-f0-9]{64}")))
        validateTransferName(name)
    }
}
internal fun validateTransferName(name: String): String {
    require(name.isNotBlank() && name.length <= 255 && name !in listOf(".", "..") &&
        name.none { it.isISOControl() || it in "/\\:" }) { "文件名不可用" }
    return name
}
internal data class TransferInbox(val limit: Long, val upload: Boolean, val files: List<OfferedFile>)

internal class AlbumTransfer(private val connect: (String) -> HttpsURLConnection) {
    private var connection: HttpsURLConnection? = null
    @Volatile private var cancelled = false
    @Synchronized fun cancel() { cancelled = true; connection?.disconnect() }
    fun check() { if (cancelled || Thread.currentThread().isInterrupted) throw InterruptedIOException() }

    private fun <T> call(path: String, op: (HttpsURLConnection) -> T): T {
        val c = connect("/v1/transfer$path")
        try {
            synchronized(this) { check(); connection = c }
            return op(c)
        } finally {
            c.disconnect()
            synchronized(this) { if (connection === c) connection = null }
        }
    }
    private fun status(c: HttpsURLConnection, expected: Int) {
        val code = c.responseCode
        if (code != expected) throw AlbumHttpError(code)
    }
    private fun json(c: HttpsURLConnection): JSONObject = c.inputStream.use {
        val buffer = ByteArray(131073)
        var used = 0
        while (used < buffer.size) {
            val n = it.read(buffer, used, buffer.size - used)
            if (n < 0) break
            used += n
        }
        require(used < buffer.size)
        JSONObject(String(buffer, 0, used, Charsets.UTF_8))
    }

    fun inbox() = call("") { c ->
        status(c, 200)
        val data = json(c)
        require(data.getInt("version") == 1)
        val limit = data.getLong("maxBytes").coerceAtMost(transferCap)
        require(limit > 0)
        val items = data.getJSONArray("incoming")
        TransferInbox(limit, data.optBoolean("uploadAvailable", true), List(items.length()) { i ->
            val item = items.getJSONObject(i)
            OfferedFile(item.getString("id"), item.getString("name"), item.getLong("size"), item.getString("sha256"))
        })
    }
    fun upload(file: File, name: String, size: Long, progress: (Long) -> Unit): String = call("/upload") { c ->
        c.requestMethod = "POST"
        c.doOutput = true
        c.setFixedLengthStreamingMode(size)
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("X-File-Name", URLEncoder.encode(validateTransferName(name), "UTF-8")
            .replace("+", "%20").replace("*", "%2A"))
        val hash = file.inputStream().use { input ->
            c.outputStream.use { output -> copy(input, output, size, progress) }
        }
        status(c, 201)
        val obj = json(c)
        require(obj.getLong("size") == size && obj.getString("sha256") == hash) { "电脑返回的文件校验不一致" }
        validateTransferName(obj.getString("name"))
    }
    fun download(item: OfferedFile, file: File, progress: (Long) -> Unit) = call("/files/${item.id}") { c ->
        status(c, 200)
        require(c.contentLengthLong == item.size && c.getHeaderField("X-Content-SHA256") == item.sha256)
        val hash = c.inputStream.use { input ->
            FileOutputStream(file).use { output -> copy(input, output, item.size, progress).also { output.fd.sync() } }
        }
        require(hash == item.sha256) { "下载校验不一致，文件未保存" }
    }
    fun respond(item: OfferedFile, accept: Boolean) = call("/files/${item.id}/" + if (accept) "ack" else "reject") { c ->
        c.requestMethod = "POST"
        c.doOutput = true
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        status(c, 200)
    }
    fun copy(input: InputStream, output: OutputStream, cap: Long, progress: (Long) -> Unit = {},
             exact: Boolean = true): String {
        require(cap in 0..transferCap)
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var count = 0L
        while (true) {
            check()
            val n = input.read(buffer)
            if (n < 0) break
            count += n
            require(count <= cap) { "文件超过允许大小" }
            output.write(buffer, 0, n)
            md.update(buffer, 0, n)
            progress(count)
        }
        check()
        require(!exact || count == cap) { "文件传输未完成" }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
