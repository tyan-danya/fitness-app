package com.dtyan.fitdiary.ui.home

import com.dtyan.fitdiary.data.db.ActivityPlan
import com.dtyan.fitdiary.data.db.WorkoutTemplate
import com.dtyan.fitdiary.export.PlanBundleExchange
import java.time.LocalDate

/** День плана недели на сегодня и, если силовая названа буквой программы, сама программа. */
data class TodayPlan(
    val planName: String,
    val dayOfWeek: Int,
    val morning: String,
    val strength: String,
    val home: String,
    val template: WorkoutTemplate?,
)

private val LOOKALIKES = mapOf('А' to 'A', 'В' to 'B', 'С' to 'C', 'Е' to 'E', 'К' to 'K', 'М' to 'M', 'Н' to 'H', 'О' to 'O', 'Р' to 'P', 'Т' to 'T', 'Х' to 'X')

/** «C: контролируемый жим…» и «A вечером…» дают метку C и A; «Отдых от силовой» метки не даёт. */
internal fun strengthLabel(strength: String): String? {
    val token = Regex("^\\s*([A-Za-zА-Яа-я0-9]{1,2})(?=[\\s:.—-])").find(strength)?.groupValues?.get(1) ?: return null
    return token.uppercase().map { LOOKALIKES[it] ?: it }.joinToString("")
}

/** Программа, чьё название начинается с той же метки: «C — контролируемый жим и тяга». Ровно одна, иначе null. */
internal fun matchTemplate(strength: String, templates: List<WorkoutTemplate>): WorkoutTemplate? {
    templates.singleOrNull { it.name.equals(strength.trim(), ignoreCase = true) }?.let { return it }
    val label = strengthLabel(strength) ?: return null
    return templates.filter { template -> strengthLabel(template.name) == label }.singleOrNull()
}

/** Resolve against the templates shipped with this plan when earlier revisions are still installed. */
internal fun planWeek(plans: List<ActivityPlan>, templates: List<WorkoutTemplate>): Map<Int, TodayPlan> {
    val latest = plans.maxByOrNull { it.id } ?: return emptyMap()
    val document = runCatching { PlanBundleExchange.parse(latest.documentJson) }.getOrNull() ?: return emptyMap()
    val names = document.templates.map { it.name }.toSet()
    val current = templates.filter { it.name in names }
    return document.week.associate { day ->
        val template = matchTemplate(day.strength, current) ?: matchTemplate(day.strength, templates)
        day.dayOfWeek to TodayPlan(document.name, day.dayOfWeek, day.morning, day.strength, day.home, template)
    }
}

internal fun todayPlan(plans: List<ActivityPlan>, templates: List<WorkoutTemplate>, date: LocalDate): TodayPlan? =
    planWeek(plans, templates)[date.dayOfWeek.value]
