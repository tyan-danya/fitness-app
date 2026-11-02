package com.dtyan.fitdiary.ui.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.MonitorWeight
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.db.SetWithExercise
import com.dtyan.fitdiary.domain.ExerciseGuides
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.domain.title
import com.dtyan.fitdiary.ui.workout.MorningWalkingCard
import com.dtyan.fitdiary.ui.workout.MorningWalkingDialog
import com.dtyan.fitdiary.ui.common.DetailTopBar
import com.dtyan.fitdiary.ui.common.EmptyState
import com.dtyan.fitdiary.ui.common.ExerciseGuideThumb
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.FitButtonRow
import com.dtyan.fitdiary.ui.common.FitSection
import com.dtyan.fitdiary.ui.common.FitSectionScope
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.common.IllustrationSearch
import com.dtyan.fitdiary.ui.common.MenuAction
import com.dtyan.fitdiary.ui.common.OverflowMenu
import com.dtyan.fitdiary.ui.theme.fitAccents
import java.time.Instant
import java.time.ZoneId

@Composable
fun WorkoutDetailsScreen(
    workoutId: Long,
    onBack: () -> Unit,
    onRepeatWorkout: ((Long) -> Unit)? = null,
    onSaveTemplate: ((Long) -> Unit)? = null,
) = FitSectionScope(FitSection.STATS) {
    val container = LocalContext.current.appContainer
    val vm: WorkoutDetailsViewModel = viewModel(key = "workout_details_$workoutId") {
        WorkoutDetailsViewModel(
            workoutId = workoutId,
            workoutRepository = container.workoutRepository,
            activityRepository = container.activityRepository,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var showDelete by rememberSaveable(workoutId) { mutableStateOf(false) }
    var showKind by rememberSaveable(workoutId) { mutableStateOf(false) }
    var showWalking by rememberSaveable(workoutId) { mutableStateOf(false) }
    var walkingEditorId by rememberSaveable(workoutId) { mutableStateOf<Long?>(null) }
    var walkingDeleteId by rememberSaveable(workoutId) { mutableStateOf<Long?>(null) }
    val athletes by container.profiles.allProfiles.collectAsStateWithLifecycle(emptyList())

    val workout = state.workout
    val title = if (workout != null) {
        val date = Instant.ofEpochMilli(workout.startedAt)
            .atZone(ZoneId.systemDefault()).toLocalDate()
        "${workout.kind.title} · ${Format.dateShort(date)}"
    } else {
        "Тренировка"
    }
    val owner = workout?.let { w -> athletes.firstOrNull { it.id == w.athleteId }?.name ?: "Участник" }

    Scaffold(
        // Отступы системных панелей уже применяет внешний Scaffold в AppRoot — иначе они удвоятся
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            DetailTopBar(
                title = title,
                subtitle = owner,
                onBack = onBack,
                actions = {
                    if (workout != null) OverflowMenu(listOf(
                        MenuAction("Изменить тип занятия", Icons.Rounded.Tune) { vm.clearError(); showKind = true },
                        MenuAction("Удалить тренировку", Icons.Rounded.Delete, destructive = true) { showDelete = true },
                    ), enabled = !state.busy)
                },
            )
        },
    ) { innerPadding ->
        when {
            state.loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = fitAccents.stats) }
            }
            workout == null -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyState(
                        title = state.error ?: "Тренировка не найдена",
                        subtitle = null,
                        illustration = { IllustrationSearch(size = 96.dp) },
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    state.error?.let { error ->
                        item(key = "error") { Text(error, color = MaterialTheme.colorScheme.error) }
                    }
                    item(key = "summary") {
                        WorkoutHeaderCard(
                            startedAt = workout.startedAt,
                            endedAt = workout.endedAt,
                            setCount = state.groups.sumOf { it.sets.size },
                            totalVolumeKg = state.totalVolumeKg,
                            bodyWeightKg = workout.bodyWeightKg,
                        )
                    }
                    if (workout.kind == WorkoutKind.MORNING || state.walkingEntries.isNotEmpty()) item(key = "walking") {
                        MorningWalkingCard(state.walkingEntries, owner ?: "Участник", state.busy,
                            onAdd = { vm.clearError(); walkingEditorId = null; showWalking = true },
                            onEdit = { vm.clearError(); walkingEditorId = it.id; showWalking = true },
                            onDelete = { vm.clearError(); walkingDeleteId = it.id })
                    }
                    items(state.groups, key = { it.exerciseId }) { group ->
                        ExerciseGroupCard(group)
                    }
                    if ((onSaveTemplate != null || onRepeatWorkout != null) && state.groups.isNotEmpty()) item(key = "actions") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FitButtonRow(
                                first = { m ->
                                    if (onRepeatWorkout != null) FitButton(if (state.busy) "Готовим…" else "Повторить список упражнений",
                                        { vm.repeatWorkout(onRepeatWorkout) }, m, kind = FitButtonKind.Tonal,
                                        icon = Icons.Rounded.Replay, enabled = !state.busy, section = FitSection.WORKOUT)
                                },
                                second = { m ->
                                    if (onSaveTemplate != null) FitButton("Сохранить как программу", { onSaveTemplate(workoutId) }, m,
                                        kind = FitButtonKind.Outlined, icon = Icons.Rounded.Bookmarks, enabled = !state.busy,
                                        section = FitSection.WORKOUT)
                                },
                                minWidthForRow = 360.dp,
                            )
                            Text("Повтор создаёт новую тренировку с теми же упражнениями. Подходы и веса не копируются.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (showDelete) AlertDialog(
        onDismissRequest = { if (!state.busy) showDelete = false },
        title = { Text("Удалить эту тренировку?") },
        text = { Column {
            Text("Занятие, его подходы, отрезки дорожки и связанное взвешивание будут удалены. Занятия друзей сохранятся.")
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = !state.busy, onClick = {
            vm.deleteWorkout { showDelete = false; onBack() }
        }) { Text(if (state.busy) "Удаляем…" else "Удалить", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(enabled = !state.busy, onClick = { showDelete = false }) { Text("Отмена") } },
    )
    val editedWalk = state.walkingEntries.firstOrNull { it.id == walkingEditorId }
    if (showWalking && workout != null && (walkingEditorId == null || editedWalk != null)) {
        MorningWalkingDialog(workoutId,
            Instant.ofEpochMilli(workout.startedAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay(),
            editedWalk, owner ?: "Участник", state.busy, state.error,
            onEdit = vm::clearError, onDismiss = { showWalking = false; vm.clearError() },
            onSave = { draft -> vm.saveWalking(draft, editedWalk) { showWalking = false } })
    }
    state.walkingEntries.firstOrNull { it.id == walkingDeleteId }?.let { entry ->
        AlertDialog(onDismissRequest = { if (!state.busy) walkingDeleteId = null },
            title = { Text("Удалить отрезок дорожки?") },
            text = { Column {
                Text("Этот отрезок исчезнет из занятия и дневного итога ходьбы.")
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(enabled = !state.busy, onClick = {
                vm.deleteWalking(entry) { walkingDeleteId = null }
            }) { Text("Удалить отрезок") } },
            dismissButton = { TextButton(enabled = !state.busy, onClick = { walkingDeleteId = null }) { Text("Отмена") } },
        )
    }
    if (showKind && workout != null) {
        var chosenName by rememberSaveable(workoutId, workout.kind) { mutableStateOf(workout.kind.name) }
        AlertDialog(onDismissRequest = { if (!state.busy) showKind = false },
            title = { Text("Тип занятия") },
            text = { Column {
                Text("Выберите, в какой счётчик попадёт занятие. Подходы, дорожка и вес сохранятся.")
                WorkoutKind.entries.forEach { kind ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !state.busy) { chosenName = kind.name },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = chosenName == kind.name, onClick = { chosenName = kind.name }, enabled = !state.busy)
                        Text(kind.title)
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(enabled = !state.busy, onClick = {
                vm.changeKind(WorkoutKind.valueOf(chosenName)) { showKind = false }
            }) { Text("Сохранить тип") } },
            dismissButton = { TextButton(enabled = !state.busy, onClick = { showKind = false }) { Text("Отмена") } },
        )
    }
}

/** Шапка-сводка на statsContainer: длительность, подходы, тоннаж и контрольный вес. */
@Composable
private fun WorkoutHeaderCard(
    startedAt: Long,
    endedAt: Long?,
    setCount: Int,
    totalVolumeKg: Double,
    bodyWeightKg: Double?,
) {
    val accents = fitAccents
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = accents.statsContainer,
        contentColor = accents.onStatsContainer,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                HeaderStat(
                    value = endedAt?.let { Format.durationHuman(it - startedAt) } ?: "—",
                    label = "длительность",
                    modifier = Modifier.weight(1.3f),
                )
                HeaderStat(
                    value = setCount.toString(),
                    label = Format.plural(setCount, "подход", "подхода", "подходов"),
                    modifier = Modifier.weight(0.85f),
                )
                HeaderStat(
                    value = Format.volume(totalVolumeKg),
                    label = "тоннаж",
                    modifier = Modifier.weight(1.05f),
                )
            }
            if (bodyWeightKg != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MonitorWeight,
                        contentDescription = null,
                        tint = accents.onStatsContainer,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        "Вес после: ${Format.weight(bodyWeightKg)} кг",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
}

/** Колонка сводки: крупное значение и подпись под ним. */
@Composable
private fun HeaderStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fitAccents.onStatsContainer.copy(alpha = 0.8f),
        )
    }
}

/** Секция упражнения: схема упражнения, название и подходы построчно. */
@Composable
private fun ExerciseGroupCard(group: ExerciseGroup) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExerciseGuideThumb(ExerciseGuides.resolve(group.exerciseName), size = 48.dp, displayName = group.exerciseName)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(group.exerciseName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = group.muscleGroup,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Лучший подход упражнения — максимальный вес (при равенстве — больше повторов)
            val best = group.sets.maxWithOrNull(compareBy({ it.weightKg }, { it.reps }))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                group.sets.forEach { set ->
                    SetRow(set = set, isBest = best != null && set.id == best.id)
                }
            }
        }
    }
}

/** Строка подхода: «1 · 60 × 12», лучший — золотом и с иконкой кубка. */
@Composable
private fun SetRow(set: SetWithExercise, isBest: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "${set.setIndex} ·",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "${Format.weight(set.weightKg)} × ${set.reps}",
            style = MaterialTheme.typography.bodyLarge,
            color = if (isBest) fitAccents.gold else MaterialTheme.colorScheme.onSurface,
        )
        if (isBest) {
            Icon(
                imageVector = Icons.Rounded.EmojiEvents,
                contentDescription = null,
                tint = fitAccents.gold,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
