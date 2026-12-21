package com.z2846852.mysoul

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class TodoTask(val id: String, val title: String, val done: Boolean = false)

internal object TodoTaskList {
    private const val MAX_TASKS = 1_500
    private const val MAX_TITLE = 280
    private val idPattern = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    private fun valid(tasks: List<TodoTask>): List<TodoTask> {
        require(tasks.size <= MAX_TASKS && tasks.map(TodoTask::id).distinct().size == tasks.size)
        require(tasks.all { idPattern.matches(it.id) && it.title.isNotBlank() && it.title.length <= MAX_TITLE })
        return tasks
    }

    fun read(raw: String): List<TodoTask> {
        val doc = JSONObject(raw)
        require(doc.getInt("schema") == 1)
        val rows = doc.getJSONArray("tasks")
        require(rows.length() <= MAX_TASKS)
        return valid(List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            TodoTask(row.getString("id"), row.getString("title"), row.getBoolean("done"))
        })
    }

    fun write(tasks: List<TodoTask>): String = JSONObject().put("schema", 1).put("tasks",
        JSONArray(valid(tasks).map { JSONObject().put("id", it.id).put("title", it.title).put("done", it.done) })
    ).toString()

    fun save(old: List<TodoTask>, id: String?, title: String): List<TodoTask> {
        val heading = title.trim()
        if (id == null) return valid(listOf(TodoTask(UUID.randomUUID().toString(), heading)) + old)
        require(old.any { it.id == id })
        return valid(old.map { if (it.id == id) it.copy(title = heading) else it })
    }
}

internal class TodoTaskStore(private val prefs: SharedPreferences) {
    companion object { private const val KEY = "todo_local_tasks_v1" }
    fun read(): List<TodoTask> = prefs.getString(KEY, null)?.let(TodoTaskList::read).orEmpty()
    private fun write(value: List<TodoTask>) = check(prefs.edit().putString(KEY, TodoTaskList.write(value)).commit())
    fun save(id: String?, title: String) = write(TodoTaskList.save(read(), id, title))
    fun toggle(id: String, done: Boolean) = write(read().map { if (it.id == id) it.copy(done = done) else it })
    fun remove(id: String) = write(read().filterNot { it.id == id })
}
