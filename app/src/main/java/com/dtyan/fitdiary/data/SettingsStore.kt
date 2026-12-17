package com.dtyan.fitdiary.data

import android.content.Context
import com.dtyan.fitdiary.domain.DailyPushUps
import com.dtyan.fitdiary.domain.ManualStepRegistry
import com.dtyan.fitdiary.domain.MeasurementType
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Настройки приложения поверх SharedPreferences, наружу — StateFlow. */
class SettingsStore(context: Context, private val activeAthleteId: StateFlow<Long> = MutableStateFlow(1L)) : ManualStepRegistry {

    data class Settings(
        val calorieGoal: Int = 2200,
        val proteinGoalG: Int = 150,
        val fatGoalG: Int = 70,
        val carbGoalG: Int = 250,
        /** Расчёт КБЖУ через ИИ: OpenAI-совместимый эндпоинт (chat/completions). */
        val aiBaseUrl: String = DEFAULT_AI_BASE_URL,
        val aiModel: String = DEFAULT_AI_MODEL,
        val aiApiKey: String = "",
        /** Какие зоны замеряем. */
        val trackedMeasurements: Set<MeasurementType> = MeasurementType.DEFAULT_TRACKED,
        /** Напоминание «давно не было замеров»: включено, через сколько дней тишины, в какой час. */
        val measurementReminderEnabled: Boolean = true,
        val measurementReminderDays: Int = 3,
        val measurementReminderHour: Int = 20,
        /** День (epochDay), с которого считаем тишину, если замеров ещё не было. */
        val measurementReminderSinceDay: Long = LocalDate.now().toEpochDay(),
        /** Необязательная сумма чистых отжиманий за день, отдельно от рекорда подхода. */
        val pushUpDailyGoal: Int? = null,
    ) {
        /** Ключ задан — кнопка «Рассчитать» в форме приёма активна. */
        val aiConfigured: Boolean get() = aiApiKey.isNotBlank() && aiBaseUrl.isNotBlank() && aiModel.isNotBlank()
    }

    companion object {
        const val DEFAULT_AI_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_AI_MODEL = "gpt-4o-mini"
        private const val MISSING_EQUIPMENT = "unavailableExercises"
        private const val EXERCISE_RATINGS = "exerciseRatings"
        private const val MAX_RATINGS_LENGTH = 100_000
        private val RATING_PAIR = Regex("([1-9][0-9]{0,18}):([1-5])")
        private const val PUSH_UP_DAILY_GOAL = "pushUpDailyGoal"
        /** Список id через запятую. Только на этом устройстве: в резервную копию не входит. */
        private const val MANUAL_WEIGHT_STEPS = "manualWeightSteps"
    }

    private val prefs = context.getSharedPreferences("fitdiary_settings", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val diaryId: String get() = checkNotNull(prefs.getString("diaryId", null))

    init {
        if (!prefs.contains("diaryId")) {
            check(prefs.edit().putString("diaryId", UUID.randomUUID().toString()).commit())
        }
        // Точка отсчёта тишины для напоминания фиксируется при первом запуске, иначе
        // «сегодня» сдвигалось бы при каждом старте и напоминание не сработало бы никогда.
        if (!prefs.contains("measurementReminderSinceDay")) {
            prefs.edit().putLong("measurementReminderSinceDay", LocalDate.now().toEpochDay()).apply()
        }
    }

    private val _settings = MutableStateFlow(settingsFor(activeAthleteId.value))
    val settings: StateFlow<Settings> = _settings.asStateFlow()
    private val pushUpDailyGoals = MutableStateFlow(readPushUpDailyGoals())
    private val equipmentRevision = MutableStateFlow(0L)
    private val ratingsRevision = MutableStateFlow(0L)
    // Фоновая синхронизация отслеживает оценки всех профилей, включая неактивные.
    internal val exerciseRatingsRevision = ratingsRevision.asStateFlow()

    private fun decodeRatings(encoded: String): Map<Long, Int> = buildMap {
        require(encoded.length in 1..MAX_RATINGS_LENGTH) { "Некорректный список оценок упражнений" }
        for (pair in encoded.splitToSequence(',')) {
            val match = requireNotNull(RATING_PAIR.matchEntire(pair)) { "Некорректная оценка упражнения" }
            val id = requireNotNull(match.groupValues[1].toLongOrNull()) { "Некорректный номер упражнения" }
            require(put(id, match.groupValues[2].toInt()) == null) { "Повторная оценка упражнения" }
        }
    }

    private fun encodeRatings(ratings: Map<Long, Int>): String =
        ratings.toSortedMap().entries.joinToString(",") { (id, stars) -> "$id:$stars" }
            .also { require(it.length <= MAX_RATINGS_LENGTH) { "Слишком много оценок упражнений" } }

    fun exerciseRatings(athleteId: Long): Map<Long, Int> {
        require(athleteId > 0)
        return prefs.getString(key(athleteId, EXERCISE_RATINGS), null)?.let(::decodeRatings).orEmpty()
    }

    fun observeExerciseRatings(athleteId: Long): Flow<Map<Long, Int>> {
        require(athleteId > 0)
        return ratingsRevision.map { exerciseRatings(athleteId) }.distinctUntilChanged()
    }

    @Synchronized
    fun setExerciseRating(athleteId: Long, exerciseId: Long, rating: Int?) {
        require(athleteId > 0 && exerciseId > 0)
        require(rating == null || rating in 1..5) { "Поставьте от 1 до 5 звёзд" }
        val current = exerciseRatings(athleteId)
        if (current[exerciseId] == rating) return
        val next = if (rating == null) current - exerciseId else current + (exerciseId to rating)
        val editor = prefs.edit()
        val name = key(athleteId, EXERCISE_RATINGS)
        if (next.isEmpty()) editor.remove(name) else editor.putString(name, encodeRatings(next))
        check(editor.commit()) { "Не удалось сохранить оценку упражнения" }
        ratingsRevision.value++
    }

    fun unavailableEquipmentExercises(athleteId: Long): Set<Long> =
        prefs.getString(key(athleteId, MISSING_EQUIPMENT), null)?.split(',')?.mapNotNull(String::toLongOrNull)?.toSet().orEmpty()

    fun observeUnavailableEquipmentExercises(athleteId: Long): Flow<Set<Long>> =
        equipmentRevision.map { unavailableEquipmentExercises(athleteId) }.distinctUntilChanged()

    @Synchronized
    fun setEquipmentUnavailable(athleteId: Long, exerciseId: Long, unavailable: Boolean) {
        require(athleteId > 0 && exerciseId > 0)
        val current = unavailableEquipmentExercises(athleteId)
        val updated = if (unavailable) current + exerciseId else current - exerciseId
        if (updated == current) return
        val editor = prefs.edit()
        val name = key(athleteId, MISSING_EQUIPMENT)
        if (updated.isEmpty()) editor.remove(name) else editor.putString(name, updated.sorted().joinToString(","))
        check(editor.commit()) { "Не удалось сохранить доступность тренажёра" }
        equipmentRevision.value++
    }

    init { scope.launch { activeAthleteId.collect { _settings.value = settingsFor(it) } } }

    private fun key(id: Long, name: String): String = "athlete.$id.$name"
    private fun readKey(id: Long, name: String): String =
        if (id == 1L && !prefs.contains(key(id, name))) name else key(id, name)

    fun settingsFor(athleteId: Long): Settings {
        require(athleteId > 0)
        val sinceKey = readKey(athleteId, "measurementReminderSinceDay")
        if (!prefs.contains(sinceKey)) {
            check(prefs.edit().putLong(sinceKey, LocalDate.now().toEpochDay()).commit())
        }
        fun k(name: String) = readKey(athleteId, name)
        val d = Settings()
        return Settings(
            calorieGoal = prefs.getInt(k("calorieGoal"), d.calorieGoal),
            proteinGoalG = prefs.getInt(k("proteinGoalG"), d.proteinGoalG),
            fatGoalG = prefs.getInt(k("fatGoalG"), d.fatGoalG),
            carbGoalG = prefs.getInt(k("carbGoalG"), d.carbGoalG),
            aiBaseUrl = prefs.getString("aiBaseUrl", d.aiBaseUrl) ?: d.aiBaseUrl,
            aiModel = prefs.getString("aiModel", d.aiModel) ?: d.aiModel,
            aiApiKey = prefs.getString("aiApiKey", d.aiApiKey) ?: d.aiApiKey,
            trackedMeasurements = prefs.getString(k("trackedMeasurements"), null)
                ?.let { MeasurementType.parseSet(it) } ?: d.trackedMeasurements,
            measurementReminderEnabled = prefs.getBoolean(k("measurementReminderEnabled"), d.measurementReminderEnabled),
            measurementReminderDays = prefs.getInt(k("measurementReminderDays"), d.measurementReminderDays),
            measurementReminderHour = prefs.getInt(k("measurementReminderHour"), d.measurementReminderHour),
            measurementReminderSinceDay = prefs.getLong(k("measurementReminderSinceDay"), d.measurementReminderSinceDay),
            pushUpDailyGoal = readPushUpDailyGoal(athleteId),
        )
    }

    private fun readPushUpDailyGoal(athleteId: Long): Int? {
        val name = key(athleteId, PUSH_UP_DAILY_GOAL)
        return if (prefs.contains(name)) prefs.getInt(name, 0) else null
    }

    private fun readPushUpDailyGoals(): Map<Long, Int> = buildMap {
        prefs.all.forEach { (name, value) ->
            if (name.startsWith("athlete.") && name.endsWith(".$PUSH_UP_DAILY_GOAL")) {
                val owner = name.removePrefix("athlete.").removeSuffix(".$PUSH_UP_DAILY_GOAL").toLongOrNull()
                if (owner != null && owner > 0 && value is Int) put(owner, value)
            }
        }
    }

    /** The subscription stays with its owner even when the selected profile changes. */
    fun observePushUpDailyGoal(athleteId: Long): Flow<Int?> {
        require(athleteId > 0)
        return pushUpDailyGoals.map { it[athleteId] }.distinctUntilChanged()
    }

    fun setPushUpDailyGoal(goal: Int?, athleteId: Long) {
        require(athleteId > 0)
        DailyPushUps.validateTarget(goal)
        val edit = prefs.edit()
        val name = key(athleteId, PUSH_UP_DAILY_GOAL)
        if (goal == null) edit.remove(name) else edit.putInt(name, goal)
        check(edit.commit()) { "Не удалось сохранить цель отжиманий" }
        publishSettings()
    }

    private fun publishSettings() {
        equipmentRevision.value++
        pushUpDailyGoals.value = readPushUpDailyGoals()
        _settings.value = settingsFor(activeAthleteId.value)
    }

    fun update(transform: (Settings) -> Settings) {
        val owner = activeAthleteId.value
        val next = transform(settingsFor(owner))
        DailyPushUps.validateTarget(next.pushUpDailyGoal)
        require(next.calorieGoal in 0..100_000 && next.proteinGoalG in 0..10_000 &&
            next.fatGoalG in 0..10_000 && next.carbGoalG in 0..10_000) { "Цели питания вне допустимого диапазона" }
        require(next.measurementReminderDays in 1..365 && next.measurementReminderHour in 0..23 &&
            next.measurementReminderSinceDay in -365_000L..365_000L && next.trackedMeasurements.isNotEmpty()) { "Проверьте настройки замеров" }
        fun k(name: String) = key(owner, name)
        check(prefs.edit()
            .putInt(k("calorieGoal"), next.calorieGoal)
            .putInt(k("proteinGoalG"), next.proteinGoalG)
            .putInt(k("fatGoalG"), next.fatGoalG)
            .putInt(k("carbGoalG"), next.carbGoalG)
            .putString("aiBaseUrl", next.aiBaseUrl)
            .putString("aiModel", next.aiModel)
            .putString("aiApiKey", next.aiApiKey)
            .putString(k("trackedMeasurements"), MeasurementType.encodeSet(next.trackedMeasurements))
            .putBoolean(k("measurementReminderEnabled"), next.measurementReminderEnabled)
            .putInt(k("measurementReminderDays"), next.measurementReminderDays)
            .putInt(k("measurementReminderHour"), next.measurementReminderHour)
            .putLong(k("measurementReminderSinceDay"), next.measurementReminderSinceDay)
            .apply {
                val goal = next.pushUpDailyGoal
                if (goal == null) remove(k(PUSH_UP_DAILY_GOAL)) else putInt(k(PUSH_UP_DAILY_GOAL), goal)
            }
            .commit()) { "Не удалось сохранить настройки" }
        publishSettings()
    }

    private fun manualWeightSteps(): Set<Long> =
        prefs.getString(MANUAL_WEIGHT_STEPS, null).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    override fun isWeightStepManual(exerciseId: Long): Boolean = exerciseId in manualWeightSteps()

    override fun markWeightStepManual(exerciseId: Long) {
        require(exerciseId > 0)
        val next = manualWeightSteps() + exerciseId
        check(prefs.edit().putString(MANUAL_WEIGHT_STEPS, next.sorted().joinToString(",")).commit()) { "Не удалось сохранить шаг веса" }
    }

    /** Подключение ИИ общее для всех профилей; пустые URL и модель возвращают значения по умолчанию. */
    fun updateAiConnection(baseUrl: String, model: String, apiKey: String) = update {
        it.copy(
            aiBaseUrl = baseUrl.trim().ifBlank { DEFAULT_AI_BASE_URL },
            aiModel = model.trim().ifBlank { DEFAULT_AI_MODEL },
            aiApiKey = apiKey.trim(),
        )
    }

    private val legacyKeys = setOf("calorieGoal", "proteinGoalG", "fatGoalG", "carbGoalG",
        "trackedMeasurements", "measurementReminderEnabled", "measurementReminderDays",
        "measurementReminderHour", "measurementReminderSinceDay")
    private val personalKeys = legacyKeys + setOf(PUSH_UP_DAILY_GOAL, MISSING_EQUIPMENT, EXERCISE_RATINGS)

    private fun safeKey(name: String): Boolean = name == "diaryId" || name in legacyKeys ||
        (Regex("athlete\\.[1-9][0-9]*\\.[A-Za-z]+").matches(name) &&
            name.substringAfterLast('.') in personalKeys && name.split('.')[1].toLongOrNull() != null)

    /** Neither the AI key nor its endpoint travels to another device in a backup. */
    fun exportSafeSettings(athleteIds: Set<Long>? = null, exerciseIds: Set<Long>? = null): String = buildJsonObject {
        prefs.all.filterKeys(::safeKey).toSortedMap().forEach { (name, value) ->
            if (name.endsWith(".$EXERCISE_RATINGS")) {
                val owner = name.split('.')[1].toLong()
                if (athleteIds != null && owner !in athleteIds) return@forEach
                val ratings = decodeRatings(value as String).filterKeys { exerciseIds == null || it in exerciseIds }
                if (ratings.isNotEmpty()) put(name, encodeRatings(ratings))
                return@forEach
            }
            when (value) {
                is String -> put(name, value)
                is Boolean -> put(name, value)
                is Number -> put(name, value)
            }
        }
    }.toString()

    fun validateSafeSettings(json: String, athleteIds: Set<Long>? = null, exerciseIds: Set<Long>? = null) {
        parseSafeSettings(json, athleteIds, exerciseIds)
    }

    private fun parseSafeSettings(json: String, athleteIds: Set<Long>? = null, exerciseIds: Set<Long>? = null): JsonObject {
        require(json.length <= 1_000_000) { "Слишком большой файл настроек" }
        val data = Json.parseToJsonElement(json) as? JsonObject ?: error("Неверный формат настроек")
        require(data.size <= 10_000) { "Слишком много настроек" }
        require(data["diaryId"]?.jsonPrimitive?.contentOrNull?.let {
            runCatching { UUID.fromString(it) }.isSuccess
        } == true) { "Нет идентификатора дневника" }
        data.forEach { (name, element) ->
            require(safeKey(name)) { "Неизвестная настройка: $name" }
            val value = element as? JsonPrimitive ?: error("Неверная настройка: $name")
            val field = name.substringAfterLast('.')
            when (field) {
                "diaryId" -> Unit
                EXERCISE_RATINGS -> {
                    require(value.isString) { "Некорректный список оценок упражнений" }
                    val ratings = decodeRatings(value.content)
                    require(athleteIds == null || name.split('.')[1].toLong() in athleteIds) { "Оценка без профиля" }
                    require(exerciseIds == null || exerciseIds.containsAll(ratings.keys)) { "Оценка без упражнения" }
                }
                MISSING_EQUIPMENT -> require(value.isString && value.content.length <= 100_000 &&
                    value.content.split(',').all { (it.toLongOrNull() ?: 0L) > 0 }) { "Некорректный список тренажёров" }
                "trackedMeasurements" -> require(value.isString && value.content.length <= 1000 && MeasurementType.parseSet(value.content).isNotEmpty())
                "measurementReminderEnabled" -> require(!value.isString && value.booleanOrNull != null)
                "measurementReminderSinceDay" -> require(!value.isString && value.longOrNull?.let { it in -365_000L..365_000L } == true)
                else -> {
                    val number = value.intOrNull
                    val allowed = when(field) {
                        "measurementReminderDays" -> 1..365
                        "measurementReminderHour" -> 0..23
                        "calorieGoal" -> 0..100_000
                        PUSH_UP_DAILY_GOAL -> 1..DailyPushUps.MAX_TARGET
                        else -> 0..10_000
                    }
                    require(!value.isString && number != null && number in allowed) { "Неверное значение: $name" }
                }
            }
        }
        return data
    }

    /** Validate before writing; synchronous commit allows the restore coordinator to roll back. */
    @Synchronized
    fun restoreSafeSettings(json: String) {
        val data = parseSafeSettings(json)
        val edit = prefs.edit()
        prefs.all.keys.filter(::safeKey).forEach { edit.remove(it) }
        data.forEach { (name, element) ->
            val value = element.jsonPrimitive
            when {
                value.isString -> edit.putString(name, value.content)
                value.booleanOrNull != null -> edit.putBoolean(name, value.boolean)
                name.endsWith("measurementReminderSinceDay") -> edit.putLong(name, value.long)
                else -> edit.putInt(name, value.int)
            }
        }
        check(edit.commit()) { "Не удалось восстановить настройки" }
        ratingsRevision.value++
        publishSettings()
    }
}
