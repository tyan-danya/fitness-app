package com.dtyan.fitdiary.ui.nutrition

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.MainDispatcherRule
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.audio.MealAudioRecorder
import com.dtyan.fitdiary.data.audio.MealAudioTranscriber
import com.dtyan.fitdiary.data.audio.MealTranscription
import com.dtyan.fitdiary.data.audio.WavPcm
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MealQuickCaptureTest {
    @get:Rule val main = MainDispatcherRule()
    private lateinit var db: AppDatabase
    private lateinit var repo: NutritionRepository
    private lateinit var settings: SettingsStore
    private lateinit var store: MealMediaStore
    private val owner = MutableStateFlow(1L)
    private val files = mutableListOf<File>()
    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries()
            .setQueryExecutor(main.dispatcher.asExecutor()).setTransactionExecutor(main.dispatcher.asExecutor()).build()
        repo = NutritionRepository(db.mealDao(), owner, database = db)
        settings = SettingsStore(context)
        store = MealMediaStore(context)
    }
    @After fun cleanup() { db.close(); files.forEach { it.delete() } }
    private fun vm(saved: SavedStateHandle = SavedStateHandle(), recorder: MealAudioRecorder? = null,
        transcriber: MealAudioTranscriber? = null) =
        NutritionViewModel(repo, settings, mediaStore = store, savedState = saved,
            recorderFactory = { requireNotNull(recorder) }, ioDispatcher = main.dispatcher, transcriber = transcriber)
    private fun audioDraft(name: String = ""): MealEditorState {
        val file = store.createAudioFile().also { files += it }
        RandomAccessFile(file, "rw").use { WavPcm.writeHeader(it, 32_000); it.setLength(32_044) }
        return MealEditorState(name = name, ownerId = 1, epochDay = 20_800,
            audioPath = store.relativePath(file), audioDurationMs = 1000)
    }

    @Test fun textOnly_savesOnceWithoutCalculation_andPinsDraftDay() = runTest {
        val vm = vm()
        vm.shiftDay(-1)
        val draftDay = vm.selectedDay.value.toEpochDay()
        vm.openAddEditor()
        vm.onEditorNameChange("Суп, хлеб и чай\nБез взвешивания")
        assertThat(vm.editor.value!!.canSave).isTrue()
        vm.shiftDay(1)
        vm.saveEditor()
        vm.saveEditor()
        assertThat(vm.editor.value!!.saving).isTrue()
        advanceUntilIdle()
        val meal = repo.getAllOnce().single()
        assertThat(meal.epochDay).isEqualTo(draftDay)
        assertThat(meal.athleteId).isEqualTo(1L)
        assertThat(meal.servingG).isNull()
        assertThat(meal.needsEstimate).isTrue()
        assertThat(vm.editor.value).isNull()
    }

    @Test fun draftRestoresTextMediaAndOwner_butNotBusyOperations() = runTest {
        val state = MealEditorState(name = "Хлеб и суп", ownerId = 1, epochDay = 20_800,
            draftId = "same-draft", manualExpanded = true, servingText = "150", saving = true,
            photoPath = "meal_photos/11111111-1111-1111-1111-111111111111.jpg")
        val saved = SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(state)))
        val restored = vm(saved).editor.value!!
        assertThat(restored.draftId).isEqualTo("same-draft")
        assertThat(restored.epochDay).isEqualTo(20_800L)
        assertThat(restored.photoPath).isEqualTo(state.photoPath)
        assertThat(restored.name).isEqualTo(state.name)
        assertThat(restored.saving).isFalse()
        owner.value = 2
        assertThat(vm(SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(state)))).editor.value).isNull()
    }

    @Test fun closingSheetKeepsDraftForItsProfileAndDayAndSaveRemovesIt() = runTest {
        val saved = SavedStateHandle()
        val original = vm(saved)
        original.openAddEditor()
        original.onEditorNameChange("Салат и чай")
        val day = original.selectedDay.value
        original.keepDraft()
        advanceUntilIdle()
        assertThat(original.editor.value).isNull()
        assertThat(original.hasParkedDraft(day)).isTrue()
        assertThat(original.hasParkedDraft(day.minusDays(1))).isFalse()
        owner.value = 2
        advanceUntilIdle()
        assertThat(original.hasParkedDraft(day)).isFalse()
        owner.value = 1
        advanceUntilIdle()
        val restored = vm(saved)
        restored.openAddEditor()
        assertThat(restored.editor.value!!.name).isEqualTo("Салат и чай")
        restored.saveEditor()
        advanceUntilIdle()
        assertThat(repo.getAllOnce().single().name).isEqualTo("Салат и чай")
        assertThat(restored.hasParkedDraft(day)).isFalse()
    }

    @Test fun journalOpensOnlyTheSelectedMealOrANewDraftOnThatDay() = runTest {
        val vm = vm()
        val day = vm.selectedDay.value.minusDays(2).toEpochDay()
        val row = Meal(epochDay = day, timestamp = 10L, name = "Каша", calories = 0,
            proteinG = 0.0, fatG = 0.0, carbsG = 0.0, athleteId = owner.value)
        val ownId = db.mealDao().insert(row)
        val foreignId = db.mealDao().insert(row.copy(athleteId = 2L))
        vm.openRequestedDay(day, foreignId)
        assertThat(vm.editor.value).isNull()
        vm.openRequestedDay(day + 1, ownId)
        assertThat(vm.editor.value).isNull()
        vm.openRequestedDay(day, ownId)
        assertThat(vm.editor.value?.editing?.id).isEqualTo(ownId)
        vm.onEditorNameChange("Каша с ягодами")
        vm.saveEditor()
        advanceUntilIdle()
        assertThat(vm.editor.value).isNull()
        assertThat(db.mealDao().getByIds(listOf(ownId), owner.value).single().name).isEqualTo("Каша с ягодами")
        vm.openRequestedDay(day, null)
        assertThat(vm.editor.value?.isNew).isTrue()
        assertThat(vm.editor.value?.epochDay).isEqualTo(day)
    }

    @Test fun staleMicrophoneAndPhotoResults_cannotPopulateReplacementDraft() = runTest {
        val vm = vm()
        vm.openAddEditor()
        val oldId = vm.captureDraftId()!!
        vm.openAddEditor()
        val newId = vm.editor.value!!.draftId
        vm.startRecording(oldId)
        vm.importPhoto(Uri.parse("content://irrelevant/photo"), oldId)
        advanceUntilIdle()
        assertThat(vm.editor.value!!.draftId).isEqualTo(newId)
        assertThat(vm.editor.value!!.recording).isFalse()
        assertThat(vm.editor.value!!.photoPath).isNull()
        assertThat(vm.editor.value!!.audioPath).isNull()
    }

    @Test fun photoOnlyDraft_savesGeneratedLabelAndRemainsPending() = runTest {
        val path = "meal_photos/11111111-1111-1111-1111-111111111111.jpg"
        val draft = MealEditorState(ownerId = 1, epochDay = 20_800, photoPath = path)
        val vm = vm(SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(draft))))
        assertThat(vm.editor.value!!.canSave).isTrue()
        vm.saveEditor()
        advanceUntilIdle()
        val meal = repo.getAllOnce().single()
        assertThat(meal.name).isEqualTo("Фото еды")
        assertThat(meal.photoPath).isEqualTo(path)
        assertThat(meal.needsEstimate).isTrue()
        assertThat(meal.servingG).isNull()
    }

    @Test fun audioOnly_isSavedAfterExplicitStop_withActualWavDuration() = runTest {
        val done = CompletableDeferred<Unit>()
        val fake = object : MealAudioRecorder {
            override fun stop() { done.complete(Unit) }
            override suspend fun record(file: File, onProgress: (Long) -> Unit): Long {
                files += file
                RandomAccessFile(file, "rw").use { output ->
                    WavPcm.writeHeader(output, 32_000); output.setLength(32_044)
                }
                onProgress(1000)
                done.await()
                return 1000
            }
        }
        val vm = vm(recorder = fake)
        vm.openAddEditor()
        vm.startRecording(vm.captureDraftId()!!)
        advanceUntilIdle()
        assertThat(vm.editor.value!!.recording).isTrue()
        assertThat(vm.editor.value!!.canSave).isFalse()
        vm.stopRecording()
        advanceUntilIdle()
        assertThat(vm.editor.value!!.canSave).isTrue()
        vm.saveEditor()
        advanceUntilIdle()
        val meal = repo.getAllOnce().single()
        assertThat(meal.name).isEqualTo("Голосовая запись еды")
        assertThat(meal.audioDurationMs).isEqualTo(1000L)
        assertThat(store.validateAudio(store.fileFor(meal.audioPath!!))).isEqualTo(1000L)
        assertThat(meal.needsEstimate).isTrue()
    }

    @Test fun interruptedAudioRecoversOnRecreation_withoutInventingDuration() = runTest {
        val file = store.createAudioFile().also { files += it }
        RandomAccessFile(file, "rw").use { output -> WavPcm.writeHeader(output, 0); output.setLength(64_044) }
        val draft = MealEditorState(ownerId = 1, epochDay = 20_800, audioPath = store.relativePath(file),
            recording = true, createdMedia = listOf(store.relativePath(file)))
        val vm = vm(SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(draft))))
        advanceUntilIdle()
        assertThat(vm.editor.value!!.recording).isFalse()
        assertThat(vm.editor.value!!.audioDurationMs).isEqualTo(2000L)
        assertThat(store.validateAudio(file)).isEqualTo(2000L)
        assertThat(vm.editor.value!!.canSave).isTrue()
    }

    @Test fun failedSave_keepsDraftAndAllowsRetry() = runTest {
        val vm = vm()
        vm.openAddEditor()
        vm.onEditorNameChange("Обед")
        advanceUntilIdle()
        // Force a real DB constraint failure rather than returning artificial success.
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_meal BEFORE INSERT ON meals BEGIN SELECT RAISE(ABORT, 'test write failure'); END")
        vm.saveEditor()
        advanceUntilIdle()
        assertThat(vm.editor.value!!.name).isEqualTo("Обед")
        assertThat(vm.editor.value!!.saving).isFalse()
        assertThat(vm.editor.value!!.error).isNotNull()
        assertThat(repo.getAllOnce()).isEmpty()
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_meal")
        vm.saveEditor()
        advanceUntilIdle()
        assertThat(repo.getAllOnce()).hasSize(1)
        assertThat(vm.editor.value).isNull()
    }

    @Test fun explicitWrongNumbers_stillRequireCorrection() {
        assertThat(MealEditorState(name = "Еда", servingText = "-4").canSave).isFalse()
        assertThat(MealEditorState(name = "Еда", caloriesText = "NaN").canSave).isFalse()
        assertThat(MealEditorState(name = "Еда", proteinText = "пять").canSave).isFalse()
        assertThat(MealEditorState().canSave).isFalse()
    }

    @Test fun offlineTranscript_fillsEmptyDescription_butNeverOverwritesTypedText() = runTest {
        val ready = CompletableDeferred<MealTranscription>()
        val draft = audioDraft()
        val vm = vm(SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(draft))),
            transcriber = MealAudioTranscriber { ready.await() })
        vm.transcribeAudio()
        advanceUntilIdle()
        vm.onEditorNameChange("Мой обед")
        ready.complete(MealTranscription.Text("Суп и хлеб"))
        advanceUntilIdle()
        assertThat(vm.editor.value!!.name).isEqualTo("Мой обед")
        assertThat(vm.editor.value!!.transcript).isEqualTo("Суп и хлеб")
        vm.appendTranscript()
        assertThat(vm.editor.value!!.name).isEqualTo("Мой обед\nСуп и хлеб")
        assertThat(vm.editor.value!!.transcript).isNull()
        assertThat(vm.editor.value!!.audioPath).isEqualTo(draft.audioPath)
        vm.onEditorNameChange("")
        vm.transcribeAudio()
        advanceUntilIdle()
        assertThat(vm.editor.value!!.name).isEqualTo("Суп и хлеб")
    }

    @Test fun saveDoesNotWaitForTranscription_andLateResultCannotChangeNextDraft() = runTest {
        val ready = CompletableDeferred<MealTranscription>()
        val draft = audioDraft()
        val vm = vm(SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(draft))),
            transcriber = MealAudioTranscriber { withContext(NonCancellable) { ready.await() } })
        vm.transcribeAudio()
        advanceUntilIdle()
        assertThat(vm.editor.value!!.transcribing).isTrue()
        assertThat(vm.editor.value!!.canSave).isTrue()
        vm.saveEditor()
        advanceUntilIdle()
        assertThat(vm.editor.value).isNull()
        val saved = repo.getAllOnce().single()
        assertThat(saved.audioPath).isEqualTo(draft.audioPath)
        assertThat(saved.name).isEqualTo("Голосовая запись еды")
        vm.openAddEditor()
        vm.onEditorNameChange("Новая запись")
        ready.complete(MealTranscription.Text("Старый текст"))
        advanceUntilIdle()
        assertThat(vm.editor.value!!.name).isEqualTo("Новая запись")
        assertThat(vm.editor.value!!.transcript).isNull()
        assertThat(repo.getAllOnce().single().name).isEqualTo("Голосовая запись еды")
    }

    @Test fun failedOfflineRecognition_keepsAudioAndDescription() = runTest {
        val draft = audioDraft("Мой обед")
        val vm = vm(SavedStateHandle(mapOf("mealDraft" to MealDraftCodec.encode(draft))),
            transcriber = MealAudioTranscriber { MealTranscription.Unavailable("Нет локальной модели") })
        vm.transcribeAudio()
        advanceUntilIdle()
        assertThat(vm.editor.value!!.transcribing).isFalse()
        assertThat(vm.editor.value!!.name).isEqualTo("Мой обед")
        assertThat(vm.editor.value!!.audioPath).isEqualTo(draft.audioPath)
        assertThat(vm.editor.value!!.canSave).isTrue()
        assertThat(vm.editor.value!!.transcriptionMessage).contains("Нет локальной модели")
    }
}
