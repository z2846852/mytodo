package com.z2846852.mysoul

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor

/** One read-only, same-device handoff. Android UIDs and both official signatures are
 * checked for every request. No URI grants, external storage, credential sharing or network. */
class CocoonIntakeProvider : ContentProvider() {
    override fun onCreate() = true
    private fun trusted() {
        val c=requireNotNull(context);val pm=c.packageManager
        if(c.packageName!=ActionBridge.TODO || callingPackage!=ActionBridge.THINK ||
            pm.getPackagesForUid(Binder.getCallingUid())?.contains(ActionBridge.THINK)!=true ||
            !ActionBridge.official(pm,ActionBridge.TODO) || !ActionBridge.official(pm,ActionBridge.THINK))
            throw SecurityException("仅允许本机正式 My Think 读取迁移副本")
    }
    private fun parts(uri:Uri):List<String> {
        require(uri.scheme=="content"&&uri.authority==requireNotNull(context).packageName+".cocoon.intake"&&uri.query==null&&uri.fragment==null)
        val p=uri.pathSegments
        require(p.take(2)==listOf("v1","snapshots") && (p.size==2 || (p.size==3&&p[2].matches(Regex("[0-9a-f]{64}")))))
        return p
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor {
        trusted()
        require(parts(uri).size==2 && (projection==null||projection.toList()==listOf("sha256"))&&selection==null&&selectionArgs==null&&sortOrder==null)
        val ctx=requireNotNull(context)
        // Trigger a local-only snapshot even if this app has not been opened since update.
        // Previously retained evidence stays accessible if one new source is unreadable.
        val attempt=runCatching{CocoonIntake.captureTodo(ctx)}
        val held=CocoonIntake.held(ctx).filter{it.source==ActionBridge.TODO&&CocoonIntake.hasData(it)}.map{it.sha}.toList()
        if (held.isEmpty()) attempt.getOrThrow()
        return MatrixCursor(arrayOf("sha256")).also { m -> held.forEach{m.addRow(arrayOf(it))} }
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        trusted();require(mode=="r")
        val p=parts(uri); require(p.size==3)
        return CocoonIntake.openSnapshot(requireNotNull(context),p[2])
    }
    override fun getType(uri:Uri):String {trusted();return if(parts(uri).size==2)"vnd.android.cursor.dir/vnd.mytodo.snapshot" else "application/json"}
    override fun insert(uri:Uri,values:ContentValues?):Uri? = throw UnsupportedOperationException("read only")
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int = throw UnsupportedOperationException("read only")
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int = throw UnsupportedOperationException("read only")
}
