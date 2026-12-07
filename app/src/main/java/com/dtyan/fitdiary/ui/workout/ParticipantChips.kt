package com.dtyan.fitdiary.ui.workout

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.data.db.Workout

/** The current athlete remains visible beside the recording form, with a non-colour selected state. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ParticipantChips(
    participants: List<Workout>,
    names: Map<Long, String>,
    selectedId: Long,
    enabled: Boolean = true,
    onSelect: (Long) -> Unit,
) {
    val chip: @Composable (Workout) -> Unit = { workout ->
        FilterChip(
            modifier = Modifier.widthIn(max = 220.dp),
            selected = workout.id == selectedId,
            enabled = enabled && workout.endedAt == null,
            onClick = { onSelect(workout.id) },
            label = { Text((names[workout.athleteId] ?: "Участник") + if (workout.endedAt != null) " · завершил" else "",
                maxLines = 2, overflow = TextOverflow.Ellipsis) },
            leadingIcon = if (workout.id == selectedId) ({ Icon(Icons.Rounded.Check, contentDescription = null) }) else null,
        )
    }
    if (participants.size <= 3) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            participants.forEach { chip(it) }
        }
    } else {
        val state = rememberLazyListState()
        LaunchedEffect(selectedId, participants) {
            val index = participants.indexOfFirst { it.id == selectedId }
            if (index >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem(index)
        }
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(participants, key = { it.id }) { chip(it) }
        }
    }
}
