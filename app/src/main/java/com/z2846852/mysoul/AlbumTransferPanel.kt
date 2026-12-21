package com.z2846852.mysoul

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract as Doc
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.*
import android.view.View
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal class AlbumTransferPanel(
    private val activity: Activity, client: AlbumClient, pair: AlbumPair, back: () -> Unit,
) {
    private companion object { const val PICK = 4330; const val TREE = 4331; const val SAVE = 4332 }
    private val resolver = activity.contentResolver
    private val prefs = activity.getSharedPreferences("album_transfer_v1", Activity.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val ackPrefix = "saved_" + pair.id + "_"
    private val connect: (String) -> javax.net.ssl.HttpsURLConnection = { client.transferConnection(it, pair) }
    private var pending: AlbumTransfer? = null
    private var closed = false
    private var data: TransferInbox? = null
    private var saveItem: OfferedFile? = null
    private var pickerOpen = false
    private var progressAt = 0L
    private val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val status = TextView(activity).apply {
        setTextColor(SoulColors.text); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private fun button(label: String, block: () -> Unit) = Button(activity).apply {
        text = label; setAllCaps(false); setOnClickListener { block() }
    }
    private val send = button("选文件发给电脑") {
        launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }, PICK)
    }
    private val sendReviews = button("发送手机复核标签") { prepareReviews() }
    private val choose = button("更改手机接收目录") {
        launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), TREE)
    }
    private val useDefault = button("恢复默认 Download") { setTree(null); render() }
    private val cancel = button("取消本次传输") { pending?.cancel(); status.text = "正在取消…" }
    private val refreshButton = button("刷新待收文件") { refresh() }
    private val target = TextView(activity).apply { setTextColor(SoulColors.text) }
    val view = ScrollView(activity).apply {
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SoulColors.bg)
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(button("‹ 返回电脑相册", back))
            addView(target); addView(choose); addView(useDefault); addView(send); addView(sendReviews)
            addView(refreshButton); addView(cancel); addView(status); addView(rows)
        })
    }

    private fun launch(intent: Intent, code: Int) {
        if (pending != null || pickerOpen) return
        runCatching { activity.startActivityForResult(intent, code); pickerOpen = true }
            .onFailure { status.text = "无法打开系统文件选择器。" }
    }
    private fun tree(): Uri? = prefs.getString("tree", null)?.let(Uri::parse)
    private fun setTree(uri: Uri?) {
        val previous = tree()
        prefs.edit().putString("tree", uri?.toString()).apply()
        if (previous != null && previous != uri) {
            val grant = resolver.persistedUriPermissions.firstOrNull { it.uri == previous }
            if (grant != null) runCatching {
                if (grant.isReadPermission && grant.isWritePermission) {
                    resolver.releasePersistableUriPermission(previous,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } else if (grant.isWritePermission) {
                    resolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } else if (grant.isReadPermission) {
                    resolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }
    fun result(code: Int, result: Int, intent: Intent?): Boolean {
        if (code !in listOf(PICK, TREE, SAVE)) return false
        pickerOpen = false
        if (code == SAVE) {
            val item = saveItem.also { saveItem = null }
            val uri = intent?.data
            if (result == Activity.RESULT_OK && item != null && uri != null) receive(item, uri)
            return true
        }
        if (result != Activity.RESULT_OK || intent == null) return true
        if (code == TREE) {
            val uri = intent.data ?: return true
            runCatching {
                val flags = intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                require(flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
                if (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                    resolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } else resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                setTree(uri)
            }.onFailure { status.text = "没有取得长期写入权限，原设置未改。" }
            render()
        } else {
            val clip = intent.clipData
            val items = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri }
                else listOfNotNull(intent.data)
            if (items.isNotEmpty()) upload(items.distinct())
        }
        return true
    }

    fun close() {
        closed = true
        pending?.cancel()
        executor.shutdownNow()
    }
    private fun render() {
        val dir = tree()
        val shown = dir?.let { runCatching { Doc.getTreeDocumentId(it).substringAfterLast('/').substringAfterLast(':') }.getOrNull() }
        target.text = "手机接收位置：" + (shown ?: "Download")
        useDefault.visibility = if (dir == null) View.GONE else View.VISIBLE
        val ready = pending == null
        choose.isEnabled = ready; useDefault.isEnabled = ready; refreshButton.isEnabled = ready
        cancel.visibility = if (ready) View.GONE else View.VISIBLE
        send.isEnabled = ready && data?.upload == true
        sendReviews.isEnabled = send.isEnabled
        rows.removeAllViews()
        val files = data?.files.orEmpty()
        rows.addView(TextView(activity).apply {
            setTextColor(SoulColors.text)
            text = when { data == null -> ""; files.isEmpty() -> "没有电脑发来的文件"; else -> "电脑发来的文件" }
        })
        for (file in files) {
            val saved = prefs.getString(ackPrefix + file.id, null)
            if (saved != null) {
                rows.addView(button("已保存 $saved · 补发确认") {
                    work("正在补发确认…", { it.respond(file, true) }) {
                        clearAck(file)
                        status.text = "电脑已确认"
                    }
                }.apply { isEnabled = ready })
                continue
            }
            rows.addView(button("保存 ${file.name}（${file.size} B）") { selectSave(file) }.apply { isEnabled = ready })
            rows.addView(button("拒收 ${file.name}") {
                android.app.AlertDialog.Builder(activity).setMessage("拒收 ${file.name}？")
                    .setNegativeButton("取消", null).setPositiveButton("拒收") { _, _ ->
                        work("正在拒收…", { it.respond(file, false); it.inbox() }) { inbox ->
                            data = inbox; status.text = "已拒收"
                        }
                    }.show()
            }.apply { isEnabled = ready })
        }
    }
    fun refresh() = work("正在检查电脑的文件互传…", { it.inbox() }) {
        data = it
        status.text = if (it.upload) "局域网直传，不经过云端。" else "电脑接收目录不可用，仍可收电脑发来的文件。"
    }
    private fun <T> work(message: String, run: (AlbumTransfer) -> T, success: (T) -> Unit) {
        if (pending != null || closed) return
        val task = AlbumTransfer(connect)
        pending = task
        status.text = message
        render()
        executor.submit {
            val result = runCatching { run(task) }
            activity.runOnUiThread {
                if (closed) return@runOnUiThread
                pending = null
                result.onSuccess(success).onFailure { failure ->
                    status.text = if (failure is BatchUploadFailure) failure.message else explain(failure)
                    if (failure is AlbumHttpError && failure.status in listOf(401, 403, 404)) data = null
                }
                render()
            }
        }
    }
    private fun explain(e: Throwable): String = when (e) {
        is java.io.InterruptedIOException -> if (e is java.net.SocketTimeoutException) "连接超时，请刷新。" else "传输已取消。"
        is AlbumHttpError -> when (e.status) {
            401, 403 -> "电脑授权不可用，请返回相册检查配对。"
            404 -> if (data == null) "电脑端尚不支持互传，请升级 Window。" else "此文件已不在电脑的待收列表，请刷新。"
            409 -> "电脑接收位置或文件状态已变化，请刷新。"
            413 -> "文件超过电脑允许的大小。"
            429 -> "电脑正在接收，请稍后再试。"
            503 -> "电脑接收目录不可用，请检查 Window 设置。"
            else -> "传输未完成（HTTP ${e.status}）。"
        }
        is SecurityException -> "手机接收目录权限已失效，请重新选目录。"
        is IllegalArgumentException -> e.message ?: "数据校验失败。"
        else -> "传输未完成，请检查连接和剩余空间。"
    }
    private fun progress(task: AlbumTransfer, message: String, count: Long, total: Long?) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - progressAt < 180) return
        progressAt = now
        activity.runOnUiThread {
            if (!closed && pending === task) status.text = if (total == null) "$message · $count B"
                else "$message · ${if (total == 0L) 100L else count * 100 / total}% ($count / $total B)"
        }
    }
    private class BatchUploadFailure(message: String) : IOException(message)
    private fun prepareReviews() {
        work("正在读取复核箱…", { activity.pendingReviewBatches() }) { batches ->
            if (batches.isEmpty()) {
                status.text = "暂无待发标签。请在手机相册长按多选 → 复核 → 仅存手机。"
            } else {
                status.text = "请选择要发的手机复核批次。"
                activity.choosePhoneBatches(batches, ::checkReviews)
            }
        }
    }

    private fun checkReviews(chosen: List<PhoneMark>) {
        val limit = data?.limit ?: return
        work("正在核对所选的复核标签…", { task -> activity.preparePhoneOffer(task, chosen) }) { offer ->
            status.text = "手机复核 · 可发 " + offer.rows.size + " 项"
            val builder = android.app.AlertDialog.Builder(activity).setTitle("手机复核箱")
                .setMessage(offer.message()).setNegativeButton("关闭", null)
            if (offer.rows.isNotEmpty()) builder.setPositiveButton("仅发标签") { _, _ ->
                work("正在发送标签…", { task -> activity.sendPhoneOffer(offer, task, limit) }) { name ->
                    status.text = "电脑已收到 ${offer.rows.size} 项标签 · $name\n尚未导入。请在 Window → 管理共享相册 → 导入手机复核标签，选择此文件和本机原图目录。"
                }
            }
            showSecureReviewDialog(builder)
        }
    }

    private fun upload(items: List<Uri>) {
        val limit = data?.limit ?: return
        work("准备发送…", { task ->
            val sent = mutableListOf<String>()
            for ((index, uri) in items.withIndex()) {
                val temp = File.createTempFile("window-send-", ".tmp", activity.cacheDir)
                try {
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("无法读取文件名")
                    validateTransferName(name)
                    checkNotNull(resolver.openInputStream(uri)).use { input -> temp.outputStream().use { output ->
                        task.copy(input, output, limit, { progress(task, "读取 ${index + 1}/${items.size}", it, null) }, exact = false)
                    } }
                    sent += task.upload(temp, name, temp.length()) { progress(task, "发送 ${index + 1}/${items.size}", it, temp.length()) }
                } catch (e: Exception) {
                    throw BatchUploadFailure("已确认发送 ${sent.size}/${items.size}。 " + explain(e) +
                        " 最后一项如已到电脑，请勿重复发送。")
                } finally { temp.delete() }
            }
            sent
        }) { sent -> status.text = "电脑已收到 ${sent.size} 项：" + sent.joinToString("、") }
    }
    private fun clearAck(item: OfferedFile) {
        prefs.edit().remove(ackPrefix + item.id).apply()
        data = data?.copy(files = data?.files.orEmpty().filterNot { it.id == item.id })
    }

    private fun selectSave(item: OfferedFile) {
        if (tree() == null && Build.VERSION.SDK_INT < 29) {
            saveItem = item
            launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/octet-stream"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_TITLE, item.name)
            }, SAVE)
        } else receive(item, null)
    }
    private fun receive(item: OfferedFile, explicit: Uri?) = work("正在下载…", { task ->
        val temp = File.createTempFile("window-recv-", ".tmp", activity.cacheDir)
        var destination: Uri? = explicit
        var mediaStore = false
        var saved = false
        try {
            val dir = tree()
            if (dir != null && resolver.persistedUriPermissions.none { it.uri == dir && it.isWritePermission })
                throw SecurityException()
            task.download(item, temp) { progress(task, "接收 ${item.name}", it, item.size) }
            task.check()
            if (destination == null && dir != null) {
                destination = Doc.createDocument(resolver, Doc.buildDocumentUriUsingTree(dir, Doc.getTreeDocumentId(dir)),
                    "application/octet-stream", item.name)
            } else if (destination == null && Build.VERSION.SDK_INT >= 29) {
                mediaStore = true
                destination = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })
            }
            val output = requireNotNull(destination) { "无法创建接收文件" }
            temp.inputStream().use { input ->
                checkNotNull(resolver.openOutputStream(output, "w")).use { stream ->
                    require(task.copy(input, stream, item.size) == item.sha256)
                }
            }
            task.check()
            if (mediaStore) check(resolver.update(output, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null) == 1)
            saved = true
            val shown = runCatching {
                resolver.query(output, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: item.name
            prefs.edit().putString(ackPrefix + item.id, shown).commit()
            shown to runCatching { task.respond(item, true) }.isSuccess
        } finally {
            temp.delete()
            if (!saved) destination?.let { uri -> runCatching {
                if (mediaStore) resolver.delete(uri, null, null) else Doc.deleteDocument(resolver, uri)
            } }
        }
    }) { (name, ack) ->
        if (ack) clearAck(item)
        status.text = if (ack) "已保存 $name" else "已保存 $name，但电脑未确认，请先刷新，别重复保存。"
    }
}
