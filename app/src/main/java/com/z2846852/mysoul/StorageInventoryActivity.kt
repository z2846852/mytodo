package com.z2846852.mysoul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.Formatter
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.util.ArrayDeque
import java.util.concurrent.Executors

class StorageInventoryActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var signal: CancellationSignal? = null
    private var report: StorageInventory? = null
    private var actions = emptyList<(() -> Unit)?>()
    private lateinit var details: TextView
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var list: ListView
    private lateinit var export: Button
    private lateinit var modeButton: Button
    private lateinit var cancel: Button
    private var used = 0L
    private var total = 0L
    private var active = false
    private var awaitingDeepPermission = false
    private var rowsLimit = 200
    private var sortByFolders = true
    private val mediaPermission = 621
    private val pickTree = 622
    private val saveJson = 623
    private val deepPermission = 624

    private fun dpHome(n: Int) = ThinkTabChrome.dp(this, n)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "本机存储盘点"
        awaitingDeepPermission = savedInstanceState?.getBoolean("awaiting_storage_access") ?: false
        val pad = (resources.displayMetrics.density * 12).toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(SoulColors.bg)
        }
        val heading = LinearLayout(this)
        panel.addView(heading)
        heading.addView(ThinkTabChrome.text(this, "本机存储盘点", 21f, SoulColors.text, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(ThinkTabChrome.tap(this, "首页", "直接返回 My Todo 首页") {
            if (active) {
                AlertDialog.Builder(this).setTitle("停止本次盘点并回首页？")
                    .setMessage("盘点是只读操作，不会影响正在进行的备份。")
                    .setNegativeButton("取消", null).setPositiveButton("返回首页") { _, _ ->
                        signal?.cancel()
                        ThinkTabChrome.open(this, ThinkLastTab.main(0))
                        finish()
                    }.show()
            } else {
                ThinkTabChrome.open(this, ThinkLastTab.main(0))
                finish()
            }
        }, LinearLayout.LayoutParams(dpHome(52), dpHome(48)))
        val ui = AlbumDeskStyle(this)
        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val capacity = ui.card(head, "手机容量  /  只读盘点")
        val fs = StatFs(Environment.getDataDirectory().path)
        total = fs.totalBytes
        used = total - fs.availableBytes
        capacity.addView(ui.text("可用 ${size(fs.availableBytes)}", 23f, SoulColors.text, true))
        val meter = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        meter.max = 1000
        meter.progress = if (total > 0) ((used.toDouble() / total * 1000).toInt()).coerceIn(0, 1000) else 0
        meter.progressTintList = android.content.res.ColorStateList.valueOf(SoulColors.green)
        meter.contentDescription = deviceUsage()
        capacity.addView(meter, LinearLayout.LayoutParams(-1, dpHome(7)).apply { topMargin = dpHome(4); bottomMargin = dpHome(4) })
        details = ui.text("", 14f, SoulColors.muted); capacity.addView(details)
        val scanTools = ui.card(head, "选择扫描范围")
        val sources = LinearLayout(this); scanTools.addView(sources)
        fun action(parent: LinearLayout, title: String, run: () -> Unit) = ui.button(title, tap = run).apply {
            parent.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dpHome(2), dpHome(4), dpHome(2), 0) })
        }
        action(sources, "照片与视频", ::media)
        action(sources, "指定文件夹") {
            if (!active) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), pickTree)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            ui.add(scanTools, ui.button("扫描共享存储（需另行授权）", tap = ::requestDeepScan))
        }
        val commands = LinearLayout(this); head.addView(commands)
        modeButton = action(commands, "查看大文件") {
            val current = report ?: return@action
            sortByFolders = !sortByFolders
            show(current, current.root)
        }.apply { isEnabled = false }
        export = action(commands, "导出脱敏报告", ::prepareExport).apply { isEnabled = false }
        cancel = ui.button("停止扫描") { signal?.cancel() }.apply {
            visibility = android.view.View.GONE
            ui.add(head, this)
        }
        list = ListView(this).apply { addHeaderView(head, null, false) }
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> actions.getOrNull(position - list.headerViewsCount)?.invoke() }
        panel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        if (Build.VERSION.SDK_INT >= 30) panel.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom)
            insets
        }
        setContentView(panel)
        panel.requestApplyInsets()
        details.text = "${deviceUsage()}\n选择一个范围就能查看大文件与占用最多的目录。无需连接电脑，不会删除原件。"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("awaiting_storage_access", awaitingDeepPermission)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (awaitingDeepPermission && Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            consumeDeepPermission()
        }
    }

    private fun requestDeepScan() {
        if (active || awaitingDeepPermission || Build.VERSION.SDK_INT < 30) return
        if (Environment.isExternalStorageManager()) {
            scan(null, deep = true)
            return
        }
        val perApp = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
        val allApps = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        awaitingDeepPermission = true
        try {
            startActivityForResult(perApp, deepPermission)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivityForResult(allApps, deepPermission)
            } catch (_: ActivityNotFoundException) {
                awaitingDeepPermission = false
                details.text = "${deviceUsage()}\n系统不提供此授权入口，仍可使用照片或单文件夹盘点。"
            } catch (_: SecurityException) {
                awaitingDeepPermission = false
                details.text = "${deviceUsage()}\n系统限制了此授权，仍可使用照片或单文件夹盘点。"
            }
        } catch (_: SecurityException) {
            awaitingDeepPermission = false
            details.text = "${deviceUsage()}\n系统限制了此授权，仍可使用照片或单文件夹盘点。"
        }
    }

    private fun consumeDeepPermission() {
        if (!awaitingDeepPermission) return
        awaitingDeepPermission = false
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) scan(null, deep = true)
        else details.text = "${deviceUsage()}\n未开启所有文件访问，仍可使用照片或单文件夹盘点。"
    }

    private fun size(value: Long) = Formatter.formatFileSize(this, value)
    private fun deviceUsage() = "手机内部存储：已用 ${size(used)} / ${size(total)}"
    private fun path(f: StorageInventory.Folder) = generateSequence(f) { it.parent }.toList().asReversed()
        .joinToString(" / ") { it.name }
    private fun media() {
        if (active) return
        val permissions = if (Build.VERSION.SDK_INT >= 33) buildList {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (permissions.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) scan(null)
        else requestPermissions(permissions.toTypedArray(), mediaPermission)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == mediaPermission) {
            if (results.any { it == PackageManager.PERMISSION_GRANTED }) scan(null)
            else details.text = "${deviceUsage()}\n未授权照片和视频；仍可选择本机文件夹。"
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == deepPermission) { consumeDeepPermission(); return }
        if (result != RESULT_OK || data?.data == null) return
        val uri = data.data ?: return
        if (code == pickTree) {
            if (uri.authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(uri)) scan(uri)
            else details.text = "${deviceUsage()}\n只盘点手机或存储卡上的文件夹，不查询云端或第三方文件服务。"
        } else if (code == saveJson) {
            val snapshot = report ?: return
            worker.execute {
                val saved = runCatching {
                    contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(snapshot.aiReport(used, total).toString(2))
                    } ?: error("No output")
                }.isSuccess
                runOnUiThread {
                    if (!isDestroyed) {
                        AlertDialog.Builder(this).setTitle(if (saved) "报告已保存" else "保存失败")
                            .setMessage(if (saved) "AI 可按 D/F 编号建议检查项目。报告无文件名和路径；请只上传到你选定的私有仓库。"
                                else "没有成功写入所选位置，请重试。")
                            .setPositiveButton("知道了", null).show()
                    }
                }
            }
        }
    }

    private fun prepareExport() {
        if (report == null || active) return
        AlertDialog.Builder(this).setTitle("导出脱敏盘点")
            .setMessage("导出按大小排序的目录和大文件编号、类型、字节数、文件数。不含原件、文件名、完整路径。不会自动上传，也不代表任何文件可以删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("选择保存位置") { _, _ ->
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "mytodo-storage-inventory.json"), saveJson)
            }.show()
    }

    private fun scan(tree: Uri?, deep: Boolean = false) {
        if (active) return
        active = true
        val token = CancellationSignal()
        signal = token
        modeButton.isEnabled = false
        export.isEnabled = false
        cancel.visibility = android.view.View.VISIBLE
        adapter.clear()
        actions = emptyList()
        details.text = "${deviceUsage()}\n正在读取文件大小…"
        worker.execute {
            val result = runCatching {
                if (deep && Build.VERSION.SDK_INT >= 30) readSharedStorage(token)
                else if (tree == null) readMedia(token) else readTree(tree, token)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                active = false
                signal = null
                cancel.visibility = android.view.View.GONE
                if (token.isCanceled) {
                    report = null
                    details.text = "${deviceUsage()}\n已停止。"
                } else result.onSuccess {
                    report = it
                    sortByFolders = true
                    export.isEnabled = true
                    show(it, it.root)
                }.onFailure {
                    report = null
                    details.text = if (it is DeepPermissionRevoked)
                        "${deviceUsage()}\n所有文件访问已关闭。未保存半份报告；仍可以用照片或单文件夹盘点。"
                    else "${deviceUsage()}\n没有完成这次盘点，请检查授权或改选较小文件夹。"
                }
            }
        }
    }

    private fun show(r: StorageInventory, f: StorageInventory.Folder, expand: Boolean = false) {
        if (!expand) rowsLimit = 200
        modeButton.isEnabled = true
        modeButton.text = if (sortByFolders) "查看大文件" else "查看文件夹"
        val scope = when {
            r.source.startsWith("media") -> "仅统计系统允许读取的照片/视频；未授权、未索引和云端内容不可见。"
            r.source == "shared_storage" -> "共享存储：${r.scannedVolumes} 个盘已列入；不含系统、其他 App 私有目录和云端。"
            else -> "仅统计本次选中的目录，系统及其他 App 私有文件未列入。"
        }
        details.text = "${deviceUsage()}\n${path(f)} · ${size(f.bytes)} · ${f.count} 个文件" +
            (if (f.unknown > 0) "（${f.unknown} 个未知大小）" else "") + "\n" + scope +
            (if (r.skippedPaths > 0) "\n已跳过 ${r.skippedPaths} 个受限、链接或重复路径。" else "") +
            (if (r.errors > 0 || r.limited || r.unavailableVolumes > 0)
                "\n覆盖不完整：读取失败 ${r.errors}，不可用盘 ${r.unavailableVolumes}" +
                    (if (r.limited) "，已到扫描上限。" else "。") else "")
        val labels = mutableListOf<String>()
        val click = mutableListOf<(() -> Unit)?>()
        fun line(text: String, action: (() -> Unit)? = null) { labels.add(text); click.add(action) }
        fun item(file: StorageInventory.Item, prefix: String = "") = "$prefix${file.name} · ${file.size?.let(::size) ?: "未知大小"}"
        val up = f.parent
        if (up != null) line("‹ 上一级：${up.name}") { show(r, up) }
        if (sortByFolders) {
            if (f === r.root) {
                if (r.emptyFolders.isNotEmpty()) line("确认空文件夹 · ${r.emptyFolders.size} 个（仅查看）") {
                    showEmpty(r)
                }
                val topDirs = r.orderedFolders()
                if (topDirs.isNotEmpty()) line("所有目录按大小排列 · 对照报告 D 编号") {
                    showRankedDirs(r, topDirs)
                }
            }
            f.folders.values.sortedByDescending { it.bytes }.take(rowsLimit).forEach {
                line("▸ ${it.name} · ${size(it.bytes)} · ${it.count} 个文件") { show(r, it) }
            }
            f.files.sortedByDescending { it.size ?: -1 }.take(rowsLimit).forEach { line(item(it)) }
            if (f.files.size > rowsLimit || f.folders.size > rowsLimit)
                line("显示更多") { rowsLimit += 200; show(r, f, true) }
        } else {
            r.orderedBiggest().forEachIndexed { index, file ->
                line(item(file, "F-${index + 1} · ") + "\n${path(file.folder)}")
            }
        }
        if (labels.isEmpty()) line("这个范围没有读到文件")
        actions = click
        adapter.clear()
        adapter.addAll(labels)
        if (!expand) list.setSelection(if (f === r.root && sortByFolders) 0 else list.headerViewsCount)
    }

    private fun showEmpty(r: StorageInventory, limit: Int = 200) {
        val labels = mutableListOf("‹ 回到目录浏览")
        labels.addAll(r.emptyFolders.take(limit).map(::path))
        val click = mutableListOf<(() -> Unit)?>({ show(r, r.root) })
        repeat(labels.size - 1) { click.add(null) }
        if (r.emptyFolders.size > limit) { labels.add("显示更多"); click.add { showEmpty(r, limit + 200) } }
        actions = click
        adapter.clear()
        adapter.addAll(labels)
        if (limit == 200) list.setSelection(list.headerViewsCount)
    }

    private fun showRankedDirs(r: StorageInventory, dirs: List<StorageInventory.Folder>, limit: Int = 200) {
        val labels = mutableListOf("‹ 回到目录浏览")
        val click = mutableListOf<(() -> Unit)?>({ show(r, r.root) })
        dirs.take(limit).forEachIndexed { i, dir ->
            labels.add("D-${i + 1} · ${size(dir.bytes)} · ${dir.count} 个文件\n${path(dir)}")
            click.add { show(r, dir) }
        }
        if (dirs.size > limit) { labels.add("显示更多"); click.add { showRankedDirs(r, dirs, limit + 200) } }
        actions = click
        adapter.clear()
        adapter.addAll(labels)
        if (limit == 200) list.setSelection(list.headerViewsCount)
    }

    private class DeepPermissionRevoked : IllegalStateException()

    @android.annotation.TargetApi(30)
    private fun readSharedStorage(token: CancellationSignal): StorageInventory {
        if (!Environment.isExternalStorageManager()) throw DeepPermissionRevoked()
        val manager = getSystemService(StorageManager::class.java) ?: error("No StorageManager")
        val mapped = manager.storageVolumes.sortedByDescending { it.isPrimary }
        var unavailable = if (mapped.isEmpty()) 1 else 0
        var removable = 0
        val volumes = mapped.mapNotNull { volume ->
            val directory = volume.directory
            if (directory == null || volume.state !in setOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)) {
                unavailable++
                null
            } else DeepStorageInventory.Volume(
                if (volume.isPrimary) "内部共享存储" else "其他共享存储 ${++removable}",
                directory.toPath()
            )
        }
        var checks = 0
        val result = DeepStorageInventory.scan(volumes, unavailable) {
            token.throwIfCanceled()
            if ((checks++ and 255) == 0 && !Environment.isExternalStorageManager()) throw DeepPermissionRevoked()
        }
        if (!Environment.isExternalStorageManager()) throw DeepPermissionRevoked()
        return result
    }

    private fun readMedia(token: CancellationSignal): StorageInventory {
        val modern = Build.VERSION.SDK_INT >= 29
        val outcome = StorageInventory(if (modern) "media_volumes" else "media", "可见照片和视频")
        val columns = if (modern) arrayOf("_display_name", "_size", "mime_type", "relative_path", "volume_name")
            else arrayOf("_display_name", "_size", "mime_type", "_data")
        val volumes = linkedMapOf<String, String>()
        for (images in listOf(true, false)) {
            val uri = if (images) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            try {
                contentResolver.query(uri, columns, null, null, null, token)?.use { c ->
                    while (c.moveToNext()) {
                        token.throwIfCanceled()
                        if (outcome.root.count >= 200_000) { outcome.limited = true; break }
                        val segments = if (modern) c.getString(3).orEmpty().split('/')
                        else c.getString(3).orEmpty().removePrefix(Environment.getExternalStorageDirectory().path)
                            .substringBeforeLast('/', "").split('/')
                        var node = outcome.root
                        if (modern) {
                            val volume = c.getString(4)
                            val label = when (volume) {
                                MediaStore.VOLUME_EXTERNAL_PRIMARY -> "内部共享存储"
                                null -> "未知存储位置"
                                else -> volumes.getOrPut(volume) { "其他存储 ${volumes.size + 1}" }
                            }
                            node = outcome.child(node, label)
                        }
                        for (part in segments.filter(String::isNotBlank).take(64)) node = outcome.child(node, part)
                        outcome.add(node, c.getString(0) ?: "未命名", if (c.isNull(1)) null else c.getLong(1), c.getString(2))
                    }
                } ?: run { outcome.errors++ }
            } catch (e: RuntimeException) {
                token.throwIfCanceled()
                outcome.errors++
            }
        }
        return outcome
    }

    private fun readTree(tree: Uri, token: CancellationSignal): StorageInventory {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val rootName = contentResolver.query(rootDoc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null, token)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "本机文件夹"
        val result = StorageInventory("local_folder", rootName)
        val queue = ArrayDeque<Pair<String, StorageInventory.Folder>>()
        queue.add(rootId to result.root)
        val visited = hashSetOf(rootId)
        val columns = arrayOf("document_id", "_display_name", "mime_type", "_size")
        while (queue.isNotEmpty()) {
            token.throwIfCanceled()
            val (id, current) = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            try {
                contentResolver.query(children, columns, null, null, null, token)?.use { c ->
                    if (c.count == 0) result.emptyFolders.add(current)
                    while (c.moveToNext()) {
                        token.throwIfCanceled()
                        if (visited.size >= 200_000) { result.limited = true; break }
                        val childId = c.getString(0) ?: continue
                        if (!visited.add(childId)) continue
                        val name = c.getString(1) ?: "未命名"
                        val mime = c.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (generateSequence(current) { it.parent }.count() >= 64) { result.limited = true; continue }
                            queue.add(childId to result.child(current, name))
                        } else result.add(current, name, if (c.isNull(3)) null else c.getLong(3), mime)
                    }
                } ?: run { result.errors++ }
            } catch (e: RuntimeException) {
                token.throwIfCanceled()
                result.errors++
            }
            if (visited.size >= 200_000 && (queue.isNotEmpty() || result.limited)) {
                result.limited = true
                break
            }
        }
        return result
    }

    override fun onDestroy() { signal?.cancel(); worker.shutdownNow(); super.onDestroy() }
}