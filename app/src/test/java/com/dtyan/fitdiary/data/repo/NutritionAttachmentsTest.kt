package com.dtyan.fitdiary.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.MealMediaFixtures
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.domain.Per100
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class NutritionAttachmentsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val store = MealMediaStore(context)
    private val repo = NutritionRepository(db.mealDao(), database = db, mediaStore = store)
    private val files = mutableListOf<File>()
    @After fun cleanup() { db.close(); files.forEach { it.delete() } }

    private fun photo(): String = "meal_photos/${UUID.randomUUID()}.jpg".also { path ->
        store.fileFor(path).apply { parentFile!!.mkdirs(); writeBytes(MealMediaFixtures.jpeg); files += this }
    }
    private suspend fun add(photo: String? = null, audio: String? = null, athlete: Long = 1L): Long = repo.addMeal(
        20000, "Synthetic meal", 0, 0.0, 0.0, 0.0, needsEstimate = true, athleteId = athlete,
        photoPath = photo, audioPath = audio, audioDurationMs = if (audio == null) null else 1000,
    )

    @Test fun persistsOptionalMediaAndDeletionCannotAffectOtherProfileOrExercisePhotos() = runTest {
        val photo = photo()
        val voice = store.createAudioFile().apply { writeBytes(MealMediaFixtures.wav()); files += this }
        val id = add(photo, store.relativePath(voice))
        val meal = repo.getMeal(id)!!
        assertThat(meal.needsEstimate).isTrue()
        assertThat(meal.servingG).isNull()
        assertThat(repo.getMeal(id, 2)).isNull()
        repo.deleteMeal(meal, 2)
        assertThat(repo.getMeal(id)).isEqualTo(meal)
        assertThat(voice.exists()).isTrue()
        repo.deleteMeal(meal, 1)
        assertThat(repo.getMeal(id)).isNull()
        assertThat(voice.exists()).isFalse()
        assertThat(store.fileFor(photo).exists()).isFalse()
    }

    @Test fun sharedReferenceInAnotherProfileSurvivesUntilLastRecordIsDeleted() = runTest {
        db.athleteDao().insert(Athlete(1, "A")); db.athleteDao().insert(Athlete(2, "B"))
        val path = photo()
        val first = add(path, athlete = 1)
        val second = add(path, athlete = 2)
        repo.deleteMeal(repo.getMeal(first, 1)!!, 1)
        assertThat(store.fileFor(path).exists()).isTrue()
        repo.deleteMeal(repo.getMeal(second, 2)!!, 2)
        assertThat(store.fileFor(path).exists()).isFalse()
    }

    @Test fun failedUpdateKeepsPreviousAttachmentAndRemovedRecordDoesNotReportSuccess() = runTest {
        val oldPath = photo()
        val newPath = photo()
        val id = add(oldPath)
        val old = repo.getMeal(id)!!
        db.openHelper.writableDatabase.execSQL("CREATE TEMP TRIGGER reject_meal_update BEFORE UPDATE ON meals BEGIN SELECT RAISE(ABORT, 'fixture failure'); END")
        assertThat(runCatching { repo.updateMeal(old.copy(photoPath = newPath)) }.isFailure).isTrue()
        assertThat(repo.getMeal(id)).isEqualTo(old)
        assertThat(store.fileFor(oldPath).exists()).isTrue()
        assertThat(store.fileFor(newPath).exists()).isTrue() // Draft still belongs to the editor.
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_meal_update")
        repo.updateMeal(old.copy(photoPath = newPath))
        assertThat(store.fileFor(oldPath).exists()).isFalse()
        val updated = repo.getMeal(id)!!
        repo.deleteMeal(updated)
        assertThat(runCatching { repo.updateMeal(updated.copy(name = "Stale edit")) }.isFailure).isTrue()
        assertThat(repo.getMeal(id)).isNull()
    }

    @Test fun attachmentChangeInvalidatesEstimateAndMalformedMediaNeverReachesDatabase() = runTest {
        val id = add()
        val old = repo.getMeal(id)!!
        val result = NutritionRepository.EstimateUpdate(id, Per100(100.0, 5.0, 3.0, 10.0), 100.0,
            NutritionRepository.fingerprint(old))
        repo.updateMeal(old.copy(photoPath = photo()))
        assertThat(repo.previewEstimates(listOf(result), 1).conflicts).hasSize(1)
        assertThat(runCatching { repo.applyEstimates(listOf(result)) }.isFailure).isTrue()
        val badVoice = store.createAudioFile().apply { writeText("not audio"); files += this }
        assertThat(runCatching { add(audio = store.relativePath(badVoice)) }.isFailure).isTrue()
        assertThat(runCatching { add(photo = "exercise_photos/foreign.jpg") }.isFailure).isTrue()
        assertThat(repo.getAllOnce()).hasSize(1)
        assertThat(repo.getMeal(id)!!.needsEstimate).isTrue()
    }

    @Test fun dailyTotalsOnlyIncludeKnownNutritionForRequestedProfileAndDates() = runTest {
        repo.addMeal(20000, "Known", 300, 10.0, 5.0, 20.0)
        repo.addMeal(20000, "Unconfirmed old values", 900, 30.0, 15.0, 60.0, needsEstimate = true)
        repo.addMeal(20001, "No values yet", 0, 0.0, 0.0, 0.0, needsEstimate = true)
        repo.addMeal(19999, "Outside range", 400, 10.0, 5.0, 20.0)
        repo.addMeal(20000, "Another profile", 800, 20.0, 10.0, 40.0, athleteId = 2)
        val totals = repo.dailyTotals(20000, 20001, 1).single()
        assertThat(totals.epochDay).isEqualTo(20000L)
        assertThat(totals.calories).isEqualTo(300)
        assertThat(totals.proteinG).isEqualTo(10.0)
        assertThat(totals.fatG).isEqualTo(5.0)
        assertThat(totals.carbsG).isEqualTo(20.0)
        // Unknown-only days remain visible in the diary/calendar without a fabricated daily zero.
        assertThat(repo.daysWithMeals(20000, 20001, 1)).containsExactly(20000L, 20001L)
    }

    @Test fun restoredDraftCleanupKeepsFilesCommittedBeforeProcessDeathAndDropsOnlyUnusedFiles() = runTest {
        val committed = photo()
        val unsaved = photo()
        val id = add(committed, athlete = 2)
        // DB commit happened, but process died before SavedStateHandle removed draft-created paths.
        val restarted = NutritionRepository(db.mealDao(), database = db, mediaStore = MealMediaStore(context))
        restarted.discardDraftMedia(listOf(committed, unsaved))
        assertThat(store.fileFor(committed).readBytes()).isEqualTo(MealMediaFixtures.jpeg)
        assertThat(store.fileFor(unsaved).exists()).isFalse()
        assertThat(restarted.getMeal(id, 2)!!.photoPath).isEqualTo(committed)
    }
}
