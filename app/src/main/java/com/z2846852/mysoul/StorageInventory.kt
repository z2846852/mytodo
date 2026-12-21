package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

internal class StorageInventory(val source: String, val rootName: String) {
    class Folder(val name: String, val parent: Folder? = null) {
        val folders = linkedMapOf<String, Folder>()
        val files = mutableListOf<Item>()
        var bytes = 0L
        var count = 0
        var unknown = 0
        val categoryBytes = linkedMapOf<String, Long>()
    }
    data class Item(val name: String, val size: Long?, val kind: String, val folder: Folder)
    val root = Folder(rootName)
    var errors = 0
    var skippedPaths = 0
    var scannedVolumes = 0
    var unavailableVolumes = 0
    var limited = false
    val folders = mutableListOf(root)
    private val biggest = java.util.PriorityQueue<Item>(compareBy { it.size ?: 0L })
    val emptyFolders = mutableListOf<Folder>()
    private val types = linkedMapOf<String, LongArray>()

    fun child(folder: Folder, name: String) = folder.folders.getOrPut(name) {
        Folder(name, folder).also { folders.add(it) }
    }

    fun add(folder: Folder, name: String, size: Long?, mime: String?) {
        val bytes = size?.takeIf { it >= 0 }
        val kind = storageKind(name, mime)
        val item = Item(name, bytes, kind, folder)
        folder.files.add(item)
        var current: Folder? = folder
        while (current != null) {
            val node = current
            node.count++
            if (bytes == null) node.unknown++ else {
                node.bytes += bytes
                node.categoryBytes[kind] = (node.categoryBytes[kind] ?: 0L) + bytes
            }
            current = node.parent
        }
        val stats = types.getOrPut(kind) { LongArray(3) }
        stats[0]++
        if (bytes == null) stats[2]++ else {
            stats[1] += bytes
            if (biggest.size < 100 || bytes > (biggest.peek()?.size ?: 0)) {
                biggest.add(item)
                if (biggest.size > 100) biggest.poll()
            }
        }
    }

    fun orderedFolders() = folders.asSequence().drop(1).filter { it.count > 0 }.sortedByDescending { it.bytes }.toList()

    fun orderedBiggest() = biggest.sortedByDescending { it.size }

    fun aiReport(used: Long, total: Long): JSONObject = JSONObject()
        .put("schema", "mythink-storage-inventory/v1")
        .put("source", source)
        .put("internalUsedBytes", used).put("internalTotalBytes", total)
        .put("visibleFileCount", root.count).put("visibleKnownBytes", root.bytes)
        .put("unknownSizeCount", root.unknown)
        .put("unreadableQueries", errors).put("scanLimitReached", limited)
        .put("skippedPaths", skippedPaths).put("scannedVolumes", scannedVolumes)
        .put("unavailableVolumes", unavailableVolumes)
        .put("confirmedEmptyFolders", emptyFolders.size)
        .put("categories", JSONArray().apply {
            for ((kind, stats) in types) put(JSONObject().put("kind", kind)
                .put("files", stats[0]).put("bytes", stats[1]).put("unknownSizes", stats[2]))
        })
        .put("largestFolders", JSONArray().apply {
            for ((i, folder) in orderedFolders().take(100).withIndex()) {
                put(JSONObject().put("id", "D-${i + 1}")
                    .put("standardCategory", standardCategory(folder))
                    .put("categoryBytes", JSONObject(folder.categoryBytes as Map<*, *>))
                    .put("files", folder.count).put("bytes", folder.bytes).put("unknownSizes", folder.unknown))
            }
        })
        .put("largestFiles", JSONArray().apply {
            for ((i, file) in orderedBiggest().withIndex()) put(JSONObject()
                .put("id", "F-${i + 1}").put("kind", file.kind).put("bytes", file.size))
        })

    private fun standardCategory(folder: Folder): String {
        val parts = generateSequence(folder) { it.parent }.filter { it.parent != null }.toList().asReversed()
        val top = parts.getOrNull(if (source == "media_volumes" || source == "shared_storage") 1 else 0)?.name
        val allowed = setOf("DCIM", "Pictures", "Movies", "Music", "Download", "Documents", "Podcasts", "Audiobooks", "Recordings")
        return if (top in allowed) top ?: "Other" else "Other"
    }

    companion object {
        fun storageKind(name: String, mime: String?): String {
            val low = name.substringAfterLast('.', "").lowercase()
            return when {
                mime?.startsWith("image/") == true || low in setOf("jpg", "jpeg", "png", "heic", "webp", "gif", "dng") -> "image"
                mime?.startsWith("video/") == true || low in setOf("mp4", "mkv", "webm", "mov", "avi") -> "video"
                mime?.startsWith("audio/") == true || low in setOf("mp3", "wav", "flac", "m4a", "aac", "ogg") -> "audio"
                low in setOf("zip", "rar", "7z", "tar", "gz", "xz") -> "archive"
                low in setOf("apk", "apks", "xapk") -> "installer"
                mime?.startsWith("text/") == true || low in setOf("pdf", "txt", "doc", "docx", "xls", "xlsx", "epub", "ppt", "pptx", "csv", "md") -> "document"
                else -> "other"
            }
        }
    }
}