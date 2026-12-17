package com.dtyan.fitdiary.ui.nutrition

import android.Manifest
import android.os.Build
import android.speech.SpeechRecognizer
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.ContextCompat
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.audio.RecordedMealTranscriber
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import com.dtyan.fitdiary.ui.common.FitButtonRow
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import com.dtyan.fitdiary.domain.MealType
import com.dtyan.fitdiary.ui.common.DaySwitcher
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.FitCard
import com.dtyan.fitdiary.ui.common.FitDimens
import com.dtyan.fitdiary.ui.common.FitSection
import com.dtyan.fitdiary.ui.common.FitSectionScope
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.common.IconBadge
import com.dtyan.fitdiary.ui.common.MenuAction
import com.dtyan.fitdiary.ui.common.OverflowMenu
import com.dtyan.fitdiary.ui.common.StatusPill
import com.dtyan.fitdiary.ui.common.TabHeader
import com.dtyan.fitdiary.ui.common.icon
import com.dtyan.fitdiary.ui.common.pressScale
import com.dtyan.fitdiary.ui.common.rememberPhotoPicker
import com.dtyan.fitdiary.ui.theme.fitAccents
import com.dtyan.fitdiary.ui.sync.DiarySyncDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private const val KEY_MEAL = "meal-"
private const val KEY_HEADER = "header-"
private const val KEY_EMPTY = "empty-"

/** Карточка, которую тащат между секциями: что тащим, где схватили и где сейчас палец (px, координаты списка). */
private data class DragState(
    val meal: Meal,
    val grabOffsetY: Float,
    val fingerY: Float,
)

/** Экран «Питание»: дневник КБЖУ по дням — итог дня, приёмы по группам (завтрак/обед/ужин/перекус), добавление и цели. */
@Composable
fun NutritionScreen(
    voiceRequest: Boolean = false,
    onVoiceRequestHandled: () -> Unit = {},
    requestedDay: Long? = null,
    requestedMealId: Long? = null,
    onDayRequestHandled: () -> Unit = {},
) = FitSectionScope(FitSection.NUTRITION) {
    val context = LocalContext.current
    val container = context.appContainer
    val vm: NutritionViewModel = viewModel {
        NutritionViewModel(
            repo = container.nutritionRepository,
            settingsStore = container.settings,
            estimator = container.nutritionEstimator,
            exchange = container.estimateExchange,
            mediaStore = container.mealMediaStore,
            savedState = createSavedStateHandle(),
            transcriber = RecordedMealTranscriber(context.applicationContext),
            onlineTranscriber = RecordedMealTranscriber(context.applicationContext, online = true),
            draftShelf = context.getSharedPreferences("meal-drafts-${container.settings.diaryId}", android.content.Context.MODE_PRIVATE),
        )
    }

    val selectedDay by vm.selectedDay.collectAsStateWithLifecycle()
    val meals by vm.meals.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val pending by vm.pendingEstimates.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val importPreview by vm.importPreview.collectAsStateWithLifecycle()

    val owner = container.profiles.activeId.collectAsStateWithLifecycle().value
    val diaryId = container.settings.diaryId
    val planGoals by key(diaryId, owner) {
        remember(container, owner) {
            container.planBundles.observePlans(owner).map { plans ->
                DailyStrengthDelivery.latest(plans)?.overview?.let { PlanNutritionGoals.fromOverview(it) }
            }.distinctUntilChanged().flowOn(Dispatchers.IO)
        }.collectAsStateWithLifecycle(null)
    }
    val recommendation = planGoals?.takeUnless { it.matches(settings) }
    var goalsDialogOpen by rememberSaveable(diaryId, owner) { mutableStateOf(false) }
    var statsOpen by rememberSaveable { mutableStateOf(false) }
    var aiDialogOpen by rememberSaveable { mutableStateOf(false) }
    var syncDialogOpen by rememberSaveable { mutableStateOf(false) }
    // id приёма, для которого открыт диалог удаления; -1 — диалог закрыт
    var deleteMealId by rememberSaveable { mutableStateOf(-1L) }
    var pendingVoiceDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPhotoDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val draft = pendingVoiceDraft
        pendingVoiceDraft = null
        if (draft != null) {
            if (granted) vm.startRecording(draft)
            else vm.showCaptureError(draft, "Нет доступа к микрофону. Можно ввести описание или добавить фото.")
        }
    }
    fun recordVoice() {
        val id = vm.captureDraftId() ?: return
        if (vm.editor.value?.audioPath != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            vm.startRecording(id)
        } else {
            pendingVoiceDraft = id
            try { microphonePermission.launch(Manifest.permission.RECORD_AUDIO) }
            catch (_: Exception) { pendingVoiceDraft = null; vm.showCaptureError(id, "Не удалось запросить доступ к микрофону") }
        }
    }
    LaunchedEffect(requestedDay, requestedMealId) {
        if (requestedDay != null) {
            vm.openRequestedDay(requestedDay, requestedMealId)
            onDayRequestHandled()
        }
    }
    LaunchedEffect(voiceRequest) {
        if (voiceRequest) {
            vm.openRequestedDay(LocalDate.now().toEpochDay(), null)
            if (vm.editor.value == null) vm.openAddEditor()
            onVoiceRequestHandled()
            recordVoice()
        }
    }
    val draftVersion by vm.draftChanges.collectAsStateWithLifecycle()
    val hasDraft = remember(selectedDay, draftVersion) { vm.hasParkedDraft(selectedDay) }
    val photos = rememberPhotoPicker { uri ->
        val draft = pendingPhotoDraft
        pendingPhotoDraft = null
        if (draft != null) vm.importPhoto(uri, draft)
    }
    fun launchPhoto(camera: Boolean) {
        val draft = vm.captureDraftId() ?: return
        pendingPhotoDraft = draft
        try { if (camera) photos.launchCamera() else photos.launchGallery() }
        catch (_: Exception) {
            pendingPhotoDraft = null
            vm.showCaptureError(draft, "Не удалось открыть фото. Попробуйте другой способ.")
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(vm, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) {
            vm.stopRecording()
            vm.cancelTranscription()
        } }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); vm.stopRecording(); vm.cancelTranscription() }
    }

    val snackbar = remember { SnackbarHostState() }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importEstimates(uri)
    }
    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is NutritionEvent.Share -> context.startActivity(event.intent)
                is NutritionEvent.Message -> snackbar.showSnackbar(event.text)
            }
        }
    }

    importPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { if (!busy) vm.dismissImportPreview() },
            title = { Text("Применить расчёт?") },
            text = { Text(buildString {
                append("Будет обновлено приёмов: ${preview.changes.accepted.size}.")
                if (preview.changes.conflicts.isNotEmpty()) {
                    append("\nПропущено изменённых или удалённых: ${preview.changes.conflicts.size}.\n")
                    append(preview.changes.conflicts.take(5).joinToString("\n"))
                }
                append("\nЗначения ИИ приблизительные; их можно исправить после загрузки.")
            }) },
            confirmButton = { TextButton(onClick = vm::confirmImport,
                enabled = !busy && preview.changes.accepted.isNotEmpty()) { Text("Применить") } },
            dismissButton = { TextButton(onClick = vm::dismissImportPreview, enabled = !busy) { Text("Отмена") } },
        )
    }

    Scaffold(
        // Отступы системных панелей уже применяет внешний Scaffold в AppRoot — иначе они удвоятся
        contentWindowInsets = WindowInsets(0.dp),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TabHeader(title = "Питание", actions = {
                OverflowMenu(listOf(
                    MenuAction("Цели на день", Icons.Rounded.Tune) { goalsDialogOpen = true },
                    MenuAction("Расчёт через ИИ…", Icons.Rounded.AutoAwesome) { aiDialogOpen = true },
                    MenuAction(if (pending > 0) "Выгрузить для расчёта ($pending)" else "Выгрузить для расчёта",
                        Icons.Rounded.IosShare, enabled = !busy) { vm.exportPendingEstimates() },
                    MenuAction("Загрузить расчёт из файла", Icons.Rounded.FileDownload, enabled = !busy) {
                        importLauncher.launch(arrayOf("*/*"))
                    },
                ), contentDescription = "Ещё: цели и расчёт КБЖУ")
            })
        },

    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            val today = LocalDate.now()
            DaySwitcher(
                label = when (selectedDay) {
                    today -> "Сегодня"
                    today.minusDays(1) -> "Вчера"
                    else -> Format.dateWithDayOfWeek(selectedDay)
                },
                onPrevious = { vm.shiftDay(-1) },
                onNext = { vm.shiftDay(1) },
                onLabelClick = vm::resetToToday,
                modifier = Modifier.padding(horizontal = FitDimens.ScreenPadding, vertical = 4.dp),
            )
            MealList(
                meals = meals.filter { it.epochDay == selectedDay.toEpochDay() },
                settings = settings,
                showPlanGoals = selectedDay == today && recommendation != null,
                onGoals = { goalsDialogOpen = true },
                onStats = { statsOpen = true },
                onOpenSync = { syncDialogOpen = true },
                hasDraft = hasDraft,
                onNew = { vm.openAddEditor() },
                onVoice = { vm.openAddEditor(); recordVoice() },
                onPhoto = { vm.openAddEditor(); launchPhoto(true) },
                onAdd = { type -> vm.openAddEditor(type) },
                onEdit = { vm.openEditEditor(it) },
                onDelete = { deleteMealId = it.id },
                onMove = { meal, type -> vm.moveMeal(meal, type) },
            )
        }
    }

    // Подтверждение удаления; если приём исчез из списка (сменился день) — диалог закроется сам
    val mealToDelete = meals.find { it.id == deleteMealId }
    if (mealToDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteMealId = -1L },
            title = { Text("Удалить приём пищи?") },
            text = { Text("«${mealToDelete.name}» будет удалён.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteMeal(mealToDelete)
                        deleteMealId = -1L
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteMealId = -1L }) { Text("Отмена") }
            },
        )
    }

    if (syncDialogOpen) DiarySyncDialog(container.diarySync) { syncDialogOpen = false }
    if (statsOpen) {
        val history by vm.mealHistory.collectAsStateWithLifecycle(initialValue = null)
        NutritionStatsDialog(selectedDay, history) { statsOpen = false }
    }

    if (goalsDialogOpen) key(diaryId, owner) {
        GoalsDialog(
            current = settings,
            recommendation = recommendation,
            onDismiss = { goalsDialogOpen = false },
            onSave = { calories, protein, fat, carbs ->
                vm.updateGoals(calories, protein, fat, carbs, owner, diaryId)
                goalsDialogOpen = false
            },
        )
    }

    if (aiDialogOpen) {
        AiSettingsDialog(
            current = settings,
            onDismiss = { aiDialogOpen = false },
            onSave = { baseUrl, model, apiKey ->
                vm.updateAiSettings(baseUrl, model, apiKey)
                aiDialogOpen = false
            },
        )
    }

    editor?.let { state ->
        MealEditorSheet(
            state = state,
            recent = recent,
            aiConfigured = settings.aiConfigured,
            mediaStore = container.mealMediaStore,
            offlineSpeechAvailable = remember(context) { Build.VERSION.SDK_INT >= 33 &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context) },
            onlineSpeechAvailable = remember(context) { Build.VERSION.SDK_INT >= 33 &&
                SpeechRecognizer.isRecognitionAvailable(context) },
            actions = MealEditorActions(
                onNameChange = vm::onEditorNameChange,
                onMealTypeChange = vm::onEditorMealTypeChange,
                onServingChange = vm::onEditorServingChange,
                onBasisChange = vm::onEditorBasisChange,
                onCaloriesChange = vm::onEditorCaloriesChange,
                onProteinChange = vm::onEditorProteinChange,
                onFatChange = vm::onEditorFatChange,
                onCarbsChange = vm::onEditorCarbsChange,
                onEstimateLaterChange = vm::onEditorEstimateLaterChange,
                onEstimateAi = vm::estimateWithAi,
                onOpenAiSettings = { aiDialogOpen = true },
                onApplyRecent = vm::applyRecent,
                onSave = vm::saveEditor,
                onDismiss = vm::keepDraft,
                onRecord = ::recordVoice,
                onTranscribeOnline = { vm.transcribeAudio(online = true) },
                onDiscard = vm::closeEditor,
                onStopRecording = vm::stopRecording,
                onPhotoCamera = { launchPhoto(true) },
                onPhotoGallery = { launchPhoto(false) },
                onRemovePhoto = vm::removePhoto,
                onRemoveAudio = vm::removeAudio,
                onToggleManual = vm::toggleManual,
                onTranscribe = { vm.transcribeAudio() },
                onCancelTranscription = vm::cancelTranscription,
                onAppendTranscript = vm::appendTranscript,
            ),
        )
    }
}

/**
 * Список дня: итог + четыре секции по типу приёма. Долгое нажатие на карточку начинает
 * перетаскивание; отпустили над другой секцией — приём переносится в неё.
 * Жест ловится на самом списке (не на карточке), поэтому карточка может уезжать за экран
 * при автопрокрутке, а перетаскиваемая копия рисуется поверх списка под пальцем.
 */
@Composable
private fun MealList(
    meals: List<Meal>,
    settings: SettingsStore.Settings,
    showPlanGoals: Boolean,
    onGoals: () -> Unit,
    onStats: () -> Unit,
    onOpenSync: () -> Unit,
    hasDraft: Boolean,
    onVoice: () -> Unit,
    onPhoto: () -> Unit,
    onNew: () -> Unit,
    onAdd: (MealType) -> Unit,
    onEdit: (Meal) -> Unit,
    onDelete: (Meal) -> Unit,
    onMove: (Meal, MealType) -> Unit,
) {
    val sections = remember(meals) { groupMeals(meals) }
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val currentMeals by rememberUpdatedState(meals)
    val currentOnMove by rememberUpdatedState(onMove)

    var drag by remember { mutableStateOf<DragState?>(null) }
    var containerHeight by remember { mutableIntStateOf(0) }
    val edgePx = with(LocalDensity.current) { 72.dp.toPx() }

    // Тип секции по ключу элемента списка (заголовок, заглушка или карточка приёма)
    fun sectionOf(key: Any?, mealsNow: List<Meal>): MealType? {
        val k = key as? String ?: return null
        return when {
            k.startsWith(KEY_HEADER) -> MealType.valueOf(k.removePrefix(KEY_HEADER))
            k.startsWith(KEY_EMPTY) -> MealType.valueOf(k.removePrefix(KEY_EMPTY))
            k.startsWith(KEY_MEAL) -> {
                val id = k.removePrefix(KEY_MEAL).toLongOrNull()
                mealsNow.firstOrNull { it.id == id }?.mealType
            }
            else -> null
        }
    }

    // Секция под пальцем: попали в элемент — его секция, иначе ближайший элемент секций
    fun targetFor(fingerY: Float, mealsNow: List<Meal>): MealType? {
        val info = listState.layoutInfo
        val y = fingerY + info.viewportStartOffset
        val sectionItems = info.visibleItemsInfo.filter { sectionOf(it.key, mealsNow) != null }
        val hit: LazyListItemInfo? = sectionItems.firstOrNull { y >= it.offset && y < it.offset + it.size }
            ?: sectionItems.minByOrNull { abs(it.offset + it.size / 2f - y) }
        return sectionOf(hit?.key, mealsNow)
    }

    fun itemAt(y: Float): LazyListItemInfo? {
        val info = listState.layoutInfo
        val listY = y + info.viewportStartOffset
        return info.visibleItemsInfo.firstOrNull { listY >= it.offset && listY < it.offset + it.size }
    }

    val target = drag?.let { targetFor(it.fingerY, meals) }

    // Автопрокрутка, пока палец у верхнего/нижнего края списка
    val scrollDir = drag?.let { d ->
        when {
            d.fingerY < edgePx -> -1
            containerHeight > 0 && d.fingerY > containerHeight - edgePx -> 1
            else -> 0
        }
    } ?: 0
    LaunchedEffect(scrollDir) {
        while (scrollDir != 0) {
            listState.scrollBy(scrollDir * 14f)
            delay(16)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerHeight = it.height },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { offset ->
                            val item = itemAt(offset.y)
                            val key = item?.key as? String
                            val id = key?.takeIf { it.startsWith(KEY_MEAL) }?.removePrefix(KEY_MEAL)?.toLongOrNull()
                            val meal = currentMeals.firstOrNull { it.id == id }
                            if (item != null && meal != null) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val itemTop = item.offset - listState.layoutInfo.viewportStartOffset
                                drag = DragState(meal = meal, grabOffsetY = offset.y - itemTop, fingerY = offset.y)
                            }
                        },
                        onDrag = { change, _ ->
                            drag?.let { d ->
                                change.consume()
                                drag = d.copy(fingerY = change.position.y)
                            }
                        },
                        onDragEnd = {
                            drag?.let { d ->
                                val to = targetFor(d.fingerY, currentMeals)
                                if (to != null && to != d.meal.mealType) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnMove(d.meal, to)
                                }
                            }
                            drag = null
                        },
                        onDragCancel = { drag = null },
                    )
                },
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = FitDimens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "summary") {
                DaySummaryCard(meals, settings, showPlanGoals, onGoals, onStats)
            }
            item(key = "capture") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitButton(if (hasDraft) "Продолжить черновик" else "Записать приём пищи", onNew,
                        Modifier.fillMaxWidth(), icon = Icons.Rounded.Add)
                    FitButtonRow(
                        first = { m -> FitButton("Голосом", onVoice, m, kind = FitButtonKind.Outlined, icon = Icons.Rounded.Mic) },
                        second = { m -> FitButton("С фото", onPhoto, m, kind = FitButtonKind.Outlined, icon = Icons.Rounded.PhotoCamera) },
                    )
                }
            }
            val pending = meals.count { it.needsEstimate }
            if (pending > 0) item(key = "pending") {
                PendingEstimatesCard(onOpenSync)
            }
            sections.forEach { section ->
                item(key = KEY_HEADER + section.type.name) {
                    MealSectionHeader(
                        section = section,
                        highlighted = drag != null && target == section.type,
                        onAdd = { onAdd(section.type) },
                    )
                }
                if (section.meals.isEmpty()) {
                    item(key = KEY_EMPTY + section.type.name) {
                        EmptySectionHint(
                            highlighted = drag != null && target == section.type,
                            dragging = drag != null,
                            onClick = { onAdd(section.type) },
                        )
                    }
                } else {
                    items(section.meals, key = { KEY_MEAL + it.id }) { meal ->
                        val isDragged = drag?.meal?.id == meal.id
                        MealCard(
                            meal = meal,
                            modifier = Modifier.alpha(if (isDragged) 0.35f else 1f),
                            onClick = { onEdit(meal) },
                            onDeleteClick = { onDelete(meal) },
                        )
                    }
                }
            }
        }

        // Перетаскиваемая копия — поверх списка, под пальцем
        drag?.let { d ->
            val top = (d.fingerY - d.grabOffsetY).roundToInt()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .offset { IntOffset(0, top) }
                    .zIndex(1f),
            ) {
                MealCard(meal = d.meal, elevated = true, onClick = {}, onDeleteClick = {})
            }
        }
    }

    // Если перетаскиваемый приём исчез из списка (сменился день, удалён) — жест сбрасываем
    LaunchedEffect(meals) {
        val d = drag
        if (d != null && meals.none { it.id == d.meal.id }) drag = null
    }
}

/** Заголовок секции: эмодзи + название, ккал секции, кнопка «+» для добавления сразу в неё. */
@Composable
private fun MealSectionHeader(
    section: MealSection,
    highlighted: Boolean,
    onAdd: () -> Unit,
) {
    val accents = fitAccents
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (highlighted) accents.nutritionContainer else Color.Transparent,
        border = if (highlighted) BorderStroke(2.dp, accents.nutrition) else null,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 0.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconBadge(section.type.icon, size = 32.dp)
            Text(
                text = section.type.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = when {
                    section.meals.isEmpty() -> "—"
                    section.meals.all { it.needsEstimate } -> "без расчёта"
                    else -> "${formatKcal(section.calories)} ккал" + if (section.meals.any { it.needsEstimate }) " + ?" else ""
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (section.meals.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else accents.nutrition,
            )
            IconButton(onClick = onAdd) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = "Добавить в «${section.type.title}»",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Заглушка пустой секции: подсказка и цель для перетаскивания. */
@Composable
private fun EmptySectionHint(
    highlighted: Boolean,
    dragging: Boolean,
    onClick: () -> Unit,
) {
    val accents = fitAccents
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = if (highlighted) accents.nutritionContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (highlighted) accents.nutrition else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Text(
            text = if (dragging) "Отпустите, чтобы перенести сюда" else "Пусто — нажмите, чтобы добавить",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (highlighted) accents.onNutritionContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DaySummaryCard(
    meals: List<Meal>,
    settings: SettingsStore.Settings,
    showPlanGoals: Boolean,
    onGoals: () -> Unit,
    onStats: () -> Unit,
) {
    val calculated = meals.filterNot { it.needsEstimate }
    val pending = meals.size - calculated.size
    val calories = calculated.sumOf { it.calories }
    val goal = settings.calorieGoal.coerceAtLeast(1)
    FitCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("За день", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onStats) {
                Icon(Icons.Rounded.BarChart, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Статистика", Modifier.padding(start = 4.dp))
            }
            IconButton(onClick = onGoals) {
                Icon(Icons.Rounded.Tune, contentDescription = "Цели на день")
            }
        }
        if (calculated.isNotEmpty() || meals.isEmpty()) {
            Text("${formatKcal(calories)} / ${formatKcal(goal)} ккал", style = MaterialTheme.typography.headlineSmall)
            LinearProgressIndicator(progress = { (calories.toFloat() / goal).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(), color = fitAccents.nutrition)
        } else {
            Text("КБЖУ пока не рассчитаны", style = MaterialTheme.typography.titleMedium)
        }
        if (calculated.isNotEmpty()) {
            MacroBar("Белки", calculated.sumOf { it.proteinG }, settings.proteinGoalG, fitAccents.protein)
            MacroBar("Жиры", calculated.sumOf { it.fatG }, settings.fatGoalG, fitAccents.fat)
            MacroBar("Углеводы", calculated.sumOf { it.carbsG }, settings.carbGoalG, fitAccents.carbs)
        }
        Text(when {
            pending > 0 -> "Учтено ${calculated.size} из ${meals.size} · без расчёта $pending"
            meals.isEmpty() -> "Пока нет записей"
            else -> "Учтены все записи. КБЖУ из разбора приблизительны."
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (showPlanGoals) {
            TextButton(onClick = onGoals) { Text("Сравнить цели с планом") }
        }
    }
}

@Composable
private fun PendingEstimatesCard(onOpenSync: () -> Unit) {
    val sync by LocalContext.current.appContainer.diarySync.store.status.collectAsStateWithLifecycle()
    FitCard(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(when {
            !sync.signedIn -> "Подключите аккаунт для расчёта"
            !sync.enabled -> "Синхронизация выключена"
            sync.busy -> "Синхронизируем дневник…"
            else -> "Ожидаем расчёт КБЖУ"
        }, style = MaterialTheme.typography.titleSmall)
        Text("После разбора синхронизация заполнит КБЖУ, обновит итоги и добавит названия к фото и голосовым записям без описания.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FitButton("Синхронизация и разборы", onOpenSync, Modifier.fillMaxWidth(),
            kind = FitButtonKind.Plain, compact = true)
    }
}

@Composable
private fun MacroBar(
    label: String,
    valueG: Double,
    goalG: Int,
    barColor: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${Format.weight(valueG)} / $goalG г", style = MaterialTheme.typography.titleSmall)
        }
        val fraction by animateFloatAsState(
            targetValue = (valueG / goalG.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f),
            label = "macroProgress",
        )
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
            color = if (valueG > goalG) MaterialTheme.colorScheme.error else barColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

/**
 * Карточка приёма пищи: бейдж времени, название (и вес порции), калории цветом раздела,
 * корзина удаления. elevated — «поднятая» копия во время перетаскивания.
 */
@Composable
private fun MealCard(
    meal: Meal,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .then(if (elevated) Modifier else Modifier.pressScale()),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (elevated) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (elevated) 10.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 4.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = fitAccents.nutritionContainer,
                contentColor = fitAccents.onNutritionContainer,
            ) {
                Text(
                    text = Format.time(meal.timestamp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = meal.servingG?.let { "${meal.name} · ${Format.weight(it)} г" } ?: meal.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                val attachments = listOfNotNull("Фото".takeIf { meal.photoPath != null },
                    meal.audioDurationMs?.let { "Аудио ${audioTime(it)}" }).joinToString(" · ")
                if (attachments.isNotEmpty()) Text(attachments, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (meal.needsEstimate) {
                    StatusPill("Ждёт расчёта", icon = Icons.Rounded.HourglassTop)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${formatKcal(meal.calories)} ккал",
                            style = MaterialTheme.typography.titleSmall,
                            color = fitAccents.nutrition,
                        )
                        Text(
                            text = "Б ${Format.weight(meal.proteinG)} · Ж ${Format.weight(meal.fatG)}" +
                                " · У ${Format.weight(meal.carbsG)} г",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            IconButton(onClick = onDeleteClick) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = "Удалить приём пищи",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatKcal(value: Int): String = Format.kcal(value)
