package com.dtyan.fitdiary.data.sync

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.export.BackupManager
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

    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.noBackupFilesDir, "private-sync").deleteRecursively()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        database.athleteDao().insert(Athlete(1, "Synthetic athlete"))
        val settings = SettingsStore(context)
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
                return Json.parseToJsonElement("""{"reports":[{"title":"Synthetic report","body":"Test only"}]}""").jsonObject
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
