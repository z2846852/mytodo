package com.z2846852.mysoul

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.z2846852.mykit.GitHubClient
import com.z2846852.mykit.SecureStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

internal object WelfareSyncJobs {
    const val SELECTED = "cognition_welfare_selection_v1"
    const val NOTES = "cognition_welfare_notes_v1"
    const val DIRTY = "welfare_pending"
    const val STATUS = "welfare_sync_status"
    const val REFRESH = "welfare_sync_refresh"
    private const val LAST_EDIT = "welfare_last_edit"
    private const val LAST_ATTEMPT = "welfare_sync_last_attempt"
    private const val QUIET_MS = 300_000L
    private const val JOB_ID = 928645
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean()
    val busy get() = active.get()

    private fun prefs(context: Context) = context.getSharedPreferences("soul", Context.MODE_PRIVATE)
    private fun vault(context: Context) = SecureStore(context, "soul_vault", "soul_token_v1")
    private fun scheduler(context: Context) = context.getSystemService(JobScheduler::class.java)

    fun selected(prefs: SharedPreferences) = WelfareCatalog.decode(prefs.getStringSet(SELECTED, emptySet()).orEmpty())
    fun notes(prefs: SharedPreferences): Map<Int, String> {
        val obj = runCatching { JSONObject(prefs.getString(NOTES, "{}").orEmpty()) }.getOrElse { JSONObject() }
        return obj.keys().asSequence().mapNotNull { key ->
            key.toIntOrNull()?.takeIf { it in WelfareCatalog.validIds }?.let { it to obj.optString(key) }
        }.filter { it.second.isNotBlank() }.toMap()
    }

    private fun storeState(edit: SharedPreferences.Editor, selected: Set<Int>, notes: Map<Int, String>) =
        edit.putStringSet(SELECTED, selected.map(Int::toString).toSet())
            .putString(NOTES, JSONObject().apply { notes.forEach { (id, text) -> put(id.toString(), text) } }.toString())

    fun saveLocal(context: Context, selected: Set<Int>, notes: Map<Int, String>): Boolean {
        if (busy) return false
        val prefs = prefs(context)
        if (this.selected(prefs) == selected && this.notes(prefs) == notes) return true
        WelfareHistory.capture(context, prefs)
        storeState(prefs.edit(), selected, notes).putBoolean(DIRTY, true)
            .putLong(LAST_EDIT, System.currentTimeMillis())
            .putString(STATUS, if (imported(prefs)) "本机待上传 · 请在核对后手动上传"
                else "本机待上传 · 最后改动约 5 分钟后同步").apply()
        WelfareHistory.capture(context, prefs)
        schedule(context)
        return true
    }

    fun remainingQuiet(prefs: SharedPreferences, now: Long = System.currentTimeMillis()): Long {
        val age = (now - prefs.getLong(LAST_EDIT, now)).coerceAtLeast(0L)
        return (QUIET_MS - age).coerceAtLeast(0L)
    }

    private fun imported(prefs: SharedPreferences) = prefs.getBoolean(TodoMigration.WELFARE_PENDING, false)

    fun schedule(context: Context) {
        val app = context.applicationContext
        val prefs = prefs(app)
        if (imported(prefs) || !prefs.getBoolean(DIRTY, false)) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(app, WelfareSyncJobService::class.java))
            .setMinimumLatency(remainingQuiet(prefs))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build()
        val made = runCatching { scheduler(app)?.schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
        if (!made) prefs.edit().putString(STATUS, "本机待上传 · 请点「上传」重试").apply()
    }

    fun restore(context: Context) {
        val prefs = prefs(context)
        if (!imported(prefs) && prefs.getBoolean(DIRTY, false) && scheduler(context)?.getPendingJob(JOB_ID) == null) schedule(context)
    }

    fun prepareBoard(context: Context) {
        val prefs = prefs(context)
        if (imported(prefs)) return
        if (prefs.getBoolean(DIRTY, false)) { restore(context); return }
        if (System.currentTimeMillis() - prefs.getLong(LAST_ATTEMPT, 0L) >= 600_000L) {
            if (runCatching { vault(context).read("pat").orEmpty().isNotBlank() }.getOrDefault(false)) {
                run(context, upload = false, manual = false)
            }
        }
    }

    fun run(context: Context, upload: Boolean, manual: Boolean, done: () -> Unit = {}): Boolean {
        val app = context.applicationContext
        val prefs = prefs(app)
        if ((!manual && imported(prefs)) || !active.compareAndSet(false, true)) return false
        val version = prefs.getLong(LAST_EDIT, 0L)
        val picked = selected(prefs)
        val notes = notes(prefs)
        prefs.edit().putLong(LAST_ATTEMPT, System.currentTimeMillis())
            .putString(STATUS, if (upload) "正在上传至私有 mydiary…" else "正在读取私有 mydiary…").apply()
        io.execute {
            val pat = runCatching { vault(app).read("pat").orEmpty() }.getOrDefault("")
            val sync = WelfareSync(app, prefs, pat)
            val seed = WelfareCatalog.options.map { WelfareSync.Item(it.id, it.category, it.title, it.keyword) }
            val result = runCatching { sync.run(upload, picked, notes, seedCatalog = seed) }
            main.post {
                try {
                    val sameCredential = runCatching { vault(app).read("pat").orEmpty() == pat }.getOrDefault(false)
                    if (!sameCredential || version != prefs.getLong(LAST_EDIT, 0L)) {
                        prefs.edit().putString(STATUS, "本机记录保留；设置已变，请重新上传或拉取").apply()
                        return@post
                    }
                    result.onSuccess { record ->
                        WelfareHistory.capture(app, prefs)
                        val updated = storeState(prefs.edit(), record.selected, record.notes)
                            .putBoolean(DIRTY, record.dirty)
                            .putString(STATUS, if (record.dirty) "已拉取 · 本机还有改动待上传"
                                else if (record.uploaded) "已上传到私有 mydiary" else "已与私有 mydiary 对齐")
                        if (record.dirty && !prefs.getBoolean(DIRTY, false)) {
                            updated.putLong(LAST_EDIT, System.currentTimeMillis())
                        }
                        updated.apply()
                        sync.remember(record)
                        if (upload && manual && !record.dirty) prefs.edit()
                            .remove(TodoMigration.WELFARE_PENDING).remove(TodoMigration.WELFARE_CATALOG).commit()
                        WelfareHistory.capture(app, prefs)
                        prefs.edit().putLong(REFRESH, System.currentTimeMillis()).apply()
                        if (record.dirty) schedule(app)
                        else if (upload && manual) scheduler(app)?.cancel(JOB_ID)
                    }.onFailure { error ->
                        val message = when {
                            pat.isBlank() -> "请先在设置绑定可访问私有 mydiary 的 GitHub PAT"
                            error is WelfareSync.Conflict -> error.message.orEmpty()
                            error is GitHubClient.HttpError && error.status in listOf(401, 403, 404) ->
                                "GitHub 无法访问；请检查私有 mydiary 的 PAT 权限"
                            else -> "同步未完成 · 本机记录未丢失，可手动重试"
                        }
                        prefs.edit().putString(STATUS, message).apply()
                    }
                } finally {
                    active.set(false)
                    done()
                }
            }
        }
        return true
    }
}

internal class WelfareSyncJobService : JobService() {
    private var runningId: Int? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val prefs = getSharedPreferences("soul", MODE_PRIVATE)
        if (prefs.getBoolean(TodoMigration.WELFARE_PENDING, false) || !prefs.getBoolean(WelfareSyncJobs.DIRTY, false)) return false
        if (WelfareSyncJobs.remainingQuiet(prefs) > 0L) {
            Handler(Looper.getMainLooper()).post { WelfareSyncJobs.schedule(this) }
            return false
        }
        runningId = params.jobId
        val started = WelfareSyncJobs.run(this, upload = true, manual = false) {
            if (runningId == params.jobId) {
                runningId = null
                jobFinished(params, false)
            }
        }
        if (!started) {
            runningId = null
            Handler(Looper.getMainLooper()).postDelayed({ WelfareSyncJobs.schedule(this) }, 15_000L)
        }
        return started
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningId = null
        return false
    }
}
