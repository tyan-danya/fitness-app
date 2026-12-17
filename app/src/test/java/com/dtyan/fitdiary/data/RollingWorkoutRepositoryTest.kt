package com.dtyan.fitdiary.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.ActivityPlan
import com.dtyan.fitdiary.data.db.Athlete
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.Workout
import com.dtyan.fitdiary.data.repo.RollingWorkoutRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.export.BackupManager
import com.dtyan.fitdiary.export.examplePlan
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RollingWorkoutRepositoryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var rolling: RollingWorkoutRepository
    private lateinit var workouts: WorkoutRepository

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(AppDatabase.seedCallback()).allowMainThreadQueries().build()
        rolling = RollingWorkoutRepository(db)
        workouts = WorkoutRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao())
    }

    @After fun close() = db.close()

    private suspend fun next(athleteId: Long = 1) = rolling.observeUpcoming(athleteId).first()
    private suspend fun record(workout: Workout) {
        val exerciseId = db.workoutDao().plannedExerciseIds(workout.id).first()
        workouts.addSet(workout.id, exerciseId, 5.0, 8)
    }

    @Test fun unavailableStationUpdatesOnlyOwnersQueueAndCanBeRestoredAfterReopeningDiary() = runTest {
        val name = "rolling-equipment-test.db"
        fun openDiary() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addCallback(AppDatabase.seedCallback()).allowMainThreadQueries().build()
        var diary = openDiary()
        try {
            val friend = diary.athleteDao().insert(Athlete(name = "Второй участник"))
            val station = diary.exerciseDao().getActiveOnce().single { it.name == "Разгибание рук на блоке" }
            val settings = SettingsStore(context)
            val queue = RollingWorkoutRepository(diary, settings)
            val (initial, updated) = coroutineScope {
                val ownerUpdates = queue.observeUpcoming(1).produceIn(this)
                val original = ownerUpdates.receive()
                assertThat(original.first().items.map { it.exercise.id }).contains(station.id)
                settings.setEquipmentUnavailable(1, station.id, true)
                val changed = ownerUpdates.receive()
                ownerUpdates.cancel()
                original to changed
            }
            assertThat(updated.flatMap { it.items }.map { it.exercise.id }).doesNotContain(station.id)
            assertThat(updated.first().items).hasSize(initial.first().items.size)
            assertThat(queue.observeUpcoming(friend).first()).isEqualTo(initial)
            diary.close()
            diary = openDiary()
            val reopenedSettings = SettingsStore(context)
            val reopenedQueue = RollingWorkoutRepository(diary, reopenedSettings)
            assertThat(reopenedQueue.observeUpcoming(1).first()).isEqualTo(updated)
            reopenedSettings.setEquipmentUnavailable(1, station.id, false)
            assertThat(reopenedQueue.observeUpcoming(1).first()).isEqualTo(initial)
        } finally {
            diary.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun starsReorderStarterCandidatesForOwnerAndExcludeAliasesButLeaveActivePlanUntouched() = runTest {
        val settings = SettingsStore(context)
        rolling = RollingWorkoutRepository(db, settings)
        val friend = db.athleteDao().insert(Athlete(name = "Друг"))
        val original = next().first().items.first().exercise
        val others = db.exerciseDao().getActiveOnce()
        val bench = others.single { it.name == "Жим штанги лёжа" }
        val dumbbell = others.single { it.name == "Жим гантелей лёжа" }
        val copy = db.exerciseDao().insert(original.copy(id = 0, name = "Жим от груди в тренажере", isCustom = true))
        coroutineScope {
            val stream = rolling.observeUpcoming(1).produceIn(this)
            val before = stream.receive()
            settings.setExerciseRating(1, bench.id, 5)
            assertThat(stream.receive().first().items.first().exercise.id).isEqualTo(bench.id)
            assertThat(next(friend).first().items.first().exercise).isEqualTo(before.first().items.first().exercise)
            stream.cancel()
        }
        settings.setExerciseRating(1, dumbbell.id, 4)
        settings.setEquipmentUnavailable(1, bench.id, true)
        assertThat(next().first().items.first().exercise).isEqualTo(dumbbell)
        settings.setExerciseRating(1, copy, 1)
        settings.setExerciseRating(1, dumbbell.id, 2)
        assertThat(next().first().items.first().exercise).isEqualTo(dumbbell)
        val active = rolling.start(listOf(1)).single()
        settings.setExerciseRating(1, dumbbell.id, 1)
        assertThat(next().first().items.first().exercise).isEqualTo(dumbbell)
        assertThat(db.workoutDao().plannedExerciseIds(active.id)).contains(dumbbell.id)
    }

    @Test fun oneStarExcludesDeliveredExerciseAndSelectsBestEligibleReplacementWithoutOldLoad() = runTest {
        val settings = SettingsStore(context)
        rolling = RollingWorkoutRepository(db, settings)
        val catalog = db.exerciseDao().getActiveOnce()
        val bench = catalog.single { it.name == "Жим штанги лёжа" }
        val dumbbell = catalog.single { it.name == "Жим гантелей лёжа" }
        deliver("20261210", listOf("a0000000-0000-4000-8000-000000000009" to "Тест"), listOf(bench.name))
        settings.setExerciseRating(1, dumbbell.id, 5)
        assertThat(next().single().items.single().exercise).isEqualTo(bench)
        settings.setExerciseRating(1, bench.id, 1)
        val item = next().single().items.single()
        assertThat(item.exercise).isEqualTo(dumbbell)
        assertThat(item.note).isEqualTo("Замена для «${bench.name}».")
        settings.setExerciseRating(1, bench.id, null)
        assertThat(next().single().items.single().exercise).isEqualTo(bench)
    }

    @Test fun racingStartsUseOneImmutableSnapshotAndQualifyingFinishAdvancesOnce() = runTest {
        val expected = next()
        val another = RollingWorkoutRepository(db)
        val starts = coroutineScope { listOf(rolling, another).map { async { it.start(listOf(1)).single() } }.awaitAll() }
        val workout = starts.first()
        assertThat(starts.last().id).isEqualTo(workout.id)
        assertThat(RollingWorkoutRepository.isQueued(workout)).isTrue()
        assertThat(db.workoutDao().plannedExerciseIds(workout.id))
            .containsExactlyElementsIn(expected.first().items.map { it.exercise.id }).inOrder()
        assertThat(workouts.getSetsForWorkoutOnce(workout.id)).isEmpty()
        record(workout)
        assertThat(next().first()).isEqualTo(expected.first())
        coroutineScope {
            listOf(async { workouts.finishWorkout(workout.id) }, async { workouts.finishWorkout(workout.id) }).awaitAll()
        }
        assertThat(another.observeUpcoming(1).first().first().title).isEqualTo(expected[1].title)
        workouts.deleteWorkout(workout.id)
        assertThat(next().first()).isEqualTo(expected.first())
    }

    @Test fun canceledEmptyMorningAndUnrelatedLookalikeSessionsLeaveFirstVisitPending() = runTest {
        val first = next().first()
        val canceled = rolling.start(listOf(1)).single()
        record(canceled)
        workouts.cancelWorkout(canceled.id)
        val empty = rolling.start(listOf(1)).single()
        workouts.finishWorkout(empty.id)
        val morning = workouts.startWorkout(kind = WorkoutKind.MORNING)
        workouts.addSet(morning, first.items.first().exercise.id, 0.0, 5)
        workouts.finishWorkout(morning)
        val repeated = workouts.repeatWorkout(empty.id).single()
        assertThat(RollingWorkoutRepository.isQueued(rolling.start(listOf(1)).single())).isFalse()
        record(repeated)
        workouts.finishWorkout(repeated.id)
        assertThat(next().first().title).isEqualTo(first.title)
    }

    @Test fun newcomersUseTheirOwnPositionAndOnlyPeopleWhoLoggedSetsAdvance() = runTest {
        val friend = db.athleteDao().insert(Athlete(name = "Тестовый участник"))
        val expected = next()
        val first = rolling.start(listOf(1)).single()
        record(first)
        workouts.finishWorkout(first.id)
        val second = rolling.start(listOf(1)).single()
        val beforeJoin = db.workoutDao().getPlanOnce(second.id)
        val group = rolling.start(listOf(1, friend))
        assertThat(group.first().id).isEqualTo(second.id)
        assertThat(group.map { it.groupSessionId }.distinct()).hasSize(1)
        assertThat(db.workoutDao().getPlanOnce(second.id)).containsExactlyElementsIn(beforeJoin).inOrder()
        assertThat(next().first().title).isEqualTo(expected[1].title)
        assertThat(next(friend).first().title).isEqualTo(expected[0].title)
        assertThat(db.workoutDao().plannedExerciseIds(group.last().id))
            .containsExactlyElementsIn(expected[0].items.map { it.exercise.id }).inOrder()
        record(group.last())
        workouts.finishGroupWorkout(second.id)
        assertThat(next().first().title).isEqualTo(expected[1].title)
        assertThat(next(friend).first().title).isEqualTo(expected[1].title)
    }

    @Test fun groupRequestPreservesUnrelatedInitiatorAndRollsBackOnConflict() = runTest {
        val friend = db.athleteDao().insert(Athlete(name = "Тестовый участник"))
        val legacy = workouts.startWorkout()
        val exerciseId = next().first().items.first().exercise.id
        workouts.planExercise(legacy, exerciseId)
        val group = rolling.start(listOf(1, friend))
        assertThat(group.none(RollingWorkoutRepository::isQueued)).isTrue()
        assertThat(db.workoutDao().plannedExerciseIds(group.last().id)).containsExactly(exerciseId)
        workouts.finishGroupWorkout(legacy)
        val morning = workouts.startWorkout(athleteId = friend, kind = WorkoutKind.MORNING)
        val result = runCatching { rolling.start(listOf(1, friend)) }
        assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(db.workoutDao().getActiveOnce(1)).isNull()
        assertThat(db.workoutDao().getActiveOnce(friend)?.id).isEqualTo(morning)
    }

    @Test fun activatingDeliveredSequenceMidWorkoutKeepsSnapshotAndStartsAtItsOwnFirstVisit() = runTest {
        val initial = next()
        val first = rolling.start(listOf(1)).single()
        record(first)
        workouts.finishWorkout(first.id)
        val current = rolling.start(listOf(1)).single()
        val currentItems = db.workoutDao().getPlanOnce(current.id)

        val fixture = examplePlan()
        val entry = fixture.getValue("templates").jsonArray.single().jsonObject
        val sessions = listOf("Посещение A", "Посещение Б").map { JsonObject(entry + ("name" to JsonPrimitive(it))) }
        val document = JsonObject(fixture + mapOf("strengthMode" to JsonPrimitive("sequence"),
            "templates" to JsonArray(sessions)))
        db.exerciseDao().insert(Exercise(name = "Жим", muscleGroup = "Грудь", equipment = "Штанга"))
        val programId = db.activityDao().insertPlan(ActivityPlan(athleteId = 1, planKey = "example-week",
            name = "Пример недели", documentJson = document.toString()))
        assertThat(next().map { it.title }).containsExactly(initial[1].title, "Посещение A", "Посещение Б").inOrder()
        assertThat(rolling.start(listOf(1)).single().id).isEqualTo(current.id)
        assertThat(db.workoutDao().getPlanOnce(current.id)).isEqualTo(currentItems)
        record(current)
        workouts.finishWorkout(current.id)
        assertThat(next().first().title).isEqualTo("Посещение A")
        val authored = rolling.start(listOf(1)).single()
        record(authored)
        workouts.finishWorkout(authored.id)
        assertThat(next().first().title).isEqualTo("Посещение Б")
        db.activityDao().deletePlan(programId, 1)
        assertThat(next()).isEmpty()
    }

    @Test fun backupRoundTripRestoresBothCompletedAndActiveVisitAndTheirPlans() = runTest {
        val first = rolling.start(listOf(1)).single()
        record(first)
        workouts.finishWorkout(first.id)
        val second = rolling.start(listOf(1)).single()
        val planned = next()
        val backup = BackupManager(context, db, SettingsStore(context))
        val file = File.createTempFile("rolling-test", ".zip", context.cacheDir)
        try {
            backup.writeArchive(file)
            workouts.deleteWorkout(second.id)
            workouts.deleteWorkout(first.id)
            backup.restoreBackup(file.inputStream().use { backup.inspectArchive(it) })
            val restored = RollingWorkoutRepository(db)
            assertThat(restored.start(listOf(1)).single()).isEqualTo(second)
            assertThat(restored.observeUpcoming(1).first()).isEqualTo(planned)
            record(second)
            workouts.finishWorkout(second.id)
            assertThat(next()).isEmpty()
        } finally {
            file.delete()
        }
    }

    private suspend fun deliver(day: String, visits: List<Pair<String, String>>, exerciseNames: List<String> = emptyList()) {
        val fixture = examplePlan()
        val template = fixture.getValue("templates").jsonArray.single().jsonObject
        val entry = template.getValue("exercises").jsonArray.single().jsonObject
        val key = "daily-queue-$day"
        val sessions = visits.mapIndexed { index, (id, title) ->
            val exercise = JsonObject(entry + ("name" to JsonPrimitive(exerciseNames.getOrElse(index) { "Жим" })))
            JsonObject(template + mapOf("name" to JsonPrimitive("$id | $title"), "exercises" to JsonArray(listOf(exercise))))
        }
        val document = JsonObject(fixture + mapOf("key" to JsonPrimitive(key), "strengthMode" to JsonPrimitive("sequence"),
            "activities" to JsonArray(emptyList()), "templates" to JsonArray(sessions)))
        db.activityDao().insertPlan(ActivityPlan(athleteId = 1, planKey = key,
            name = "Пример недели", documentJson = document.toString()))
    }

    @Test fun unavailableVisitStaysPendingWhileAnotherCanBeStartedAndCompleted() = runTest {
        val hidden = Exercise(name = "Недоступное тестовое упражнение", muscleGroup = "Грудь", equipment = "Штанга", isArchived = true)
        val hiddenId = db.exerciseDao().insert(hidden)
        db.exerciseDao().insert(Exercise(name = "Жим", muscleGroup = "Грудь", equipment = "Штанга"))
        deliver("20261210", listOf("a0000000-0000-4000-8000-000000000001" to "Первое",
            "a0000000-0000-4000-8000-000000000002" to "Второе"), exerciseNames = listOf(hidden.name, "Жим"))
        assertThat(next().map { it.title }).containsExactly("Второе", "Первое").inOrder()
        val possible = rolling.start(listOf(1)).single()
        record(possible)
        workouts.finishWorkout(possible.id)
        assertThat(next().single().items).isEmpty()
        assertThat(runCatching { rolling.start(listOf(1)) }.isFailure).isTrue()
        assertThat(db.workoutDao().getActiveOnce(1)).isNull()
        db.exerciseDao().update(hidden.copy(id = hiddenId, isArchived = false))
        assertThat(next().single().items.single().exercise.id).isEqualTo(hiddenId)
    }

    @Test fun dailyRefreshKeepsActiveSnapshotAndNeverReplaysPrescriptionsAfterCompletion() = runTest {
        val ids = (1..4).map { "a0000000-0000-4000-8000-${it.toString().padStart(12, '0')}" }
        db.exerciseDao().insert(Exercise(name = "Жим", muscleGroup = "Грудь", equipment = "Штанга"))
        val original = ids.take(3).zip(listOf("Первое", "Второе", "Третье"))
        deliver("20261210", original)
        assertThat(next().map { it.title }).containsExactly("Первое", "Второе", "Третье").inOrder()
        val canceled = rolling.start(listOf(1)).single()
        record(canceled)
        workouts.cancelWorkout(canceled.id)
        assertThat(next().map { it.title }).hasSize(3)
        val first = rolling.start(listOf(1)).single()
        record(first)
        workouts.finishWorkout(first.id)
        val second = rolling.start(listOf(1)).single()
        val secondPlan = db.workoutDao().getPlanOnce(second.id)
        val revised = listOf(ids[0] to "Первое повторно", ids[1] to "Второе обновлено", ids[3] to "Новое")
        deliver("20261211", revised)
        assertThat(next().map { it.title }).containsExactly("Второе", "Новое").inOrder()
        assertThat(rolling.start(listOf(1)).single().id).isEqualTo(second.id)
        assertThat(db.workoutDao().getPlanOnce(second.id)).isEqualTo(secondPlan)
        record(second)
        workouts.finishWorkout(second.id)
        assertThat(next().map { it.title }).containsExactly("Новое")
        val last = rolling.start(listOf(1)).single()
        record(last)
        workouts.finishWorkout(last.id)
        assertThat(next()).isEmpty()
        assertThat(runCatching { rolling.start(listOf(1)) }.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(db.workoutDao().getActiveOnce(1)).isNull()
        // Deleting a completed diary row makes exactly that still-offered prescription available again.
        workouts.deleteWorkout(first.id)
        assertThat(next().map { it.title }).containsExactly("Первое повторно")
    }
}
