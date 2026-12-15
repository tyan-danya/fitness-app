package com.dtyan.fitdiary.data.sync

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.MealMediaFixtures
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.data.db.DayNutritionTotal
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.dtyan.fitdiary.export.BackupManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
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
class NutritionDeliveryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val meals = db.mealDao()
    private val settings = SettingsStore(context)
    private val api = Relay()
    private lateinit var store: SyncStore
    private lateinit var session: SyncSession
    private lateinit var sync: DiarySync
    private val day = 20000L

    @Before fun setup() = runBlocking<Unit> {
        context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).edit().clear().commit()
        db.athleteDao().insert(Athlete(1, "Test athlete"))
        db.athleteDao().insert(Athlete(2, "Other athlete"))
        store = SyncStore(context, object : SecretCipher {
            override fun encrypt(value: String) = "protected:$value"
            override fun decrypt(value: String) = value.removePrefix("protected:")
        })
        store.connect(UUID.randomUUID().toString(), "test", "test-session")
        session = store.session()!!
        sync = DiarySync(context, db, BackupManager(context, db, settings), settings, store, api)
    }

    @After fun close() { db.close() }

    private suspend fun synchronize() = sync.synchronize(session.accountId, session.generation)

    private fun pending(id: Long) = Meal(
        id = id, epochDay = day, timestamp = day * 86_400_000 + id, name = "Test meal $id",
        calories = 0, proteinG = 0.0, fatG = 0.0, carbsG = 0.0, needsEstimate = true,
    )

    private fun item(meal: Meal, calories: Int = 155) = buildJsonObject {
        put("mealId", meal.id)
        put("fingerprint", NutritionRepository.fingerprint(meal))
        put("calories", calories)
        put("proteinG", 13)
        put("fatG", 11)
        put("carbsG", 1)
        if (meal.servingG == null) put("servingG", 100)
    }

    private fun report(vararg items: JsonObject, owner: Long = 1, diary: String = settings.diaryId,
                       device: String = session.deviceId, format: String = "fitdiary-nutrition-delivery/1") =
        deliveredReport(device, buildJsonObject {
            put("format", format)
            put("diaryId", diary)
            put("athleteId", owner)
            put("items", JsonArray(items.toList()))
        }.toString())

    private fun names(vararg items: JsonObject, owner: Long = 1, diary: String = settings.diaryId,
                      device: String = session.deviceId) =
        report(*items, owner = owner, diary = diary, device = device, format = "fitdiary-meal-names/1")

    private fun nameItem(meal: Meal, name: String = "Омлет с сыром") = buildJsonObject {
        put("mealId", meal.id)
        put("fingerprint", NutritionRepository.nameFingerprint(meal))
        put("name", name)
    }

    private fun voiceMeal(id: Long): Meal {
        val media = MealMediaStore(context)
        val file = media.createAudioFile().apply { writeBytes(MealMediaFixtures.wav()) }
        return pending(id).copy(name = "Голосовая запись еды", audioPath = media.relativePath(file),
            audioDurationMs = 1000)
    }

    private fun photoMeal(id: Long): Meal {
        val media = MealMediaStore(context)
        val file = media.fileFor("meal_photos/${UUID.randomUUID()}.jpg").apply {
            parentFile!!.mkdirs()
            writeBytes(MealMediaFixtures.jpeg)
        }
        return pending(id).copy(name = "Фото еды", photoPath = media.relativePath(file))
    }

    @Test fun syncFillsPortionTotalsOnceAndKeepsExistingWeightAndMedia() = runBlocking<Unit> {
        val media = MealMediaStore(context)
        val photo = media.fileFor("meal_photos/${UUID.randomUUID()}.jpg").apply {
            parentFile!!.mkdirs()
            writeBytes(MealMediaFixtures.jpeg)
        }
        val voice = media.createAudioFile().apply { writeBytes(MealMediaFixtures.wav()) }
        val weighed = pending(1).copy(name = "Чай ☕ 🍋", servingG = 200.0)
        // The analyst CLI numbers doubles like Java and counts UTF-16 units in text fields.
        assertThat(NutritionRepository.fingerprint(weighed))
            .isEqualTo("61764da6768a988550bd5c20ba9def72abe46833e715d7c68c2fb9a30773945b")
        val recorded = pending(2).copy(photoPath = media.relativePath(photo), audioPath = media.relativePath(voice),
            audioDurationMs = 1000)
        meals.insert(weighed)
        meals.insert(recorded)
        api.rows = listOf(report(item(weighed), item(recorded)))
        assertThat(meals.dailyTotals(day, day)).isEmpty()
        synchronize()

        val saved = meals.getAllOnce()
        assertThat(saved.map { it.needsEstimate }).containsExactly(false, false)
        assertThat(saved[0].servingG).isEqualTo(200.0)
        assertThat(saved[0].caloriesPer100).isEqualTo(77.5)
        assertThat(saved[0].proteinPer100).isEqualTo(6.5)
        assertThat(saved[1].servingG).isEqualTo(100.0)
        assertThat(saved[1].photoPath).isEqualTo(recorded.photoPath)
        assertThat(saved[1].audioPath).isEqualTo(recorded.audioPath)
        assertThat(saved[1].audioDurationMs).isEqualTo(1000L)
        assertThat(photo.readBytes()).isEqualTo(MealMediaFixtures.jpeg)
        assertThat(voice.readBytes()).isEqualTo(MealMediaFixtures.wav())
        assertThat(meals.dailyTotals(day, day)).containsExactly(DayNutritionTotal(day, 310, 26.0, 22.0, 2.0))

        // Force the same items through the network again, even under a new report ID.
        api.rows = listOf(report(item(weighed), item(recorded))) + api.rows
        store.planError(session, "Refresh")
        synchronize()
        assertThat(api.reads).isEqualTo(2)
        assertThat(api.uploads).isEqualTo(1)
        assertThat(meals.getAllOnce()).isEqualTo(saved)
    }

    @Test fun staleSnapshotReconcilesPerMealWithoutOverwritingChangesOrRecreatingDeletedRecords() = runBlocking<Unit> {
        val (edited, manual, deleted, remaining) = (1L..4L).map { pending(it).also { meal -> meals.insert(meal) } }
        api.rows = listOf(report(item(edited), item(manual), item(deleted), item(remaining)))
        val changed = edited.copy(name = "Updated description")
        val corrected = manual.copy(needsEstimate = false, calories = 42, proteinG = 1.0, carbsG = 9.5)
        meals.update(changed)
        meals.update(corrected)
        meals.delete(deleted)
        synchronize()

        assertThat(meals.getAllOnce().map { it.id }).containsExactly(1L, 2L, 4L)
        assertThat(meals.getPendingEstimatesOnce()).containsExactly(changed)
        assertThat(meals.getByIds(listOf(2))).containsExactly(corrected)
        assertThat(meals.dailyTotals(day, day)).containsExactly(DayNutritionTotal(day, 197, 14.0, 11.0, 10.5))
    }

    @Test fun preservesExactLabelAndRejectsPendingSaveFromAnOlderEditor() = runBlocking<Unit> {
        val pending = pending(1).copy(servingG = 75.0, calories = 155, proteinG = 13.0,
            fatG = 11.0, carbsG = 1.0, caloriesPer100 = 207.0, proteinPer100 = 17.3,
            fatPer100 = 14.7, carbsPer100 = 1.3)
        meals.insert(pending)
        api.rows = listOf(report(item(pending)))
        synchronize()
        val repository = NutritionRepository(meals, database = db)
        assertThat(runCatching { repository.updateMeal(pending, expected = pending) }.isFailure).isTrue()
        assertThat(meals.getAllOnce()).containsExactly(pending.copy(needsEstimate = false))
    }

    @Test fun rejectsWrongAddressAndNonReadyReportsEvenWithMatchingFingerprint() = runBlocking<Unit> {
        val own = pending(1)
        val other = pending(2).copy(athleteId = 2)
        meals.insert(own)
        meals.insert(other)
        val wrongStatus = JsonObject(report(item(own)) + ("status" to JsonPrimitive("draft")))
        api.rows = listOf(
            report(item(own), owner = 2), report(item(other), owner = 1),
            report(item(own), diary = UUID.randomUUID().toString()),
            report(item(own), device = UUID.randomUUID().toString()), wrongStatus,
        )
        synchronize()
        assertThat(meals.getAllOnce()).containsExactly(own)
        assertThat(meals.getAllOnce(2)).containsExactly(other)
    }

    @Test fun malformedDeliveriesDoNotPoisonOtherReportsOrOverwriteUserWeight() = runBlocking<Unit> {
        val invalid = pending(1)
        val measured = pending(2).copy(servingG = 125.0)
        val valid = pending(3)
        meals.insert(invalid)
        meals.insert(measured)
        meals.insert(valid)
        api.rows = listOf(
            report(item(invalid), item(invalid)),
            report(item(invalid, calories = -1)),
            report(item(invalid, calories = 1200)), // exceeds 1000 kcal per 100 g
            report(JsonObject(item(invalid) + ("proteinG" to JsonPrimitive("13")))),
            report(JsonObject(item(measured) + ("servingG" to JsonPrimitive(200)))),
            report(item(valid)),
        )
        synchronize()
        assertThat(meals.getPendingEstimatesOnce()).containsExactly(invalid, measured)
        assertThat(meals.dailyTotals(day, day)).containsExactly(DayNutritionTotal(day, 155, 13.0, 11.0, 1.0))
    }

    @Test fun failedWriteRollsBackEntireDeliveryAndLeavesItRetryable() = runBlocking<Unit> {
        val first = pending(1)
        val second = pending(2)
        meals.insert(first)
        meals.insert(second)
        api.rows = listOf(report(item(first), item(second)))
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_meal BEFORE UPDATE ON meals WHEN OLD.id = 2
            BEGIN SELECT RAISE(ABORT, 'Synthetic storage failure'); END""")
        assertThat(runCatching { synchronize() }.isFailure).isTrue()
        assertThat(meals.getPendingEstimatesOnce()).containsExactly(first, second)
        sql.execSQL("DROP TRIGGER fail_meal")
        synchronize()
        assertThat(meals.getPendingEstimatesOnce()).isEmpty()
        assertThat(meals.dailyTotals(day, day)).containsExactly(DayNutritionTotal(day, 310, 26.0, 22.0, 2.0))
    }

    @Test fun nameFingerprintMatchesAnalystClientAndSurvivesNutritionChanges() {
        val meal = pending(41).copy(athleteId = 2, timestamp = 1728000248123L, name = "Голосовая запись еды",
            photoPath = "meal_photos/abc.jpg", audioPath = "meal_audio/def.wav", audioDurationMs = 1234)
        val expected = "54f450340905d9cc9cbfbe36b79159f841fed5503b640579781d9eafb997d2e5"
        assertThat(NutritionRepository.nameFingerprint(meal)).isEqualTo(expected)
        assertThat(NutritionRepository.nameFingerprint(meal.copy(needsEstimate = false, servingG = 100.0,
            calories = 155, proteinG = 13.0, fatG = 11.0, carbsG = 1.0))).isEqualTo(expected)
    }

    @Test fun namesAndTotalsApplyInEitherOrderAcrossPagesAndRepeatedDeliveries() = runBlocking<Unit> {
        val voice = voiceMeal(1).copy(photoPath = photoMeal(1).photoPath)
        val photo = photoMeal(2)
        meals.insert(voice)
        meals.insert(photo)
        // One name arrives before its nutrition report, the other after it, on a different page.
        api.rows = listOf(names(nameItem(voice)), report(item(photo))) +
            List(8) { deliveredReport(session.deviceId, "Plain report") }
        api.older = listOf(report(item(voice)), names(nameItem(photo, "Яичница")))
        synchronize()
        val saved = meals.getAllOnce()
        assertThat(saved.map { it.name }).containsExactly("Омлет с сыром", "Яичница").inOrder()
        assertThat(saved.map { it.needsEstimate }).containsExactly(false, false)
        assertThat(saved[0].audioPath).isEqualTo(voice.audioPath)
        assertThat(saved[0].photoPath).isEqualTo(voice.photoPath)
        assertThat(saved[1].photoPath).isEqualTo(photo.photoPath)
        assertThat(meals.dailyTotals(day, day)).containsExactly(DayNutritionTotal(day, 310, 26.0, 22.0, 2.0))

        api.rows = listOf(names(nameItem(voice, "Другой завтрак"), nameItem(photo)), report(item(voice, 200)))
        api.older = emptyList()
        store.planError(session, "Refresh")
        synchronize()
        assertThat(meals.getAllOnce()).isEqualTo(saved)
        assertThat(api.uploads).isEqualTo(1)
    }

    @Test fun renamePreservesExistingMacrosAndAnOpenEditorCannotBringThePlaceholderBack() = runBlocking<Unit> {
        val original = voiceMeal(1).copy(needsEstimate = false, calories = 155, proteinG = 13.0, fatG = 11.0,
            carbsG = 1.0, servingG = 75.0, caloriesPer100 = 207.0, proteinPer100 = 17.3,
            fatPer100 = 14.7, carbsPer100 = 1.3)
        meals.insert(original)
        api.rows = listOf(names(nameItem(original)))
        synchronize()
        val renamed = original.copy(name = "Омлет с сыром")
        assertThat(meals.getAllOnce()).containsExactly(renamed)

        val repo = NutritionRepository(meals, database = db, mediaStore = MealMediaStore(context))
        repo.updateMeal(original.copy(timestamp = original.timestamp + 60_000), expected = original)
        val afterEdit = renamed.copy(timestamp = original.timestamp + 60_000)
        assertThat(meals.getAllOnce()).containsExactly(afterEdit)
        val manual = afterEdit.copy(name = "Домашний омлет")
        repo.updateMeal(manual, expected = afterEdit)
        assertThat(meals.getAllOnce()).containsExactly(manual)
    }

    @Test fun namesApplyOnlyToUnchangedPlaceholdersWithTheMatchingAttachment() = runBlocking<Unit> {
        val voice = voiceMeal(1)
        val photo = photoMeal(2)
        val edited = voiceMeal(3)
        val manual = photoMeal(4).copy(name = "Моя запись")
        val missing = pending(5).copy(name = "Фото еды")
        val wrongType = photoMeal(6).copy(name = "Голосовая запись еды")
        val good = photoMeal(7)
        listOf(voice, photo, edited, manual, missing, wrongType, good).forEach { meals.insert(it) }
        api.rows = listOf(
            names(nameItem(voice), nameItem(photo), nameItem(edited), nameItem(manual),
                nameItem(missing), nameItem(wrongType), nameItem(good)),
            report(item(edited)),
        )
        val newVoice = voiceMeal(1)
        val newPhoto = photoMeal(2)
        val renamed = edited.copy(name = "Каша")
        meals.update(newVoice)
        meals.update(newPhoto)
        meals.update(renamed)
        synchronize()
        assertThat(meals.getAllOnce()).containsExactly(newVoice, newPhoto, renamed, manual, missing, wrongType,
            good.copy(name = "Омлет с сыром"))
        assertThat(meals.dailyTotals(day, day)).isEmpty()
    }

    @Test fun namesRequireTheCorrectDiaryDeviceAndProfileAndReadyStatus() = runBlocking<Unit> {
        val own = voiceMeal(1)
        val other = photoMeal(2).copy(athleteId = 2)
        meals.insert(own)
        meals.insert(other)
        api.rows = listOf(
            names(nameItem(own), owner = 2), names(nameItem(other), owner = 1),
            names(nameItem(own), diary = UUID.randomUUID().toString()),
            names(nameItem(own), device = UUID.randomUUID().toString()),
            JsonObject(names(nameItem(own)) + ("status" to JsonPrimitive("draft"))),
        )
        synchronize()
        assertThat(meals.getAllOnce()).containsExactly(own)
        assertThat(meals.getAllOnce(2)).containsExactly(other)
    }

    @Test fun ignoresInvalidMealNamesAndMalformedRowsWithoutBlockingOtherReports() = runBlocking<Unit> {
        val invalid = photoMeal(1)
        val valid = voiceMeal(2)
        meals.insert(invalid)
        meals.insert(valid)
        val limit = "🍋".repeat(50) // exactly 100 UTF-16 units
        val row = nameItem(invalid)
        api.rows = listOf("", " Омлет", "Омлет ", "А\nБ", "А\tБ", "А\u0000Б", "А\rБ", limit + "я",
            "Голосовая запись еды", "Фото еды").map { names(nameItem(invalid, it)) }
        api.older = listOf(
            names(row, row),
            names(JsonObject(row + ("calories" to JsonPrimitive(1)))),
            names(JsonObject(row + ("fingerprint" to JsonPrimitive("a".repeat(64))))),
            names(JsonObject(row + ("name" to JsonPrimitive(123)))),
            names(nameItem(valid, limit)),
        )
        synchronize()
        assertThat(meals.getAllOnce()).containsExactly(invalid, valid.copy(name = limit))
    }

    private fun writeLegacyCursor(nutritionRead: Boolean = false) {
        File(context.noBackupFilesDir, "fitdiary-plan-reports.json").writeText(buildJsonObject {
            put("accountId", session.accountId)
            put("headId", api.rows.first().getValue("id"))
            put("reports", JsonArray(emptyList()))
            put("dailyPriority", true)
            put("truncated", false)
            if (nutritionRead) put("nutritionRead", true)
        }.toString())
    }

    @Test fun upgradeFromNutritionOnlyCacheFindsOlderNamesOnce() = runBlocking<Unit> {
        val meal = photoMeal(1).copy(needsEstimate = false, calories = 230, proteinG = 20.0)
        meals.insert(meal)
        api.rows = List(10) { deliveredReport(session.deviceId, "Plain report") }
        api.older = listOf(names(nameItem(meal)))
        writeLegacyCursor(nutritionRead = true) // v1.20 ignored meal names.
        synchronize()
        assertThat(api.reads).isEqualTo(2)
        assertThat(meals.getAllOnce()).containsExactly(meal.copy(name = "Омлет с сыром"))
        store.planError(session, "Refresh")
        synchronize()
        assertThat(api.reads).isEqualTo(3)
    }

    @Test fun firstRunAfterUpgradeReadsPastLegacyPlanCursorThenResumesIncrementalPolling() = runBlocking<Unit> {
        val meal = pending(1)
        meals.insert(meal)
        api.rows = List(10) { deliveredReport(session.deviceId, "Plain report") }
        api.older = listOf(report(item(meal)))
        // v1.19 advanced the cursor even when it could only understand training plans.
        writeLegacyCursor()
        synchronize()
        assertThat(api.reads).isEqualTo(2)
        assertThat(meals.getAllOnce().single().calories).isEqualTo(155)
        store.planError(session, "Refresh")
        synchronize()
        assertThat(api.reads).isEqualTo(3)
    }

    private class Relay : SyncTransport {
        var rows = emptyList<JsonObject>()
        var older = emptyList<JsonObject>()
        var reads = 0
        var uploads = 0
        override fun request(method: String, path: String, token: String?, json: String?, file: File?,
                             revision: Long?, operationId: String?): JsonObject {
            if (method == "GET" && path.startsWith("/reports?")) {
                reads++
                if ("before=" in path) return reportPage(older)
                val next = if (older.isEmpty()) null else rows.last().getValue("id").jsonPrimitive.content
                return reportPage(rows, next)
            }
            check(path.endsWith("/snapshot"))
            if (method == "GET") return buildJsonObject { put("revision", uploads) }
            check(method == "PUT" && file != null && revision == uploads.toLong())
            uploads++
            return buildJsonObject { put("revision", uploads) }
        }
    }
}
