package com.dtyan.fitdiary.data.sync

import androidx.room.withTransaction
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import kotlinx.coroutines.CancellationException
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
    private val activeAthleteId: (() -> Long)? = null,
) {
    suspend fun apply(report: JsonObject, session: SyncSession): Boolean {
        val delivery = PlanDelivery.parse(report["body"]?.jsonPrimitive?.contentOrNull.orEmpty())
        return applyVerified(report, delivery, session) {
            require(delivery.athleteId == activeAthleteId?.invoke()) { "Выберите профиль, которому адресован план" }
        }
    }

    /** Daily prescriptions are addressed to a diary and athlete. Ordinary deliveries still use the manual action. */
    suspend fun applyDailyFromCache(session: SyncSession) {
        if (!store.isCurrent(session) || !store.status.value.enabled) return
        val targetDiary = diaryId()
        val newest = mutableMapOf<Long, Pair<JsonObject, DeliveredPlan>>()
        for (report in store.planReports(session).reports) {
            if (report["deviceId"]?.jsonPrimitive?.contentOrNull != session.deviceId) continue
            val delivery = runCatching { PlanDelivery.parse(report.getValue("body").jsonPrimitive.content) }
                .getOrNull() ?: continue
            if (delivery.diaryId != targetDiary || !DailyStrengthDelivery.isDaily(delivery.plan)) continue
            val previous = newest[delivery.athleteId]
            if (previous == null || delivery.plan.key > previous.second.plan.key) newest[delivery.athleteId] = report to delivery
        }
        var firstError: Exception? = null
        for ((report, delivery) in newest.values) {
            if (!store.isCurrent(session) || !store.status.value.enabled) return
            currentCoroutineContext().ensureActive()
            try {
                database.withTransaction {
                    if (database.workoutDao().availableAthlete(delivery.athleteId) == 1) {
                        applyVerified(report, delivery, session) {
                            require(store.status.value.enabled) { "Синхронизация выключена" }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A write failure in one diary profile need not delay another profile's delivery.
                if (firstError == null) firstError = error
            }
        }
        firstError?.let { throw it }
    }

    private suspend fun applyVerified(report: JsonObject, delivery: DeliveredPlan, session: SyncSession,
                                      checkMode: () -> Unit): Boolean {
        fun guard() {
            require(store.isCurrent(session)) { "Учётная запись изменилась. Откройте план заново." }
            require(report["deviceId"]?.jsonPrimitive?.contentOrNull == session.deviceId) { "План предназначен для другого телефона" }
            require(delivery.diaryId == diaryId()) { "План предназначен для другого дневника" }
            checkMode()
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
