package com.z2846852.mysoul

import java.time.LocalDate

/** Local calendar days, not UTC instants or deadlines. No schedule leaves the device by default. */
internal enum class PlanLane(val label: String) {
    ALL("全部"), TODAY("今天"), UPCOMING("以后"), INBOX("未安排")
}

internal object ActionPlan {
    fun captureDay(lane:PlanLane,today:LocalDate):String?=when(lane){
        PlanLane.TODAY->today.toString()
        PlanLane.UPCOMING->today.plusDays(1).toString()
        else->null
    }
    fun day(raw: String?): LocalDate? = raw?.let { LocalDate.parse(it) }

    fun caption(raw: String?, today: LocalDate): String {
        val date = day(raw) ?: return "未安排"
        return when {
            date < today -> "${date.monthValue}/${date.dayOfMonth} 计划 · 待续办"
            date == today -> "今天做"
            date == today.plusDays(1) -> "明天做"
            else -> "${date.year}/${date.monthValue}/${date.dayOfMonth} 计划"
        }
    }

    fun where(lane: PlanLane?, status: TodoStatus?, term: String, today: LocalDate): Pair<String,Array<String>> {
        val clauses = mutableListOf<String>(); val args = mutableListOf<String>()
        if (lane == null) {
            require(status != TodoStatus.OPEN)
            if (status == null) clauses += "status != 'OPEN'"
            else { clauses += "status = ?"; args += status.name }
        } else {
            clauses += "status = 'OPEN'"
            when(lane) {
                PlanLane.TODAY -> { clauses += "plan_day <= ?"; args += today.toString() }
                PlanLane.UPCOMING -> { clauses += "plan_day > ?"; args += today.toString() }
                PlanLane.INBOX -> clauses += "plan_day IS NULL"
                PlanLane.ALL -> Unit
            }
        }
        val search = term.trim()
        if (search.isNotEmpty()) {
            // Literal search, not SQL LIKE: % and _ are real characters. No SQLite JSON1 dependency.
            clauses += "(instr(lower(title_text),lower(?)) > 0 OR instr(lower(note_text),lower(?)) > 0)"
            args += search; args += search
        }
        return clauses.joinToString(" AND ") to args.toTypedArray()
    }
}
