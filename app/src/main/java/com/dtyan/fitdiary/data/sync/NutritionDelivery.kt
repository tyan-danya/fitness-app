package com.dtyan.fitdiary.data.sync

import androidx.room.withTransaction
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.dtyan.fitdiary.domain.MacroTotals
import com.dtyan.fitdiary.domain.Per100
import com.dtyan.fitdiary.domain.totalsFor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import java.util.UUID

/** Portion totals, never values per 100 g. A changed diary does not imply a changed meal. */
internal data class MealEstimate(
    val mealId: Long, val fingerprint: String, val totals: MacroTotals, val servingG: Double?,
) {
    fun applyTo(original: Meal): Meal? {
        if (!original.needsEstimate || original.id != mealId ||
            NutritionRepository.fingerprint(original) != fingerprint) return null
        val grams = original.servingG ?: servingG ?: return null
        if (!grams.isFinite() || grams <= 0 || grams > 100_000 ||
            (servingG != null && servingG != grams)) return null
        // Keep the unrounded ratios, so opening the editor does not change portion totals.
        val per100 = with(totals) {
            Per100(calories / grams * 100, proteinG / grams * 100, fatG / grams * 100, carbsG / grams * 100)
        }
        if (per100.kcal > 1000 || listOf(per100.proteinG, per100.fatG, per100.carbsG).any { it > 100 }) return null
        // Older entries can already have an exact label and rounded totals, but still be pending.
        // Do not reconstruct the label from rounded numbers in that case.
        val label = original.per100?.takeIf { totalsFor(it, grams) == totals } ?: per100
        return original.copy(
            calories = totals.calories, proteinG = totals.proteinG, fatG = totals.fatG, carbsG = totals.carbsG,
            servingG = grams, caloriesPer100 = label.kcal, proteinPer100 = label.proteinG,
            fatPer100 = label.fatG, carbsPer100 = label.carbsG, needsEstimate = false,
        )
    }
}

internal data class NutritionDelivery(val diaryId: String, val athleteId: Long, val items: List<MealEstimate>) {
    companion object {
        const val FORMAT = "fitdiary-nutrition-delivery/1"
        private val digest = Regex("[a-f0-9]{64}")
        private val fields = setOf("mealId", "fingerprint", "calories", "proteinG", "fatG", "carbsG")
        private fun JsonObject.number(key: String): JsonPrimitive =
            getValue(key).jsonPrimitive.also { require(!it.isString && it !== JsonNull) }

        fun isDelivery(body: String): Boolean = body.contains(FORMAT) && runCatching {
            Json.parseToJsonElement(body).jsonObject["format"]?.jsonPrimitive?.content == FORMAT
        }.getOrDefault(false)

        fun parse(body: String): NutritionDelivery {
            require(body.length <= 100_000)
            val root = Json.parseToJsonElement(body).jsonObject
            require(root.keys == setOf("format", "diaryId", "athleteId", "items"))
            require(root["format"] == JsonPrimitive(FORMAT))
            val diary = root.getValue("diaryId").jsonPrimitive.content
            val id = UUID.fromString(diary)
            require(id.toString() == diary && id != UUID(0, 0))
            val owner = root.number("athleteId").long.also { require(it > 0) }
            val rows = root.getValue("items").jsonArray
            require(rows.size in 1..100)
            val ids = mutableSetOf<Long>()
            val items = rows.map { element ->
                val row = element.jsonObject
                require(row.keys == fields || row.keys == fields + "servingG")
                val mealId = row.number("mealId").long.also { require(it > 0 && ids.add(it)) }
                val hash = row.getValue("fingerprint").jsonPrimitive.also { require(it.isString && digest.matches(it.content)) }
                fun grams(key: String) = row.number(key).double.also { require(it in 0.0..5000.0) }
                val totals = MacroTotals(row.number("calories").int.also { require(it in 0..20_000) },
                    grams("proteinG"), grams("fatG"), grams("carbsG"))
                val serving = if ("servingG" in row) row.number("servingG").double.also {
                    require(it > 0 && it <= 100_000)
                } else null
                MealEstimate(mealId, hash.content, totals, serving)
            }
            return NutritionDelivery(diary, owner, items)
        }

        fun fromReport(report: JsonObject, deviceId: String): NutritionDelivery? {
            if (report["deviceId"] != JsonPrimitive(deviceId) || report["status"] != JsonPrimitive("ready")) return null
            return runCatching {
                val sha = report.getValue("sourceSnapshotSha256").jsonPrimitive
                require(sha.isString && digest.matches(sha.content))
                val id = report.getValue("id").jsonPrimitive.content
                require(UUID.fromString(id).toString() == id)
                parse(report.getValue("body").jsonPrimitive.content)
            }.getOrNull()
        }
    }
}

/** Only authenticated deliveries enter this path. Never insert, recreate or replace a manual meal. */
internal class AccountNutritionImporter(
    private val database: AppDatabase,
    private val store: SyncStore,
    private val diaryId: () -> String,
) {
    suspend fun apply(report: JsonObject, session: SyncSession) {
        val delivery = NutritionDelivery.fromReport(report, session.deviceId) ?: return
        if (delivery.diaryId != diaryId()) return
        suspend fun guard() {
            currentCoroutineContext().ensureActive()
            check(store.isCurrent(session) && store.status.value.enabled && diaryId() == delivery.diaryId) {
                "Подключение к дневнику изменилось"
            }
        }
        database.withTransaction {
            guard()
            if (database.workoutDao().availableAthlete(delivery.athleteId) != 1) return@withTransaction
            val dao = database.mealDao()
            val meals = dao.getByIds(delivery.items.map { it.mealId }, delivery.athleteId).associateBy { it.id }
            for (item in delivery.items) {
                val original = meals[item.mealId] ?: continue
                val updated = item.applyTo(original) ?: continue
                dao.update(updated)
            }
            guard()
        }
    }
}
