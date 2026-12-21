package com.z2846852.mysoul

import java.util.Locale

/** Hidden repositories are excluded from dashboard and all refresh modes; discovery remains intact for settings. */
internal object BulkRefreshPolicy {
    fun key(value:String):String=value.lowercase(Locale.ROOT)
    fun preferenceKey(account:String)="dev_bulk_excluded/"+key(account)
    fun visible(ordered:List<String>,excluded:Set<String>):List<String> =
        ordered.filterNot{key(it) in excluded}
    fun targets(ordered:List<String>,excluded:Set<String>):List<String> = visible(ordered,excluded)
    fun choices(discovered:List<String>,excluded:Set<String>):List<String> =
        (discovered+excluded.sorted()).distinctBy{key(it)}.sortedBy{key(it)}
}
