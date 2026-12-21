package com.z2846852.mysoul

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

internal data class ThinkBootVersion(val current:String,val previous:String?,val upgraded:Boolean){
    companion object {
        fun observe(current:String,seen:String?,previous:String?)=ThinkBootVersion(
            current,if(seen!=null&&seen!=current)seen else previous,seen!=null&&seen!=current)
    }
    // Ignore the framework's saved view hierarchy only until this new version reaches its UI.
    fun discardSavedState(ready:String?)=upgraded&&ready!=current
}

internal object ThinkCrashReport {
    fun render(at:String,version:ThinkBootVersion,phase:String,error:Throwable):String=buildString{
        append("My Todo ").append(version.current).append(" · 上版 ").append(version.previous?:"未知")
        append("\n时间：").append(at).append("\n阶段：").append(phase)
        append("\n异常：").append(error.javaClass.name)
        error.stackTrace.take(8).forEach{append("\n  ").append(it.className).append('.').append(it.methodName).append(':').append(it.lineNumber)}
        // Deliberately exclude exception messages, causes' messages, filenames, and app data.
        error.cause?.takeIf{it!==error}?.let{cause->
            append("\n原因类型：").append(cause.javaClass.name)
            cause.stackTrace.take(4).forEach{append("\n  ").append(it.className).append('.').append(it.methodName).append(':').append(it.lineNumber)}
        }
    }
}

class ThinkApp:Application(){
    internal val txtShelfCache by lazy { TxtShelfCache(java.io.File(noBackupFilesDir, "txt-shelf-v1")) }
    private val diagnostics by lazy{getSharedPreferences("think_startup_diagnostics",MODE_PRIVATE)}
    private lateinit var version:ThinkBootVersion
    @Volatile var phase="应用启动"
    override fun onCreate(){
        super.onCreate()
        val previousHandler=Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler{thread,error->
            try{record(error)}catch(_:Throwable){}
            finally{
                if(previousHandler!=null)previousHandler.uncaughtException(thread,error)
                else Process.killProcess(Process.myPid())
            }
        }
        val pkg=packageManager.getPackageInfo(packageName,0)
        val current=pkg.versionName?:"未知"
        val updater=getSharedPreferences("mykit-update-z2846852:mytodo",MODE_PRIVATE)
        val seen=diagnostics.getString("observed",null)?:updater.getString("observed_version",null)
        val previous=diagnostics.getString("previous",null)?:updater.getString("previous_version",null)
        // Store the transition before the activity/updater can observe and overwrite its own marker.
        version=ThinkBootVersion.observe(current,seen,previous)
        if(version.upgraded || !diagnostics.contains("observed")){
            diagnostics.edit().putString("observed",version.current).putString("previous",version.previous)
                .putBoolean("upgrade_pending",version.upgraded).commit()
        }
    }
    fun discardSavedState():Boolean =
        version.copy(upgraded=diagnostics.getBoolean("upgrade_pending",false))
            .discardSavedState(diagnostics.getString("ready",null))

    fun uiReady(){
        if(diagnostics.getString("ready",null)!=version.current){
            diagnostics.edit().putString("ready",version.current).putBoolean("upgrade_pending",false).apply()
        }
        phase="界面已打开"
    }
    internal fun record(error:Throwable){
        val tagged=if(::version.isInitialized)version else ThinkBootVersion("未知",null,false)
        val stage=if(discardStateForReport())"升级后首启 / "+phase else phase
        diagnostics.edit().putString("last_error",ThinkCrashReport.render(format(System.currentTimeMillis()),tagged,stage,error))
            .putLong("last_error_ms",System.currentTimeMillis()).commit()
    }
    private fun discardStateForReport()=runCatching{discardSavedState()}.getOrDefault(false)
    private fun format(ms:Long)=DateFormat.getDateTimeInstance().format(Date(ms))
    private fun systemCrash():String?{
        if(Build.VERSION.SDK_INT<30)return null
        return runCatching{
            val am=getSystemService(ActivityManager::class.java)
            val info=am?.getHistoricalProcessExitReasons(packageName,0,12)?.firstOrNull{
                it.reason in listOf(ApplicationExitInfo.REASON_CRASH,ApplicationExitInfo.REASON_CRASH_NATIVE,ApplicationExitInfo.REASON_ANR)
            }?:return@runCatching null
            if(info.timestamp<=diagnostics.getLong("last_error_ms",0L))return@runCatching null
            val reason=when(info.reason){
                ApplicationExitInfo.REASON_CRASH_NATIVE->"原生进程崩溃"
                ApplicationExitInfo.REASON_ANR->"无响应"
                else->"应用崩溃"
            }
            "Android 系统记录：$reason · "+format(info.timestamp)+"\n系统记录不含旧版版本号或调用栈。"
        }.getOrNull()
    }
    internal fun showDiagnostics(activity:Activity){
        val local=diagnostics.getString("last_error",null)
        val summary="当前 "+version.current+" · 上版 "+(version.previous?:"未知")
        val details=listOfNotNull(local,systemCrash()).joinToString("\n\n")
        val dialog=AlertDialog.Builder(activity).setTitle("更新与错误日志")
            .setMessage(summary+"\n\n"+details.ifBlank{"暂无可读崩溃记录。日志只留在本机，不会自动上传。"}).setPositiveButton("关闭",null)
        if(details.isNotBlank())dialog.setNeutralButton("复制"){_,_->
            activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("My Todo 错误日志",summary+"\n"+details))
            Toast.makeText(activity,"已复制本机诊断",Toast.LENGTH_SHORT).show()
        }
        dialog.show()
    }
}
