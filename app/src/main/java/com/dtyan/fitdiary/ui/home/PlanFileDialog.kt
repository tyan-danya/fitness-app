package com.dtyan.fitdiary.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import com.dtyan.fitdiary.export.PlanBundleExchange
import com.dtyan.fitdiary.export.PlanBundlePreview
import com.dtyan.fitdiary.export.TemplateExchange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

internal fun readQueuePlanFile(input: InputStream): PlanBundlePreview {
    val text = TemplateExchange.readText(input)
    require(PlanBundleExchange.isBundle(text)) {
        "Выберите полный план в формате ${PlanBundleExchange.FORMAT}. Отдельный шаблон тренировки здесь загрузить нельзя."
    }
    return PlanBundleExchange.parse(text)
}

@Composable
internal fun PlanFileDialog(owner: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val profiles by container.profiles.profiles.collectAsStateWithLifecycle(emptyList())
    val profileName = profiles.firstOrNull { it.id == owner }?.name ?: "№$owner"
    val repo = remember(container) { PlanBundleRepository(container.database, container.templateRepository, container.activityRepository) }
    var uri by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    var attempt by rememberSaveable(owner) { mutableIntStateOf(0) }
    var preview by remember(owner) { mutableStateOf<PlanBundlePreview?>(null) }
    var error by remember(owner) { mutableStateOf<String?>(null) }
    var reading by remember(owner) { mutableStateOf(false) }
    var applying by remember(owner) { mutableStateOf(false) }
    var outcome by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { result ->
        if (result != null && container.profiles.activeId.value == owner) {
            preview = null
            error = null
            uri = result.toString()
            attempt++
        }
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(owner, uri, attempt) {
        val file = uri ?: return@LaunchedEffect
        if (outcome != null) return@LaunchedEffect
        reading = true
        try {
            preview = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(Uri.parse(file))?.use(::readQueuePlanFile)
                    ?: throw IllegalArgumentException("Не удалось открыть файл плана")
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) { error = e.message ?: "Не удалось прочитать файл плана" }
        finally { reading = false }
    }

    AlertDialog(
        onDismissRequest = { if (!applying) onDismiss() },
        title = { Text("План из файла") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Профиль · $profileName", style = MaterialTheme.typography.labelLarge)
                val plan = preview
                val finished = outcome
                when {
                    finished != null -> Text(finished)
                    reading -> Text("Читаем файл…")
                    plan != null -> {
                        Text(plan.name, style = MaterialTheme.typography.titleMedium)
                        Text(plan.overview, style = MaterialTheme.typography.bodyMedium)
                        if (plan.templates.isNotEmpty()) {
                            Text("Порядок силовых занятий", style = MaterialTheme.typography.titleSmall)
                            plan.templates.forEachIndexed { index, visit -> Text("${index + 1}. ${DailyStrengthDelivery.displayTitle(visit.name)}") }
                        }
                        if (plan.activities.isNotEmpty()) {
                            Text("Домашние занятия", style = MaterialTheme.typography.titleSmall)
                            Text(plan.activities.joinToString(", ") { it.name })
                        }
                    }
                    else -> Text("Выберите JSON-файл полного плана в формате ${PlanBundleExchange.FORMAT}.")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (finished == null && !reading) {
                    TextButton(enabled = !applying, onClick = {
                        try { picker.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
                        catch (_: android.content.ActivityNotFoundException) { error = "Не удалось открыть средство выбора файлов" }
                    }) { Text(if (plan == null) "Выбрать файл" else "Выбрать другой файл") }
                }
            }
        },
        confirmButton = {
            val plan = preview
            if (outcome != null) TextButton(onClick = onDismiss) { Text("Готово") }
            else if (plan != null) TextButton(enabled = !applying && !reading, onClick = {
                if (!applying && container.profiles.activeId.value == owner) {
                    applying = true
                    error = null
                    scope.launch {
                        try {
                            val added = withContext(Dispatchers.IO) { repo.applyToQueue(plan, owner) }
                            outcome = when {
                                added -> "План применён для профиля «$profileName»."
                                DailyStrengthDelivery.isDaily(plan) -> "В профиле «$profileName» уже есть эта или более новая редакция плана."
                                else -> "Этот файл уже загружен в профиль «$profileName»."
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (e: Exception) { error = e.message ?: "Не удалось применить план" }
                        finally { applying = false }
                    }
                }
            }) { Text(if (applying) "Применяем…" else "Применить план") }
        },
        dismissButton = { if (outcome == null) TextButton(enabled = !applying, onClick = onDismiss) { Text("Отмена") } },
    )
}
