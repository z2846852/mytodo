package com.z2846852.mysoul

import android.app.Activity
import android.content.Context
import com.z2846852.mykit.UpdateConfig
import com.z2846852.mykit.UpdateManager

/** Store only a navigation destination, not an activity intent, a media URI, or backup credentials. */
internal object ThinkLastTab {
    const val GALLERY = "gallery"
    const val COMPUTER = "computer_album"
    const val BACKUP = "album_backup"
    private val mainTabs = setOf(0, 6, 7, 8)
    fun main(n: Int) = "main:" + (n.takeIf { it in mainTabs } ?: 0)
    fun mainIndex(tab: String?) = tab?.takeIf { it.startsWith("main:") }?.removePrefix("main:")?.toIntOrNull()?.takeIf { it in mainTabs } ?: 0
    fun valid(tab: String?) = tab in setOf(BACKUP, COMPUTER) ||
        (tab?.startsWith("main:") == true && tab == main(mainIndex(tab)))
    fun read(c: Context): String = c.getSharedPreferences("think_last_tab", Context.MODE_PRIVATE)
        .getString("entry", null)?.takeIf(::valid) ?: main(0)
    fun save(c: Context, tab: String) {
        if (valid(tab)) c.getSharedPreferences("think_last_tab", Context.MODE_PRIVATE)
            .edit().putString("entry", tab).apply()
    }
}

internal fun albumUpdater(activity: Activity) = UpdateManager(activity, UpdateConfig(
    repository = "z2846852/mytodo", tagPrefix = "v0.1.", apkAsset = "MyTodo-release.apk",
    manifestAsset = "MyTodo-updates.json", requiresToken = false, preferSystemInstaller = true))
