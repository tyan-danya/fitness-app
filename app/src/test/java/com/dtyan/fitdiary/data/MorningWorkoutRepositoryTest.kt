package com.dtyan.fitdiary.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.WorkoutCounts
import com.dtyan.fitdiary.data.repo.ActivityClock
import com.dtyan.fitdiary.data.repo.ActivityEntryInput
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.domain.WorkoutKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Synthetic sessions; a session walk is the same record as its daily-diary entry. */
@RunWith(RobolectricTestRunner::class)
class MorningWorkoutRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var workouts: WorkoutRepository
    private lateinit var activity: ActivityRepository
    private val active = MutableStateFlow(1L)
    private val clock = object : ActivityClock {
        override fun elapsedRealtime() = 10_000L
        override fun wallTimeMillis() = 1_800_000_000_000L
        override fun bootCount() = 1
    }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        workouts = WorkoutRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao(), active)
        activity = ActivityRepository(db, active, clock)
    }
    @After fun close() = db.close()

    private fun walking(token: String = "walk", day: Long = 20_000L) = ActivityEntryInput(
        epochDay = day, durationSeconds = 1200, distanceKm = 2.0, steps = 2500, speedKmh = 6.0, clientToken = token)
    private suspend fun exercise() = db.exerciseDao().insert(Exercise(name = "Synthetic press", muscleGroup = "Chest"))

    @Test fun explicitTypeDefaultsToStrengthAndRepeatCopiesOnlyMorningPlan() = runTest {
        val first = workouts.startWorkout(now = 1000)
        assertThat(workouts.getWorkoutOnce(first)!!.kind).isEqualTo(WorkoutKind.STRENGTH)
        workouts.finishWorkout(first, now = 2000)
        val morning = workouts.startWorkout(now = 3000, kind = WorkoutKind.MORNING)
        val exercise = exercise()
        workouts.planExercise(morning, exercise)
        workouts.addSet(morning, exercise, 15.0, 10, now = 4000)
        activity.saveWorkoutWalking(morning, walking(), 1)
        workouts.finishWorkout(morning, now = 5000)
        val repeated = workouts.repeatWorkout(morning, now = 6000).single()
        assertThat(repeated.kind).isEqualTo(WorkoutKind.MORNING)
        assertThat(db.workoutDao().plannedExerciseIds(repeated.id)).containsExactly(exercise)
        assertThat(workouts.getSetsForWorkoutOnce(repeated.id)).isEmpty()
        assertThat(activity.observeWalkingForWorkout(repeated.id, 1).first()).isEmpty()
        assertThat(activity.getAllEntries(1)).hasSize(1)
        assertThat(runCatching { workouts.startWorkout(now = 7000, kind = WorkoutKind.STRENGTH) }.isFailure).isTrue()
        assertThat(db.workoutDao().getActiveOnce(1)!!.id).isEqualTo(repeated.id)
    }

    @Test fun newGroupParticipantInheritsSelectedTypeAndMixedActiveTypesRollBack() = runTest {
        db.athleteDao().insert(Athlete(2, "Second"))
        val morning = workouts.startWorkout(now = 1000, kind = WorkoutKind.MORNING)
        val exercise = exercise()
        workouts.planExercise(morning, exercise)
        val group = workouts.startGroupWorkout(listOf(1, 2), now = 2000, kind = WorkoutKind.MORNING)
        assertThat(group.first().id).isEqualTo(morning)
        assertThat(group.map { it.kind }).containsExactly(WorkoutKind.MORNING, WorkoutKind.MORNING)
        assertThat(group.map { it.groupSessionId }.distinct()).hasSize(1)
        assertThat(db.workoutDao().plannedExerciseIds(group.last().id)).containsExactly(exercise)
        workouts.finishGroupWorkout(morning, now = 3000)
        val mine = workouts.startWorkout(now = 4000, athleteId = 1, kind = WorkoutKind.MORNING)
        val friend = workouts.startWorkout(now = 4000, athleteId = 2)
        assertThat(runCatching { workouts.startGroupWorkout(listOf(1, 2), now = 5000, kind = WorkoutKind.MORNING) }.isFailure).isTrue()
        assertThat(workouts.getWorkoutOnce(mine)!!.groupSessionId).isNull()
        assertThat(workouts.getWorkoutOnce(friend)!!.kind).isEqualTo(WorkoutKind.STRENGTH)
        assertThat(workouts.getWorkoutOnce(friend)!!.groupSessionId).isNull()
    }

    @Test fun linkedWalkingIsSingleIdempotentEntryAndEditRetainsOwnerLinkAndChosenDate() = runTest {
        db.athleteDao().insert(Athlete(2, "Second"))
        val workout = workouts.startWorkout(now = 1000, kind = WorkoutKind.MORNING)
        val input = walking(day = 19_999)
        val id = activity.saveWorkoutWalking(workout, input, 1)
        assertThat(activity.saveWorkoutWalking(workout, input, 1)).isEqualTo(id)
        assertThat(activity.getAllEntries(1)).hasSize(1)
        val saved = activity.observeWalkingForWorkout(workout, 1).first().single()
        assertThat(saved.id).isEqualTo(id)
        assertThat(saved.workoutId).isEqualTo(workout)
        assertThat(saved.epochDay).isEqualTo(19_999L)
        assertThat(activity.observeEntriesForDay(19_999, 1).first().single().id).isEqualTo(id)
        assertThat(activity.observeWalkingForWorkout(workout, 2).first()).isEmpty()
        active.value = 2
        val edited = input.copy(durationSeconds = 1500, distanceKm = 2.4, epochDay = 20_001, clientToken = "ignored-edit-token")
        activity.updateEntry(id, edited, 1)
        val changed = activity.getAllEntries(1).single()
        assertThat(changed.workoutId).isEqualTo(workout)
        assertThat(changed.timestamp).isEqualTo(saved.timestamp)
        assertThat(changed.clientToken).isEqualTo(input.clientToken)
        assertThat(changed.epochDay).isEqualTo(20_001L)
        assertThat(changed.durationSeconds).isEqualTo(1500L)
        assertThat(runCatching { activity.updateEntry(id, edited, 2) }.isFailure).isTrue()
        assertThat(runCatching { activity.deleteEntry(id, 2) }.isFailure).isTrue()
        assertThat(runCatching { activity.saveWorkoutWalking(workout, walking("foreign"), 2) }.isFailure).isTrue()
        assertThat(activity.getAllEntries(2)).isEmpty()
        assertThat(activity.getAllEntries(1).single()).isEqualTo(changed)
    }

    @Test fun tokenCannotMoveWalkingBetweenSessionAndDailyDiaryOrAnotherSession() = runTest {
        val first = workouts.startWorkout(now = 1000, kind = WorkoutKind.MORNING)
        val input = walking()
        activity.saveWorkoutWalking(first, input, 1)
        val walkingId = activity.getAllDefinitions(1).single { it.key == "walking" }.id
        assertThat(runCatching { activity.saveEntry(walkingId, input, 1) }.isFailure).isTrue()
        val dailyInput = walking("daily")
        activity.saveEntry(walkingId, dailyInput, 1)
        assertThat(runCatching { activity.saveWorkoutWalking(first, dailyInput, 1) }.isFailure).isTrue()
        workouts.finishWorkout(first, now = 2000)
        val second = workouts.startWorkout(now = 3000, kind = WorkoutKind.MORNING)
        assertThat(runCatching { activity.saveWorkoutWalking(second, input, 1) }.isFailure).isTrue()
        assertThat(activity.getAllEntries(1)).hasSize(2)
        assertThat(activity.observeWalkingForWorkout(first, 1).first()).hasSize(1)
        assertThat(activity.observeWalkingForWorkout(second, 1).first()).isEmpty()
    }

    @Test fun reclassificationKeepsWalkingAndOnlySessionDeletionCascadesItsOwnLinkedEntries() = runTest {
        db.athleteDao().insert(Athlete(2, "Second"))
        val workout = workouts.startWorkout(now = 1000, kind = WorkoutKind.MORNING)
        val linked = activity.saveWorkoutWalking(workout, walking(), 1)
        val walkingId = activity.getAllDefinitions(1).single { it.key == "walking" }.id
        val unlinked = activity.saveEntry(walkingId, walking("daily"), 1)
        val friend = workouts.startWorkout(now = 1000, athleteId = 2, kind = WorkoutKind.MORNING)
        val friendsEntry = activity.saveWorkoutWalking(friend, walking("friend"), 2)
        assertThat(runCatching { workouts.setWorkoutKind(workout, WorkoutKind.STRENGTH, 2) }.isFailure).isTrue()
        workouts.setWorkoutKind(workout, WorkoutKind.STRENGTH, 1)
        assertThat(workouts.getWorkoutOnce(workout)!!.kind).isEqualTo(WorkoutKind.STRENGTH)
        assertThat(activity.observeWalkingForWorkout(workout, 1).first().single().id).isEqualTo(linked)
        val secondLinked = activity.saveWorkoutWalking(workout, walking("strength-walk"), 1)
        workouts.setWorkoutKind(workout, WorkoutKind.MORNING, 1)
        assertThat(activity.observeWalkingForWorkout(workout, 1).first().map { it.id }).containsExactly(linked, secondLinked)
        workouts.deleteWorkout(workout)
        assertThat(activity.getAllEntries(1).map { it.id }).containsExactly(unlinked)
        assertThat(activity.getAllEntries(2).map { it.id }).containsExactly(friendsEntry)
        val survivor = activity.getAllEntries(1).single()
        assertThat(runCatching { db.activityDao().insertEntry(survivor.copy(id = 0, clientToken = "dangling", workoutId = workout)) }.isFailure).isTrue()
    }

    @Test fun summaryCountsAndWalkingTotalsDoNotMultiplyAcrossSeveralWeightSetsOrProfiles() = runTest {
        db.athleteDao().insert(Athlete(2, "Second"))
        val morning = workouts.startWorkout(now = 1000, kind = WorkoutKind.MORNING)
        val exercise = exercise()
        workouts.addSet(morning, exercise, 50.0, 10, now = 2000)
        workouts.addSet(morning, exercise, 30.0, 8, now = 3000)
        activity.saveWorkoutWalking(morning, walking("one"), 1)
        activity.saveWorkoutWalking(morning, walking("two").copy(distanceKm = 0.5, durationSeconds = 300), 1)
        val walkingId = activity.getAllDefinitions(1).single { it.key == "walking" }.id
        activity.saveEntry(walkingId, walking("unlinked").copy(distanceKm = 9.0), 1)
        workouts.finishWorkout(morning, now = 4000)
        val strength = workouts.startWorkout(now = 5000)
        workouts.finishWorkout(strength, now = 6000)
        workouts.startWorkout(now = 7000, kind = WorkoutKind.MORNING) // Active sessions are not counted as completed.
        val friend = workouts.startWorkout(now = 1000, athleteId = 2, kind = WorkoutKind.MORNING)
        workouts.finishWorkout(friend, now = 2000)
        assertThat(db.workoutDao().finishedCounts(1)).isEqualTo(WorkoutCounts(1, 1))
        assertThat(db.workoutDao().observeFinishedCounts(2).first()).isEqualTo(WorkoutCounts(0, 1))
        val summary = db.workoutDao().observeFinishedSummaries(1).first().single { it.id == morning }
        assertThat(summary.kind).isEqualTo(WorkoutKind.MORNING)
        assertThat(summary.setCount).isEqualTo(2)
        assertThat(summary.totalVolume).isEqualTo(740.0)
        assertThat(summary.walkingCount).isEqualTo(2)
        assertThat(summary.walkingDistanceKm).isEqualTo(2.5)
        assertThat(summary.walkingSeconds).isEqualTo(1500L)
        assertThat(db.workoutDao().volumePoints(1).first { it.startedAt == 1000L }.kind).isEqualTo(WorkoutKind.MORNING)
    }
}
