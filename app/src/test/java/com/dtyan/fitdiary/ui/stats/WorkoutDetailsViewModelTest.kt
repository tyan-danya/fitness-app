package com.dtyan.fitdiary.ui.stats

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.MainDispatcherRule
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.ActivityClock
import com.dtyan.fitdiary.data.repo.ActivityEntryInput
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.ui.activity.ActivityEntryDraft
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.asExecutor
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
class WorkoutDetailsViewModelTest {
    @get:Rule val mainRule = MainDispatcherRule()
    private lateinit var db: AppDatabase
    private lateinit var repo: WorkoutRepository
    @Before fun setup() {
        val executor = mainRule.dispatcher.asExecutor()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(executor).setTransactionExecutor(executor).build()
        repo = WorkoutRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao())
    }
    @After fun close() { db.close() }

    @Test fun deleteCompleted_removesOwnSetsAndWeight_preservesFriend() = runTest {
        db.athleteDao().insert(Athlete(id = 1, name = "Я"))
        db.athleteDao().insert(Athlete(id = 2, name = "Друг"))
        val exerciseId = db.exerciseDao().insert(Exercise(name = "Жим", muscleGroup = "Грудь"))
        val members = repo.startGroupWorkout(listOf(1, 2))
        members.forEach { repo.addSet(it.id, exerciseId, 50.0, 10) }
        repo.finishGroupWorkout(members.first().id, mapOf(1L to 80.0, 2L to 70.0))
        val mine = members.first { it.athleteId == 1L }
        val friend = members.first { it.athleteId == 2L }
        val vm = WorkoutDetailsViewModel(mine.id, repo)
        advanceUntilIdle()
        var deleted = 0
        vm.deleteWorkout { deleted++ }
        vm.deleteWorkout { deleted++ }
        advanceUntilIdle()
        assertThat(deleted).isEqualTo(1)
        assertThat(db.workoutDao().getById(mine.id)).isNull()
        assertThat(db.workoutSetDao().getForWorkoutOnce(mine.id)).isEmpty()
        assertThat(db.weightDao().getAllOnce(1)).isEmpty()
        assertThat(db.workoutDao().getById(friend.id)).isNotNull()
        assertThat(db.workoutSetDao().getForWorkoutOnce(friend.id)).hasSize(1)
        assertThat(db.weightDao().getAllOnce(2)).hasSize(1)
    }

    @Test fun accidentalEmptyCompletedWorkout_canBeDeleted() = runTest {
        val id = repo.startWorkout()
        repo.finishWorkout(id)
        val vm = WorkoutDetailsViewModel(id, repo)
        advanceUntilIdle()
        assertThat(vm.state.value.workout).isNotNull()
        assertThat(vm.state.value.groups).isEmpty()
        var deleted = false
        vm.deleteWorkout { deleted = true }
        advanceUntilIdle()
        assertThat(deleted).isTrue()
        assertThat(db.workoutDao().getById(id)).isNull()
    }

    private fun activities(activeId: MutableStateFlow<Long> = MutableStateFlow(1L)) = ActivityRepository(db, activeId,
        object : ActivityClock {
            override fun elapsedRealtime() = 1_000L
            override fun wallTimeMillis() = System.currentTimeMillis()
            override fun bootCount() = 1
        })

    @Test fun reclassifyingCompletedMorningPreservesWalkingAndOriginalOwner() = runTest {
        val activeId = MutableStateFlow(1L)
        val ownedRepo = WorkoutRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao(), activeId)
        val activityRepo = activities(activeId)
        val id = ownedRepo.startWorkout(kind = WorkoutKind.MORNING)
        val walkId = activityRepo.saveWorkoutWalking(id,
            ActivityEntryInput(LocalDate.now().toEpochDay(), distanceKm = 2.0, clientToken = "reclassify-walk"), 1)
        ownedRepo.finishWorkout(id, bodyWeightKg = 90.0)
        val vm = WorkoutDetailsViewModel(id, ownedRepo, activityRepo)
        advanceUntilIdle()
        assertThat(vm.state.value.walkingEntries.single().id).isEqualTo(walkId)
        db.athleteDao().insert(Athlete(id = 2, name = "Друг"))
        activeId.value = 2L
        var saved = false
        vm.changeKind(WorkoutKind.STRENGTH) { saved = true }
        advanceUntilIdle()
        assertThat(saved).isTrue()
        assertThat(vm.state.value.workout!!.kind).isEqualTo(WorkoutKind.STRENGTH)
        assertThat(vm.state.value.workout!!.athleteId).isEqualTo(1L)
        assertThat(vm.state.value.walkingEntries.single().workoutId).isEqualTo(id)
        assertThat(db.weightDao().getAllOnce(1)).hasSize(1)
        assertThat(activityRepo.getAllEntries(2)).isEmpty()
    }

    @Test fun walkingCanBeAddedEditedAndDeletedAfterFinishWithoutTouchingUnlinkedWalk() = runTest {
        val activityRepo = activities()
        val id = repo.startWorkout(kind = WorkoutKind.MORNING)
        repo.finishWorkout(id)
        val vm = WorkoutDetailsViewModel(id, repo, activityRepo)
        advanceUntilIdle()
        val date = LocalDate.now().toEpochDay()
        val draft = ActivityEntryDraft(0, date, "details-walk", minutes = "20", distance = "2")
        var saved = 0
        vm.saveWalking(draft, null) { saved++ }
        vm.saveWalking(draft, null) { saved++ }
        advanceUntilIdle()
        assertThat(saved).isEqualTo(1)
        val entry = vm.state.value.walkingEntries.single()
        activityRepo.saveEntry(entry.activityId, ActivityEntryInput(date, distanceKm = 1.0, clientToken = "unlinked-walk"), 1)
        vm.saveWalking(draft.copy(activityId = entry.activityId, entryId = entry.id, distance = "3"), entry) {}
        advanceUntilIdle()
        assertThat(vm.state.value.walkingEntries.single().distanceKm).isEqualTo(3.0)
        assertThat(vm.state.value.walkingEntries.single().workoutId).isEqualTo(id)
        vm.deleteWalking(vm.state.value.walkingEntries.single()) {}
        advanceUntilIdle()
        assertThat(vm.state.value.walkingEntries).isEmpty()
        assertThat(activityRepo.getAllEntries(1).single().workoutId).isNull()
        assertThat(db.workoutDao().getById(id)!!.endedAt).isNotNull()
    }
}
