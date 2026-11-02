package com.dtyan.fitdiary.ui.workout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dtyan.fitdiary.data.db.SetWithExercise
import com.dtyan.fitdiary.data.db.Workout
import com.dtyan.fitdiary.data.db.ActivityEntry
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.ExerciseRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.ui.activity.ActivityEntryDraft
import com.dtyan.fitdiary.ui.activity.ActivityViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class ExerciseGroupUi(
    val exerciseId: Long,
    val name: String,
    val muscleGroup: String,
    val sets: List<SetWithExercise>,
    val photoPath: String? = null,
    val planned: Boolean = false,
    val targetSets: Int? = null,
    val targetReps: Int? = null,
    val note: String? = null,
    val completed: Boolean = false,
    /** Пропущено в этой тренировке: «Следующее» его не предлагает. */
    val skipped: Boolean = false,
    /** У участника стоит отметка «Не нравится». */
    val disliked: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveWorkoutViewModel(
    private val workoutId: Long,
    private val workoutRepository: WorkoutRepository,
    private val exerciseRepository: ExerciseRepository? = null,
    private val activityRepository: ActivityRepository? = null,
) : ViewModel() {
    val workout = workoutRepository.observeWorkout(workoutId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val sets = workoutRepository.observeSetsForWorkout(workoutId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val participants = workoutRepository.observeGroupWorkouts(workoutId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val walking = workout.filterNotNull().map { it.athleteId }.distinctUntilChanged()
        .flatMapLatest { owner -> activityRepository?.observeWalkingForWorkout(workoutId, owner) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Отметки «Не нравится» участника этой тренировки, а не профиля в шапке. */
    private val dislikedIds = workout.filterNotNull().map { it.athleteId }.distinctUntilChanged()
        .flatMapLatest { owner -> exerciseRepository?.observeDislikedIds(owner) ?: flowOf(emptySet()) }
    val exerciseGroups = combine(sets, workoutRepository.observePlan(workoutId), dislikedIds.onStart { emit(emptySet()) }) { list, plan, disliked ->
        val byExercise = list.groupBy { it.exerciseId }
        val planned = plan.map { entry -> ExerciseGroupUi(
            entry.exercise.id, entry.exercise.name, entry.exercise.muscleGroup,
            byExercise[entry.exercise.id].orEmpty(), entry.exercise.photoPath,
            planned = true, targetSets = entry.targetSets, targetReps = entry.targetReps,
            note = entry.note, completed = entry.completedAt != null, skipped = entry.skippedAt != null,
            disliked = entry.exercise.id in disliked,
        ) }
        planned + byExercise.filterKeys { id -> plan.none { it.exercise.id == id } }.map { (id, rows) ->
            ExerciseGroupUi(id, rows.first().exerciseName, rows.first().muscleGroup, rows, rows.first().photoPath,
                disliked = id in disliked)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun clearError() { _error.value = null }

    /** The routed workout owns this operation even if the global profile changes during IO. */
    fun saveWalking(draft: ActivityEntryDraft, original: ActivityEntry?, onSaved: () -> Unit) =
        act("Не удалось сохранить ходьбу. Попробуйте ещё раз.") {
            val owner = requireNotNull(workoutRepository.getWorkoutOnce(workoutId)) { "Занятие не найдено" }.athleteId
            val repository = requireNotNull(activityRepository)
            val input = ActivityViewModel.parseEntry(draft, ActivityKind.WALK)
            if (original == null) repository.saveWorkoutWalking(workoutId, input, owner)
            else {
                require(original.athleteId == owner && original.workoutId == workoutId && draft.entryId == original.id) {
                    "Эта запись принадлежит другому занятию"
                }
                repository.updateEntry(original.id, input.copy(clientToken = original.clientToken), owner)
            }
            onSaved()
        }

    fun deleteWalking(entry: ActivityEntry, onDeleted: () -> Unit) = act("Не удалось удалить ходьбу. Попробуйте ещё раз.") {
        val owner = requireNotNull(workoutRepository.getWorkoutOnce(workoutId)) { "Занятие не найдено" }.athleteId
        require(entry.athleteId == owner && entry.workoutId == workoutId) { "Эта запись принадлежит другому занятию" }
        requireNotNull(activityRepository).deleteEntry(entry.id, owner)
        onDeleted()
    }

    fun markComplete(exerciseId: Long, done: Boolean) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try { workoutRepository.markExerciseComplete(workoutId, exerciseId, done) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { _error.value = "Не удалось изменить отметку. Попробуйте ещё раз." }
            finally { _busy.value = false }
        }
    }

    /** «Пропустить в этой тренировке» или вернуть пропущенное в план. */
    fun skip(exerciseId: Long, skipped: Boolean) = act("Не удалось изменить отметку. Попробуйте ещё раз.") {
        workoutRepository.skipExercise(workoutId, exerciseId, skipped)
    }

    fun setDisliked(exerciseId: Long, disliked: Boolean) = act("Не удалось изменить отметку. Попробуйте ещё раз.") {
        val owner = requireNotNull(workoutRepository.getWorkoutOnce(workoutId)) { "Тренировка не найдена" }.athleteId
        requireNotNull(exerciseRepository).setDisliked(exerciseId, disliked, owner)
    }

    private fun act(failure: String, action: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { _error.value = e.message ?: failure }
            catch (_: Exception) { _error.value = failure }
            finally { _busy.value = false }
        }
    }

    fun cancelWorkout(onClosed: () -> Unit) = close(onClosed) { workoutRepository.deleteWorkout(workoutId) }
    fun finishWorkout(bodyWeightKg: Double?, onClosed: () -> Unit) {
        if (bodyWeightKg != null && (!bodyWeightKg.isFinite() || bodyWeightKg <= 0 || bodyWeightKg >= 500)) return
        close(onClosed) { workoutRepository.finishWorkout(workoutId, bodyWeightKg) }
    }
    fun finishGroup(bodyWeights: Map<Long, Double>, onClosed: () -> Unit) {
        if (bodyWeights.values.any { !it.isFinite() || it <= 0 || it >= 500 }) return
        close(onClosed) { workoutRepository.finishGroupWorkout(workoutId, bodyWeights) }
    }
    private fun close(onClosed: () -> Unit, action: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try { action(); onClosed() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { _error.value = "Не удалось сохранить. Попробуйте ещё раз."; _busy.value = false }
        }
    }
}
