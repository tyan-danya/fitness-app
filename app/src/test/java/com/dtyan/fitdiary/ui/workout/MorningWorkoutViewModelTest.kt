package com.dtyan.fitdiary.ui.workout

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.MainDispatcherRule
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.data.repo.ActivityClock
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.ui.activity.ActivityEntryDraft
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
class MorningWorkoutViewModelTest {
    @get:Rule val mainRule = MainDispatcherRule()
    private lateinit var db: AppDatabase
    private lateinit var workouts: WorkoutRepository
    private lateinit var activity: ActivityRepository
    private val activeId = MutableStateFlow(1L)
    private val day = 20_759L

    @Before fun setup() {
        val executor = mainRule.dispatcher.asExecutor()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(executor).setTransactionExecutor(executor).build()
        workouts = WorkoutRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao(), activeId)
        activity = ActivityRepository(db, activeId, object : ActivityClock {
            override fun elapsedRealtime() = 100_000L
            override fun wallTimeMillis() = 1_793_606_400_000L
            override fun bootCount() = 1
        })
    }
    @After fun close() { db.close() }
    private fun vm(id: Long) = ActiveWorkoutViewModel(id, workouts, activityRepository = activity)
    private fun draft(token: String) = ActivityEntryDraft(0, day, token, minutes = "20", distance = "1,5", steps = "1800")

    @Test fun walkingRequiresAnActualMetric_andBusyRetryDoesNotDuplicateTheDailyEntry() = runTest {
        val id = workouts.startWorkout(kind = WorkoutKind.MORNING)
        val screen = vm(id)
        var saved = 0
        screen.saveWalking(draft("walk").copy(minutes = "", distance = "", steps = "", speed = "4.5"), null) { saved++ }
        advanceUntilIdle()
        assertThat(saved).isEqualTo(0)
        assertThat(screen.error.value).isNotNull()
        assertThat(activity.getAllEntries(1)).isEmpty()
        screen.clearError()
        screen.saveWalking(draft("walk"), null) { saved++ }
        screen.saveWalking(draft("walk"), null) { saved++ }
        advanceUntilIdle()
        assertThat(saved).isEqualTo(1)
        assertThat(screen.error.value).isNull()
        assertThat(screen.busy.value).isFalse()
        val row = activity.getAllEntries(1).single()
        assertThat(row.workoutId).isEqualTo(id)
        assertThat(row.epochDay).isEqualTo(day)
        assertThat(row.durationSeconds).isEqualTo(1200)
        assertThat(row.distanceKm).isEqualTo(1.5)
        assertThat(row.steps).isEqualTo(1800)
        // Retrying the same logical submission after success is still idempotent.
        screen.saveWalking(draft("walk"), null) { saved++ }
        advanceUntilIdle()
        assertThat(activity.getAllEntries(1)).hasSize(1)
    }

    @Test fun walkingStaysWithRoutedParticipant_afterProfileChange_editDeleteAndWalkingOnlyFinish() = runTest {
        db.athleteDao().insert(Athlete(id = 2, name = "Друг"))
        val group = workouts.startGroupWorkout(listOf(1, 2), kind = WorkoutKind.MORNING)
        val mine = group.first { it.athleteId == 1L }.id
        val friend = group.first { it.athleteId == 2L }.id
        val screen = vm(friend)
        backgroundScope.launch { screen.walking.collect {} }
        activeId.value = 2L
        screen.saveWalking(draft("friend-one"), null) {}
        activeId.value = 1L
        advanceUntilIdle()
        assertThat(activity.getAllEntries(1)).isEmpty()
        val original = activity.getAllEntries(2).single()
        assertThat(original.workoutId).isEqualTo(friend)
        assertThat(screen.walking.value.single().id).isEqualTo(original.id)
        screen.saveWalking(draft(original.clientToken).copy(entryId = original.id, minutes = "25"), original) {}
        advanceUntilIdle()
        assertThat(activity.getAllEntries(2).single().id).isEqualTo(original.id)
        assertThat(activity.getAllEntries(2).single().durationSeconds).isEqualTo(1500)
        assertThat(activity.getAllEntries(2).single().workoutId).isEqualTo(friend)
        // A different participant's screen must neither edit nor remove the original.
        val myScreen = vm(mine)
        myScreen.deleteWalking(original) { error("Unexpected success") }
        advanceUntilIdle()
        assertThat(myScreen.error.value).isNotNull()
        assertThat(activity.getAllEntries(2)).hasSize(1)
        screen.saveWalking(draft("friend-two"), null) {}
        advanceUntilIdle()
        screen.deleteWalking(original) {}
        advanceUntilIdle()
        assertThat(activity.getAllEntries(2)).hasSize(1)
        var closed = false
        screen.finishWorkout(null) { closed = true }
        advanceUntilIdle()
        assertThat(closed).isTrue()
        assertThat(db.workoutDao().getById(friend)!!.endedAt).isNotNull()
        assertThat(db.workoutDao().getById(mine)!!.endedAt).isNull()
        assertThat(db.workoutSetDao().getForWorkoutOnce(friend)).isEmpty()
        assertThat(activity.getAllEntries(2).single().workoutId).isEqualTo(friend)
    }
}
