package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class TodoStatus(val label: String) {
    OPEN("待办"), DONE("已完成"), CLOSED("未完成（不做了）")
}

internal data class TodoTask(
    val id: String, val title: String, val status: TodoStatus = TodoStatus.OPEN, val note: String = "",
    val createdAt: Long? = null, val updatedAt: Long? = null, val resolvedAt: Long? = null, val thinkSource: String? = null, val sourceKind:String = "correction", val cocoonSource: String? = null
)

internal data class TodoResult(val id: String, val task: TodoTask) {
    val path: String get() = "data/mytodo/action-results/v1/" + task.id + "/" + id + ".json"
    // Key order is a wire contract. An already committed byte-identical event is successful on retry.
    fun wire(): String = buildString {
        fun q(value: String) = JSONObject.quote(value)
        append("{\"schema\":1,\"type\":\"mytodo_action_history\",\"include_in_diary_analysis\":false")
        append(",\"event_id\":" + q(id) + ",\"task_id\":" + q(task.id))
        append(",\"event\":" + q(if (task.status == TodoStatus.OPEN) "reopened" else "result"))
        append(",\"status\":" + q(task.status.name.lowercase(java.util.Locale.ROOT)))
        append(",\"title\":" + q(task.title) + ",\"note\":" + q(task.note))
        append(",\"created_at_ms\":" + (task.createdAt?.toString() ?: "null"))
        append(",\"changed_at_ms\":" + (task.updatedAt?.toString() ?: "null"))
        task.thinkSource?.let { append(",\"think_source_kind\":" + q(task.sourceKind) + ",\"think_source_id\":" + q(it)) }
        task.cocoonSource?.let { append(",\"todo_source_kind\":\"cocoon\",\"todo_source_id\":" + q(it)) }
        append(",\"resolved_at_ms\":" + (task.resolvedAt?.toString() ?: "null") + "}")
    }
}

internal data class TodoState(val tasks: List<TodoTask> = emptyList(), val pending: List<TodoResult> = emptyList())

internal object TodoTaskList {
    const val MAX_TITLE = 280
    const val MAX_NOTE = 1_000

    private fun validTask(item: TodoTask): Boolean =
        ArchivePath.validId(item.id) && (item.cocoonSource == null || (item.thinkSource == null && item.id == cocoonId(item.cocoonSource))) && (item.thinkSource == null || (ActionBridge.valid(item.thinkSource) && ActionBridge.taskId(item.thinkSource,item.sourceKind) == item.id)) && item.title.isNotBlank() && item.title.length <= MAX_TITLE &&
            item.note.length <= MAX_NOTE && listOfNotNull(item.createdAt, item.updatedAt, item.resolvedAt).all { it > 0 } &&
            (item.status != TodoStatus.OPEN || item.resolvedAt == null) &&
            (item.createdAt == null || item.updatedAt == null || item.createdAt <= item.updatedAt) &&
            (item.resolvedAt == null || item.updatedAt == null || item.resolvedAt <= item.updatedAt)

    private fun checked(state: TodoState): TodoState {
        require(state.tasks.all(::validTask) && state.tasks.map(TodoTask::id).distinct().size == state.tasks.size)
        require(state.pending.all { ArchivePath.validId(it.id) && validTask(it.task) } &&
            state.pending.map(TodoResult::id).distinct().size == state.pending.size)
        return state
    }

    fun read(raw: String): TodoState {
        val doc = JSONObject(raw)
        val version = doc.getInt("schema")
        require(version in 1..2)
        val rows = doc.getJSONArray("tasks")
        val tasks = List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            if (version == 1) TodoTask(row.getString("id"), row.getString("title"),
                if (row.getBoolean("done")) TodoStatus.DONE else TodoStatus.OPEN)
            else task(row)
        }
        val events = if (version == 1) {
            // Old checkboxes never recorded dates. Queue a stable migration snapshot only for completed items.
            tasks.filter { it.status == TodoStatus.DONE }.map { TodoResult(it.id, it) }
        } else {
            val outbox = doc.getJSONArray("pending")
            List(outbox.length()) { i ->
                val x = outbox.getJSONObject(i)
                TodoResult(x.getString("id"), task(x.getJSONObject("task")))
            }
        }
        return checked(TodoState(tasks, events))
    }

    fun task(row: JSONObject): TodoTask {
        fun date(key: String): Long? = if (row.isNull(key)) null else row.getLong(key)
        return TodoTask(row.getString("id"), row.getString("title"), TodoStatus.valueOf(row.getString("status")),
            row.getString("note"), date("createdAt"), date("updatedAt"), date("resolvedAt"), if(row.isNull("thinkSource")) null else row.getString("thinkSource"),row.optString("sourceKind","correction"),if(row.isNull("cocoonSource")) null else row.getString("cocoonSource"))
    }

    fun json(t: TodoTask): JSONObject = JSONObject().put("id", t.id).put("title", t.title)
        .put("status", t.status.name).put("note", t.note).put("createdAt", t.createdAt ?: JSONObject.NULL)
        .put("updatedAt", t.updatedAt ?: JSONObject.NULL).put("resolvedAt", t.resolvedAt ?: JSONObject.NULL).apply { t.thinkSource?.let { put("thinkSource",it);put("sourceKind",t.sourceKind) }; t.cocoonSource?.let { put("cocoonSource",it) } }

    fun write(state: TodoState): String = JSONObject().put("schema", 2)
        .put("tasks", JSONArray(checked(state).tasks.map(::json)))
        .put("pending", JSONArray(state.pending.map { JSONObject().put("id", it.id).put("task", json(it.task)) })).toString()

    fun capture(state: TodoState, title: String, now: Long, id: String = UUID.randomUUID().toString()): TodoState =
        checked(state.copy(tasks = listOf(TodoTask(id, title.trim(), createdAt = now, updatedAt = now)) + state.tasks))

    fun cocoonId(card: String): String {
        require(card.isNotBlank())
        return UUID.nameUUIDFromBytes(("mytodo:cocoon:v1:" + card).toByteArray(Charsets.UTF_8)).toString()
    }

    fun captureCocoon(state: TodoState, card: String, title: String, now: Long): TodoState {
        val id = cocoonId(card)
        if (state.tasks.any { it.id == id } || (card.matches(Regex("[A-Za-z0-9_-]{1,100}")) && findLinked(state,"horizon:"+card,"node")!=null)) return state
        return checked(state.copy(tasks = listOf(TodoTask(id, title.trim(), createdAt = now, updatedAt = now, cocoonSource = card)) + state.tasks))
    }

    fun findLinked(state:TodoState,source:String,kind:String):TodoTask? =
        ActionBridge.linkedIds(source,kind).firstNotNullOfOrNull { id -> state.tasks.firstOrNull{it.id==id} }

    fun captureLinked(state:TodoState,source:String,title:String,now:Long,kind:String="correction"):TodoState {
        val id=ActionBridge.taskId(source,kind)
        if(findLinked(state,source,kind)!=null)return state
        return checked(state.copy(tasks=listOf(TodoTask(id,title.trim(),createdAt=now,updatedAt=now,thinkSource=source,sourceKind=kind))+state.tasks))
    }

    fun update(state: TodoState, id: String, title: String, note: String, status: TodoStatus, now: Long,
               eventId: () -> String = { UUID.randomUUID().toString() }): TodoState {
        val match = state.tasks.single { it.id == id }
        val heading = title.trim()
        val detail = note.trim()
        if (match.title == heading && match.note == detail && match.status == status) return state
        val time = maxOf(now, match.updatedAt ?: 0, match.createdAt ?: 0, match.resolvedAt ?: 0)
        require(time > 0)
        val new = match.copy(title = heading, status = status, note = detail, updatedAt = time, resolvedAt = when {
            status == TodoStatus.OPEN -> null
            match.status == status -> match.resolvedAt // Unknown older completion remains unknown.
            else -> time
        })
        val hasResult = status != TodoStatus.OPEN || match.status != TodoStatus.OPEN
        return checked(TodoState(state.tasks.map { if (it.id == id) new else it },
            if (hasResult) state.pending + TodoResult(eventId(), new) else state.pending))
    }

    fun acknowledge(state: TodoState, id: String): TodoState = checked(state.copy(pending = state.pending.filterNot { it.id == id }))

    fun removeOpen(state: TodoState, id: String): TodoState {
        require(state.tasks.single { it.id == id }.status == TodoStatus.OPEN)
        return checked(state.copy(tasks = state.tasks.filterNot { it.id == id }))
    }
}
