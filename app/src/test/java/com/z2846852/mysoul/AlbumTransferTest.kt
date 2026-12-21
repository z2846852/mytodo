package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.security.MessageDigest
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.cert.Certificate

class AlbumTransferTest {
    private val data = "合成文件".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private val offered = OfferedFile("1".repeat(32), "测试 + #.zip", data.size.toLong(), sha)
    private class Con(val path: String, var body: ByteArray, val code: Int, val hash: String?) :
        HttpsURLConnection(URL("https://192.168.0.1/v1/transfer$path")) {
        val uploaded = ByteArrayOutputStream()
        var closed = false
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate>? = null
        override fun getResponseCode() = code
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun getOutputStream() = uploaded
        override fun getContentLengthLong() = body.size.toLong()
        override fun getHeaderField(name: String?) = hash.takeIf { name == "X-Content-SHA256" }
    }

    @Test fun uploadDownloadAndAckKeepBytesAndPaths() {
        val upload = Con("/upload", """{"size":${data.size},"sha256":"$sha","name":"文件 (1).zip"}""".toByteArray(), 201, null)
        val download = Con("/files/${offered.id}", data, 200, sha)
        val ack = Con("/files/${offered.id}/ack", byteArrayOf(), 200, null)
        val connections = listOf(upload, download, ack).iterator()
        val c = AlbumTransfer { path -> connections.next().also { assertEquals("/v1/transfer" + it.path, path) } }
        val temp = File.createTempFile("transfer-test", ".tmp")
        try {
            temp.writeBytes(data)
            assertEquals("文件 (1).zip", c.upload(temp, offered.name, offered.size) {})
            assertArrayEquals(data, upload.uploaded.toByteArray())
            assertEquals("%E6%B5%8B%E8%AF%95%20%2B%20%23.zip", upload.getRequestProperty("X-File-Name"))
            c.download(offered, temp) {}
            assertArrayEquals(data, temp.readBytes())
            c.respond(offered, true)
            assertTrue(upload.closed && download.closed && ack.closed)
        } finally { temp.delete() }
    }

    @Test fun cannotAcceptCorruptTruncatedOrOverLimit() {
        val task = AlbumTransfer { error("unexpected network") }
        assertTrue(runCatching { task.copy(data.inputStream(), ByteArrayOutputStream(), 1) }.isFailure)
        assertTrue(runCatching { task.copy(data.inputStream(), ByteArrayOutputStream(), 100) }.isFailure)
        val broken = Con("/bad", data.reversedArray(), 200, sha)
        val temp = File.createTempFile("transfer-test", ".tmp")
        try { assertTrue(runCatching { AlbumTransfer { broken }.download(offered, temp) {} }.isFailure) }
        finally { temp.delete() }
        assertTrue(broken.closed)
    }
    @Test fun cancellationIsCheckedBeforeCopy() {
        val task = AlbumTransfer { error("unexpected network") }
        task.cancel()
        assertTrue(runCatching { task.copy(data.inputStream(), ByteArrayOutputStream(), offered.size) }
            .exceptionOrNull() is InterruptedIOException)
    }
}
