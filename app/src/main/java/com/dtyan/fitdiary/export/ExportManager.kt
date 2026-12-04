package com.dtyan.fitdiary.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.dtyan.fitdiary.data.repo.MeasurementRepository
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.dtyan.fitdiary.data.repo.StatsRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.data.repo.ActivityRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------- DTO для JSON-экспорта ----------

@Serializable
private data class ExportRoot(
    val exportedAt: String,
    val athleteId: Long,
    val bodyWeights: List<ExportBodyWeight>,
    val workouts: List<ExportWorkout>,
    val meals: List<ExportMeal>,
    val measurements: List<ExportMeasurement> = emptyList(),
    val activityDefinitions: List<ExportActivityDefinition> = emptyList(),
    val activityEntries: List<ExportActivityEntry> = emptyList(),
)

@Serializable
private data class ExportActivityDefinition(
    val key: String, val name: String, val kind: String, val goalMetric: String, val goals: List<Double>,
    val instructions: String, val weeklyScheduleNote: String?, val archived: Boolean,
)

@Serializable
private data class ExportActivityEntry(
    val activityKey: String, val activity: String, val date: String, val recordedAt: String,
    val reps: Int?, val durationSeconds: Long?, val distanceKm: Double?, val steps: Long?,
    val speedKmh: Double?, val inclinePercent: Double?, val note: String?, val isClean: Boolean,
    val id: Long,
    val workoutId: Long?,
    val source: String,
    val workoutKind: String?,
)

@Serializable
private data class ExportMeasurement(
    val date: String,
    val time: String,
    val type: String,
    val title: String,
    val valueCm: Double,
    val note: String? = null,
)

@Serializable
private data class ExportBodyWeight(
    val dateTime: String,
    val weightKg: Double,
    val fromWorkout: Boolean,
)

@Serializable
private data class ExportWorkout(
    val date: String,
    val startedAt: String,
    val endedAt: String,
    val durationMinutes: Long,
    val bodyWeightKg: Double? = null,
    val totalVolumeKg: Double,
    val sets: List<ExportSet>,
    val id: Long,
    val kind: String,
)

@Serializable
private data class ExportSet(
    val exercise: String,
    val muscleGroup: String,
    val setIndex: Int,
    val weightKg: Double,
    val reps: Int,
    val completedAt: String,
)

@Serializable
private data class ExportMeal(
    val id: Long,
    val date: String,
    val time: String,
    val name: String,
    val calories: Int,
    val proteinG: Double,
    val fatG: Double,
    val carbsG: Double,
    val mealType: String,
    val servingG: Double? = null,
    val caloriesPer100: Double? = null,
    val proteinPer100: Double? = null,
    val fatPer100: Double? = null,
    val carbsPer100: Double? = null,
    val needsEstimate: Boolean = false,
    // These are paths inside the device's private filesDir, not publicly accessible URLs.
    val photoPath: String? = null,
    val audioPath: String? = null,
    val audioDurationMs: Long? = null,
)

/**
 * Сборка экспортов (JSON/CSV) и share-интентов через FileProvider.
 * Держит только applicationContext-совместимый Context — передавать applicationContext.
 */
class ExportManager(
    private val context: Context,
    private val workoutRepository: WorkoutRepository,
    private val nutritionRepository: NutritionRepository,
    private val statsRepository: StatsRepository,
    private val measurementRepository: MeasurementRepository? = null,
    private val activityRepository: ActivityRepository? = null,
) {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun iso(millis: Long): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(zone))

    private fun localDate(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun isoDate(millis: Long): String =
        localDate(millis).format(DateTimeFormatter.ISO_LOCAL_DATE)

    private fun timeHm(millis: Long): String =
        DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(millis).atZone(zone))

    // ---------- JSON ----------

    /** Чистое построение JSON-строки экспорта (без IO с файлами — удобно тестировать). */
    suspend fun buildJsonString(now: Long = System.currentTimeMillis(), athleteId: Long = nutritionRepository.currentAthleteId): String {
        val weights = statsRepository.getWeightHistoryOnce(athleteId)
        val workouts = statsRepository.getAllFinishedWorkoutsOnce(athleteId).map { workout ->
            val sets = workoutRepository.getSetsForWorkoutOnce(workout.id)
            val ended = workout.endedAt ?: workout.startedAt
            ExportWorkout(
                id = workout.id,
                kind = workout.kind.name,
                date = isoDate(workout.startedAt),
                startedAt = iso(workout.startedAt),
                endedAt = iso(ended),
                durationMinutes = (ended - workout.startedAt) / 60_000,
                bodyWeightKg = workout.bodyWeightKg,
                totalVolumeKg = sets.sumOf { it.weightKg * it.reps },
                sets = sets.map { s ->
                    ExportSet(
                        exercise = s.exerciseName,
                        muscleGroup = s.muscleGroup,
                        setIndex = s.setIndex,
                        weightKg = s.weightKg,
                        reps = s.reps,
                        completedAt = iso(s.completedAt),
                    )
                },
            )
        }
        val meals = nutritionRepository.getAllOnce(athleteId).map { meal ->
            ExportMeal(
                id = meal.id,
                date = LocalDate.ofEpochDay(meal.epochDay).format(DateTimeFormatter.ISO_LOCAL_DATE),
                time = timeHm(meal.timestamp),
                name = meal.name,
                calories = meal.calories,
                proteinG = meal.proteinG,
                fatG = meal.fatG,
                carbsG = meal.carbsG,
                mealType = meal.mealType.name,
                servingG = meal.servingG,
                caloriesPer100 = meal.caloriesPer100,
                proteinPer100 = meal.proteinPer100,
                fatPer100 = meal.fatPer100,
                carbsPer100 = meal.carbsPer100,
                needsEstimate = meal.needsEstimate,
                photoPath = meal.photoPath,
                audioPath = meal.audioPath,
                audioDurationMs = meal.audioDurationMs,
            )
        }
        val definitions = activityRepository?.getAllDefinitions(athleteId).orEmpty()
        val byId = definitions.associateBy { it.id }
        val activityEntries = activityRepository?.getAllEntries(athleteId).orEmpty()
        val linkedWorkouts = activityEntries.mapNotNull { it.workoutId }.distinct().associateWith { id ->
            requireNotNull(workoutRepository.getWorkoutOnce(id)?.takeIf { it.athleteId == athleteId }) {
                "Занятие активности не найдено в этом профиле"
            }
        }
        val root = ExportRoot(
            exportedAt = iso(now),
            athleteId = athleteId,
            bodyWeights = weights.map {
                ExportBodyWeight(dateTime = iso(it.timestamp), weightKg = it.weightKg, fromWorkout = it.fromWorkout)
            },
            workouts = workouts,
            meals = meals,
            measurements = measurementRepository?.getAllOnce(athleteId).orEmpty().map { m ->
                ExportMeasurement(
                    date = LocalDate.ofEpochDay(m.epochDay).format(DateTimeFormatter.ISO_LOCAL_DATE),
                    time = timeHm(m.timestamp),
                    type = m.type.name,
                    title = m.type.title,
                    valueCm = m.valueCm,
                    note = m.note,
                )
            },
            activityDefinitions = definitions.map {
                ExportActivityDefinition(it.key, it.name, it.kind.name, it.goalMetric.name, it.goals,
                    it.instructions, it.weeklyScheduleNote, it.isArchived)
            },
            activityEntries = activityEntries.map { entry ->
                val definition = requireNotNull(byId[entry.activityId]) { "Описание активности не найдено" }
                ExportActivityEntry(definition.key, definition.name, LocalDate.ofEpochDay(entry.epochDay).toString(),
                    iso(entry.timestamp), entry.reps, entry.durationSeconds, entry.distanceKm, entry.steps,
                    entry.speedKmh, entry.inclinePercent, entry.note, entry.isClean,
                    entry.id, entry.workoutId, if (entry.workoutId == null) "DAILY_ACTIVITY" else "WORKOUT",
                    entry.workoutId?.let { linkedWorkouts.getValue(it).kind.name })
            },
        )
        return json.encodeToString(root)
    }

    // ---------- CSV ----------

    /** Число с запятой-разделителем, без хвостовых нулей: 60.0 → «60», 62.5 → «62,5». */
    private fun csvNum(value: Double): String {
        val s = String.format(Locale.ROOT, "%.2f", value)
            .trimEnd('0').trimEnd('.')
        return s.replace('.', ',')
    }

    /** RFC-эскейп: поле с ; " или переводом строки — в кавычки, кавычки удваиваются. */
    private fun csvField(raw: String): String =
        if (raw.contains(';') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')) {
            "\"" + raw.replace("\"", "\"\"") + "\""
        } else raw

    private fun row(vararg fields: String): String = fields.joinToString(";") { csvField(it) }

    suspend fun buildWorkoutSetsCsv(athleteId: Long = nutritionRepository.currentAthleteId): String {
        val sb = StringBuilder()
        sb.appendLine(row("date", "start", "end", "duration_min", "exercise", "muscle_group", "set_index", "weight_kg", "reps", "workout_id", "workout_kind"))
        for (workout in statsRepository.getAllFinishedWorkoutsOnce(athleteId)) {
            val ended = workout.endedAt ?: workout.startedAt
            val date = isoDate(workout.startedAt)
            val start = timeHm(workout.startedAt)
            val end = timeHm(ended)
            val durationMin = ((ended - workout.startedAt) / 60_000).toString()
            for (s in workoutRepository.getSetsForWorkoutOnce(workout.id)) {
                sb.appendLine(
                    row(
                        date, start, end, durationMin,
                        s.exerciseName, s.muscleGroup,
                        s.setIndex.toString(), csvNum(s.weightKg), s.reps.toString(),
                        workout.id.toString(), workout.kind.name,
                    )
                )
            }
        }
        return sb.toString()
    }

    suspend fun buildMealsCsv(athleteId: Long = nutritionRepository.currentAthleteId): String {
        val sb = StringBuilder()
        sb.appendLine(
            row(
                "date", "time", "meal_type", "name", "serving_g", "calories", "protein_g", "fat_g", "carbs_g",
                "kcal_per_100g", "protein_per_100g", "fat_per_100g", "carbs_per_100g",
            )
        )
        for (meal in nutritionRepository.getAllOnce(athleteId)) {
            sb.appendLine(
                row(
                    LocalDate.ofEpochDay(meal.epochDay).format(DateTimeFormatter.ISO_LOCAL_DATE),
                    timeHm(meal.timestamp),
                    meal.mealType.title,
                    meal.name,
                    meal.servingG?.let(::csvNum) ?: "",
                    meal.calories.toString(),
                    csvNum(meal.proteinG),
                    csvNum(meal.fatG),
                    csvNum(meal.carbsG),
                    meal.caloriesPer100?.let(::csvNum) ?: "",
                    meal.proteinPer100?.let(::csvNum) ?: "",
                    meal.fatPer100?.let(::csvNum) ?: "",
                    meal.carbsPer100?.let(::csvNum) ?: "",
                )
            )
        }
        return sb.toString()
    }

    suspend fun buildMeasurementsCsv(athleteId: Long = nutritionRepository.currentAthleteId): String {
        val sb = StringBuilder()
        sb.appendLine(row("date", "time", "type", "title", "value_cm", "note"))
        for (m in measurementRepository?.getAllOnce(athleteId).orEmpty()) {
            sb.appendLine(
                row(
                    LocalDate.ofEpochDay(m.epochDay).format(DateTimeFormatter.ISO_LOCAL_DATE),
                    timeHm(m.timestamp),
                    m.type.name,
                    m.type.title,
                    csvNum(m.valueCm),
                    m.note.orEmpty(),
                )
            )
        }
        return sb.toString()
    }

    suspend fun buildWeightsCsv(athleteId: Long = nutritionRepository.currentAthleteId): String {
        val sb = StringBuilder()
        sb.appendLine(row("date", "time", "weight_kg", "from_workout"))
        for (entry in statsRepository.getWeightHistoryOnce(athleteId)) {
            sb.appendLine(
                row(
                    isoDate(entry.timestamp),
                    timeHm(entry.timestamp),
                    csvNum(entry.weightKg),
                    if (entry.fromWorkout) "1" else "0",
                )
            )
        }
        return sb.toString()
    }

    suspend fun buildActivityCsv(athleteId: Long = nutritionRepository.currentAthleteId): String {
        val definitions = activityRepository?.getAllDefinitions(athleteId).orEmpty().associateBy { it.id }
        val entries = activityRepository?.getAllEntries(athleteId).orEmpty()
        val linkedWorkouts = entries.mapNotNull { it.workoutId }.distinct().associateWith { id ->
            requireNotNull(workoutRepository.getWorkoutOnce(id)?.takeIf { it.athleteId == athleteId }) {
                "Занятие активности не найдено в этом профиле"
            }
        }
        return buildString {
            appendLine(row("date", "recorded_at", "activity_key", "activity", "kind", "reps", "duration_seconds",
                "distance_km", "steps", "speed_kmh", "incline_percent", "clean_technique", "note", "entry_id", "workout_id", "workout_kind", "source"))
            for (entry in entries) {
                val definition = requireNotNull(definitions[entry.activityId]) { "Описание активности не найдено" }
                appendLine(row(LocalDate.ofEpochDay(entry.epochDay).toString(), iso(entry.timestamp),
                    definition.key, definition.name, definition.kind.name, entry.reps?.toString().orEmpty(),
                    entry.durationSeconds?.toString().orEmpty(), entry.distanceKm?.let(::csvNum).orEmpty(),
                    entry.steps?.toString().orEmpty(), entry.speedKmh?.let(::csvNum).orEmpty(),
                    entry.inclinePercent?.let(::csvNum).orEmpty(), if (entry.isClean) "1" else "0", entry.note.orEmpty(),
                    entry.id.toString(), entry.workoutId?.toString().orEmpty(),
                    entry.workoutId?.let { linkedWorkouts.getValue(it).kind.name }.orEmpty(),
                    if (entry.workoutId == null) "DAILY_ACTIVITY" else "WORKOUT"))
            }
        }
    }

    // ---------- Файлы и share-интенты ----------

    private fun exportsDir(): File = File(context.cacheDir, "exports").apply { mkdirs() }

    private fun uriFor(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    private fun todayStamp(): String = LocalDate.now(zone).format(DateTimeFormatter.ISO_LOCAL_DATE)

    /** Полный JSON-экспорт → chooser «поделиться файлом». */
    suspend fun exportJson(athleteId: Long = nutritionRepository.currentAthleteId): Intent = withContext(Dispatchers.IO) {
        val content = buildJsonString(athleteId = athleteId)
        val file = File(exportsDir(), "fitdiary-export-athlete-$athleteId-${todayStamp()}-${System.currentTimeMillis()}.json")
        file.writeText(content, Charsets.UTF_8)
        val uri = uriFor(file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, "Экспорт данных").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Четыре CSV (подходы, питание, вес, замеры) с BOM для Excel → chooser. */
    suspend fun exportCsv(athleteId: Long = nutritionRepository.currentAthleteId): Intent = withContext(Dispatchers.IO) {
        val stamp = "athlete-$athleteId-${todayStamp()}-${System.currentTimeMillis()}"
        val bom = "\uFEFF" // BOM — чтобы русский Excel распознал UTF-8
        val files = listOf(
            "fitdiary-sets-$stamp.csv" to buildWorkoutSetsCsv(athleteId),
            "fitdiary-meals-$stamp.csv" to buildMealsCsv(athleteId),
            "fitdiary-weights-$stamp.csv" to buildWeightsCsv(athleteId),
            "fitdiary-measurements-$stamp.csv" to buildMeasurementsCsv(athleteId),
            "fitdiary-activity-$stamp.csv" to buildActivityCsv(athleteId),
        ).map { (name, content) ->
            File(exportsDir(), name).apply { writeText(bom + content, Charsets.UTF_8) }
        }
        val uris = ArrayList<Uri>(files.map { uriFor(it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newRawUri(null, uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, "Экспорт данных").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
