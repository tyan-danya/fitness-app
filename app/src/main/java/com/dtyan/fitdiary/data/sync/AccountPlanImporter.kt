package com.dtyan.fitdiary.data.sync

import androidx.room.withTransaction
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Explicit owner + transaction guards: a queued click cannot apply to a newly selected profile. */
class AccountPlanImporter(
    private val database: AppDatabase,
    private val plans: PlanBundleRepository,
    private val store: SyncStore,
    private val diaryId: () -> String,
    private val activeAthleteId: () -> Long,
) {
    suspend fun apply(report: JsonObject, session: SyncSession): Boolean {
        val delivery = PlanDelivery.parse(report["body"]?.jsonPrimitive?.contentOrNull.orEmpty())
        fun guard() {
            require(store.isCurrent(session)) { "Учётная запись изменилась. Откройте план заново." }
            require(report["deviceId"]?.jsonPrimitive?.contentOrNull == session.deviceId) { "План предназначен для другого телефона" }
            require(delivery.diaryId == diaryId()) { "План предназначен для другого дневника" }
            require(delivery.athleteId == activeAthleteId()) { "Выберите профиль, которому адресован план" }
            val cached = store.planReports(session).reports.firstOrNull {
                it["id"] == report["id"] && it["body"] == report["body"] &&
                    it["deviceId"] == report["deviceId"] && it["sourceSnapshotSha256"] == report["sourceSnapshotSha256"]
            }
            require(cached != null) { "План больше не доступен в этой учётной записи. Обновите список." }
        }
        guard()
        return database.withTransaction {
            guard()
            currentCoroutineContext().ensureActive()
            val added = plans.applyToQueue(delivery.plan, delivery.athleteId)
            // Throwing here rolls back every nested template/activity write too.
            guard()
            currentCoroutineContext().ensureActive()
            added
        }
    }
}
