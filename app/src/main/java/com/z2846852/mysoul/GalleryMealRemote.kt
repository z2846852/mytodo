package com.z2846852.mysoul

import android.content.Context
import android.util.Base64
import com.z2846852.mykit.GitHubClient
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.Locale

/** Only the explicitly verified private destination; no Diary fallback or public mirror. */
internal class GalleryMealRemote(context: Context, private val token: String) {
    private val client = GitHubClient(context, REPO)
    private fun privateBranch(): String {
        require(token.isNotBlank()) { "请先在 My Think 设置 GitHub PAT，需 MyHealthData 内容读写权限" }
        val info = client.repositoryInfo(token)
        require(info.getString("full_name").lowercase(Locale.ROOT) == REPO.lowercase(Locale.ROOT) &&
            info.getBoolean("private") && info.optString("visibility") == "private") { "未验证私有 MyHealthData，未上传" }
        return info.getString("default_branch").also { require(it.matches(Regex("[a-zA-Z0-9._/-]+"))) }
    }
    private val branch by lazy { privateBranch() }
    private fun get(path: String, limit: Int): Pair<String,ByteArray>? {
        val ref = URLEncoder.encode(branch, "UTF-8")
        val row = try { client.getJson("/contents/$path?ref=$ref", token, limit * 2 + 8192) }
        catch (e: GitHubClient.HttpError) { if (e.status == 404) return null else throw e }
        require(row.getString("path") == path && row.getString("type") == "file" &&
            row.getString("encoding") == "base64" && !row.has("target") && !row.has("submodule_git_url"))
        val sha = row.getString("sha").also { require(it.matches(Regex("[a-f0-9]{40}"))) }
        val bytes = Base64.decode(row.getString("content"), Base64.DEFAULT).also { require(it.size <= limit) }
        return sha to bytes
    }
    private fun put(path: String, bytes: ByteArray, expected: String?): Int {
        require(privateBranch() == branch) { "私有仓库默认分支已变化，请重试" }
        val data = JSONObject().put("message","data: store meal record").put("branch",branch)
            .put("content",Base64.encodeToString(bytes,Base64.NO_WRAP))
            .apply { if (expected != null) put("sha",expected) }.toString().toByteArray(Charsets.UTF_8)
        val c = (URL(client.repositoryUrl + "/contents/" + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"; instanceFollowRedirects = false; connectTimeout = 15000; readTimeout = 25000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("User-Agent", "MyThink")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setFixedLengthStreamingMode(data.size)
        }
        return try { c.outputStream.use { it.write(data) }; c.responseCode } finally { c.disconnect() }
    }
    fun month(month: YearMonth): JSONObject = get(GalleryMealIndex.monthPath(month), MAX_INDEX)
        ?.second?.let { JSONObject(it.toString(Charsets.UTF_8)) } ?: GalleryMealIndex.newMonth()

    fun upload(day: LocalDate, meal: String, note: String, bytes: ByteArray, captured: OffsetDateTime? = null): JSONObject {
        require(bytes.size in 1..GalleryMealIndex.MAX_IMAGE)
        val id = GalleryMealIndex.digest(bytes)
        val path = GalleryMealIndex.imagePath(day,id)
        val indexPath = GalleryMealIndex.monthPath(YearMonth.from(day))
        // Validate the month and daily capacity before adding a blob.
        GalleryMealIndex.append(month(YearMonth.from(day)),day,id,meal,note,captured)
        val existing = get(path,GalleryMealIndex.MAX_IMAGE)
        if (existing == null) {
            val status = put(path,bytes,null)
            if (status !in listOf(200,201,409,422)) throw GitHubClient.HttpError(status,null)
            if (status == 409 || status == 422) require(get(path,GalleryMealIndex.MAX_IMAGE)?.second?.contentEquals(bytes) == true) {
                "餐照上传冲突，请重试"
            }
        } else require(existing.second.contentEquals(bytes)) { "餐照校验失败" }
        repeat(3) {
            val prior = get(indexPath,MAX_INDEX)
            val index = prior?.second?.let { JSONObject(it.toString(Charsets.UTF_8)) } ?: GalleryMealIndex.newMonth()
            if (!GalleryMealIndex.append(index,day,id,meal,note,captured)) return index
            val payload = index.toString().toByteArray(Charsets.UTF_8)
            require(payload.size <= MAX_INDEX)
            val code = put(indexPath,payload,prior?.first)
            if (code in listOf(200,201)) return index
            if (code != 409 && code != 422) throw GitHubClient.HttpError(code,null)
        }
        error("餐照索引正在修改，请重试")
    }

    companion object {
        const val REPO = "z2846852/MyHealthData"
        const val MAX_INDEX = 512_000
    }
}
