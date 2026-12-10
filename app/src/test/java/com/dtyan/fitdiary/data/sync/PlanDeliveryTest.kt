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

    @Test fun truncatedLegacyCacheRescansOnceAndKeepsLatestRevisionForEachDiaryAndAthlete() = runBlocking {
        val device = UUID.randomUUID().toString()
        val otherDiary = UUID.randomUUID().toString()
        val fixture = examplePlan()
        val template = fixture.getValue("templates").jsonArray.single().jsonObject
        val session = JsonObject(template + ("name" to JsonPrimitive("a0000000-0000-4000-8000-000000000001 | Зал")))
        fun daily(day: String, diary: String = TEST_DIARY, athlete: Long = 1): JsonObject {
            val plan = JsonObject(fixture + mapOf("key" to JsonPrimitive("daily-queue-$day"), "strengthMode" to JsonPrimitive("sequence"),
                "activities" to JsonArray(emptyList()), "templates" to JsonArray(listOf(session))))
            return deliveredReport(device, buildJsonObject {
                put("format", PlanDelivery.FORMAT); put("diaryId", diary); put("athleteId", athlete); put("plan", plan)
            }.toString())
        }
        val ordinary = List(100) { deliveredReport(device) }
        val olderRevision = daily("20261210")
        val malformed = daily("20260230", athlete = 3)
        val required = listOf(daily("20261210-001"), daily("20261209", athlete = 2), daily("20261208", otherDiary))
        val pages = (ordinary + olderRevision + malformed + required).chunked(10)
        val legacy = CachedPlanReports(ordinary.first().getValue("id").jsonPrimitive.content, ordinary, truncated = true)
        var pageIndex = 0
        val updated = ReportHistory.fetch(device, legacy) {
            val rows = pages[pageIndex++]
            reportPage(rows, if (pageIndex < pages.size) rows.last().getValue("id").jsonPrimitive.content else null)
        }
        assertThat(pageIndex).isEqualTo(pages.size)
        assertThat(updated.plans.reports).containsExactlyElementsIn(ordinary.take(97) + required).inOrder()
        val incremental = ReportHistory.fetch(device, updated.plans) { path ->
            assertThat(path).doesNotContain("before=")
            reportPage(ordinary.take(10), ordinary[9].getValue("id").jsonPrimitive.content)
        }
        assertThat(incremental.plans).isEqualTo(updated.plans)

        // A new page of larger ordinary deliveries can also exhaust the byte limit well before 100 rows.
        val padded = deliveryBody() + " ".repeat(95_000)
        val largePages = List(95) { deliveredReport(device, padded) }.chunked(10)
        pageIndex = 0
        val byteLimited = ReportHistory.fetch(device, updated.plans) {
            val rows = largePages[pageIndex++]
            reportPage(rows, if (pageIndex < largePages.size) rows.last().getValue("id").jsonPrimitive.content else null)
        }
        val retainedLarge = byteLimited.plans.reports.count { it.getValue("body").jsonPrimitive.content == padded }
        assertThat(retainedLarge).isLessThan(95)
        assertThat(byteLimited.plans.reports.takeLast(required.size)).containsExactlyElementsIn(required).inOrder()
        assertThat(byteLimited.plans.truncated).isTrue()
    }
}
