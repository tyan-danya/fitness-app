package com.dtyan.fitdiary.data.sync

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.export.BackupManager
import com.dtyan.fitdiary.export.examplePlan
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class DiarySyncTest {
    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var store: SyncStore
    private lateinit var sync: DiarySync
    private lateinit var api: Relay
    private lateinit var diaryId: String

    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.noBackupFilesDir, "private-sync").deleteRecursively()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        database.athleteDao().insert(Athlete(1, "Synthetic athlete"))
        val settings = SettingsStore(context)
        diaryId = settings.diaryId
        store = SyncStore(context, object : SecretCipher {
            override fun encrypt(value: String) = "protected:$value"
            override fun decrypt(value: String) = value.removePrefix("protected:")
        })
        store.connect(UUID.randomUUID().toString(), "test-user", "synthetic-session")
        api = Relay()
        sync = DiarySync(context, database, BackupManager(context, database, settings), settings, store, api)
    }
    @After fun teardown() { database.close() }
    private suspend fun send() {
        val session = store.session()!!
        sync.synchronize(session.accountId, session.generation)
    }

    private fun dailyReport(owner: Long, day: String, diary: String = diaryId,
                            device: String = store.session()!!.deviceId): JsonObject {
        val fixture = examplePlan()
        val template = fixture.getValue("templates").jsonArray.single().jsonObject
        val session = JsonObject(template + ("name" to JsonPrimitive("a0000000-0000-4000-8000-000000000001 | Зал")))
        val plan = JsonObject(fixture + mapOf("key" to JsonPrimitive("daily-queue-$day"),
            "strengthMode" to JsonPrimitive("sequence"), "templates" to JsonArray(listOf(session)), "activities" to JsonArray(emptyList())))
        val body = buildJsonObject {
            put("format", PlanDelivery.FORMAT); put("diaryId", diary); put("athleteId", owner); put("plan", plan)
        }
        return deliveredReport(device, body.toString())
    }

    @Test fun workerAutomaticallyInstallsOnlyLatestDailyPrescriptionForEachAddressedActiveAthlete() = runBlocking<Unit> {
        database.athleteDao().insert(Athlete(2, "Synthetic friend"))
        database.athleteDao().insert(Athlete(3, "Archived", isArchived = true))
        val rows = listOf(
            dailyReport(2, "20261208"), dailyReport(2, "20261210"), dailyReport(2, "20261209"),
            dailyReport(2, "20261212", diary = UUID.randomUUID().toString()),
            dailyReport(2, "20261212", device = UUID.randomUUID().toString()),
            dailyReport(3, "20261210"), dailyReport(4, "20261210"),
            deliveredReport(store.session()!!.deviceId, deliveryBody(diaryId)),
        )
        api.result = reportPage(rows)
        send()
        assertThat(database.activityDao().getPlans(1)).isEmpty()
        val saved = database.activityDao().getPlans(2).single()
        assertThat(saved.planKey).isEqualTo("daily-queue-20261210")
        assertThat(database.activityDao().getPlans(3)).isEmpty()
        assertThat(database.activityDao().getPlans(4)).isEmpty()
        send()
        assertThat(api.reportReads).isEqualTo(1)
        assertThat(database.activityDao().getPlans(2)).containsExactly(saved)
    }

    @Test fun failedDailyWriteRetriesCommittedCacheEvenWhenNextRequestFailsOrSyncWasDisabled() = runBlocking {
        val report = dailyReport(1, "20261210")
        api.result = reportPage(listOf(report))
        val sql = database.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_test_daily BEFORE INSERT ON activity_plans
            BEGIN SELECT RAISE(ABORT, 'Synthetic storage failure'); END""")
        assertThat(runCatching { send() }.isFailure).isTrue()
        assertThat(store.planReports().reports).containsExactly(report)
        assertThat(database.activityDao().getPlans(1)).isEmpty()
        sql.execSQL("DROP TRIGGER fail_test_daily")
        api.reportsFail = true
        store.setEnabled(false)
        send()
        assertThat(database.activityDao().getPlans(1)).isEmpty()
        store.setEnabled(true)
        assertThat(runCatching { send() }.exceptionOrNull()).isInstanceOf(UnknownHostException::class.java)
        assertThat(database.activityDao().getPlans(1).single().planKey).isEqualTo("daily-queue-20261210")
        api.reportsFail = false
        send()
        assertThat(store.status.value.planError).isNull()
        assertThat(database.activityDao().getPlans(1)).hasSize(1)
    }
    @Test fun responseLostAfterCommitRetriesTheSameBytesAndRequestId() = runBlocking {
        api.loseNextResponse = true
        try { send(); error("Expected lost response") } catch (_: IOException) { }
        assertThat(store.status.value.lastSyncedAt).isEqualTo(0)
        send()
        assertThat(api.puts).hasSize(2)
        assertThat(api.puts[0]).isEqualTo(api.puts[1])
        assertThat(api.revision).isEqualTo(1)
        assertThat(store.status.value.lastSyncedAt).isGreaterThan(0)
        assertThat(File(context.noBackupFilesDir, "private-sync/pending.zip").exists()).isFalse()
    }
    @Test fun backToBackWorkersReuseFreshReportsWithoutUploadingAnotherSnapshot() = runBlocking {
        send()
        send()
        assertThat(api.puts).hasSize(1)
        assertThat(api.reportReads).isEqualTo(1)
        assertThat(store.status.value.lastPlansAt).isGreaterThan(0)
        assertThat(store.reportsJson()).contains("Synthetic report")
    }
    @Test fun failingSnapshotCannotHideFreshlyReceivedReports() = runBlocking {
        api.loseNextResponse = true
        try { send(); error("Expected upload failure") } catch (_: IOException) { }
        assertThat(store.reportsJson()).contains("Synthetic report")
        assertThat(store.status.value.planRead).isEqualTo(PlanRead.IDLE)
        assertThat(store.status.value.planError).isNull()
        assertThat(store.status.value.message).isNotNull()
    }
    @Test fun failingReportReadPreservesCacheAndSuccessfulRetryClearsTheReadableError() = runBlocking {
        val session = store.session()!!
        store.cacheReports(session, """{"reports":[{"title":"Previous cached report"}]}""")
        store.planError(session, "Try again")
        api.reportsFail = true
        try { send(); error("Expected DNS failure") } catch (_: UnknownHostException) { }
        assertThat(store.status.value.planError).contains("адрес сервера")
        assertThat(store.status.value.planError).doesNotContain("synthetic.invalid")
        assertThat(store.status.value.planRead).isEqualTo(PlanRead.IDLE)
        assertThat(store.reportsJson()).contains("Previous cached report")
        api.reportsFail = false
        send()
        assertThat(store.status.value.planError).isNull()
        assertThat(store.reportsJson()).contains("Synthetic report")
    }
    @Test fun previousSessionWorkerDoesNotTouchNetworkAfterRelogin() = runBlocking {
        val old = store.session()!!
        store.clearSession()
        store.connect(old.accountId, old.username, "replacement-session")
        sync.synchronize(old.accountId, old.generation)
        assertThat(api.requests).isEqualTo(0)
    }
    @Test fun corruptTransportCopyIsRebuiltFromLocalDatabase() = runBlocking {
        api.loseNextResponse = true
        try { send() } catch (_: IOException) { }
        File(context.noBackupFilesDir, "private-sync/pending.zip").writeText("interrupted write")
        send()
        assertThat(store.status.value.lastSyncedAt).isGreaterThan(0)
        assertThat(api.puts).hasSize(2)
    }
    @Test fun cancelledWorkerDoesNotStartUploadAfterBlockingMetadataRead() = runBlocking {
        val worker = Job()
        api.onSnapshotRead = { worker.cancel() }
        try { withContext(worker) { send() } } catch (_: CancellationException) { }
        assertThat(api.puts).isEmpty()
    }

    private class Relay : SyncTransport {
        var revision = 0L
        var requests = 0
        var reportReads = 0
        var reportsFail = false
        var result: JsonObject? = null
        var loseNextResponse = false
        var onSnapshotRead: (() -> Unit)? = null
        val puts = mutableListOf<Triple<String?, String, Long?>>()
        private val receipts = mutableMapOf<String, JsonObject>()
        override fun request(method: String, path: String, token: String?, json: String?, file: File?,
                             revision: Long?, operationId: String?): JsonObject {
            requests++
            if (method == "GET" && path.startsWith("/reports")) {
                reportReads++
                if (reportsFail) throw UnknownHostException("Unable to resolve host synthetic.invalid")
                return result ?: Json.parseToJsonElement("""{"reports":[{"title":"Synthetic report","body":"Test only"}]}""").jsonObject
            }
            if (method == "GET" && path.endsWith("/snapshot")) {
                onSnapshotRead?.invoke()
                if (this.revision == 0L) throw SyncApiException(404, "not_found", "No snapshot")
                return buildJsonObject { put("revision", this@Relay.revision) }
            }
            check(method == "PUT" && file != null && operationId != null)
            // Optional cross-runtime contract artifact: this test database contains synthetic data only.
            System.getenv("FITDIARY_SYNC_FIXTURE_OUTPUT")?.let { output ->
                File(output).also { it.parentFile?.mkdirs() }.writeBytes(file.readBytes())
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            puts += Triple(operationId, hash, revision)
            receipts[operationId]?.let { return it }
            check(revision == this.revision)
            this.revision++
            val result = buildJsonObject { put("revision", this@Relay.revision); put("archiveSha256", hash) }
            receipts[operationId] = result
            if (loseNextResponse) { loseNextResponse = false; throw IOException("Synthetic response loss") }
            return result
        }
    }
}
