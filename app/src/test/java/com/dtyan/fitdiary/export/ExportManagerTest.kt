package com.dtyan.fitdiary.export

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.repo.MeasurementRepository
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.dtyan.fitdiary.data.repo.StatsRepository
import com.dtyan.fitdiary.domain.MeasurementType
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.AndroidActivityClock
import com.dtyan.fitdiary.data.repo.ActivityDefinitionInput
import com.dtyan.fitdiary.data.repo.ActivityEntryInput
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.domain.WorkoutKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Тесты build*-методов ExportManager поверх реальных репозиториев и in-memory БД.
 * Всё, что зависит от зоны машины (даты/времена локальных форматтеров), сверяется
 * ожиданием, вычисленным той же логикой через ZoneId.systemDefault().
 */
@RunWith(RobolectricTestRunner::class)
class ExportManagerTest {

    private lateinit var db: AppDatabase
    private lateinit var workoutRepo: WorkoutRepository
    private lateinit var nutritionRepo: NutritionRepository
    private lateinit var statsRepo: StatsRepository
    private lateinit var measurementRepo: MeasurementRepository
    private lateinit var manager: ExportManager
    private lateinit var activityRepo: ActivityRepository

    /** Фиксированное время: 2026-08-01T10:00 Europe/Moscow. */
    private val t0: Long = ZonedDateTime
        .of(2026, 8, 1, 10, 0, 0, 0, ZoneId.of("Europe/Moscow"))
        .toInstant().toEpochMilli()

    private val min = 60_000L

    private val plainExercise = "Жим штанги лёжа"

    /** Имя с ; и " — проверка CSV-эскейпа. */
    private val trickyExercise = "Тяга \"верхнего\"; блока"

    private val mealDay1: LocalDate = LocalDate.of(2026, 7, 31)
    private val mealDay2: LocalDate = LocalDate.of(2026, 8, 1)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        workoutRepo = WorkoutRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao())
        nutritionRepo = NutritionRepository(db.mealDao())
        statsRepo = StatsRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao())
        measurementRepo = MeasurementRepository(db.measurementDao())
        activityRepo = ActivityRepository(db, clock = AndroidActivityClock(context))
        manager = ExportManager(context, workoutRepo, nutritionRepo, statsRepo, measurementRepo, activityRepo)
    }

    @After
    fun tearDown() {
        db.close()
    }

    /**
     * 1 завершённая тренировка (2 упражнения, 3 подхода, контрольное взвешивание 82,5),
     * 2 приёма пищи в разные дни, 1 ручное взвешивание.
     * Тоннаж: 62,5×8 + 62,5×10 + 45×12 = 1665 кг; длительность — ровно 45 минут.
     */
    private suspend fun seedData() {
        val e1 = db.exerciseDao().insert(Exercise(name = plainExercise, muscleGroup = "Грудь"))
        val e2 = db.exerciseDao().insert(Exercise(name = trickyExercise, muscleGroup = "Спина", isCustom = true))

        // Ручное взвешивание — за сутки до тренировки.
        statsRepo.addWeightEntry(80.0, now = t0 - 24 * 60 * min)

        val w = workoutRepo.startWorkout(now = t0)
        workoutRepo.addSet(w, e1, 62.5, 8, now = t0 + 5 * min)
        workoutRepo.addSet(w, e1, 62.5, 10, now = t0 + 10 * min)
        workoutRepo.addSet(w, e2, 45.0, 12, now = t0 + 15 * min)
        workoutRepo.finishWorkout(w, bodyWeightKg = 82.5, now = t0 + 45 * min)

        nutritionRepo.addMeal(
            epochDay = mealDay1.toEpochDay(),
            name = "Овсянка",
            calories = 350,
            proteinG = 12.5,
            fatG = 7.0,
            carbsG = 55.0,
            timestamp = t0 - 20 * 60 * min,
        )
        nutritionRepo.addMeal(
            epochDay = mealDay2.toEpochDay(),
            name = "Курица с рисом",
            calories = 650,
            proteinG = 45.0,
            fatG = 20.0,
            carbsG = 70.5,
            timestamp = t0 + 120 * min,
        )
    }

    // ---------- JSON ----------

    @Test
    fun jsonIncludesPrivateMealAttachmentMetadataWithoutInventingNutritionOrAnotherProfile() = runTest {
        val photo = "meal_photos/00000000-0000-0000-0000-000000000001.jpg"
        val audio = "meal_audio/00000000-0000-0000-0000-000000000002.wav"
        val id = nutritionRepo.addMeal(mealDay1.toEpochDay(), "Meal awaiting calculation", 0, 0.0, 0.0, 0.0,
            needsEstimate = true, photoPath = photo, audioPath = audio, audioDurationMs = 1000)
        nutritionRepo.addMeal(mealDay1.toEpochDay(), "Other profile meal", 800, 20.0, 10.0, 50.0, athleteId = 2)
        val root = Json.parseToJsonElement(manager.buildJsonString(athleteId = 1)).jsonObject
        val meal = root.getValue("meals").jsonArray.single().jsonObject
        assertThat(meal.getValue("id").jsonPrimitive.long).isEqualTo(id)
        assertThat(meal.getValue("photoPath").jsonPrimitive.content).isEqualTo(photo)
        assertThat(meal.getValue("audioPath").jsonPrimitive.content).isEqualTo(audio)
        assertThat(meal.getValue("audioDurationMs").jsonPrimitive.long).isEqualTo(1000L)
        assertThat(meal.getValue("needsEstimate").jsonPrimitive.boolean).isTrue()
        assertThat(meal.getValue("servingG")).isEqualTo(kotlinx.serialization.json.JsonNull)
        assertThat(meal.getValue("caloriesPer100")).isEqualTo(kotlinx.serialization.json.JsonNull)
        assertThat(root.toString()).doesNotContain("Other profile meal")
    }

    @Test
    fun buildJsonString_parsesBack_withExpectedStructureAndValues() = runTest {
        seedData()
        val exportNow = t0 + 60 * min

        val root = Json.parseToJsonElement(manager.buildJsonString(now = exportNow)).jsonObject

        // exportedAt присутствует; сверяем ожиданием, построенным той же логикой.
        val expectedExportedAt = DateTimeFormatter.ISO_OFFSET_DATE_TIME
            .format(Instant.ofEpochMilli(exportNow).atZone(ZoneId.systemDefault()))
        assertThat(root["exportedAt"]!!.jsonPrimitive.content).isNotEmpty()
        assertThat(root["exportedAt"]!!.jsonPrimitive.content).isEqualTo(expectedExportedAt)

        // Тренировки.
        val workouts = root["workouts"]!!.jsonArray
        assertThat(workouts).hasSize(1)
        val workout = workouts[0].jsonObject
        assertThat(workout["durationMinutes"]!!.jsonPrimitive.long).isEqualTo(45)
        assertThat(workout["totalVolumeKg"]!!.jsonPrimitive.double).isWithin(1e-9).of(1665.0)
        assertThat(workout["bodyWeightKg"]!!.jsonPrimitive.double).isEqualTo(82.5)
        val expectedWorkoutDate = Instant.ofEpochMilli(t0).atZone(ZoneId.systemDefault())
            .toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        assertThat(workout["date"]!!.jsonPrimitive.content).isEqualTo(expectedWorkoutDate)

        // Подходы: порядок по completedAt, у каждого exercise/weightKg/reps.
        val sets = workout["sets"]!!.jsonArray
        assertThat(sets).hasSize(3)
        val firstSet = sets[0].jsonObject
        assertThat(firstSet["exercise"]!!.jsonPrimitive.content).isEqualTo(plainExercise)
        assertThat(firstSet["weightKg"]!!.jsonPrimitive.double).isEqualTo(62.5)
        assertThat(firstSet["reps"]!!.jsonPrimitive.int).isEqualTo(8)
        val lastSet = sets[2].jsonObject
        assertThat(lastSet["exercise"]!!.jsonPrimitive.content).isEqualTo(trickyExercise)
        assertThat(lastSet["weightKg"]!!.jsonPrimitive.double).isEqualTo(45.0)
        assertThat(lastSet["reps"]!!.jsonPrimitive.int).isEqualTo(12)

        // Приёмы пищи с КБЖУ; дата — из epochDay, от зоны машины не зависит.
        val meals = root["meals"]!!.jsonArray
        assertThat(meals).hasSize(2)
        val meal = meals[0].jsonObject // getAllOnce: ORDER BY timestamp → «Овсянка» первая
        assertThat(meal["date"]!!.jsonPrimitive.content).isEqualTo("2026-07-31")
        assertThat(meal["name"]!!.jsonPrimitive.content).isEqualTo("Овсянка")
        assertThat(meal["calories"]!!.jsonPrimitive.int).isEqualTo(350)
        assertThat(meal["proteinG"]!!.jsonPrimitive.double).isEqualTo(12.5)
        assertThat(meal["fatG"]!!.jsonPrimitive.double).isEqualTo(7.0)
        assertThat(meal["carbsG"]!!.jsonPrimitive.double).isEqualTo(55.0)

        // Замеры веса: ручной и контрольный из тренировки (по timestamp — ручной первый).
        val bodyWeights = root["bodyWeights"]!!.jsonArray
        assertThat(bodyWeights).hasSize(2)
        val manual = bodyWeights[0].jsonObject
        assertThat(manual["weightKg"]!!.jsonPrimitive.double).isEqualTo(80.0)
        assertThat(manual["fromWorkout"]!!.jsonPrimitive.boolean).isFalse()
        val fromWorkout = bodyWeights[1].jsonObject
        assertThat(fromWorkout["weightKg"]!!.jsonPrimitive.double).isEqualTo(82.5)
        assertThat(fromWorkout["fromWorkout"]!!.jsonPrimitive.boolean).isTrue()
    }

    // ---------- CSV ----------

    @Test
    fun buildWorkoutSetsCsv_headerRowCount_escaping_decimalComma() = runTest {
        seedData()

        val lines = manager.buildWorkoutSetsCsv().trimEnd('\n').split("\n")

        assertThat(lines[0])
            .isEqualTo("date;start;end;duration_min;exercise;muscle_group;set_index;weight_kg;reps;workout_id;workout_kind")
        assertThat(lines).hasSize(4) // заголовок + 3 подхода

        // Обычная строка (без кавычек) — можно разбирать по «;».
        val first = lines[1].split(";")
        val expectedDate = Instant.ofEpochMilli(t0).atZone(ZoneId.systemDefault())
            .toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        assertThat(first[0]).isEqualTo(expectedDate)
        assertThat(first[3]).isEqualTo("45") // duration_min
        assertThat(first[4]).isEqualTo(plainExercise)
        assertThat(first[6]).isEqualTo("1") // set_index
        assertThat(first[7]).isEqualTo("62,5") // десятичная запятая
        assertThat(first[8]).isEqualTo("8")

        // Поле с ; и " — обёрнуто в кавычки, внутренние кавычки удвоены.
        assertThat(lines[3]).contains("\"Тяга \"\"верхнего\"\"; блока\"")
        assertThat(lines[3]).endsWith(";Спина;1;45;12;1;STRENGTH") // Existing columns followed by explicit session identity/type.
    }

    @Test
    fun buildMealsCsv_headerRowCount_decimalComma() = runTest {
        seedData()

        val lines = manager.buildMealsCsv().trimEnd('\n').split("\n")

        assertThat(lines[0]).isEqualTo(
            "date;time;meal_type;name;serving_g;calories;protein_g;fat_g;carbs_g;" +
                "kcal_per_100g;protein_per_100g;fat_per_100g;carbs_per_100g"
        )
        assertThat(lines).hasSize(3) // заголовок + 2 приёма пищи

        val first = lines[1].split(";") // «Овсянка» — раньше по timestamp
        assertThat(first[0]).isEqualTo("2026-07-31") // дата из epochDay — зоны не касается
        assertThat(first[2]).isEqualTo("Обед") // тип по часу timestamp (t0 − 20 ч = полдень)
        assertThat(first[3]).isEqualTo("Овсянка")
        assertThat(first[4]).isEmpty() // вес порции не задан
        assertThat(first[5]).isEqualTo("350")
        assertThat(first[6]).isEqualTo("12,5") // десятичная запятая
        assertThat(first[7]).isEqualTo("7") // без хвостовых нулей
        assertThat(first[8]).isEqualTo("55")
        assertThat(first[9]).isEmpty() // «на 100 г» не вводилось

        val second = lines[2].split(";")
        assertThat(second[0]).isEqualTo("2026-08-01")
        assertThat(second[3]).isEqualTo("Курица с рисом")
        assertThat(second[8]).isEqualTo("70,5")
    }

    @Test
    fun buildWeightsCsv_headerRowCount_flagsAndDecimals() = runTest {
        seedData()

        val lines = manager.buildWeightsCsv().trimEnd('\n').split("\n")

        assertThat(lines[0]).isEqualTo("date;time;weight_kg;from_workout")
        assertThat(lines).hasSize(3) // заголовок + ручное + контрольное

        val manual = lines[1].split(";") // ручное — раньше по timestamp
        assertThat(manual[2]).isEqualTo("80")
        assertThat(manual[3]).isEqualTo("0")

        val fromWorkout = lines[2].split(";")
        assertThat(fromWorkout[2]).isEqualTo("82,5")
        assertThat(fromWorkout[3]).isEqualTo("1")
    }

    // ---------- Замеры ----------

    @Test fun exportsLinkedCardioOnceWithSessionKindAndExplicitSourceIncludingActiveSession() = runTest {
        db.athleteDao().insert(Athlete(1, "A")); db.athleteDao().insert(Athlete(2, "B"))
        val morning = workoutRepo.startWorkout(now = t0, athleteId = 1, kind = WorkoutKind.MORNING)
        val exercise = db.exerciseDao().insert(Exercise(name = "Press", muscleGroup = "Chest"))
        workoutRepo.addSet(morning, exercise, 20.0, 10, now = t0 + min)
        val input = ActivityEntryInput(20000, durationSeconds = 1200, distanceKm = 2.0, clientToken = "morning-walk")
        val first = activityRepo.saveWorkoutWalking(morning, input, 1)
        workoutRepo.finishWorkout(morning, now = t0 + 30 * min)
        val walking = activityRepo.getAllDefinitions(1).single { it.key == "walking" }.id
        activityRepo.saveEntry(walking, input.copy(clientToken = "daily-walk", distanceKm = 0.5, durationSeconds = 300), 1)
        val active = workoutRepo.startWorkout(now = t0 + 60 * min, kind = WorkoutKind.STRENGTH)
        val activeEntry = activityRepo.saveWorkoutWalking(active, input.copy(clientToken = "active-walk", distanceKm = 1.0, durationSeconds = 600), 1)
        val friend = workoutRepo.startWorkout(now = t0, athleteId = 2, kind = WorkoutKind.MORNING)
        activityRepo.saveWorkoutWalking(friend, input.copy(clientToken = "foreign-walk", distanceKm = 9.0), 2)
        val root = Json.parseToJsonElement(manager.buildJsonString(athleteId = 1)).jsonObject
        val session = root["workouts"]!!.jsonArray.single().jsonObject
        assertThat(session["id"]!!.jsonPrimitive.long).isEqualTo(morning)
        assertThat(session["kind"]!!.jsonPrimitive.content).isEqualTo("MORNING")
        assertThat(session["totalVolumeKg"]!!.jsonPrimitive.double).isEqualTo(200.0)
        val records = root["activityEntries"]!!.jsonArray.map { it.jsonObject }
        assertThat(records).hasSize(3)
        assertThat(records.sumOf { it["distanceKm"]!!.jsonPrimitive.double }).isEqualTo(3.5)
        val linked = records.single { it["id"]!!.jsonPrimitive.long == first }
        assertThat(linked["workoutId"]!!.jsonPrimitive.long).isEqualTo(morning)
        assertThat(linked["workoutKind"]!!.jsonPrimitive.content).isEqualTo("MORNING")
        assertThat(linked["source"]!!.jsonPrimitive.content).isEqualTo("WORKOUT")
        assertThat(records.count { it["source"]!!.jsonPrimitive.content == "DAILY_ACTIVITY" }).isEqualTo(1)
        assertThat(records.single { it["id"]!!.jsonPrimitive.long == activeEntry }["workoutKind"]!!.jsonPrimitive.content).isEqualTo("STRENGTH")
        val csv = manager.buildActivityCsv(1).trim().lines()
        assertThat(csv).hasSize(4)
        assertThat(csv.first()).endsWith(";entry_id;workout_id;workout_kind;source")
        assertThat(csv.count { it.endsWith(";MORNING;WORKOUT") }).isEqualTo(1)
        assertThat(manager.buildWorkoutSetsCsv(1)).contains(";$morning;MORNING")
    }

    @Test fun exportsDailyActivityWithExplicitUnitsAndOwnerIncludingArchivedDescriptions() = runTest {
        db.athleteDao().insert(Athlete(1, "A")); db.athleteDao().insert(Athlete(2, "B"))
        val walking = activityRepo.upsertDefinition(ActivityDefinitionInput("walk", "Walk", ActivityKind.WALK,
            goals = listOf(1200.0, 1800.0)), 2)
        activityRepo.saveEntry(walking, ActivityEntryInput(20000, durationSeconds = 1500, distanceKm = 2.0,
            steps = 2800, speedKmh = 4.8, inclinePercent = 0.0, note = "note;with delimiter", clientToken = "walking"), 2)
        activityRepo.archiveDefinition(walking, 2)
        val root = Json.parseToJsonElement(manager.buildJsonString(athleteId = 2)).jsonObject
        assertThat(root["workouts"]!!.jsonArray).isEmpty()
        val row = root["activityEntries"]!!.jsonArray.single().jsonObject
        assertThat(row["durationSeconds"]!!.jsonPrimitive.long).isEqualTo(1500L)
        assertThat(row["steps"]!!.jsonPrimitive.long).isEqualTo(2800L)
        assertThat(row["distanceKm"]!!.jsonPrimitive.double).isEqualTo(2.0)
        assertThat(root["activityDefinitions"]!!.jsonArray.single().jsonObject["archived"]!!.jsonPrimitive.boolean).isTrue()
        assertThat(Json.parseToJsonElement(manager.buildJsonString(athleteId = 1)).jsonObject["activityEntries"]!!.jsonArray).isEmpty()
        assertThat(manager.buildActivityCsv(2)).contains("1500;2;2800;4,8;0;1;\"note;with delimiter\"")
        assertThat(manager.buildActivityCsv(1).trim().lines()).hasSize(1)
    }

    @Test
    fun measurements_inJsonAndCsv() = runTest {
        seedData()
        measurementRepo.addSession(
            mapOf(MeasurementType.WAIST to 91.5, MeasurementType.CHEST to 104.0),
            now = t0,
            note = "утром; до еды",
        )

        val root = Json.parseToJsonElement(manager.buildJsonString()).jsonObject
        val items = root["measurements"]!!.jsonArray
        assertThat(items).hasSize(2)
        val waist = items.map { it.jsonObject }.first { it["type"]!!.jsonPrimitive.content == "WAIST" }
        assertThat(waist["title"]!!.jsonPrimitive.content).isEqualTo("Талия")
        assertThat(waist["valueCm"]!!.jsonPrimitive.double).isEqualTo(91.5)
        assertThat(waist["note"]!!.jsonPrimitive.content).isEqualTo("утром; до еды")

        val lines = manager.buildMeasurementsCsv().trimEnd('\n').split("\n")
        assertThat(lines[0]).isEqualTo("date;time;type;title;value_cm;note")
        assertThat(lines).hasSize(3)
        assertThat(lines[1]).contains(";WAIST;Талия;91,5;\"утром; до еды\"") // «;» в заметке → кавычки
        assertThat(lines[2]).contains(";CHEST;Грудь;104;")
    }
}
