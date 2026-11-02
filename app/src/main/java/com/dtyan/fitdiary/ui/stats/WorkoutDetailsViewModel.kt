package com.dtyan.fitdiary.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dtyan.fitdiary.data.db.SetWithExercise
import com.dtyan.fitdiary.data.db.Workout
import com.dtyan.fitdiary.data.db.ActivityEntry
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.ui.activity.ActivityEntryDraft
import com.dtyan.fitdiary.ui.activity.ActivityViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf

/** Подходы одного упражнения внутри тренировки. */
data class ExerciseGroup(
    val exerciseId: Long,
    val exerciseName: String,
    val muscleGroup: String,
    val sets: List<SetWithExercise>,
)

data class WorkoutDetailsUiState(
    val loading: Boolean = true,
    val workout: Workout? = null,
    val totalVolumeKg: Double = 0.0,
    val groups: List<ExerciseGroup> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val walkingEntries: List<ActivityEntry> = emptyList(),
)

class WorkoutDetailsViewModel(
    private val workoutId: Long,
    private val workoutRepository: WorkoutRepository,
    private val activityRepository: ActivityRepository? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(WorkoutDetailsUiState())
    val state: StateFlow<WorkoutDetailsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                combine(workoutRepository.observeWorkout(workoutId), workoutRepository.observeSetsForWorkout(workoutId)) { workout, sets ->
                    workout to sets
                }.collectLatest { (workout, sets) ->
                    val groups = sets.groupBy { it.exerciseId }.map { (exerciseId, exerciseSets) ->
                        ExerciseGroup(exerciseId, exerciseSets.first().exerciseName,
                            exerciseSets.first().muscleGroup, exerciseSets.sortedBy { it.setIndex })
                    }
                    val walking = workout?.let { activityRepository?.observeWalkingForWorkout(workoutId, it.athleteId) }
                        ?: flowOf(emptyList())
                    walking.collect { entries ->
                        _state.value = _state.value.copy(loading = false, workout = workout,
                            totalVolumeKg = sets.sumOf { it.weightKg * it.reps }, groups = groups, walkingEntries = entries)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = WorkoutDetailsUiState(loading = false, error = "Не удалось загрузить тренировку") }
        }
    }

    fun deleteWorkout(onDeleted: () -> Unit) = mutate {
        workoutRepository.deleteWorkout(workoutId)
        onDeleted()
    }

    fun repeatWorkout(onStarted: (Long) -> Unit) = mutate {
        val owner = _state.value.workout?.athleteId ?: return@mutate
        onStarted(workoutRepository.repeatWorkout(workoutId, listOf(owner)).first().id)
    }

    fun changeKind(kind: WorkoutKind, onSaved: () -> Unit) = mutate {
        val owner = _state.value.workout?.athleteId ?: return@mutate
        workoutRepository.setWorkoutKind(workoutId, kind, owner)
        onSaved()
    }

    fun clearError() { _state.value = _state.value.copy(error = null) }

    fun saveWalking(draft: ActivityEntryDraft, original: ActivityEntry?, onSaved: () -> Unit) = mutate {
        val owner = requireNotNull(_state.value.workout).athleteId
        val repository = requireNotNull(activityRepository)
        val input = ActivityViewModel.parseEntry(draft, ActivityKind.WALK)
        if (original == null) repository.saveWorkoutWalking(workoutId, input, owner)
        else {
            require(original.workoutId == workoutId && original.athleteId == owner && draft.entryId == original.id) {
                "Отрезок принадлежит другому занятию"
            }
            repository.updateEntry(original.id, input, owner)
        }
        onSaved()
    }

    fun deleteWalking(entry: ActivityEntry, onDeleted: () -> Unit) = mutate {
        val owner = requireNotNull(_state.value.workout).athleteId
        require(entry.workoutId == workoutId && entry.athleteId == owner) { "Отрезок принадлежит другому занятию" }
        requireNotNull(activityRepository).deleteEntry(entry.id, owner)
        onDeleted()
    }

    private fun mutate(action: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { _state.value = _state.value.copy(error = e.message ?: "Не удалось сохранить изменение") }
            catch (_: Exception) { _state.value = _state.value.copy(error = "Не удалось сохранить изменение. Попробуйте ещё раз.") }
            finally { _state.value = _state.value.copy(busy = false) }
        }
    }
}
