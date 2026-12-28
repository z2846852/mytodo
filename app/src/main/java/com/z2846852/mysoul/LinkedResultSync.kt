package com.z2846852.mysoul

import android.content.Context
import com.z2846852.mykit.SecureStore
import java.util.concurrent.Executors

/** A Think handoff need not launch Todo Home to deliver an already opted-in result. */
internal object LinkedResultSync {
    private val io=Executors.newSingleThreadExecutor()
    fun resume(context:Context) {
        val app=context.applicationContext
        val prefs=app.getSharedPreferences("soul",Context.MODE_PRIVATE)
        if(app.packageName!=ActionBridge.TODO || (!prefs.getBoolean("todo_action_history_opt_in_v1",false) &&
            !prefs.getBoolean(TodoSyncProtocol.OPT_IN,false)))return
        io.execute {
            runCatching {
                val vault=SecureStore(app,"soul_vault","soul_token_v1")
                val token=vault.read("pat").orEmpty()
                if(token.isBlank())return@runCatching
                val tasks=TodoTaskStore(app)
                if(prefs.getBoolean("todo_action_history_opt_in_v1",false))runCatching{
                    val remote=TodoHistoryCloud(app,token)
                    drain(tasks,remote){prefs.getBoolean("todo_action_history_opt_in_v1",false) && vault.read("pat")==token}
                }
                if(prefs.getBoolean(TodoSyncProtocol.OPT_IN,false))TodoTaskCloud(app,token).sync(tasks){
                    prefs.getBoolean(TodoSyncProtocol.OPT_IN,false) && vault.read("pat")==token
                }
            }
            // A failed or interrupted batch remains in the local outbox.
        }
    }
    @Synchronized fun drain(store:TodoTaskStore,remote:TodoHistoryCloud,enabled:()->Boolean) {
        for(record in store.pending(20)) {
            if(!enabled())break
            remote.append(record)
            store.acknowledge(record.id)
        }
    }
}
