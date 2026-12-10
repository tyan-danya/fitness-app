package com.dtyan.fitdiary.ui.workout

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind

@Composable
fun UnavailableEquipmentSettings() {
    val container = LocalContext.current.appContainer
    val owner by container.profiles.activeId.collectAsStateWithLifecycle()
    val missing by remember(owner) { container.settings.observeUnavailableEquipmentExercises(owner) }
        .collectAsStateWithLifecycle(initialValue = container.settings.unavailableEquipmentExercises(owner))
    var open by rememberSaveable(owner) { mutableStateOf(false) }
    if (missing.isEmpty()) { LaunchedEffect(owner) { open = false }; return }
    FitButton("Нет в моём зале · ${missing.size}", { open = true }, Modifier.fillMaxWidth(), kind = FitButtonKind.Outlined)
    if (open) {
        var catalog by remember(owner) { mutableStateOf(emptyList<Exercise>()) }
        LaunchedEffect(owner, missing) { catalog = container.database.exerciseDao().getAllOnce() }
        AlertDialog(onDismissRequest = { open = false }, title = { Text("Нет в моём зале") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Верните упражнение, если тренажёр снова доступен.")
                    missing.sorted().forEach { id ->
                        val name = catalog.firstOrNull { it.id == id }?.name ?: "Упражнение №$id"
                        TextButton(onClick = { container.settings.setEquipmentUnavailable(owner, id, false) }) {
                            Text("Вернуть · $name")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Готово") } })
    }
}
