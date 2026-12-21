package com.z2846852.mysoul

import android.content.Context

/**
 * A stable local identity, independent of the receiver's sanitized destination path.
 * No prefix matching: selecting Camera never implicitly includes a newly created Camera/subdir.
 */
internal object AlbumFolderKey {
    fun of(volume: String?, relative: String?): String? {
        if (volume.isNullOrEmpty() || relative.isNullOrEmpty() ||
            volume.any { it == '/' || it == '\\' || it.isISOControl() }) return null
        val body = relative.removeSuffix("/")
        if (body.isEmpty() || body.contains('\\') || body.any { it.isISOControl() }) return null
        val parts = body.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." }) return null
        return "$volume/$body"
    }
    fun label(key: String): String = key.substringAfter('/') +
        if (key.substringBefore('/') == "external_primary") "" else " · 存储卷 " + key.substringBefore('/')
}

internal enum class AlbumFolderRule(val title: String) {
    Always("固定上传"), Block("屏蔽"), Ask("每次询问");
    companion object {
        fun read(value: String?) = entries.firstOrNull { it.name == value } ?: Ask
    }
}

internal class AlbumFolderRules(context: Context) {
    private val settings = context.getSharedPreferences("local_album_backup_folder_rules", Context.MODE_PRIVATE)
    fun read() = settings.all.mapValues { AlbumFolderRule.read(it.value as? String) }
    fun save(key: String, rule: AlbumFolderRule): Boolean = settings.edit().run {
        if (rule == AlbumFolderRule.Ask) remove(key) else putString(key, rule.name)
        commit()
    }
}

internal data class AlbumFolderSize(val key: String, val videos: Int, val bytes: Long, val unknown: Int)

internal object AlbumVideoSelection {
    fun includes(image: Boolean, folder: String?, selected: Set<String>): Boolean =
        image || (folder != null && folder in selected)
    fun checkpointFolder(image: Boolean, folder: String?): String? = if (image) null else folder
}
internal data class AlbumFolderInventory(val scope: Int, val folders: List<AlbumFolderSize>, val unknown: Int) {
    fun selected(rules: Map<String, AlbumFolderRule>, allowThisTime: Set<String>): Set<String> =
        folders.mapNotNullTo(linkedSetOf()) { dir ->
            val included = when (rules[dir.key] ?: AlbumFolderRule.Ask) {
                AlbumFolderRule.Always -> true
                AlbumFolderRule.Block -> false
                AlbumFolderRule.Ask -> dir.key in allowThisTime
            }
            dir.key.takeIf { included }
        }
}
