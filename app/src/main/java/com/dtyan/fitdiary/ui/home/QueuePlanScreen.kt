package com.dtyan.fitdiary.ui.home

import com.dtyan.fitdiary.domain.prescribedLoad
import com.dtyan.fitdiary.domain.guidanceAfterLoad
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
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import com.dtyan.fitdiary.data.repo.RollingWorkoutRepository
import com.dtyan.fitdiary.domain.ExerciseGuides
import com.dtyan.fitdiary.ui.common.*
import com.dtyan.fitdiary.ui.sync.DiarySyncDialog
import com.dtyan.fitdiary.ui.sync.PlanCheckStatus
import com.dtyan.fitdiary.ui.sync.AccountPlansBanner
import com.dtyan.fitdiary.ui.sync.AccountPlansDialog
import com.dtyan.fitdiary.ui.workout.UnavailableEquipmentSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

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
    val latestDailyPlan by remember(container, owner) {
        container.database.activityDao().observePlans(owner).map { DailyStrengthDelivery.latest(it) }
            .distinctUntilChanged().flowOn(Dispatchers.IO)
    }.collectAsStateWithLifecycle(null)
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
                val count = visits?.size ?: 0
                if (count > 0) {
                    val stock = if (activeQueued == null) "В запасе · $count" else "Сейчас в работе · 1. Следом · ${count - 1}"
                    Text("$stock. Занятия доступны офлайн. Завершите силовую хотя бы с одним записанным подходом, чтобы перейти к следующей.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (visits == null) item { Text("Загружаем упражнения…") }
            if (visits?.isEmpty() == true) item { WaitingForDailyPlan(showPlanHistory = true) }
            latestDailyPlan?.let { daily -> item("daily-plan-overview") {
                var expanded by rememberSaveable(daily.key) { mutableStateOf(false) }
                FitCard {
                    FitButton(if (expanded) "Свернуть комментарий" else "Комментарий к плану", { expanded = !expanded },
                        icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, kind = FitButtonKind.Plain)
                    if (expanded) {
                        Text(daily.name, style = MaterialTheme.typography.titleMedium)
                        Text(daily.overview, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } }
            val otherWorkout = active?.takeUnless { RollingWorkoutRepository.isQueued(it) }
            if (otherWorkout != null) item {
                FitButton("Продолжить текущее занятие", { onOpenWorkout(otherWorkout.id) }, Modifier.fillMaxWidth())
            }
            itemsIndexed(visits.orEmpty()) { index, visit ->
                val current = activeQueued != null && index == 0
                val activeItem = activePlan.firstOrNull { it.completedAt == null && it.skippedAt == null }
                val first = if (current) activeItem?.exercise else visit.items.firstOrNull()?.exercise
                val firstLoad = (if (current) activeItem?.note else visit.items.firstOrNull()?.note).prescribedLoad()
                var expanded by rememberSaveable(index, visit.title) { mutableStateOf(false) }
                FitCard(modifier = Modifier.testTag("queue-visit-$index")) {
                    Text(when {
                        current -> "Сейчас"
                        index == 0 -> "Следующая тренировка"
                        else -> "Тренировка ${index + 1} в очереди"
                    }, style = MaterialTheme.typography.labelLarge, color = sectionColors().accent)
                    Text(DailyStrengthDelivery.displayTitle(visit.title), style = MaterialTheme.typography.titleLarge)
                    if (first != null && !expanded) {
                        Text("Следующее упражнение · ${first.name}", style = MaterialTheme.typography.bodyMedium)
                        firstLoad?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = sectionColors().accent) }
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
            if (visits?.isEmpty() != true) item { AccountPlansBanner() }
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
            val load = note.prescribedLoad()
            val goal = if (load != null) listOfNotNull(load, status).joinToString(" · ") else listOfNotNull(
                sets?.let { "$it ${Format.plural(it, "подход", "подхода", "подходов")}" },
                reps?.let { "$it ${Format.plural(it, "повтор", "повтора", "повторов")}" },
                status,
            ).joinToString(" · ")
            if (goal.isNotEmpty()) Text(goal, style = MaterialTheme.typography.labelMedium, color = sectionColors().accent)
            note.guidanceAfterLoad()?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
internal fun WaitingForDailyPlan(showPlanHistory: Boolean = false) {
    val sync = LocalContext.current.appContainer.diarySync
    val status by sync.store.status.collectAsStateWithLifecycle()
    var settings by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    FitCard {
        Text("Ждём ежедневный план", style = MaterialTheme.typography.titleLarge)
        Text(if (status.signedIn) "Готовые силовые закончились. Новые занятия появятся здесь после получения следующего плана."
            else "Готовые силовые закончились. Подключите аккаунт, чтобы получать новые занятия для этого профиля.",
            style = MaterialTheme.typography.bodyMedium)
        if (status.signedIn) {
            PlanCheckStatus(sync, status, onOpenSync = { settings = true })
            if (showPlanHistory) FitButton("Полученные планы", { history = true }, kind = FitButtonKind.Plain)
        } else FitButton("Подключить аккаунт", { settings = true }, kind = FitButtonKind.Outlined)
    }
    if (settings) DiarySyncDialog(sync, onDismiss = { settings = false })
    else if (history) AccountPlansDialog(sync, onOpenSync = { settings = true }, onDismiss = { history = false })
}
