package com.dtyan.fitdiary.data.sync

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.data.repo.*
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AccountPlanImporterTest {
    private lateinit var database: AppDatabase
    private lateinit var templates: TemplateRepository
    private lateinit var activities: ActivityRepository
    private lateinit var plans: PlanBundleRepository
    private lateinit var store: SyncStore
    private lateinit var session: SyncSession
    private lateinit var report: JsonObject
    private var owner = 1L
    private var diary = TEST_DIARY

    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.noBackupFilesDir, "fitdiary-plan-reports.json").delete()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        database.athleteDao().insert(Athlete(1, "A")); database.athleteDao().insert(Athlete(2, "B"))
        templates = TemplateRepository(database)
        activities = ActivityRepository(database, clock = object : ActivityClock {
            override fun elapsedRealtime() = 0L
            override fun wallTimeMillis() = 1700000000000L
            override fun bootCount() = 1
        })
        plans = PlanBundleRepository(database, templates, activities)
        store = SyncStore(context, object : SecretCipher {
            override fun encrypt(value: String) = "protected:$value"
            override fun decrypt(value: String) = value.removePrefix("protected:")
        })
        store.connect(UUID.randomUUID().toString(), "synthetic", "synthetic-token")
        session = store.session()!!
        report = deliveredReport(session.deviceId)
        store.cacheReportHistory(session, FetchedReports(reportPage(listOf(report)), CachedPlanReports(report["id"]!!.jsonPrimitive.content, listOf(report))))
    }
    @After fun teardown() { database.close(); store.clearSession() }
    private fun importer(ownerRead: () -> Long = { owner }, diaryRead: () -> String = { diary }) =
        AccountPlanImporter(database, plans, store, diaryRead, ownerRead)

    @Test fun addressedStalePlanAppliesOfflineAndTwoConcurrentTapsDoNotDuplicate() = runBlocking {
        store.setEnabled(false) // Cached delivery does not need a network call or enabled worker.
        val importer = importer()
        val results = listOf(async(Dispatchers.Default) { importer.apply(report, session) },
            async(Dispatchers.Default) { importer.apply(report, session) }).awaitAll()
        assertThat(results.count { it }).isEqualTo(1)
        assertThat(plans.observePlans(1).first()).hasSize(1)
        assertThat(templates.observeTemplates(1).first()).isEmpty()
        val sequence = DeliveredStrengthQueue.from(plans.observePlans(1).first())!!
        val visit = sequence.visit(0, database.exerciseDao().getActiveOnce(), emptySet(), emptySet(), emptyList())
        assertThat(visit.title).isEqualTo("Пример силовой")
        assertThat(visit.items).hasSize(1)
        assertThat(templates.observeTemplates(2).first()).isEmpty()
        assertThat(activities.getAllEntries(1)).isEmpty()
        assertThat(database.workoutDao().getActiveOnce(1)).isNull()
    }

    @Test fun acceptingAnInstalledCalendarMovesItsStrengthSessionsIntoTheQueueOnlyOnce() = runBlocking {
        val legacy = PlanDelivery.parse(report.getValue("body").jsonPrimitive.content).plan
        plans.importPlan(legacy, 1)
        assertThat(DeliveredStrengthQueue.from(plans.observePlans(1).first())).isNull()
        assertThat(importer().apply(report, session)).isTrue()
        assertThat(importer().apply(report, session)).isFalse()
        assertThat(DeliveredStrengthQueue.from(plans.observePlans(1).first())?.key).isEqualTo(legacy.key)
        assertThat(templates.observeTemplates(1).first()).hasSize(1)
        assertThat(plans.observePlans(1).first()).hasSize(1)
    }

    @Test fun wrongProfileDiaryDeviceOrUncachedBodyCannotApply() = runBlocking {
        owner = 2
        assertThat(runCatching { importer().apply(report, session) }.isFailure).isTrue()
        owner = 1; diary = UUID.randomUUID().toString()
        assertThat(runCatching { importer().apply(report, session) }.isFailure).isTrue()
        diary = TEST_DIARY
        val otherDevice = JsonObject(report + ("deviceId" to JsonPrimitive(UUID.randomUUID().toString())))
        assertThat(runCatching { importer().apply(otherDevice, session) }.isFailure).isTrue()
        val otherBody = JsonObject(report + ("body" to JsonPrimitive(deliveryBody(athleteId = 2))))
        owner = 2
        assertThat(runCatching { importer().apply(otherBody, session) }.isFailure).isTrue()
        assertThat(plans.observePlans(1).first()).isEmpty()
        assertThat(plans.observePlans(2).first()).isEmpty()
    }

    @Test fun profileSwitchAfterWritesRollsBackWholeNestedImport() = runBlocking {
        var reads = 0
        val applier = importer(ownerRead = { if (++reads >= 3) 2L else 1L })
        assertThat(runCatching { applier.apply(report, session) }.isFailure).isTrue()
        assertThat(templates.observeTemplates(1).first()).isEmpty()
        assertThat(plans.observePlans(1).first()).isEmpty()
        assertThat(activities.getAllDefinitions(1)).isEmpty()
    }

    @Test fun restoredDiaryAfterWritesRollsBackAndLogoutInvalidatesCachedDelivery() = runBlocking {
        var reads = 0
        val applier = importer(diaryRead = { if (++reads >= 3) UUID.randomUUID().toString() else TEST_DIARY })
        assertThat(runCatching { applier.apply(report, session) }.isFailure).isTrue()
        assertThat(templates.observeTemplates(1).first()).isEmpty()
        var ownerReads = 0
        val logoutDuringImport = importer(ownerRead = { if (++ownerReads >= 3) store.clearSession(); 1L })
        assertThat(runCatching { logoutDuringImport.apply(report, session) }.isFailure).isTrue()
        assertThat(plans.observePlans(1).first()).isEmpty()
        assertThat(activities.getAllDefinitions(1)).isEmpty()
        assertThat(store.planReports(session).reports).isEmpty()
    }
}
