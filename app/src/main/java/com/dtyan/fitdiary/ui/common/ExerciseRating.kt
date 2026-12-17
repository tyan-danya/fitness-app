package com.dtyan.fitdiary.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.dtyan.fitdiary.ui.theme.fitAccents

/** Текст отличает оценку от отдельной звезды «Избранное». Выбор сохраняется сразу. */
@Composable
fun ExerciseRatingButton(
    exerciseName: String,
    athleteName: String?,
    rating: Int?,
    onRating: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable(exerciseName, athleteName) { mutableStateOf(false) }
    TextButton(
        onClick = { open = true },
        modifier = modifier.semantics {
            contentDescription = if (rating == null) "Оценить упражнение «$exerciseName»"
                else "Изменить оценку упражнения «$exerciseName», $rating из 5"
        },
        contentPadding = PaddingValues(horizontal = 6.dp),
    ) {
        Text(rating?.let { "$it из 5" } ?: "Оценить", style = MaterialTheme.typography.labelLarge,
            color = sectionColors().accent)
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        // На экране 320 dp оставляем по 48 dp для каждой звезды.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 400.dp).fillMaxWidth(),
        title = { Text("Оценка упражнения") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(exerciseName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                if (athleteName != null) Text("Профиль · $athleteName", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth().selectableGroup()) {
                    for (value in 1..5) {
                        val filled = value <= (rating ?: 0)
                        val label = "$value ${Format.plural(value, "звезда", "звезды", "звёзд")}"
                        Box(
                            modifier = Modifier.weight(1f).height(48.dp).clip(CircleShape)
                                .selectable(selected = rating == value, role = Role.RadioButton,
                                    onClick = { open = false; onRating(value) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(if (filled) Icons.Rounded.Star else Icons.Rounded.StarBorder, contentDescription = label,
                                tint = if (filled) fitAccents.gold else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp))
                        }
                    }
                }
                Text("1 звезда — исключить из автоматического подбора.\n3 звезды — без предпочтений.\n5 звёзд — предлагать чаще.")
                if (rating != null) {
                    Text("Снятие оценки вернёт прежнюю отметку «Избранное» или «Не нравится», если она была.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Закрыть") } },
        dismissButton = {
            if (rating != null) TextButton(onClick = { open = false; onRating(null) }) { Text("Снять оценку") }
        },
    )
}
