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

/** Use the existing preference namespace: legacy explicit Always choices survive upgrades and
 * user-initiated imports. Old Ask/Block entries and newly discovered folders remain unchecked. */
internal class AlbumVideoFolders(context: Context) {
    private val rules = AlbumFolderRules(context)
    private val settings = context.getSharedPreferences("local_album_backup_folder_rules", Context.MODE_PRIVATE)
    fun read(): Set<String> = rules.read().filterValues { it == AlbumFolderRule.Always }.keys.toSet()
    fun save(selected: Set<String>): Boolean {
        val old = read()
        val edit = settings.edit()
        for (key in old - selected) edit.putString(key, AlbumFolderRule.Block.name)
        for (key in selected - old) edit.putString(key, AlbumFolderRule.Always.name)
        return edit.commit()
    }
}

internal data class AlbumFolderSize(val key: String, val videos: Int, val bytes: Long, val unknown: Int, val previewUri: String? = null)

internal object AlbumVideoSelection {
    fun includes(image: Boolean, folder: String?, selected: Set<String>): Boolean =
        image || (folder != null && folder in selected)
    fun checkpointFolder(image: Boolean, folder: String?): String? = if (image) null else folder
    fun reconcile(previous: String, key: String?, selected: Set<String>, supported: Boolean): String =
        when {
            previous != "pending" && previous != "video_held" -> previous
            !includes(false, key, selected) -> "video_held"
            !supported -> "failed"
            else -> "pending"
        }
    fun saveVisible(previous: Set<String>, visible: Set<String>, checked: Set<String>) =
        (previous - visible) + (checked intersect visible)
}
internal data class AlbumFolderInventory(val scope: Int, val folders: List<AlbumFolderSize>, val unknown: Int)

internal object AlbumFolderBrowser {
    fun visible(folders: List<AlbumFolderSize>, term: String, selected: Set<String>, largest: Boolean): List<AlbumFolderSize> {
        val byName = compareBy<AlbumFolderSize> { AlbumFolderKey.label(it.key).lowercase(java.util.Locale.ROOT) }.thenBy { it.key }
        val order = if (largest) compareByDescending<AlbumFolderSize> { it.bytes }.then(byName)
            else compareByDescending<AlbumFolderSize> { it.key in selected }.then(byName)
        return folders.filter { AlbumFolderKey.label(it.key).contains(term.trim(), ignoreCase = true) }.sortedWith(order)
    }
}
