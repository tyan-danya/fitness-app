package com.dtyan.fitdiary.data.sync

import com.dtyan.fitdiary.export.PlanBundleExchange
import com.dtyan.fitdiary.export.PlanBundlePreview
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import kotlinx.serialization.json.*
import java.util.UUID

data class DeliveredPlan(val diaryId: String, val athleteId: Long, val plan: PlanBundlePreview)

/** Authenticated daily prescriptions may update the addressed profile's queue during sync. */
object PlanDelivery {
    const val FORMAT = "fitdiary-plan-delivery/1"
    fun isDelivery(body: String): Boolean = runCatching {
        Json.parseToJsonElement(body).jsonObject["format"]?.jsonPrimitive?.content == FORMAT
    }.getOrDefault(false)

    fun parse(body: String): DeliveredPlan {
        require(body.toByteArray(Charsets.UTF_8).size <= 512 * 1024) { "Слишком большой план" }
        val root = Json.parseToJsonElement(body).jsonObject
        require(root.keys == setOf("format", "diaryId", "athleteId", "plan")) { "Неверный формат доставки плана" }
        require(root["format"]?.jsonPrimitive?.content == FORMAT) { "Неизвестный формат доставки плана" }
        val diary = root["diaryId"]?.jsonPrimitive
        require(diary?.isString == true) { "План не содержит адрес дневника" }
        val id = runCatching { UUID.fromString(diary.content) }.getOrNull()
        require(id != null && id.toString() == diary.content && id != UUID(0, 0)) { "Неверный адрес дневника" }
        val athlete = root["athleteId"]?.jsonPrimitive
        require(athlete != null && !athlete.isString && (athlete.longOrNull ?: 0) > 0) { "Неверный профиль плана" }
        return DeliveredPlan(diary.content, athlete.long, PlanBundleExchange.parse(root.getValue("plan").jsonObject.toString()))
    }
}

data class CachedPlanReports(
    val headId: String? = null,
    val reports: List<JsonObject> = emptyList(),
    val truncated: Boolean = false,
    val dailyPriority: Boolean = false,
    // Cursors written by 1.19 and earlier skipped nutrition reports. Replay history once on upgrade.
    val nutritionRead: Boolean = false,
)
data class FetchedReports(val latest: JsonObject, val plans: CachedPlanReports)

/** Page through the initial history, then only through new reports on later polls. */
object ReportHistory {
    const val MAX_PLANS = 100
    const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    private data class CachedRow(val id: String, val report: JsonObject, val bytes: Int, val owner: Pair<String, Long>?)
    private data class Revision(val key: String, val reportId: String)

    suspend fun fetch(deviceId: String, previous: CachedPlanReports,
                      onNutrition: suspend (JsonObject) -> Unit = {},
                      get: suspend (String) -> JsonObject): FetchedReports {
        require(UUID.fromString(deviceId).toString() == deviceId)
        var cursor: String? = null
        val cursors = mutableSetOf<String>()
        val cutoff = previous.headId.takeUnless { !previous.nutritionRead || previous.truncated && !previous.dailyPriority }
        val found = mutableListOf<CachedRow>()
        val seen = mutableSetOf<String>()
        val newest = mutableMapOf<Pair<String, Long>, Revision>()
        var bytes = 0
        var truncated = previous.truncated
        fun retain(id: String, row: JsonObject) {
            if (!seen.add(id)) return
            val body = row["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val delivery = runCatching { PlanDelivery.parse(body) }.getOrNull()?.takeIf { DailyStrengthDelivery.isDaily(it.plan) }
            val owner = delivery?.let { it.diaryId to it.athleteId }
            if (delivery != null && owner != null) {
                val current = newest[owner]
                if (current == null || delivery.plan.key > current.key) newest[owner] = Revision(delivery.plan.key, id)
            }
            val size = row.toString().toByteArray(Charsets.UTF_8).size + 1
            bytes += size
            found += CachedRow(id, row, size, owner)
            while (found.size > MAX_PLANS || bytes > MAX_CACHE_BYTES - 1024) {
                // Keep chronological order. First evict the oldest row that is not an owner's latest
                // prescription. If the prescriptions alone exceed the hard limit, keep the most recent reports.
                val ordinary = found.indexOfLast { it.owner == null || newest[it.owner]?.reportId != it.id }
                bytes -= found.removeAt(if (ordinary >= 0) ordinary else found.lastIndex).bytes
                truncated = true
            }
        }
        var latest: JsonObject? = null
        var head: String? = null
        var finished = false
        var pageCount = 0
        while (!finished) {
                require(++pageCount <= 1000) { "История разборов слишком велика" }
                val page = get("/reports?deviceId=$deviceId" + (cursor?.let { "&before=$it" } ?: ""))
                if (latest == null) latest = page
                val rows = page["reports"]?.jsonArray ?: error("Сервер не вернул список разборов")
                require(rows.size <= 10) { "Слишком большая страница разборов" }
                if (head == null) head = rows.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                var reachedPrevious = false
                rows.forEach { value ->
                    val row = value.jsonObject
                    val id = row["id"]?.jsonPrimitive?.contentOrNull
                    if (id != null && id == cutoff) reachedPrevious = true
                    if (!reachedPrevious && id != null && row["deviceId"]?.jsonPrimitive?.contentOrNull == deviceId) {
                        val body = row["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        when {
                            // Apply newest first, before advancing the cursor. If the next page fails,
                            // replay is safe because only identical, still-pending meals can be updated.
                            NutritionDelivery.isDelivery(body) -> onNutrition(row)
                            PlanDelivery.isDelivery(body) -> retain(id, row)
                        }
                    }
                }
                val next = page["nextCursor"]?.jsonPrimitive?.contentOrNull
                finished = reachedPrevious || next == null
                if (!finished) {
                    require(UUID.fromString(next).toString() == next && cursors.add(next!!)) { "Сервер повторил страницу разборов" }
                    cursor = next
                }
        }
        previous.reports.forEach { row -> row["id"]?.jsonPrimitive?.contentOrNull?.let { retain(it, row) } }
        return FetchedReports(requireNotNull(latest), CachedPlanReports(head ?: previous.headId,
            found.map { it.report }, truncated, dailyPriority = true, nutritionRead = true))
    }
}
