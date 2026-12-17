package com.dtyan.fitdiary.data.repo

import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AthleteDao
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.ExerciseDao
import com.dtyan.fitdiary.data.db.WorkoutSetDao
import com.dtyan.fitdiary.domain.ExercisePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ExerciseRepository(
    private val exerciseDao: ExerciseDao,
    private val setDao: WorkoutSetDao,
    private val activeAthleteId: StateFlow<Long> = MutableStateFlow(1L),
    private val settings: SettingsStore? = null,
    private val athleteDao: AthleteDao? = null,
) {
    private val preferenceMutex = Mutex()
    val currentAthleteId: Long get() = activeAthleteId.value
    fun observeExercises(): Flow<List<Exercise>> = exerciseDao.observeActive()

    suspend fun getById(id: Long): Exercise? = exerciseDao.getById(id)

    suspend fun addCustom(
        name: String,
        muscleGroup: String,
        equipment: String = "Тренажёр",
        photoPath: String? = null,
    ): Long = exerciseDao.insert(
        Exercise(
            name = name.trim(),
            muscleGroup = muscleGroup,
            equipment = equipment,
            photoPath = photoPath,
            isCustom = true,
        )
    )

    suspend fun rename(exercise: Exercise, newName: String) =
        exerciseDao.update(exercise.copy(name = newName.trim()))

    /** Привязать/заменить/убрать (null) фото тренажёра. Старый файл удаляет вызывающий. */
    suspend fun updatePhoto(exercise: Exercise, photoPath: String?) =
        exerciseDao.update(exercise.copy(photoPath = photoPath))

    /** Скрыть из каталога (история подходов сохраняется). */
    suspend fun archive(exercise: Exercise) =
        exerciseDao.update(exercise.copy(isArchived = true))

    /** id упражнений, которыми пользователь уже пользовался — для блока «недавние». */
    suspend fun usedExerciseIds(athleteId: Long = activeAthleteId.value): List<Long> = setDao.usedExerciseIds(athleteId)

    suspend fun updateWeightStep(exerciseId: Long, step: Double) {
        require(step.isFinite() && step > 0) { "Шаг веса должен быть больше нуля" }
        exerciseDao.setWeightStep(exerciseId, step)
    }

    suspend fun setWeightStep(exerciseId: Long, stepKg: Double) = updateWeightStep(exerciseId, stepKg)

    /** Вес → число подходов по упражнению во всех тренировках: из этого подбирается шаг шкалы. */
    suspend fun weightUsage(exerciseId: Long): Map<Double, Int> =
        setDao.weightUsage(exerciseId).associate { it.weightKg to it.sets }

    /** Только явные оценки. Профиль всех подписок фиксируется в момент вызова. */
    fun observeRatings(athleteId: Long = activeAthleteId.value): Flow<Map<Long, Int>> =
        settings?.observeExerciseRatings(athleteId) ?: flowOf(emptyMap())

    suspend fun setRating(exerciseId: Long, rating: Int?, athleteId: Long = activeAthleteId.value) {
        require(athleteId > 0 && exerciseId > 0)
        val store = checkNotNull(settings)
        preferenceMutex.withLock {
            if (rating != null) {
                requireNotNull(exerciseDao.getById(exerciseId)) { "Упражнение не найдено" }
                if (athleteDao != null) requireNotNull(athleteDao.getById(athleteId)) { "Профиль не найден" }
            }
            withContext(Dispatchers.IO) { store.setExerciseRating(athleteId, exerciseId, rating) }
        }
    }

    fun observeFavoriteIds(athleteId: Long = activeAthleteId.value): Flow<Set<Long>> =
        combine(exerciseDao.observeFavoriteIds(athleteId), observeRatings(athleteId)) { raw, ratings ->
            ExercisePreferences.effectiveFavorites(raw.toSet(), ratings)
        }.distinctUntilChanged()

    /**
     * Отметить/снять избранное. Идемпотентно: повтор не меняет время добавления и не падает.
     * Избранное снимает отметку «Не нравится».
     */
    suspend fun setFavorite(exerciseId: Long, favorite: Boolean, athleteId: Long = activeAthleteId.value) {
        setMark(athleteId, exerciseId, isFavorite = true, enabled = favorite)
    }

    /** id упражнений с отметкой «Не нравится» у профиля; профиль фиксируется в момент вызова. */
    fun observeDislikedIds(athleteId: Long = activeAthleteId.value): Flow<Set<Long>> =
        combine(exerciseDao.observeDislikedIds(athleteId), observeRatings(athleteId)) { raw, ratings ->
            ExercisePreferences.effectiveDislikes(raw.toSet(), ratings)
        }.distinctUntilChanged()

    /** Отметить/снять «Не нравится». Отметка снимает избранное; повтор ничего не меняет. */
    suspend fun setDisliked(exerciseId: Long, disliked: Boolean, athleteId: Long = activeAthleteId.value) {
        setMark(athleteId, exerciseId, isFavorite = false, enabled = disliked)
    }

    private suspend fun setMark(athleteId: Long, exerciseId: Long, isFavorite: Boolean, enabled: Boolean) {
        require(athleteId > 0) { "Профиль не выбран" }
        require(exerciseId > 0) { "Упражнение не выбрано" }
        preferenceMutex.withLock {
            // Ручное переключение заменяет оценку. Снятие отметки кнопкой не должно
            // заново включить скрытую противоположную отметку из Room.
            val rating = settings?.exerciseRatings(athleteId)?.get(exerciseId)
            val active = rating == (if (isFavorite) 5 else 1)
            if (rating != null && enabled == active) return
            // Room suspend calls already dispatch their own work. Keep observer ordering
            // on the caller's dispatcher and move only the blocking preference commit to IO.
            withContext(NonCancellable) {
                when {
                    enabled && isFavorite -> exerciseDao.markFavorite(athleteId, exerciseId, System.currentTimeMillis())
                    enabled -> exerciseDao.markDisliked(athleteId, exerciseId, System.currentTimeMillis())
                    else -> {
                        if (isFavorite || rating != null) exerciseDao.deleteFavorite(athleteId, exerciseId)
                        if (!isFavorite || rating != null) exerciseDao.deleteDislike(athleteId, exerciseId)
                    }
                }
                if (rating != null) withContext(Dispatchers.IO) {
                    settings?.setExerciseRating(athleteId, exerciseId, null)
                }
            }
        }
    }
}
