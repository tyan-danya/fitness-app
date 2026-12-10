package com.dtyan.fitdiary.ui.sync

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.FitDiaryApp
import com.dtyan.fitdiary.data.sync.CachedPlanReports
import com.dtyan.fitdiary.data.sync.DiarySync
import com.dtyan.fitdiary.data.sync.FetchedReports
import com.dtyan.fitdiary.data.sync.SecretCipher
import com.dtyan.fitdiary.data.sync.SyncStore
import com.dtyan.fitdiary.export.examplePlan
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import com.google.common.truth.Truth.assertThat
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w360dp-h800dp-mdpi")
class AccountPlanUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cachedDailyPlanIsReadableOnceAndOnlyLegacyPackageRequiresConfirmation() {
        val app = ApplicationProvider.getApplicationContext<FitDiaryApp>()
        val container = app.container
        val store = SyncStore(app, object : SecretCipher {
            override fun encrypt(value: String) = value
            override fun decrypt(value: String) = value
        })
        runBlocking(Dispatchers.IO) { container.profiles.refreshSelection() }
        val athleteId = container.profiles.activeId.value
        val sync = DiarySync(app, container.database, container.backupManager, container.settings, store)
        val reportId = UUID.randomUUID().toString()
        store.connect(UUID.randomUUID().toString(), "test", "synthetic-session")
        store.setEnabled(false)
        val session = requireNotNull(store.session())
        val envelope = buildJsonObject {
            put("format", "fitdiary-plan-delivery/1")
            put("diaryId", container.settings.diaryId)
            put("athleteId", athleteId)
            put("plan", examplePlan())
        }
        val report = buildJsonObject {
            put("id", reportId)
            put("deviceId", session.deviceId)
            put("sourceSnapshotSha256", "a".repeat(64))
            put("createdAt", "2026-12-07T12:00:00Z")
            put("status", "ready")
            put("isStale", true)
            put("title", "Пример недели")
            put("body", envelope.toString())
        }
        val latest = buildJsonObject { put("reports", JsonArray(emptyList())) }
        val sessionId = "acb044d9-d250-496d-b595-3e830cc784f2"
        val original = examplePlan()
        val visit = JsonObject(original.getValue("templates").jsonArray.first().jsonObject +
            ("name" to JsonPrimitive("$sessionId | Лёгкое занятие")))
        val daily = JsonObject(original + mapOf(
            "key" to JsonPrimitive("daily-queue-20261210"), "strengthMode" to JsonPrimitive("sequence"),
            "name" to JsonPrimitive("План на 10 декабря"), "activities" to JsonArray(emptyList()),
            "templates" to JsonArray(listOf(visit)),
        ))
        fun dailyReport(forAthlete: Long) = JsonObject(report + mapOf(
            "id" to JsonPrimitive(UUID.randomUUID().toString()),
            "body" to JsonPrimitive(JsonObject(envelope + mapOf("athleteId" to JsonPrimitive(forAthlete), "plan" to daily)).toString()),
        ))
        val rows = listOf(report, dailyReport(athleteId), dailyReport(athleteId), dailyReport(athleteId + 1))
        store.cacheReportHistory(session, FetchedReports(latest, CachedPlanReports(reportId, rows)))
        compose.setContent { FitDiaryTheme { AccountPlansDialog(sync, onOpenSync = {}, onDismiss = {}) } }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Применить план").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Применить план").assertCountEquals(1)
        compose.onAllNodesWithText("План на 10 декабря").assertCountEquals(1)
        compose.onAllNodesWithText("Лёгкое занятие").assertCountEquals(1)
        compose.onAllNodesWithText(sessionId, substring = true).assertCountEquals(0)
        runBlocking(Dispatchers.IO) {
            assertThat(container.templateRepository.observeTemplates(athleteId).first()).isEmpty()
        }
        compose.onNodeWithText("Применить план").performScrollTo().performClick()
        compose.waitUntil(15_000) {
            runBlocking(Dispatchers.IO) { container.database.activityDao().getPlanByKey("example-week", athleteId) != null }
        }
        runBlocking(Dispatchers.IO) {
            assertThat(container.templateRepository.observeTemplates(athleteId).first()).isEmpty()
            assertThat(container.rollingWorkouts.observeUpcoming(athleteId).first().first().title)
                .isEqualTo("Пример силовой")
        }
    }
}
