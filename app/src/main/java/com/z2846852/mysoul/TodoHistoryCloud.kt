package com.z2846852.mysoul

import android.content.Context
import com.z2846852.mykit.GitHubClient
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

internal object TodoHistoryLedger {
    private val branchPattern = Regex("[a-zA-Z0-9_./-]{1,200}")
    fun privateBranch(info: JSONObject): String {
        require(info.opt("id")?.toString() == "1480750895" &&
            info.optString("full_name").equals(DIARY_REPO, ignoreCase = true) &&
            info.opt("private") == true && info.optString("visibility") == "private" &&
            info.opt("archived") == false && info.optJSONObject("permissions")?.opt("push") == true)
        val b = info.optString("default_branch")
        require(branchPattern.matches(b) && !b.startsWith("/") && !b.endsWith("/") &&
            b.split('/').none { it.isEmpty() || it == "." || it == ".." } && !b.contains(".."))
        return b
    }

    fun decoded(path: String, row: JSONObject): ByteArray {
        require(row.optString("path") == path && row.optString("type") == "file" &&
            row.optString("encoding") == "base64" && !row.has("target") && !row.has("submodule_git_url") &&
            row.optString("sha").matches(Regex("[a-f0-9]{40}")))
        val body = Base64.getDecoder().decode(row.getString("content").replace("\n", "").replace("\r", ""))
        require(body.size in 1..16_000 && row.optInt("size", -1) == body.size)
        return body
    }

    /** Never updates an existing path; even a successful HTTP write needs full readback. */
    fun append(item: TodoResult, read: (String) -> ByteArray?, create: (String, ByteArray) -> Int) {
        require(ArchivePath.validId(item.id) && ArchivePath.validId(item.task.id))
        val desired = item.wire().toByteArray(Charsets.UTF_8)
        require(desired.size <= 16_000)
        val before = read(item.path)
        if (before != null) {
            require(before.contentEquals(desired))
            return
        }
        val status = create(item.path, desired)
        if (status != 201 && status != 409 && status != 422) throw IOException("My Todo archive write rejected")
        require(read(item.path)?.contentEquals(desired) == true)
    }
}

internal class TodoHistoryCloud(context: Context, private val token: String) {
    private val client = GitHubClient(context, DIARY_REPO)
    private val branch by lazy { checkedBranch() }
    private fun checkedBranch(): String {
        require(token.isNotBlank() && token.none(Char::isWhitespace))
        return TodoHistoryLedger.privateBranch(client.repositoryInfo(token))
    }

    fun append(result: TodoResult) {
        require(ArchivePath.validId(result.id) && ArchivePath.validId(result.task.id))
        appendRecord(result.path, result.wire().toByteArray(Charsets.UTF_8), "data: append an action history record")
    }

    fun appendFeedback(event: TxtFeedback) = appendRecord(event.path, event.wire().toByteArray(Charsets.UTF_8), "data: append TXT reading feedback")

    private fun appendRecord(path: String, desired: ByteArray, message: String) {
        require(desired.size in 1..16_000)
        val fixed = branch
        require(checkedBranch() == fixed)
        val ref = URLEncoder.encode(fixed, "UTF-8")
        val read: (String) -> ByteArray? = { path ->
            val file = try {
                client.getJson("/contents/" + path + "?ref=" + ref, token, 32_000)
            } catch (error: GitHubClient.HttpError) {
                if (error.status == 404) null else throw error
            }
            file?.let { TodoHistoryLedger.decoded(path, it) }
        }
        val create: (String, ByteArray) -> Int = { path, bytes ->
            require(checkedBranch() == fixed)
            val content = JSONObject().put("message", message)
                .put("branch", fixed).put("content", Base64.getEncoder().encodeToString(bytes))
                .toString().toByteArray(Charsets.UTF_8)
            val conn = (URL(client.repositoryUrl + "/contents/" + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 22_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer " + token)
                setRequestProperty("User-Agent", "My Todo")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setFixedLengthStreamingMode(content.size)
            }
            try {
                conn.outputStream.use { it.write(content) }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
        val before = read(path)
        if (before != null) { require(before.contentEquals(desired)); return }
        val status = create(path, desired)
        if (status !in listOf(201, 409, 422)) throw IOException("Private record write rejected")
        require(read(path)?.contentEquals(desired) == true)
    }
}
