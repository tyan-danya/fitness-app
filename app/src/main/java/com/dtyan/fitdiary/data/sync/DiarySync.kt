package com.dtyan.fitdiary.data.sync

import android.content.Context
import androidx.room.InvalidationTracker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.AndroidActivityClock
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import com.dtyan.fitdiary.data.repo.TemplateRepository
import com.dtyan.fitdiary.export.BackupManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Phone -> private versioned mirror, server reports -> phone. Never restores a backup automatically. */
class DiarySync(
    private val context: Context,
    private val database: AppDatabase,
    private val backup: BackupManager,
    private val settings: SettingsStore,
    val store: SyncStore = SyncStore(context),
    private val api: SyncTransport = SyncApi(),
    plans: PlanBundleRepository = PlanBundleRepository(database, TemplateRepository(database),
        ActivityRepository(database, clock = AndroidActivityClock(context))),
) {
    private val dailyImporter = AccountPlanImporter(database, plans, store, { settings.diaryId })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val reportMutex = Mutex()
    private val connection = SyncConnection(context)
    val network = connection.link
    private var foregroundCheck: Job? = null
    private var lastAttempt = 0L
    private val work by lazy { WorkManager.getInstance(context) }
    private val directory get() = File(context.noBackupFilesDir, "private-sync").apply { mkdirs() }
    private var observing = false
    private val observer = object : InvalidationTracker.Observer(
        "athletes", "exercises", "workout_templates", "template_exercises", "workouts", "workout_sets",
        "workout_exercises", "meals", "weight_entries", "body_measurements", "activity_definitions",
        "activity_plans", "activity_entries", "favorite_exercises", "disliked_exercises",
    ) {
        override fun onInvalidated(tables: Set<String>) { scheduleSoon() }
    }

    @Synchronized fun start() {
        if (observing) return
        observing = true
        connection.observe { before, after ->
            val onlyFree = store.status.value.wifiOnly
            if (!after.allows(onlyFree)) cancelForegroundCheck()
            else if (!before.allows(onlyFree)) checkPlans(force = true)
        }
        scope.launch {
            database.invalidationTracker.addObserver(observer)
            settings.settings.drop(1).collect { scheduleSoon() }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            settings.exerciseRatingsRevision.drop(1).collect { scheduleSoon() }
        }
        scope.launch {
            reportMutex.withLock {
                val session = store.session() ?: return@withLock
                try {
                    dailyImporter.applyDailyFromCache(session)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { store.planError(session, syncFailureMessage(error)) }
            }
        }
        schedulePeriodic()
        scheduleSoon()
    }
    suspend fun login(username: String, password: String) = withContext(Dispatchers.IO) {
        require(username.isNotBlank() && password.isNotEmpty()) { "Укажите логин и пароль" }
        val result = api.request("POST", "/auth/login", json = buildJsonObject {
            put("username", username.trim()); put("password", password)
        }.toString())
        val token = result.getValue("accessToken").jsonPrimitive.content
        try {
            store.connect(result.getValue("accountId").jsonPrimitive.content,
                result["username"]?.jsonPrimitive?.content ?: username.trim(), token)
        } catch (error: Exception) {
            runCatching { api.request("POST", "/auth/logout", token) }
            throw error
        }
        schedulePeriodic(); scheduleSoon(immediate = true); checkPlans(force = true)
    }
    suspend fun logout() {
        val session = store.session()
        cancelForegroundCheck()
        store.clearSession()
        work.cancelAllWorkByTag(TAG)
        if (session != null) withContext(Dispatchers.IO) {
            runCatching { api.request("POST", "/auth/logout", session.token) }
        }
    }
    /** Never silently upload a newly restored diary under the existing account. */
    suspend fun <T> restoreLocally(restore: suspend () -> T): T {
        enable(false)
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                File(directory, "pending.json").delete()
                File(directory, "pending.zip").delete()
                store.message(store.session(), "После восстановления синхронизация выключена. Проверьте дневник и включите её в настройках.")
                restore()
            }
        }
    }
    fun enable(value: Boolean) {
        store.setEnabled(value)
        if (value) { schedulePeriodic(); scheduleSoon(immediate = true); checkPlans(force = true) }
        else { cancelForegroundCheck(); work.cancelAllWorkByTag(TAG) }
    }
    fun wifiOnly(value: Boolean) {
        store.setWifiOnly(value)
        cancelForegroundCheck()
        work.cancelAllWorkByTag(TAG)
        schedulePeriodic(); scheduleSoon(); checkPlans(force = true)
    }

    /** Foreground inbox reads are lightweight: no archive upload and no wait for the backup queue. */
    @Synchronized fun checkPlans(force: Boolean = false) {
        val status = store.status.value
        if (!status.signedIn || !status.enabled || !network.value.allows(status.wifiOnly)) return
        if (foregroundCheck?.isActive == true || status.planRead == PlanRead.CHECKING) return
        val now = System.currentTimeMillis()
        if (!force && (recent(lastAttempt, now) || status.planError == null && recent(status.lastPlansAt, now))) return
        val session = store.session() ?: return
        lastAttempt = now
        store.setPlanRead(session, PlanRead.QUEUED)
        foregroundCheck = scope.launch {
            try {
                readReports(session, force, status.reportsVersion)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* readReports records the reason for the inbox. */ }
        }
    }

    @Synchronized private fun cancelForegroundCheck() {
        foregroundCheck?.cancel()
        foregroundCheck = null
        lastAttempt = 0
        if (store.status.value.planRead == PlanRead.QUEUED)
            store.session()?.let { store.setPlanRead(it, PlanRead.IDLE) }
    }

    private fun recent(stamp: Long, now: Long = System.currentTimeMillis()): Boolean =
        stamp > 0 && now - stamp in 0L until PLAN_FRESH_MS

    private suspend fun readReports(session: SyncSession, force: Boolean = false, requestedVersion: Long? = null) {
        reportMutex.withLock {
            if (!current(session)) return
            val status = store.status.value
            val refreshedWhileQueued = requestedVersion != null && requestedVersion != status.reportsVersion
            val previous = store.planReports(session)
            val useCache = previous.inboxVersion == ReportHistory.INBOX_VERSION && (!force || refreshedWhileQueued) &&
                recent(status.lastPlansAt) && status.planError == null
            store.setPlanRead(session, PlanRead.CHECKING)
            try {
                if (!useCache) {
                    val reports = try {
                        val nutrition = AccountNutritionImporter(database, store, session) { settings.diaryId }
                        val fetched = ReportHistory.fetch(session.deviceId, previous, onNutrition = nutrition::collect) { path ->
                            currentCoroutineContext().ensureActive()
                            require(current(session)) { "Подключение изменилось" }
                            api.request("GET", path, session.token)
                        }
                        nutrition.commit()
                        fetched
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        if (error !is SyncApiException || error.statusCode != 401) {
                            // The cache may have been committed before a process death or Room write failure.
                            try { dailyImporter.applyDailyFromCache(session) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (local: Exception) { error.addSuppressed(local) }
                        }
                        throw error
                    }
                    currentCoroutineContext().ensureActive()
                    if (current(session)) store.cacheReportHistory(session, reports)
                }
                dailyImporter.applyDailyFromCache(session)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (current(session)) {
                    if (error is SyncApiException && error.statusCode == 401) store.expireSession(session)
                    else store.planError(session, syncFailureMessage(error))
                }
                throw error
            } finally {
                store.setPlanRead(session, PlanRead.IDLE)
            }
        }
    }

    fun scheduleSoon(immediate: Boolean = false) {
        if (!store.status.value.enabled) return
        val session = store.session() ?: return
        val request = OneTimeWorkRequestBuilder<DiarySyncWorker>()
            .setInputData(workDataOf("accountId" to session.accountId, "generation" to session.generation))
            .setConstraints(constraints()).addTag(TAG)
            .setInitialDelay(if (immediate) 0 else 20, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        store.uploadQueued(session)
        val policy = if (immediate && !store.status.value.busy) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        work.enqueueUniqueWork("$TAG-soon", policy, request)
    }
    private fun constraints() = Constraints.Builder().setRequiredNetworkType(
        if (store.status.value.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
    ).build()
    private fun schedulePeriodic() {
        if (!store.status.value.enabled) return
        val session = store.session() ?: return
        val request = PeriodicWorkRequestBuilder<DiarySyncWorker>(15, TimeUnit.MINUTES)
            .setInputData(workDataOf("accountId" to session.accountId, "generation" to session.generation))
            .setConstraints(constraints()).addTag(TAG).build()
        work.enqueueUniquePeriodicWork("$TAG-periodic", ExistingPeriodicWorkPolicy.UPDATE, request)
    }
    private fun current(session: SyncSession) = store.isCurrent(session) && store.status.value.enabled
    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun synchronize(accountId: String, generation: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val session = store.session() ?: return@withLock
            if (session.accountId != accountId || session.generation != generation || !current(session)) return@withLock
            store.setBusy(session, true)
            try {
                // A large or rejected snapshot must not prevent delivery of an already published plan.
                // Conversely, a bad report must not prevent a healthy diary upload.
                val reportFailure = try {
                    readReports(session)
                    null
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    if (!current(session)) throw error
                    error
                }
                currentCoroutineContext().ensureActive()
                if (!current(session)) return@withLock
                // Persist upload bytes + request identity. A lost response can be retried without duplicating versions.
                val pending = File(directory, "pending.json")
                val archive = File(directory, "pending.zip")
                var envelope = if (pending.isFile && archive.isFile) runCatching {
                    Json.parseToJsonElement(pending.readText()).jsonObject
                }.getOrNull() else null
                if (envelope?.get("accountId")?.jsonPrimitive?.content != session.accountId ||
                    envelope?.get("deviceId")?.jsonPrimitive?.content != session.deviceId) {
                    envelope = null; pending.delete(); archive.delete()
                }
                // An interrupted local write must not block every future sync. Only discard the
                // transport copy; Room and its source media remain the source of truth.
                if (envelope != null && runCatching {
                    digest(archive) == envelope.getValue("archiveSha256").jsonPrimitive.content &&
                        envelope.getValue("revision").jsonPrimitive.long >= 0 &&
                        UUID.fromString(envelope.getValue("operationId").jsonPrimitive.content) != null &&
                        envelope.getValue("fingerprint").jsonPrimitive.content.length == 64
                }.getOrDefault(false).not()) {
                    envelope = null; pending.delete(); archive.delete()
                }
                if (envelope == null) {
                    backup.writeArchive(archive)
                    val fingerprint = SnapshotFingerprint.of(archive)
                    currentCoroutineContext().ensureActive()
                    if (!current(session)) return@withLock
                    if (fingerprint != store.fingerprint(session)) {
                        val revision = try {
                            api.request("GET", "/devices/${session.deviceId}/snapshot", session.token)
                                .getValue("revision").jsonPrimitive.long
                        } catch (error: SyncApiException) { if (error.statusCode == 404) 0L else throw error }
                        currentCoroutineContext().ensureActive()
                        envelope = buildJsonObject {
                            put("accountId", session.accountId); put("deviceId", session.deviceId)
                            put("fingerprint", fingerprint); put("revision", revision)
                            put("operationId", UUID.randomUUID().toString()); put("archiveSha256", digest(archive))
                        }
                        val temporary = File(directory, "pending.json.tmp")
                        temporary.writeText(envelope.toString())
                        check(temporary.renameTo(pending)) { "Не удалось сохранить очередь отправки" }
                    } else archive.delete()
                }
                val upload = envelope
                if (upload != null && current(session)) {
                    currentCoroutineContext().ensureActive()
                    // Mutation rechecks identity immediately before acquiring a network connection.
                    require(digest(archive) == upload.getValue("archiveSha256").jsonPrimitive.content) {
                        "Файл в очереди отправки повреждён"
                    }
                    val result = try {
                        api.request("PUT", "/devices/${session.deviceId}/snapshot", session.token,
                            file = archive, revision = upload.getValue("revision").jsonPrimitive.long,
                            operationId = upload.getValue("operationId").jsonPrimitive.content)
                    } catch (error: SyncApiException) {
                        if (error.statusCode == 409 && error.errorCode in setOf("revision_conflict", "idempotency_conflict")) {
                            pending.delete(); archive.delete()
                        }
                        throw error
                    }
                    result["archiveSha256"]?.jsonPrimitive?.content?.let {
                        require(it == upload.getValue("archiveSha256").jsonPrimitive.content) { "Не совпала проверка снимка" }
                    }
                    currentCoroutineContext().ensureActive()
                    if (!current(session)) return@withLock
                    store.uploaded(session, upload.getValue("fingerprint").jsonPrimitive.content,
                        result.getValue("revision").jsonPrimitive.long, result["sha256"]?.jsonPrimitive?.content)
                    pending.delete(); archive.delete()
                }
                if (current(session)) {
                    currentCoroutineContext().ensureActive()
                    reportFailure?.let { throw it }
                    store.message(session, null)
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                if (error is SyncApiException && error.statusCode == 401) {
                    store.expireSession(session)
                } else store.message(session, syncFailureMessage(error))
                throw error
            } finally { store.setBusy(session, false) }
        }
    }
    companion object {
        const val TAG = "private-diary-sync"
        private const val PLAN_FRESH_MS = 60_000L
    }
}

class DiarySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val account = inputData.getString("accountId") ?: return Result.success()
        val generation = inputData.getString("generation") ?: return Result.success()
        return try {
            applicationContext.appContainer.diarySync.synchronize(account, generation)
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: SyncApiException) {
            if (error.statusCode == 429 || error.statusCode >= 500 ||
                (error.statusCode == 409 && error.errorCode in setOf("revision_conflict", "idempotency_conflict"))) Result.retry() else Result.failure()
        } catch (_: IOException) { Result.retry()
        } catch (_: Exception) { Result.failure() }
    }
}
