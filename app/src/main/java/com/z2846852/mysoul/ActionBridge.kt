package com.z2846852.mysoul

import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import java.util.UUID

/** Transmits an explicitly requested action draft, never raw dialogue or a diary credential. */
internal object ActionBridge {
    const val THINK = "com.z2846852.mysoul"
    const val TODO = "com.z2846852.mytodo"
    const val ACTIVITY = "com.z2846852.mysoul.LinkedActionActivity"
    const val ACTION = "com.z2846852.mytodo.CREATE_LINKED_ACTION"
    const val ID = "source_id"
    const val KIND = "source_kind"
    fun validKind(kind:String)=kind=="correction" || kind=="node"
    const val TITLE = "action_title"
    private const val THINK_CERT = "df076a7abc7fe5565319a53828b1fe4560f7ace875e9f36094dd8245a8cde228"
    private const val TODO_CERT = "80748aa7001ff32e4a14082d68ab981561bd00c9a3b510e15beb0fb1a0ebfda1"
    fun valid(id:String) = id.length in 1..500 && id.isNotBlank() && id.none { it.isISOControl() }
    fun taskId(id:String,kind:String="correction"):String {
        require(valid(id)&&validKind(kind))
        return UUID.nameUUIDFromBytes(("mythink:"+kind+":v1:"+id).toByteArray(Charsets.UTF_8)).toString()
    }
    /**
     * Imported legacy cards retain the same human-authored record ID in Think.
     * An existing normal node keeps its established ID; fall back to the stable
     * former Cocoon ID only for this reserved node namespace. No title matching.
     */
    fun linkedIds(id:String,kind:String):List<String> {
        val primary=taskId(id,kind)
        val card=if(kind=="node" && id.startsWith("horizon:")) id.removePrefix("horizon:")
            .takeIf{ it.matches(Regex("[A-Za-z0-9_-]{1,100}")) } else null
        return if(card==null) listOf(primary) else listOf(primary,TodoTaskList.cocoonId(card))
    }
    @Suppress("DEPRECATION")
    fun official(pm:PackageManager,pkg:String):Boolean = runCatching {
        val hex=when(pkg){THINK->THINK_CERT; TODO->TODO_CERT; else->return false}
        val digest=hex.chunked(2).map{it.toInt(16).toByte()}.toByteArray()
        if(Build.VERSION.SDK_INT>=28) pm.hasSigningCertificate(pkg,digest,PackageManager.CERT_INPUT_SHA256)
        else pm.getPackageInfo(pkg,PackageManager.GET_SIGNATURES).signatures.orEmpty().any{
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).contentEquals(digest)
        }
    }.getOrDefault(false)
}
