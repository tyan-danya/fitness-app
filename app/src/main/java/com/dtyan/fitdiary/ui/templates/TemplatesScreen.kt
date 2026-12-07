@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.dtyan.fitdiary.ui.templates

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.TemplateItemRef
import com.dtyan.fitdiary.data.db.WorkoutTemplate
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import com.dtyan.fitdiary.export.PlanBundleExchange
import com.dtyan.fitdiary.ui.sync.AccountPlansBanner
import com.dtyan.fitdiary.ui.common.TabHeader
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.home.todayPlan
import com.dtyan.fitdiary.domain.WorkoutKind
import java.time.LocalDate
import com.dtyan.fitdiary.domain.ExerciseGuides
import com.dtyan.fitdiary.ui.common.DetailTopBar
import com.dtyan.fitdiary.ui.common.DislikeToggle
import com.dtyan.fitdiary.ui.common.DislikedPill
import com.dtyan.fitdiary.ui.common.ExerciseGuideThumb
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.FitButtonRow
import com.dtyan.fitdiary.ui.common.FitCard
import com.dtyan.fitdiary.ui.common.FitSection
import com.dtyan.fitdiary.ui.common.FitSectionScope
import com.dtyan.fitdiary.ui.common.MenuAction
import com.dtyan.fitdiary.ui.common.OverflowMenu
import com.dtyan.fitdiary.ui.common.sectionColors
import com.dtyan.fitdiary.ui.theme.fitAccents
import kotlinx.coroutines.CancellationException

@Composable
fun TemplatesScreen(
    onBack: () -> Unit,
    onOpenWorkout: (Long) -> Unit,
    sourceWorkoutId: Long? = null,
    isTab: Boolean = false,
    onEditorMode: (Boolean) -> Unit = {},
) = FitSectionScope(FitSection.WORKOUT) {
    val container = LocalContext.current.appContainer
    var ownerId by remember(sourceWorkoutId) {
        mutableStateOf<Long?>(if (sourceWorkoutId == null) container.profiles.activeId.value else null)
    }
    var loadError by remember(sourceWorkoutId) { mutableStateOf<String?>(null) }
    LaunchedEffect(sourceWorkoutId) {
        if (sourceWorkoutId != null) try {
            ownerId = requireNotNull(container.workoutRepository.getWorkoutOnce(sourceWorkoutId)) {
                "Тренировка не найдена"
            }.athleteId
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { loadError = e.message ?: "Не удалось открыть тренировку" }
    }
    val resolvedOwner = ownerId
    if (resolvedOwner == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(loadError ?: "Загружаем программу…", style = MaterialTheme.typography.titleMedium)
            FitButton("Назад", onBack, kind = FitButtonKind.Outlined)
        }
    } else TemplateScreenContent(resolvedOwner, onBack, onOpenWorkout, sourceWorkoutId, isTab, onEditorMode)
}

@Composable
private fun TemplateScreenContent(
    ownerId: Long,
    onBack: () -> Unit,
    onOpenWorkout: (Long) -> Unit,
    sourceWorkoutId: Long?,
    isTab: Boolean,
    onEditorMode: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val vm: TemplatesViewModel = viewModel(key = "templates_$ownerId") {
        TemplatesViewModel(container.templateRepository, container.exerciseRepository, ownerId, createSavedStateHandle(),
            PlanBundleRepository(container.database, container.templateRepository, container.activityRepository))
    }
    val templates by vm.templates.collectAsStateWithLifecycle()
    val exercises by vm.exercises.collectAsStateWithLifecycle()
    val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()
    val dislikedIds by vm.dislikedIds.collectAsStateWithLifecycle()
    val itemsByTemplate by vm.itemsByTemplate.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val preview by vm.preview.collectAsStateWithLifecycle()
    val planPreview by vm.planPreview.collectAsStateWithLifecycle()
    val schedules by vm.schedules.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val planned = remember(schedules, templates, today) { todayPlan(schedules, templates, today) }
    val activeWorkout by remember(ownerId) { container.database.workoutDao().observeActive(ownerId) }
        .collectAsStateWithLifecycle(null)
    val profiles by container.profiles.profiles.collectAsStateWithLifecycle(emptyList())
    val allProfiles by container.profiles.allProfiles.collectAsStateWithLifecycle(emptyList())
    val ownerName = allProfiles.firstOrNull { it.id == ownerId }?.name ?: "Участник"
    val focus = LocalFocusManager.current
    var choosingExercises by rememberSaveable { mutableStateOf(false) }
    // Не null — каталог подбирает замену этому упражнению черновика.
    var replacingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var catalogQuery by rememberSaveable { mutableStateOf("") }
    var discard by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleteScheduleId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The schedule whose days were last moved: its card, not the top of the list, shows «План недели обновлён».
    var editedScheduleId by rememberSaveable { mutableStateOf<Long?>(null) }
    val planUpdated = message == TemplatesViewModel.PLAN_UPDATED
    var startId by rememberSaveable { mutableStateOf<Long?>(null) }
    var participants by rememberSaveable { mutableStateOf<List<Long>>(listOf(ownerId)) }
    var sourceVisible by rememberSaveable(sourceWorkoutId) { mutableStateOf(sourceWorkoutId != null && !vm.sourceHandled) }
    var sourceName by rememberSaveable(sourceWorkoutId) { mutableStateOf("Моя программа") }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.readImport(context.contentResolver, it) }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        vm.writeExport(context.contentResolver, uri)
    }
    fun back() {
        if (busy) return
        when {
            choosingExercises -> { choosingExercises = false; replacingId = null }
            draft != null -> discard = true
            else -> onBack()
        }
    }
    val editing = choosingExercises || draft != null
    if (isTab) androidx.compose.runtime.DisposableEffect(editing) {
        onEditorMode(editing)
        onDispose { onEditorMode(false) }
    }
    BackHandler(enabled = !isTab || choosingExercises || draft != null || busy) { back() }

    Scaffold(
        modifier = Modifier.imePadding(),
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            if (isTab && !choosingExercises && draft == null) TabHeader(
                title = "Программы",
                subtitle = "Тренировки и расписание",
            ) else DetailTopBar(
                title = when {
                    choosingExercises && replacingId != null -> "Замена упражнения"
                    choosingExercises -> "Выбрать упражнения"
                    draft != null -> if (draft?.id == null) "Новая программа" else "Редактор программы"
                    else -> "Мои программы"
                },
                subtitle = ownerName,
                onBack = ::back,
                backEnabled = !busy,
            )
        },
        bottomBar = {
            if (draft != null) Surface(color = MaterialTheme.colorScheme.background, shadowElevation = 4.dp) {
                FitButton(when {
                    busy -> "Сохраняем…"
                    choosingExercises && replacingId != null -> "Не заменять"
                    choosingExercises -> "Готово · выбрано: ${draft?.rows?.size ?: 0}"
                    else -> "Сохранить программу"
                }, {
                    focus.clearFocus()
                    if (choosingExercises) { choosingExercises = false; replacingId = null } else vm.save()
                }, Modifier.fillMaxWidth().padding(16.dp), enabled = !busy,
                    kind = if (choosingExercises && replacingId != null) FitButtonKind.Outlined else FitButtonKind.Filled)
            }
        },
    ) { padding ->
        val currentDraft = draft
        when {
            choosingExercises && currentDraft != null -> {
                val replacing = currentDraft.rows.firstOrNull { it.exerciseId == replacingId }
                TemplateCatalog(
                    exercises, favoriteIds, dislikedIds, currentDraft.rows.map { it.exerciseId }.toSet(), catalogQuery,
                    { catalogQuery = it },
                    onAdd = { exercise ->
                        if (replacing == null) vm.addExercise(exercise)
                        else { vm.replaceExercise(replacing.exerciseId, exercise); replacingId = null; choosingExercises = false }
                    },
                    replacing = replacing, modifier = Modifier.padding(padding),
                )
            }
            currentDraft != null -> TemplateEditor(
                currentDraft, busy, error, message, ownerName, vm, exercises, dislikedIds,
                onAdd = { catalogQuery = ""; replacingId = null; choosingExercises = true },
                onReplace = { id -> catalogQuery = ""; replacingId = id; choosingExercises = true },
                modifier = Modifier.padding(padding),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).testTag("program-library"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val active = activeWorkout
                val suggested = planned?.template ?: templates.firstOrNull().takeIf { planned == null }
                if (active != null) item("active") {
                    ProgramSpotlight(
                        label = "Сейчас в зале",
                        name = if (active.kind == WorkoutKind.MORNING) "Утреннее занятие" else "Текущая тренировка",
                        detail = "$ownerName · с ${Format.time(active.startedAt)}",
                        playLabel = "Продолжить тренировку: $ownerName", enabled = !busy,
                        onPlay = { onOpenWorkout(active.id) },
                    )
                } else if (suggested != null) item("suggested") {
                    ProgramSpotlight(
                        label = if (planned != null) "По расписанию сегодня" else "Быстрый старт",
                        name = suggested.name,
                        detail = itemsByTemplate[suggested.id].orEmpty().take(2).joinToString(" · ") { it.name },
                        playLabel = "Запустить: ${suggested.name}", enabled = !busy,
                        onPlay = { vm.start(suggested.id, listOf(ownerId), onOpenWorkout) },
                    )
                } else if (planned != null) item("today") {
                    FitCard(color = sectionColors().container, contentColor = sectionColors().onContainer) {
                        Text("Сегодня по расписанию", style = MaterialTheme.typography.labelLarge)
                        Text(planned.strength, style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (ownerId == container.profiles.activeId.value) item("incoming") {
                    AccountPlansBanner(modifier = Modifier.fillMaxWidth())
                }
                if (busy || error != null || (message != null && !planUpdated)) item("status") {
                    StatusText(busy, error, message.takeUnless { planUpdated })
                }
                item("library") { Text("Мои программы", style = MaterialTheme.typography.titleLarge) }
                if (templates.isEmpty()) item("empty") {
                    Text("Создайте программу или добавьте готовый план из аккаунта.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(templates, key = { it.id }) { template ->
                    TemplateCard(template, itemsByTemplate[template.id].orEmpty(), dislikedIds, busy,
                        canStart = active == null,
                        onStart = { vm.start(template.id, listOf(ownerId), onOpenWorkout) },
                        onGroupStart = { participants = listOf(ownerId); startId = template.id },
                        onEdit = { vm.edit(template.id) },
                        onExport = { vm.prepareExport(template.id) { exportPicker.launch(it) } },
                        onDelete = { deleteId = template.id })
                }
                item("actions") {
                    FitButtonRow(
                        first = { m -> FitButton("Создать программу", vm::newTemplate, m, icon = Icons.Rounded.Add, enabled = !busy) },
                        second = { m ->
                            FitButton("Импортировать JSON", { importPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                                m, kind = FitButtonKind.Outlined, icon = Icons.Rounded.FileDownload, enabled = !busy)
                        },
                        minWidthForRow = 340.dp,
                    )
                }
                if (schedules.isNotEmpty()) item("week-title") { Text("Расписание", style = MaterialTheme.typography.titleLarge) }
                items(schedules, key = { "schedule_${it.id}" }) { schedule ->
                    val parsed = remember(schedule.documentJson) { runCatching { PlanBundleExchange.parse(schedule.documentJson) }.getOrNull() }
                    FitCard {
                        if (parsed != null) PlanContents(parsed, enabled = !busy,
                            onSwapDays = { first, second -> editedScheduleId = schedule.id; vm.swapDays(schedule.id, first, second) },
                            onShiftWeek = { days -> editedScheduleId = schedule.id; vm.shiftWeek(schedule.id, days) })
                        else Text(schedule.name, style = MaterialTheme.typography.titleMedium)
                        // Confirm next to the moved days: with the week expanded the top of the list is off screen.
                        if (planUpdated && schedule.id == editedScheduleId) Text(TemplatesViewModel.PLAN_UPDATED,
                            color = sectionColors().accent, style = MaterialTheme.typography.bodyMedium)
                        FitButton("Удалить расписание", { deleteScheduleId = schedule.id }, kind = FitButtonKind.Plain, compact = true,
                            icon = Icons.Rounded.Delete, enabled = !busy)
                    }
                }
            }
        }
    }

    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Закрыть редактор?") },
        text = { Text("Несохранённые изменения программы будут потеряны.") },
        confirmButton = { TextButton(onClick = { discard = false; vm.discardDraft() }) { Text("Не сохранять") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Продолжить редактирование") } })

    deleteId?.let { id -> AlertDialog(onDismissRequest = { if (!busy) deleteId = null },
        title = { Text("Удалить программу?") }, text = { Column {
            Text(templates.firstOrNull { it.id == id }?.name.orEmpty())
            Text("Прошлые и текущие тренировки сохранятся.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = !busy, onClick = { vm.delete(id) { deleteId = null } }) {
            Text("Удалить", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(enabled = !busy, onClick = { deleteId = null }) { Text("Отмена") } }) }

    startId?.let { id -> AlertDialog(onDismissRequest = { if (!busy) startId = null },
        title = { Text("Кто тренируется?") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(templates.firstOrNull { it.id == id }?.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text("У всех будет одинаковый план. Подходы и прогресс у каждого свои.")
                profiles.forEach { athlete ->
                    val checked = athlete.id in participants
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy && athlete.id != ownerId) {
                        participants = if (checked) participants - athlete.id else participants + athlete.id
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = { value ->
                            participants = if (value) participants + athlete.id else participants - athlete.id
                        }, enabled = !busy && athlete.id != ownerId)
                        Text(athlete.name + if (athlete.id == ownerId) " · владелец программы" else "")
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(enabled = !busy, onClick = { vm.start(id, participants) { startId = null; onOpenWorkout(it) } }) {
            Text(if (busy) "Готовим…" else "Тренироваться вместе")
        } }, dismissButton = { TextButton(enabled = !busy, onClick = { startId = null }) { Text("Отмена") } }) }

    preview?.let { imported -> AlertDialog(onDismissRequest = vm::dismissPreview,
        title = { Text("Предпросмотр импорта") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(imported.name, style = MaterialTheme.typography.titleMedium)
                Text("${imported.exercises.size} упражнений. Будет создана новая программа для: $ownerName.")
                imported.exercises.forEachIndexed { index, item -> Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ExerciseGuideThumb(ExerciseGuides.resolve(item.name, item.equipment), displayName = item.name)
                        Column(Modifier.weight(1f)) {
                            Text("${index + 1}. ${item.name}", style = MaterialTheme.typography.titleSmall)
                            Text("${item.muscleGroup} · ${item.equipment}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text(targets(item.targetSets, item.targetReps), style = MaterialTheme.typography.bodySmall)
                    item.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                } }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(onClick = vm::importPreview, enabled = !busy) { Text(if (busy) "Импортируем…" else "Импортировать") } },
        dismissButton = { TextButton(onClick = vm::dismissPreview, enabled = !busy) { Text("Отмена") } }) }

    planPreview?.let { imported -> AlertDialog(onDismissRequest = vm::dismissPreview,
        title = { Text("Загрузить план недели?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Профиль: $ownerName", style = MaterialTheme.typography.titleMedium)
                Text("Добавим программы и расписание. Цели и описания активности с теми же ключами обновятся. История результатов сохранится.")
                PlanContents(imported, preview = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = vm::importPlanPreview, enabled = !busy) { Text(if (busy) "Загружаем…" else "Загрузить план") } },
        dismissButton = { TextButton(onClick = vm::dismissPreview, enabled = !busy) { Text("Отмена") } },
    ) }
    deleteScheduleId?.let { id -> AlertDialog(onDismissRequest = { if (!busy) deleteScheduleId = null },
        title = { Text("Удалить расписание?") },
        text = { Text("Программы тренировок, домашние упражнения, цели и результаты останутся.") },
        confirmButton = { TextButton(enabled = !busy, onClick = { vm.deleteSchedule(id); deleteScheduleId = null }) { Text("Удалить") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { deleteScheduleId = null }) { Text("Отмена") } },
    ) }

    if (sourceVisible && sourceWorkoutId != null && !vm.sourceHandled) AlertDialog(
        onDismissRequest = { if (!busy) { sourceVisible = false; vm.dismissSource() } },
        title = { Text("Сохранить как программу") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Профиль: $ownerName", style = MaterialTheme.typography.titleSmall)
            Text("Сохраним упражнения по порядку и ориентиры. Подходы, веса и отметки выполнения не копируются.")
            OutlinedTextField(sourceName, { sourceName = it.take(80) }, label = { Text("Название программы") },
                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(enabled = !busy && sourceName.isNotBlank(), onClick = { vm.saveSource(sourceWorkoutId, sourceName) }) { Text("Сохранить") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { sourceVisible = false; vm.dismissSource() }) { Text("Отмена") } },
    )
}

@Composable
private fun StatusText(busy: Boolean, error: String?, message: String?) {
    if (busy) Text("Подождите…", style = MaterialTheme.typography.bodySmall)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    message?.let { Text(it, color = sectionColors().accent, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun ProgramPlayButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp), shape = CircleShape) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = label, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun ProgramSpotlight(label: String, name: String, detail: String, playLabel: String, enabled: Boolean, onPlay: () -> Unit) {
    FitCard(color = sectionColors().container, contentColor = sectionColors().onContainer,
        contentPadding = PaddingValues(18.dp), spacing = 12.dp) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.headlineSmall)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
            ProgramPlayButton(playLabel, enabled, onPlay)
        }
    }
}

@Composable
internal fun TemplateCard(template: WorkoutTemplate, items: List<TemplateItemRef>, disliked: Set<Long>, busy: Boolean,
    canStart: Boolean, onStart: () -> Unit, onGroupStart: () -> Unit, onEdit: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit) {
    var expanded by rememberSaveable(template.id) { mutableStateOf(false) }
    FitCard(contentPadding = PaddingValues(14.dp), spacing = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("program-details-${template.id}")
                .clickable(onClickLabel = if (expanded) "Свернуть программу" else "Состав и действия") { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(template.name, style = MaterialTheme.typography.titleMedium)
                    Text("Упражнений: ${items.size}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null, modifier = Modifier.size(20.dp))
            }
            ProgramPlayButton("Начать по программе: ${template.name}", !busy && canStart, onStart)
        }
        if (!expanded) return@FitCard
        if (items.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${index + 1}. ${item.name}", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                    if (item.exerciseId in disliked) Icon(Icons.Rounded.ThumbDown, contentDescription = "Не нравится",
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                }
            }
        }
        val unwanted = items.filter { it.exerciseId in disliked }
        if (unwanted.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Не нравится: " + unwanted.joinToString { it.name }, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
            FitButton("Подобрать замену", onEdit, kind = FitButtonKind.Tonal, compact = true, icon = Icons.Rounded.SwapHoriz, enabled = !busy)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FitButton("Вместе", onGroupStart, modifier = Modifier.weight(1f), kind = FitButtonKind.Tonal,
                icon = Icons.Rounded.Group, enabled = !busy && canStart)
            OverflowMenu(listOf(
                MenuAction("Изменить", Icons.Rounded.Edit, onClick = onEdit),
                MenuAction("Экспорт в файл", Icons.Rounded.IosShare, onClick = onExport),
                MenuAction("Удалить", Icons.Rounded.Delete, destructive = true, onClick = onDelete),
            ), contentDescription = "Действия: ${template.name}", enabled = !busy)
        }
    }
}

@Composable
private fun TemplateEditor(draft: TemplateDraft, busy: Boolean, error: String?, message: String?, ownerName: String, vm: TemplatesViewModel,
    exercises: List<Exercise>, disliked: Set<Long>, onAdd: () -> Unit, onReplace: (Long) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("name") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Профиль: $ownerName", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(draft.name, vm::changeName, label = { Text("Название программы") }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                Text("Упражнения идут сверху вниз. Подходы и повторы — ориентиры, фактический результат вы запишете на тренировке.",
                    style = MaterialTheme.typography.bodySmall)
                StatusText(busy, error, message)
            }
        }
        itemsIndexed(draft.rows, key = { _, row -> row.exerciseId }) { index, row ->
            FitCard(contentPadding = PaddingValues(12.dp)) {
                    val exercise = exercises.firstOrNull { it.id == row.exerciseId }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ExerciseGuideThumb(exercise?.let(ExerciseGuides::forExercise) ?: ExerciseGuides.resolve(row.name),
                            exercise?.photoPath, displayName = row.name)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${index + 1}. ${row.name}", style = MaterialTheme.typography.titleMedium)
                            Text(row.muscleGroup, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (row.exerciseId in disliked) DislikedPill()
                        }
                    }
                    if (row.exerciseId in disliked) FitButton("Подобрать замену", { onReplace(row.exerciseId) }, Modifier.fillMaxWidth(),
                        kind = FitButtonKind.Tonal, icon = Icons.Rounded.SwapHoriz, enabled = !busy)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(onClick = { vm.moveExercise(row.exerciseId, -1) }, enabled = !busy && index > 0) {
                            Icon(Icons.Rounded.ArrowUpward, "Выше: ${row.name}")
                        }
                        IconButton(onClick = { vm.moveExercise(row.exerciseId, 1) }, enabled = !busy && index < draft.rows.lastIndex) {
                            Icon(Icons.Rounded.ArrowDownward, "Ниже: ${row.name}")
                        }
                        IconButton(onClick = { onReplace(row.exerciseId) }, enabled = !busy) {
                            Icon(Icons.Rounded.SwapHoriz, "Заменить: ${row.name}")
                        }
                        DislikeToggle(row.exerciseId in disliked, { vm.toggleDislike(row.exerciseId) }, row.name, enabled = !busy)
                        IconButton(onClick = { vm.removeExercise(row.exerciseId) }, enabled = !busy) {
                            Icon(Icons.Rounded.Delete, "Убрать: ${row.name}")
                        }
                    }
                    OutlinedTextField(row.sets, { value -> vm.updateRow(row.exerciseId) { it.copy(sets = value.filter(Char::isDigit).take(3)) } },
                        label = { Text("Подходы") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
                    OutlinedTextField(row.reps, { value -> vm.updateRow(row.exerciseId) { it.copy(reps = value.filter(Char::isDigit).take(3)) } },
                        label = { Text("Повторы · необязательно") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
                    OutlinedTextField(row.note, { value -> vm.updateRow(row.exerciseId) { it.copy(note = value.take(500)) } },
                        label = { Text("Заметка · необязательно") }, modifier = Modifier.fillMaxWidth(), enabled = !busy, maxLines = 4)
            }
        }
        item("add") {
            FitButton("Добавить из каталога", onAdd, Modifier.fillMaxWidth(), kind = FitButtonKind.Tonal, icon = Icons.Rounded.Add,
                enabled = !busy && draft.rows.size < 100)
            if (draft.rows.isEmpty()) Text("Добавьте хотя бы одно упражнение.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/**
 * Каталог для программы: избранные сверху, «Не нравится» в конце. С [replacing] подбирает замену:
 * первыми идут упражнения той же группы мышц, а кнопка ставит выбранное на место заменяемого.
 */
@Composable
private fun TemplateCatalog(exercises: List<Exercise>, favoriteIds: Set<Long>, disliked: Set<Long>, selected: Set<Long>, query: String,
    onQuery: (String) -> Unit, onAdd: (Exercise) -> Unit, modifier: Modifier = Modifier, replacing: TemplateDraftRow? = null) {
    val filtered = exercises
        .filter { query.isBlank() || "${it.name} ${it.muscleGroup} ${it.equipment}".contains(query.trim(), ignoreCase = true) }
        .sortedWith(compareBy({ it.id in disliked }, { replacing != null && it.muscleGroup != replacing.muscleGroup }, { it.id !in favoriteIds }))
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(query, onQuery, label = { Text("Найти упражнение") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge, leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) })
        Text(if (replacing != null) "Вместо «${replacing.name}» · сначала ${replacing.muscleGroup.lowercase()}, подходы и повторы сохранятся"
            else "Добавлено: ${selected.size} из 100 · избранные сверху", modifier = Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (filtered.isEmpty()) item { Text("Ничего не найдено. Попробуйте другое название.") }
            items(filtered, key = { it.id }) { exercise ->
                val included = exercise.id in selected
                FitCard(shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ExerciseGuideThumb(ExerciseGuides.forExercise(exercise), exercise.photoPath, displayName = exercise.name)
                        // Кнопка под названием, а не справа: на узком экране с крупным шрифтом название не сжимается.
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (exercise.id in favoriteIds) Icon(Icons.Rounded.Star, contentDescription = "Избранное",
                                    tint = fitAccents.gold, modifier = Modifier.size(16.dp))
                                Text(exercise.name, style = MaterialTheme.typography.titleSmall)
                            }
                            Text("${exercise.muscleGroup} · ${exercise.equipment}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (exercise.id in disliked) DislikedPill()
                            FitButton(if (included) "В программе" else if (replacing != null) "Заменить" else "Добавить", { onAdd(exercise) },
                                kind = if (included) FitButtonKind.Plain else FitButtonKind.Tonal, compact = true,
                                icon = if (included) Icons.Rounded.Check else null,
                                enabled = !included && (replacing != null || selected.size < 100))
                        }
                    }
                }
            }
        }
    }
}

private fun targets(sets: Int, reps: Int?): String = "Подходы: $sets" + (reps?.let { " · Повторы: $it" } ?: "")
