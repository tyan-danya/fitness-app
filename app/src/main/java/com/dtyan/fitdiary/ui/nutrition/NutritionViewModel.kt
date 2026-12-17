package com.dtyan.fitdiary.ui.nutrition

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.data.audio.MealAudioRecorder
import com.dtyan.fitdiary.data.audio.MealAudioTranscriber
import com.dtyan.fitdiary.data.audio.MealTranscription
import com.dtyan.fitdiary.data.audio.PcmMealAudioRecorder
import com.dtyan.fitdiary.data.audio.WavPcm
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.ai.EstimateException
import com.dtyan.fitdiary.data.ai.NutritionEstimator
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.data.db.MEAL_AUDIO_PLACEHOLDER
import com.dtyan.fitdiary.data.db.MEAL_PHOTO_PLACEHOLDER
import com.dtyan.fitdiary.data.db.hasPlaceholderName
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.dtyan.fitdiary.domain.MacroTotals
import com.dtyan.fitdiary.domain.MealType
import com.dtyan.fitdiary.domain.Per100
import com.dtyan.fitdiary.domain.per100For
import com.dtyan.fitdiary.domain.totalsFor
import com.dtyan.fitdiary.export.EstimateExchange
import com.dtyan.fitdiary.ui.common.Format
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** Как пользователь вводит КБЖУ: на 100 г продукта (как на упаковке) или сразу итог порции. */
enum class EntryBasis { PER_100G, TOTAL }

/** Состояние формы добавления/редактирования приёма пищи. editing == null — новый приём. */
data class MealEditorState(
    val editing: Meal? = null,
    val name: String = "",
    val mealType: MealType = MealType.SNACK,
    val servingText: String = "",
    val basis: EntryBasis = EntryBasis.PER_100G,
    val caloriesText: String = "",
    val proteinText: String = "",
    val fatText: String = "",
    val carbsText: String = "",
    /** Не включать запись в итоги до получения расчёта. */
    val estimateLater: Boolean = false,
    val estimating: Boolean = false,
    val estimateError: String? = null,
    /** Комментарий ИИ к оценке — показывается под полями. */
    val estimateNote: String? = null,
    val photoPath: String? = null,
    val audioPath: String? = null,
    val audioDurationMs: Long? = null,
    val recording: Boolean = false,
    val soundLevels: List<Float> = emptyList(),
    val mediaBusy: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val manualExpanded: Boolean = false,
    val draftId: String = UUID.randomUUID().toString(),
    val ownerId: Long? = null,
    val epochDay: Long? = null,
    val createdMedia: List<String> = emptyList(),
    val transcribing: Boolean = false,
    val onlineTranscription: Boolean = false,
    val transcript: String? = null,
    val transcriptionMessage: String? = null,
) {
    val isNew: Boolean get() = editing == null

    /** Вес порции, г (> 0), либо null. */
    val servingG: Double? get() = parseNumber(servingText)?.takeIf { it > 0 }
    val servingValid: Boolean get() = servingG != null

    val caloriesValid: Boolean get() = parseNumber(caloriesText)?.let { it >= 0 } == true

    /** Значения на 100 г — только в режиме PER_100G. */
    val per100: Per100?
        get() {
            if (basis != EntryBasis.PER_100G) return null
            val kcal = parseNumber(caloriesText)?.takeIf { it >= 0 } ?: return null
            // A portion from a report can have repeating ratios. Editing its title or weight
            // should not round the original ratios to the one decimal shown in the fields.
            val saved = editing?.per100
            fun unrounded(text: String, value: Double?): Double? =
                value?.takeIf { text == Format.weight(it) }
            return Per100(
                kcal = unrounded(caloriesText, saved?.kcal) ?: kcal,
                proteinG = unrounded(proteinText, saved?.proteinG) ?: parseNumber(proteinText) ?: 0.0,
                fatG = unrounded(fatText, saved?.fatG) ?: parseNumber(fatText) ?: 0.0,
                carbsG = unrounded(carbsText, saved?.carbsG) ?: parseNumber(carbsText) ?: 0.0,
            )
        }

    /** Итог порции по введённым данным; null — данных для расчёта не хватает. */
    val totals: MacroTotals?
        get() = when (basis) {
            EntryBasis.PER_100G -> {
                val p = per100 ?: return null
                val g = servingG ?: return null
                totalsFor(p, g)
            }
            EntryBasis.TOTAL -> {
                val kcal = parseNumber(caloriesText)?.takeIf { it >= 0 } ?: return null
                MacroTotals(
                    calories = kcal.roundToInt(),
                    proteinG = parseNumber(proteinText) ?: 0.0,
                    fatG = parseNumber(fatText) ?: 0.0,
                    carbsG = parseNumber(carbsText) ?: 0.0,
                )
            }
        }

    /** Missing nutrition values are saved as pending, without requiring extra taps. */
    val canSave: Boolean get() = (name.isNotBlank() || photoPath != null || audioPath != null) &&
        !recording && !mediaBusy && !saving &&
        (servingText.isBlank() || servingValid) &&
        listOf(caloriesText, proteinText, fatText, carbsText).all { it.isBlank() || parseNumber(it)?.let { n -> n >= 0 } == true }

    /** Кнопка ИИ активна, когда есть название и запрос ещё не идёт. */
    val canEstimate: Boolean get() = name.isNotBlank() && !estimating && !saving && !recording && !mediaBusy && !transcribing

    companion object {
        /** Терпимый парсинг: запятая приравнивается к точке, пустое поле = null. */
        fun parseNumber(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}

/** Группа приёмов одного типа с итогом калорий — секция списка на экране. */
data class MealSection(val type: MealType, val meals: List<Meal>) {
    val calories: Int get() = meals.filterNot { it.needsEstimate }.sumOf { it.calories }
}

/** Все четыре секции в фиксированном порядке (пустые тоже — в них можно перетащить приём). */
fun groupMeals(meals: List<Meal>): List<MealSection> {
    val byType = meals.groupBy { it.mealType }
    return MealType.ORDERED.map { MealSection(it, byType[it].orEmpty()) }
}

/** Разовые события экрана: открыть системный chooser либо показать сообщение. */
sealed interface NutritionEvent {
    data class Share(val intent: Intent) : NutritionEvent
    data class Message(val text: String) : NutritionEvent
}

class NutritionViewModel(
    private val repo: NutritionRepository,
    private val settingsStore: SettingsStore,
    private val estimator: NutritionEstimator? = null,
    private val exchange: EstimateExchange? = null,
    private val mediaStore: MealMediaStore? = null,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val recorderFactory: () -> MealAudioRecorder = { PcmMealAudioRecorder() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val transcriber: MealAudioTranscriber? = null,
    private val onlineTranscriber: MealAudioTranscriber? = null,
    private val draftShelf: android.content.SharedPreferences? = null,
) : ViewModel() {

    val settings: StateFlow<SettingsStore.Settings> = settingsStore.settings

    private val _selectedDay = MutableStateFlow(savedState.get<Long>("mealDay")?.let(LocalDate::ofEpochDay) ?: LocalDate.now())
    val selectedDay: StateFlow<LocalDate> = _selectedDay.asStateFlow()

    /** Collect only while the period summary is open. */
    internal val mealHistory = repo.observeAllMeals()

    @OptIn(ExperimentalCoroutinesApi::class)
    val meals: StateFlow<List<Meal>> = _selectedDay
        .flatMapLatest { day -> repo.observeMealsForDay(day.toEpochDay()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Сколько приёмов (за все дни) ждут расчёта — бейдж на пункте меню «Выгрузить». */
    val pendingEstimates: StateFlow<Int> = repo.observePendingEstimateCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _recent = MutableStateFlow<List<Meal>>(emptyList())
    val recent: StateFlow<List<Meal>> = _recent.asStateFlow()

    private val _editor = MutableStateFlow(MealDraftCodec.decode(savedState["mealDraft"])?.takeIf { it.ownerId == repo.currentAthleteId })
    val editor: StateFlow<MealEditorState?> = _editor.asStateFlow()
    private var editorGeneration = 0L
    private var estimateJob: Job? = null
    private var editorAthleteId = _editor.value?.ownerId ?: repo.currentAthleteId
    private var recorder: MealAudioRecorder? = null
    private var recordingJob: Job? = null
    private var transcriptionJob: Job? = null
    private var transcriptionGeneration = 0L
    private val _draftChanges = MutableStateFlow(0)
    val draftChanges = _draftChanges.asStateFlow()

    private fun shelfKey(day: Long, editingId: Long?) =
        "meal-${repo.currentAthleteId}-$day-${editingId ?: "new"}"

    private fun readParked(day: Long, editingId: Long? = null): MealEditorState? {
        val key = shelfKey(day, editingId)
        return MealDraftCodec.decode(draftShelf?.getString(key, null) ?: savedState.get<String>(key))
            ?.takeIf { it.ownerId == repo.currentAthleteId && it.epochDay == day && it.editing?.id == editingId }
    }

    fun hasParkedDraft(day: LocalDate) = readParked(day.toEpochDay()) != null

    private fun shelve(key: String, draft: MealEditorState?) {
        val value = draft?.let(MealDraftCodec::encode)
        if (draftShelf != null) draftShelf.edit().putString(key, value).apply() else savedState[key] = value
        _draftChanges.value++
    }

    /** Close the sheet while keeping its local media and description for the next visit. */
    fun keepDraft() { viewModelScope.launch { parkEditor() } }

    private suspend fun parkEditor() {
        val draft = _editor.value ?: return
        if (draft.saving || draft.mediaBusy) return
        stopRecording()
        cancelTranscription()
        recordingJob?.join()
        val current = _editor.value ?: return
        if (!ownsDraft(draft.draftId, editorAthleteId) || current.draftId != draft.draftId) return
        val day = current.epochDay ?: return
        if (current.name.isBlank() && current.editing == null && current.photoPath == null &&
            current.audioPath == null && listOf(current.servingText, current.caloriesText, current.proteinText,
                current.fatText, current.carbsText).all { it.isBlank() }) {
            closeEditor()
            return
        }
        shelve(shelfKey(day, current.editing?.id), current)
        invalidateEstimate()
        _editor.value = null
        persistDraft()
        _events.send(NutritionEvent.Message("Черновик сохранён"))
    }

    suspend fun openRequestedDay(epochDay: Long, mealId: Long?) {
        val day = runCatching { LocalDate.ofEpochDay(epochDay) }.getOrNull() ?: return
        val owner = repo.currentAthleteId
        parkEditor()
        if (_editor.value != null || owner != repo.currentAthleteId) return
        _selectedDay.value = day
        savedState["mealDay"] = epochDay
        if (mealId != null) {
            val meal = repo.getMeal(mealId, owner)
            if (owner != repo.currentAthleteId || _editor.value != null) return
            if (meal?.epochDay == epochDay) openEditEditor(meal)
            else _events.send(NutritionEvent.Message("Приём пищи больше не доступен для этого дня"))
        } else openAddEditor()
    }

    private fun persistDraft() { savedState["mealDraft"] = _editor.value?.let(MealDraftCodec::encode) }
    private fun ownsDraft(id: String, owner: Long) = _editor.value?.draftId == id &&
        editorAthleteId == owner && repo.currentAthleteId == owner

    private fun invalidateEstimate() {
        editorGeneration++
        estimateJob?.cancel()
        estimateJob = null
        _editor.update { it?.copy(estimating = false) }
    }

    private val _events = Channel<NutritionEvent>(Channel.BUFFERED)
    val events: Flow<NutritionEvent> = _events.receiveAsFlow()

    private val _busy = MutableStateFlow(false)
    /** Идёт выгрузка/загрузка файла расчёта. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    data class ImportPreview(val batch: EstimateExchange.ImportBatch, val changes: NutritionRepository.EstimatePreview)
    private val _importPreview = MutableStateFlow<ImportPreview?>(null)
    val importPreview: StateFlow<ImportPreview?> = _importPreview.asStateFlow()

    init {
        viewModelScope.launch { _editor.collect { persistDraft() } }
        // A title and nutrition can arrive separately, even for an already calculated meal.
        viewModelScope.launch {
            _editor.map { state -> state?.editing?.takeIf {
                !state.saving && (it.needsEstimate || it.hasPlaceholderName())
            } }
                .distinctUntilChanged().collectLatest { original ->
                    if (original == null) return@collectLatest
                    repo.observeMealsForDay(original.epochDay).collect { rows ->
                        val updated = rows.find { it.id == original.id && it.athleteId == original.athleteId &&
                            it.timestamp == original.timestamp && ((original.needsEstimate && !it.needsEstimate) ||
                                (original.hasPlaceholderName() && !it.hasPlaceholderName() && it.name.isNotBlank())) }
                        if (updated != null) _editor.update { state ->
                            if (state?.editing == original && !state.saving) state.withSyncedMeal(updated) else state
                        }
                    }
                }
        }
        _editor.value?.takeIf { it.recording }?.let { draft ->
            _editor.value = draft.copy(recording = false, mediaBusy = true)
            viewModelScope.launch {
                val recovered = runCatching { withContext(ioDispatcher) { WavPcm.recover(requireNotNull(mediaStore).fileFor(requireNotNull(draft.audioPath))) } }
                if (ownsDraft(draft.draftId, requireNotNull(draft.ownerId))) {
                    _editor.update { it?.copy(mediaBusy = false, audioDurationMs = recovered.getOrNull(),
                        audioPath = draft.audioPath.takeIf { recovered.isSuccess },
                        error = if (recovered.isSuccess) "Запись восстановлена. Можно прослушать и сохранить." else "Запись прервалась. Запишите ещё раз.") }
                }
            }
        }
        val initialAthlete = repo.currentAthleteId
        viewModelScope.launch {
            var selected = initialAthlete
            repo.activeAthleteId.collect { athlete ->
                if (athlete != selected) {
                    selected = athlete
                    closeEditor()
                    _recent.value = emptyList()
                    _importPreview.value = null
                }
            }
        }
    }

    fun dismissImportPreview() { _importPreview.value = null }

    fun confirmImport() {
        val preview = _importPreview.value ?: return
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                require(exchange?.isCurrent(preview.batch) == true) { "Профиль изменился. Загрузите файл повторно." }
                val applied = repo.applyEstimates(preview.changes.accepted)
                _importPreview.value = null
                _events.send(NutritionEvent.Message("Рассчитано: $applied. Конфликтующие приёмы не изменены."))
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                _importPreview.value = null
                _events.send(NutritionEvent.Message(e.message ?: "Не удалось применить расчёт"))
            } finally { _busy.value = false }
        }
    }

    // --- Выбранный день ---

    fun shiftDay(deltaDays: Long) { _selectedDay.update { it.plusDays(deltaDays) }; savedState["mealDay"] = _selectedDay.value.toEpochDay() }

    fun resetToToday() {
        _selectedDay.value = LocalDate.now()
        savedState["mealDay"] = _selectedDay.value.toEpochDay()
    }

    // --- Форма приёма пищи ---

    /** Новый приём. type == null — определить по времени (для не-сегодня — полдень → обед). */
    fun openAddEditor(type: MealType? = null) {
        if (_editor.value?.saving == true) return
        closeEditor()
        invalidateEstimate()
        editorAthleteId = repo.currentAthleteId
        val day = _selectedDay.value
        _editor.value = readParked(day.toEpochDay()) ?: MealEditorState(
            mealType = type ?: MealType.forTimestamp(newMealTimestamp(day)),
            ownerId = editorAthleteId, epochDay = day.toEpochDay(),
        )
        _recent.value = emptyList()
        val owner = editorAthleteId
        viewModelScope.launch {
            val recent = repo.recentMeals(12, owner)
            if (owner == editorAthleteId && owner == repo.currentAthleteId && _editor.value?.isNew == true) _recent.value = recent
        }
    }

    fun openEditEditor(meal: Meal) {
        if (_editor.value?.saving == true) return
        if (meal.athleteId != repo.currentAthleteId) return
        closeEditor()
        invalidateEstimate()
        editorAthleteId = meal.athleteId
        _editor.value = readParked(meal.epochDay, meal.id)?.takeIf { it.editing?.timestamp == meal.timestamp }
            ?.withSyncedMeal(meal) ?: MealEditorState(editing = meal, mealType = meal.mealType,
            photoPath = meal.photoPath, audioPath = meal.audioPath, audioDurationMs = meal.audioDurationMs,
            ownerId = meal.athleteId, epochDay = meal.epochDay, manualExpanded = !meal.needsEstimate).withValuesOf(meal)
    }

    fun closeEditor() {
        if (_editor.value?.saving == true) return
        cancelTranscription()
        stopRecording()
        val discarded = _editor.value?.createdMedia.orEmpty()
        _editor.value?.let { state ->
            if (state.ownerId == repo.currentAthleteId) state.epochDay?.let { shelve(shelfKey(it, state.editing?.id), null) }
        }
        val closingJob = recordingJob
        invalidateEstimate()
        _editor.value = null
        savedState["mealDraft"] = null
        viewModelScope.launch {
            closingJob?.join()
            repo.discardDraftMedia(discarded)
        }
    }

    fun onEditorNameChange(value: String) {
        invalidateEstimate()
        if (_editor.value?.saving == true) return
        _editor.update { it?.copy(name = value, estimateError = null, error = null) }
    }
    private fun changeDraft(change: (MealEditorState) -> MealEditorState) {
        _editor.update { if (it == null || it.saving) it else change(it).copy(error = null) }
    }
    fun onEditorMealTypeChange(type: MealType) = changeDraft { it.copy(mealType = type) }
    fun onEditorServingChange(value: String) = changeDraft { it.copy(servingText = value) }
    fun onEditorCaloriesChange(value: String) {
        invalidateEstimate()
        changeDraft { it.copy(caloriesText = value, estimateLater = it.estimateLater && value.isBlank()) }
    }
    fun onEditorProteinChange(value: String) { invalidateEstimate(); changeDraft { it.copy(proteinText = value) } }
    fun onEditorFatChange(value: String) { invalidateEstimate(); changeDraft { it.copy(fatText = value) } }
    fun onEditorCarbsChange(value: String) { invalidateEstimate(); changeDraft { it.copy(carbsText = value) } }
    fun onEditorEstimateLaterChange(value: Boolean) = changeDraft { it.copy(estimateLater = value) }
    fun toggleManual() = changeDraft { it.copy(manualExpanded = !it.manualExpanded) }
    fun captureDraftId(): String? {
        persistDraft()
        return _editor.value?.takeUnless { it.saving || it.mediaBusy || it.recording }?.draftId
    }
    fun showCaptureError(id: String?, message: String) { if (_editor.value?.draftId == id) _editor.update { it?.copy(error = message) } }

    fun importPhoto(uri: Uri, draftId: String) {
        val draft = _editor.value ?: return
        val owner = editorAthleteId
        val store = mediaStore ?: return
        if (!ownsDraft(draftId, owner) || draft.saving || draft.recording || draft.mediaBusy) return
        _editor.update { it?.copy(mediaBusy = true, error = null) }
        viewModelScope.launch {
            try {
                val path = store.importPhoto(uri)
                if (!ownsDraft(draftId, owner)) { repo.discardDraftMedia(listOf(path)); return@launch }
                _editor.update { it?.copy(photoPath = path, createdMedia = it.createdMedia + path, mediaBusy = false) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (ownsDraft(draftId, owner)) _editor.update { it?.copy(mediaBusy = false, error = e.message ?: "Не удалось добавить фото") } }
        }
    }

    fun removePhoto() { if (_editor.value?.saving != true) _editor.update { it?.copy(photoPath = null, error = null) } }
    fun removeAudio() {
        if (_editor.value?.saving == true || _editor.value?.recording == true) return
        cancelTranscription()
        _editor.update { it?.copy(audioPath = null, audioDurationMs = null, error = null,
            transcript = null, transcriptionMessage = null) }
    }
    fun stopRecording() { recorder?.stop() }

    fun cancelTranscription() {
        transcriptionGeneration++
        transcriptionJob?.cancel()
        transcriptionJob = null
        _editor.update { it?.copy(transcribing = false) }
    }

    fun transcribeAudio(online: Boolean = false) {
        val draft = _editor.value ?: return
        val engine = (if (online) onlineTranscriber else transcriber) ?: return
        val store = mediaStore ?: return
        val path = draft.audioPath ?: return
        val owner = editorAthleteId
        if (!ownsDraft(draft.draftId, owner) || draft.recording || draft.saving || draft.mediaBusy || draft.transcribing) return
        invalidateEstimate()
        cancelTranscription()
        val generation = transcriptionGeneration
        _editor.update { it?.copy(transcribing = true, onlineTranscription = online, transcript = null, transcriptionMessage = null) }
        transcriptionJob = viewModelScope.launch {
            val result = try { engine.transcribe(store.fileFor(path)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { MealTranscription.Unavailable("Не удалось расшифровать. Аудиозапись остаётся доступна.") }
            if (generation != transcriptionGeneration || !ownsDraft(draft.draftId, owner) ||
                _editor.value?.epochDay != draft.epochDay || _editor.value?.audioPath != path) return@launch
            _editor.update { current ->
                current ?: return@update null
                when (result) {
                    is MealTranscription.Text -> if (current.name.isBlank()) current.copy(name = result.value,
                        transcribing = false, transcriptionMessage = "Текст добавлен. Проверьте и при необходимости исправьте.")
                    else current.copy(transcribing = false, transcript = result.value)
                    is MealTranscription.Unavailable -> current.copy(transcribing = false, transcriptionMessage = result.message)
                }
            }
        }
    }

    fun appendTranscript() {
        val draft = _editor.value ?: return
        val text = draft.transcript ?: return
        if (draft.saving) return
        onEditorNameChange(listOf(draft.name.trim(), text).filter { it.isNotBlank() }.joinToString("\n"))
        _editor.update { it?.copy(transcript = null, transcriptionMessage = "Текст добавлен. Его можно исправить.") }
    }

    fun startRecording(draftId: String) {
        val draft = _editor.value ?: return
        val owner = editorAthleteId
        val store = mediaStore ?: return
        if (!ownsDraft(draftId, owner) || draft.saving || draft.mediaBusy || draft.recording || draft.audioPath != null || recordingJob?.isActive == true) return
        val file = try { store.createAudioFile() } catch (e: Exception) { showCaptureError(draftId, "Не удалось создать аудиозапись"); return }
        val path = store.relativePath(file)
        val activeRecorder = recorderFactory()
        recorder = activeRecorder
        _editor.update { it?.copy(recording = true, soundLevels = emptyList(), audioPath = path, audioDurationMs = 0, error = null, createdMedia = it.createdMedia + path) }
        persistDraft()
        recordingJob = viewModelScope.launch {
            var failure: String? = null
            try {
                activeRecorder.record(file) { duration ->
                    if (ownsDraft(draftId, owner)) _editor.update {
                        it?.copy(audioDurationMs = duration, soundLevels = (it.soundLevels + activeRecorder.level).takeLast(32))
                    }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { failure = e.message ?: "Не удалось записать звук" }
            finally {
                if (recorder === activeRecorder) recorder = null
            }
            val duration = runCatching { withContext(ioDispatcher) { store.validateAudio(file) } }.getOrNull()
            if (ownsDraft(draftId, owner)) {
                _editor.update { it?.copy(recording = false, audioPath = path.takeIf { duration != null && duration > 0 },
                    audioDurationMs = duration, error = if (duration == null || duration == 0L) failure ?: "Запись пуста. Попробуйте ещё раз." else failure) }
                persistDraft()
            }
        }
    }

    override fun onCleared() { recorder?.stop(); transcriptionJob?.cancel(); super.onCleared() }

    /**
     * Переключение режима ввода с пересчётом уже введённых чисел:
     * «на 100 г» ⇄ «итог порции» при известном весе — значения не теряются.
     */
    fun onEditorBasisChange(basis: EntryBasis) = _editor.update { state ->
        state ?: return@update null
        if (state.saving || state.basis == basis) return@update state
        val g = state.servingG
        val converted = when (basis) {
            EntryBasis.TOTAL -> state.totals
                ?.let { t -> state.copy(basis = basis).withTotalsText(t) }
            EntryBasis.PER_100G -> {
                val t = state.totals
                if (t != null && g != null) per100For(t, g)?.let { p -> state.copy(basis = basis).withPer100Text(p) } else null
            }
        }
        converted ?: state.copy(basis = basis)
    }

    /** Чип «Недавнее»: заполняет форму значениями выбранного блюда (на 100 г, если так вводилось). */
    fun applyRecent(meal: Meal) {
        if (_editor.value?.saving == true || meal.athleteId != editorAthleteId) return
        invalidateEstimate()
        _editor.update { it?.withValuesOf(meal)?.copy(estimateError = null, estimateNote = null) }
    }

    /** Sync changes a placeholder only while the user has left the description untouched. */
    private fun MealEditorState.withSyncedMeal(meal: Meal): MealEditorState {
        val original = requireNotNull(editing)
        val draft = if (original.needsEstimate && !meal.needsEstimate) withNewEstimate(meal) else copy(editing = meal)
        return if (name == original.name && original.hasPlaceholderName() &&
            meal.name.isNotBlank() && !meal.hasPlaceholderName()) draft.copy(name = meal.name)
        else draft
    }

    /** Preserve unsaved text and attachments. Manual nutrition input always takes priority. */
    private fun MealEditorState.withNewEstimate(meal: Meal): MealEditorState {
        if (listOf(caloriesText, proteinText, fatText, carbsText).any { it.isNotBlank() }) return this
        return withValuesOf(meal).copy(editing = meal, name = name, servingText = servingText.ifBlank {
            meal.servingG?.let(::numberText).orEmpty()
        }, manualExpanded = true, estimateNote = "КБЖУ получены из разбора. Проверьте их, если меняли порцию или состав.")
    }

    private fun MealEditorState.withValuesOf(meal: Meal): MealEditorState {
        val serving = meal.servingG?.let(::numberText) ?: ""
        val base = copy(name = meal.name, servingText = serving, estimateLater = meal.needsEstimate)
        val p = meal.per100
        return if (p != null) {
            base.copy(basis = EntryBasis.PER_100G).withPer100Text(p)
        } else if (meal.needsEstimate && meal.calories == 0) {
            base.copy(basis = EntryBasis.PER_100G, caloriesText = "", proteinText = "", fatText = "", carbsText = "")
        } else {
            base.copy(basis = EntryBasis.TOTAL)
                .withTotalsText(MacroTotals(meal.calories, meal.proteinG, meal.fatG, meal.carbsG))
        }
    }

    private fun MealEditorState.withPer100Text(p: Per100) = copy(
        caloriesText = numberText(p.kcal),
        proteinText = macroText(p.proteinG),
        fatText = macroText(p.fatG),
        carbsText = macroText(p.carbsG),
    )

    private fun MealEditorState.withTotalsText(t: MacroTotals) = copy(
        caloriesText = t.calories.toString(),
        proteinText = macroText(t.proteinG),
        fatText = macroText(t.fatG),
        carbsText = macroText(t.carbsG),
    )

    /** Сохраняет форму: новый приём — вставка, существующий — обновление полей. */
    fun saveEditor() {
        val state = _editor.value ?: return
        if (editorAthleteId != repo.currentAthleteId) { closeEditor(); return }
        if (!state.canSave) return
        val name = state.name.trim().ifBlank { if (state.audioPath != null) MEAL_AUDIO_PLACEHOLDER else MEAL_PHOTO_PLACEHOLDER }
        val totals = state.totals ?: MacroTotals(0, 0.0, 0.0, 0.0)
        // Значения «на 100 г» сохраняем даже без веса порции — при дозаполнении веса они не потеряются
        val per100 = state.per100
        val serving = state.servingG
        val needsEstimate = state.estimateLater || state.totals == null
        val existing = state.editing
        val day = state.epochDay?.let(LocalDate::ofEpochDay) ?: _selectedDay.value
        val athleteId = editorAthleteId
        invalidateEstimate()
        cancelTranscription()
        _editor.value = state.copy(saving = true, estimating = false, transcribing = false, error = null)
        persistDraft()
        viewModelScope.launch {
            try {
            if (existing == null) {
                repo.addMeal(
                    epochDay = day.toEpochDay(),
                    name = name,
                    calories = totals.calories,
                    proteinG = totals.proteinG,
                    fatG = totals.fatG,
                    carbsG = totals.carbsG,
                    timestamp = newMealTimestamp(day),
                    mealType = state.mealType,
                    servingG = serving,
                    per100 = per100,
                    needsEstimate = needsEstimate,
                    athleteId = athleteId,
                    photoPath = state.photoPath, audioPath = state.audioPath, audioDurationMs = state.audioDurationMs,
                )
            } else {
                // День и время приёма при редактировании не меняем
                repo.updateMeal(
                    existing.copy(
                        name = name,
                        calories = totals.calories,
                        proteinG = totals.proteinG,
                        fatG = totals.fatG,
                        carbsG = totals.carbsG,
                        mealType = state.mealType,
                        servingG = serving,
                        caloriesPer100 = per100?.kcal,
                        proteinPer100 = per100?.proteinG,
                        fatPer100 = per100?.fatG,
                        carbsPer100 = per100?.carbsG,
                        needsEstimate = needsEstimate,
                        photoPath = state.photoPath, audioPath = state.audioPath, audioDurationMs = state.audioDurationMs,
                    ),
                    athleteId = athleteId,
                    expected = existing,
                )
            }
            if (_editor.value?.draftId == state.draftId) {
                if (athleteId == repo.currentAthleteId) shelve(shelfKey(day.toEpochDay(), existing?.id), null)
                _editor.value = null
                savedState["mealDraft"] = null
            }
            repo.discardDraftMedia(state.createdMedia.filter { it != state.photoPath && it != state.audioPath })
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (_editor.value?.draftId == state.draftId) _editor.value = state.copy(saving = false, estimating = false,
                    transcribing = false, error = e.message ?: "Не удалось сохранить. Попробуйте ещё раз.")
            }
        }
    }

    fun deleteMeal(meal: Meal) {
        val owner = repo.currentAthleteId
        if (meal.athleteId != owner) return
        viewModelScope.launch { repo.deleteMeal(meal, owner) }
    }

    /** Перетаскивание карточки в другую секцию. */
    fun moveMeal(meal: Meal, type: MealType) {
        if (meal.mealType == type) return
        val owner = repo.currentAthleteId
        if (meal.athleteId != owner) return
        viewModelScope.launch { repo.moveMeal(meal.id, type, owner) }
    }

    // --- Расчёт через ИИ ---

    fun estimateWithAi() {
        val state = _editor.value ?: return
        val est = estimator ?: return
        if (!state.canEstimate) return
        _editor.update { it?.copy(estimating = true, estimateError = null, estimateNote = null) }
        val name = state.name.trim()
        val serving = state.servingG
        val generation = editorGeneration
        val athleteId = editorAthleteId
        estimateJob = viewModelScope.launch {
            try {
                val result = est.estimate(name, serving)
                if (generation != editorGeneration || athleteId != repo.currentAthleteId) return@launch
                _editor.update { cur ->
                    cur ?: return@update null
                    val servingText = cur.servingText.ifBlank { result.servingG?.let(::numberText) ?: "" }
                    cur.copy(
                        basis = EntryBasis.PER_100G,
                        servingText = servingText,
                        estimating = false,
                        estimateLater = false,
                        estimateNote = result.note ?: "Оценка ИИ — при необходимости поправьте",
                    ).withPer100Text(result.per100)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EstimateException) {
                if (generation != editorGeneration) return@launch
                _editor.update { it?.copy(estimating = false, estimateError = e.message) }
            } catch (e: Exception) {
                if (generation != editorGeneration) return@launch
                _editor.update { it?.copy(estimating = false, estimateError = "Не удалось рассчитать: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun updateAiSettings(baseUrl: String, model: String, apiKey: String) {
        settingsStore.updateAiConnection(baseUrl, model, apiKey)
    }

    // --- Файл-обмен для расчёта «вручную через ассистента» ---

    fun exportPendingEstimates() {
        val ex = exchange ?: return
        if (_busy.value) return
        val owner = repo.currentAthleteId
        _busy.value = true
        viewModelScope.launch {
            try {
                val pending = repo.getPendingEstimatesOnce(owner)
                require(repo.currentAthleteId == owner) { "Профиль изменился. Повторите выгрузку." }
                if (pending.isEmpty()) {
                    _events.send(NutritionEvent.Message("Нет приёмов, ожидающих расчёта"))
                } else {
                    _events.send(NutritionEvent.Share(ex.shareRequest(pending)))
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                _events.send(NutritionEvent.Message("Не удалось подготовить файл: ${e.message}"))
            } finally {
                _busy.value = false
            }
        }
    }

    fun importEstimates(uri: Uri) {
        val ex = exchange ?: return
        if (_busy.value) return
        val owner = repo.currentAthleteId
        _busy.value = true
        viewModelScope.launch {
            try {
                val text = ex.readText(uri)
                require(repo.currentAthleteId == owner) { "Профиль изменился. Повторите загрузку." }
                val message = applyEstimateText(text)
                _events.send(NutritionEvent.Message(message))
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                _events.send(NutritionEvent.Message("Не удалось загрузить файл: ${e.message}"))
            } finally {
                _busy.value = false
            }
        }
    }

    /** Разбор и применение содержимого файла ответа; возвращает текст для пользователя. */
    suspend fun applyEstimateText(text: String): String {
        val batch = try {
            requireNotNull(exchange) { "Файл-обмен не настроен" }.readResponse(text)
        } catch (e: Exception) {
            return "Файл не распознан: ${e.message}"
        }
        if (batch.updates.isEmpty()) return "В файле нет заполненных значений"
        val changes = repo.previewEstimates(batch.updates, batch.athleteId)
        _importPreview.value = ImportPreview(batch, changes)
        return "Проверьте расчёт перед применением"
    }

    // --- Цели КБЖУ ---

    fun updateGoals(
        calorieGoal: Int, proteinGoalG: Int, fatGoalG: Int, carbGoalG: Int,
        athleteId: Long = repo.currentAthleteId, diaryId: String = settingsStore.diaryId,
    ) {
        if (athleteId != repo.currentAthleteId || diaryId != settingsStore.diaryId) return
        settingsStore.update {
            it.copy(
                calorieGoal = calorieGoal,
                proteinGoalG = proteinGoalG,
                fatGoalG = fatGoalG,
                carbGoalG = carbGoalG,
            )
        }
    }

    /** Нулевые БЖУ показываем пустым полем — «не заполнено». */
    private fun macroText(value: Double): String =
        if (value == 0.0) "" else Format.weight(value)

    /** Число без хвостовых нулей, с запятой: 130 → «130», 12.5 → «12,5». */
    private fun numberText(value: Double): String = Format.weight(value)

    private fun pluralMeals(n: Int): String {
        val mod10 = n % 10
        val mod100 = n % 100
        return when {
            mod10 == 1 && mod100 != 11 -> "приём"
            mod10 in 2..4 && mod100 !in 12..14 -> "приёма"
            else -> "приёмов"
        }
    }

    /** Для сегодняшнего дня — текущий момент, для другого — полдень того дня в системной зоне. */
    private fun newMealTimestamp(day: LocalDate): Long =
        if (day == LocalDate.now()) {
            System.currentTimeMillis()
        } else {
            day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
}
