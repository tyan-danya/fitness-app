package com.dtyan.fitdiary.ui.workout

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.data.db.ActivityEntry
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.ui.activity.ActivityEntryDraft
import com.dtyan.fitdiary.ui.activity.ActivityNumberField
import com.dtyan.fitdiary.ui.activity.activityNumber
import com.dtyan.fitdiary.ui.activity.entryDescription
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.FitCard
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.common.MenuAction
import com.dtyan.fitdiary.ui.common.OverflowMenu
import java.time.LocalDate
import java.util.UUID

@Composable
internal fun MorningWalkingCard(
    entries: List<ActivityEntry>,
    ownerName: String,
    busy: Boolean,
    onAdd: () -> Unit,
    onEdit: (ActivityEntry) -> Unit,
    onDelete: (ActivityEntry) -> Unit,
) {
    FitCard(Modifier.testTag("workout-walking-card")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text("Дорожка", style = MaterialTheme.typography.titleMedium)
                Text("Результат для: $ownerName", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (entries.isEmpty()) Text("Запишите время, расстояние или шаги. Можно завершить занятие только с ходьбой.",
            style = MaterialTheme.typography.bodyMedium)
        else {
            if (entries.size > 1) Text("Итого: " + listOfNotNull(
                entries.sumOf { it.durationSeconds ?: 0L }.takeIf { it > 0 }?.let { "${activityNumber(it / 60.0)} мин" },
                entries.sumOf { it.distanceKm ?: 0.0 }.takeIf { it > 0 }?.let { "${activityNumber(it)} км" },
                entries.sumOf { it.steps ?: 0L }.takeIf { it > 0 }?.let { "$it шагов" },
            ).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
            entries.forEachIndexed { index, entry ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Отрезок ${index + 1}", style = MaterialTheme.typography.labelMedium)
                        Text(entryDescription(entry, ActivityKind.WALK), style = MaterialTheme.typography.bodyLarge)
                        listOfNotNull(entry.speedKmh?.let { "${activityNumber(it)} км/ч" },
                            entry.inclinePercent?.let { "наклон ${activityNumber(it)}%" }).takeIf { it.isNotEmpty() }?.let {
                            Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        entry.note?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    OverflowMenu(listOf(
                        MenuAction("Изменить отрезок", Icons.Rounded.Edit) { onEdit(entry) },
                        MenuAction("Удалить отрезок", Icons.Rounded.Delete, destructive = true) { onDelete(entry) },
                    ), contentDescription = "Действия отрезка ${index + 1}: $ownerName", enabled = !busy)
                }
            }
        }
        FitButton(if (entries.isEmpty()) "Записать ходьбу" else "Добавить отрезок", onAdd, Modifier.fillMaxWidth(),
            kind = FitButtonKind.Tonal, icon = Icons.Rounded.Add, enabled = !busy)
        Text("Учитывается и в дневной активности — повторно вводить не нужно.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun MorningWalkingDialog(
    workoutId: Long,
    epochDay: Long,
    original: ActivityEntry?,
    ownerName: String,
    busy: Boolean,
    error: String?,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (ActivityEntryDraft) -> Unit,
) {
    val token = rememberSaveable(workoutId, original?.id) { original?.clientToken ?: UUID.randomUUID().toString() }
    var minutes by rememberSaveable(workoutId, original?.id) { mutableStateOf(original?.durationSeconds?.let { activityNumber(it / 60.0) }.orEmpty()) }
    var distance by rememberSaveable(workoutId, original?.id) { mutableStateOf(original?.distanceKm?.toString()?.replace('.', ',').orEmpty()) }
    var steps by rememberSaveable(workoutId, original?.id) { mutableStateOf(original?.steps?.toString().orEmpty()) }
    var speed by rememberSaveable(workoutId, original?.id) { mutableStateOf(original?.speedKmh?.toString()?.replace('.', ',').orEmpty()) }
    var incline by rememberSaveable(workoutId, original?.id) { mutableStateOf(original?.inclinePercent?.toString()?.replace('.', ',').orEmpty()) }
    var note by rememberSaveable(workoutId, original?.id) { mutableStateOf(original?.note.orEmpty()) }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(if (original == null) "Ходьба на дорожке" else "Изменить отрезок") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("workout-walking-form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Профиль: $ownerName", style = MaterialTheme.typography.titleSmall)
                Text(Format.dateFull(LocalDate.ofEpochDay(original?.epochDay ?: epochDay)), style = MaterialTheme.typography.bodySmall)
                Text("Заполните хотя бы время, расстояние или шаги этого отрезка.", style = MaterialTheme.typography.bodySmall)
                ActivityNumberField("Время на дорожке, мин", minutes, { minutes = it; onEdit() }, busy, decimal = true)
                ActivityNumberField("Расстояние, км", distance, { distance = it; onEdit() }, busy, decimal = true)
                ActivityNumberField("Шаги за этот отрезок", steps, { steps = it; onEdit() }, busy)
                ActivityNumberField("Скорость, км/ч · необязательно", speed, { speed = it; onEdit() }, busy, decimal = true)
                ActivityNumberField("Наклон, % · необязательно", incline, { incline = it; onEdit() }, busy, decimal = true)
                Text("Шаги — за эту ходьбу, а не дневной итог шагомера.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(note, { note = it.take(2000); onEdit() }, label = { Text("Заметка · необязательно") },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, minLines = 2, maxLines = 4)
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                TextButton(enabled = !busy, onClick = {
                    onSave(ActivityEntryDraft(original?.activityId ?: 0, original?.epochDay ?: epochDay, token,
                        entryId = original?.id, minutes = minutes, distance = distance, steps = steps,
                        speed = speed, incline = incline, note = note, isClean = original?.isClean ?: true))
                }) { Text(if (busy) "Сохраняем…" else "Сохранить ходьбу · $ownerName") }
            }
        }, dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Отмена") } },
    )
}
