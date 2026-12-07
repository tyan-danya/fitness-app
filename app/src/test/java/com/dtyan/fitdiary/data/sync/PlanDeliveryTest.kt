package com.dtyan.fitdiary.data.sync

import com.dtyan.fitdiary.export.examplePlan
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Test
import java.io.IOException
import java.util.UUID

internal const val TEST_DIARY = "11111111-2222-4333-8444-555555555555"
internal fun deliveryBody(diaryId: String = TEST_DIARY, athleteId: Long = 1) = buildJsonObject {
    put("format", PlanDelivery.FORMAT); put("diaryId", diaryId); put("athleteId", athleteId); put("plan", examplePlan())
}.toString()
internal fun deliveredReport(deviceId: String, body: String = deliveryBody(), id: String = UUID.randomUUID().toString()) = buildJsonObject {
    put("id", id); put("deviceId", deviceId); put("sourceSnapshotSha256", "a".repeat(64)); put("sourceSnapshotRevision", 1)
    put("title", "Synthetic delivered plan"); put("body", body); put("createdAt", "2026-12-01T12:00:00.000Z")
    put("status", "ready"); put("isStale", true)
}
internal fun reportPage(rows: List<JsonObject>, next: String? = null) = buildJsonObject {
    put("reports", JsonArray(rows)); put("nextCursor", next)
}

class PlanDeliveryTest {
    @Test fun requiresExplicitCanonicalDiaryAndNumericOwnerAndRejectsUnaddressedBundle() {
        val parsed = PlanDelivery.parse(deliveryBody())
        assertThat(parsed.diaryId).isEqualTo(TEST_DIARY)
        assertThat(parsed.athleteId).isEqualTo(1L)
        val root = Json.parseToJsonElement(deliveryBody()).jsonObject
        listOf(examplePlan(), JsonObject(root - "diaryId"), JsonObject(root + ("diaryId" to JsonPrimitive(UUID(0, 0).toString()))),
            JsonObject(root + ("athleteId" to JsonPrimitive("1"))), JsonObject(root + ("athleteId" to JsonPrimitive(0))),
            JsonObject(root + ("actualResults" to JsonArray(emptyList())))).forEach {
            assertThat(runCatching { PlanDelivery.parse(it.toString()) }.isFailure).isTrue()
        }
    }

    @Test fun firstSyncFindsPlanOlderThanTenThenIncrementalSyncKeepsIt() = runBlocking {
        val device = UUID.randomUUID().toString()
        val first = (1..10).map { deliveredReport(device, body = "Ordinary text") }
        val oldPlan = deliveredReport(device)
        val cursor = first.last().getValue("id").jsonPrimitive.content
        val paths = mutableListOf<String>()
        val initial = ReportHistory.fetch(device, CachedPlanReports()) { path ->
            paths += path
            if ("before=" in path) reportPage(listOf(oldPlan)) else reportPage(first, cursor)
        }
        assertThat(paths).hasSize(2)
        assertThat(initial.latest["reports"]!!.jsonArray).hasSize(10)
        assertThat(initial.plans.reports).containsExactly(oldPlan)
        val newer = deliveredReport(device, body = "Another ordinary analysis")
        paths.clear()
        val next = ReportHistory.fetch(device, initial.plans) { path -> paths += path; reportPage(listOf(newer) + first.take(9), cursor) }
        assertThat(paths).hasSize(1)
        assertThat(next.plans.reports).containsExactly(oldPlan)
        assertThat(next.plans.headId).isEqualTo(newer.getValue("id").jsonPrimitive.content)
    }

    @Test fun malformedCursorAndInterruptedHistoryDoNotReturnPartialSuccess() = runBlocking {
        val device = UUID.randomUUID().toString()
        val plan = deliveredReport(device)
        val cursor = UUID.randomUUID().toString()
        assertThat(runCatching { ReportHistory.fetch(device, CachedPlanReports()) { reportPage(listOf(plan), cursor) } }.isFailure).isTrue()
        var calls = 0
        assertThat(runCatching { ReportHistory.fetch(device, CachedPlanReports()) {
            if (++calls > 1) throw IOException("Synthetic offline") else reportPage(listOf(plan), cursor)
        } }.isFailure).isTrue()
        assertThat(calls).isEqualTo(2)
    }

    @Test fun boundsRetainedPlansWhileFinishingInitialHistory() = runBlocking {
        val device = UUID.randomUUID().toString()
        var page = 0
        val result = ReportHistory.fetch(device, CachedPlanReports()) {
            page++
            reportPage((1..10).map { deliveredReport(device) }, if (page < 12) UUID.randomUUID().toString() else null)
        }
        assertThat(page).isEqualTo(12)
        assertThat(result.plans.reports).hasSize(100)
        assertThat(result.plans.truncated).isTrue()
    }

    @Test fun foreignDevicePlanIsNotCachedAndLegacyTextWithoutIdRemainsReadable() = runBlocking {
        val device = UUID.randomUUID().toString()
        val text = buildJsonObject { put("title", "Legacy"); put("body", "Synthetic report") }
        val result = ReportHistory.fetch(device, CachedPlanReports()) { reportPage(listOf(text, deliveredReport(UUID.randomUUID().toString()))) }
        assertThat(result.plans.reports).isEmpty()
        assertThat(result.latest["reports"]!!.jsonArray.first()).isEqualTo(text)
    }
}
