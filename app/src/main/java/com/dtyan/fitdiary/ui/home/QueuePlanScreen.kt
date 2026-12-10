package com.dtyan.fitdiary.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.WorkoutPlanEntry
import com.dtyan.fitdiary.data.repo.RollingWorkoutRepository
import com.dtyan.fitdiary.domain.ExerciseGuides
import com.dtyan.fitdiary.ui.common.*
import com.dtyan.fitdiary.ui.sync.AccountPlansBanner
import com.dtyan.fitdiary.ui.workout.UnavailableEquipmentSettings

internal const val NO_EXERCISES = "Для этой тренировки нет доступных упражнений. Проверьте исключённые тренажёры и отметки «Не нравится»."

@Composable
internal fun homeViewModel(): HomeViewModel {
    val container = LocalContext.current.appContainer
    return viewModel {
        HomeViewModel(container.workoutRepository, container.statsRepository, container.rollingWorkouts,
            container.activityRepository, container.settings)
    }
}

@Composable
internal fun activePlanEntries(workoutId: Long?): List<WorkoutPlanEntry> {
    if (workoutId == null) return emptyList()
    val container = LocalContext.current.appContainer
    return key(workoutId) {
        remember(container, workoutId) { container.workoutRepository.observePlan(workoutId) }
            .collectAsStateWithLifecycle(emptyList()).value
    }
}

@Composable
fun QueuePlanScreen(onOpenWorkout: (Long) -> Unit) = FitSectionScope(FitSection.WORKOUT) {
    val container = LocalContext.current.appContainer
    val owner by container.profiles.activeId.collectAsStateWithLifecycle()
    var importFile by rememberSaveable(owner) { mutableStateOf(false) }
    val vm = homeViewModel()
    val visits by vm.upcoming.collectAsStateWithLifecycle()
    val active by vm.activeWorkout.collectAsStateWithLifecycle()
    val starting by vm.starting.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val activeQueued = active?.takeIf { RollingWorkoutRepository.isQueued(it) }
    val activePlan = activePlanEntries(activeQueued?.id)
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TabHeader(title = "План") },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("queue-list"),
            contentPadding = PaddingValues(start = FitDimens.ScreenPadding, end = FitDimens.ScreenPadding, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(FitDimens.ItemGap),
        ) {
            item {
                Text("Очередь тренировок", style = MaterialTheme.typography.titleLarge)
                Text("Завершите силовую хотя бы с одним записанным подходом, чтобы перейти к следующей. После перерыва очередь продолжится с того же места.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (visits.isNullOrEmpty()) item { Text(if (visits == null) "Загружаем упражнения…" else NO_EXERCISES) }
            itemsIndexed(visits.orEmpty()) { index, visit ->
                val current = activeQueued != null && index == 0
                val first = if (current) activePlan.firstOrNull { it.completedAt == null && it.skippedAt == null }?.exercise
                    else visit.items.firstOrNull()?.exercise
                var expanded by rememberSaveable(index, visit.title) { mutableStateOf(false) }
                FitCard(modifier = Modifier.testTag("queue-visit-$index")) {
                    Text(when {
                        current -> "Сейчас"
                        index == 0 -> "Следующая тренировка"
                        else -> "Тренировка ${index + 1} в очереди"
                    }, style = MaterialTheme.typography.labelLarge, color = sectionColors().accent)
                    Text(visit.title, style = MaterialTheme.typography.titleLarge)
                    if (first != null && !expanded) {
                        Text("Следующее упражнение · ${first.name}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (visit.items.isNotEmpty() || (current && activePlan.isNotEmpty())) {
                        FitButton(if (expanded) "Свернуть упражнения" else "Все упражнения", { expanded = !expanded },
                            icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, kind = FitButtonKind.Plain, compact = true)
                    } else Text(NO_EXERCISES, style = MaterialTheme.typography.bodyMedium)
                    if (expanded) {
                        if (current) activePlan.forEach { row ->
                            QueueExerciseRow(row.exercise, row.targetSets, row.targetReps, row.note, when {
                                row.completedAt != null -> "Выполнено"
                                row.skippedAt != null -> "Пропущено"
                                else -> null
                            })
                        } else visit.items.forEach { row -> QueueExerciseRow(row.exercise, row.targetSets, row.targetReps, row.note) }
                    }
                    if (index == 0 && (active == null || current)) {
                        FitButton(if (current) "Продолжить" else "Начать", {
                            val running = activeQueued
                            if (running == null) vm.startWorkout(onOpenWorkout) else onOpenWorkout(running.id)
                        }, modifier = Modifier.fillMaxWidth(), enabled = !starting && (current || first != null))
                    }
                }
            }
            if (error != null) item { Text(error.orEmpty(), color = MaterialTheme.colorScheme.error) }
            item { UnavailableEquipmentSettings() }
            item { AccountPlansBanner() }
            item { FitButton("План из файла", { importFile = true }, kind = FitButtonKind.Plain) }
        }
    }
    if (importFile) PlanFileDialog(owner) { importFile = false }
}

@Composable
private fun QueueExerciseRow(
    exercise: Exercise,
    sets: Int?,
    reps: Int?,
    note: String?,
    status: String? = null,
) {
    HorizontalDivider()
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        ExerciseGuideThumb(ExerciseGuides.forExercise(exercise), exercise.photoPath, size = 48.dp, displayName = exercise.name)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(exercise.name, style = MaterialTheme.typography.titleSmall)
            val goal = listOfNotNull(
                sets?.let { "$it ${Format.plural(it, "подход", "подхода", "подходов")}" },
                reps?.let { "$it ${Format.plural(it, "повтор", "повтора", "повторов")}" },
                status,
            ).joinToString(" · ")
            if (goal.isNotEmpty()) Text(goal, style = MaterialTheme.typography.labelMedium, color = sectionColors().accent)
            if (!note.isNullOrBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
}
