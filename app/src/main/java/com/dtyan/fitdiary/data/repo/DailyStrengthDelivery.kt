package com.dtyan.fitdiary.data.repo

import com.dtyan.fitdiary.data.db.ActivityPlan
import com.dtyan.fitdiary.export.PlanBundleExchange
import com.dtyan.fitdiary.export.PlanBundlePreview
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Daily revisions have sortable dates and persistent session IDs independent of the revision. */
object DailyStrengthDelivery {
    const val PREFIX = "daily-queue-"
    private val revision = Regex("daily-queue-([0-9]{8})(?:-[0-9]{3})?")
    private val separator = " | "

    fun sessionId(name: String): String? {
        if (separator !in name || name.substringAfter(separator).isBlank()) return null
        val id = name.substringBefore(separator)
        val parsed = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
        return id.takeIf { parsed.toString() == id && parsed != UUID(0, 0) }
    }

    fun displayTitle(name: String): String =
        if (sessionId(name) != null) name.substringAfter(separator).trim() else name

    internal fun readStored(row: ActivityPlan): PlanBundlePreview? {
        if (!row.planKey.startsWith(PREFIX)) return null
        val plan = runCatching { PlanBundleExchange.parse(row.documentJson) }.getOrNull() ?: return null
        return plan.takeIf { it.key == row.planKey && isDaily(it) }
    }

    fun latest(plans: List<ActivityPlan>): PlanBundlePreview? =
        plans.asSequence().filter { it.planKey.startsWith(PREFIX) }.sortedByDescending { it.planKey }
            .mapNotNull(::readStored).firstOrNull()

    fun isDaily(plan: PlanBundlePreview): Boolean {
        val day = revision.matchEntire(plan.key)?.groupValues?.get(1) ?: return false
        if (runCatching { LocalDate.parse(day, DateTimeFormatter.BASIC_ISO_DATE) }.isFailure) return false
        if (!plan.sequentialStrength || plan.templates.size !in 1..3 || plan.activities.isNotEmpty()) return false
        val ids = plan.templates.mapNotNull { sessionId(it.name) }
        return ids.size == plan.templates.size && ids.distinct().size == ids.size
    }
}
