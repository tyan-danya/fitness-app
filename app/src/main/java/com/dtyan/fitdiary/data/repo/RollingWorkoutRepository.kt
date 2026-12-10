package com.dtyan.fitdiary.data.repo

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.Workout
import com.dtyan.fitdiary.data.db.WorkoutExercise
import com.dtyan.fitdiary.domain.RollingExercise
import com.dtyan.fitdiary.domain.RollingStrengthPlan
import com.dtyan.fitdiary.domain.RollingVisit
import com.dtyan.fitdiary.domain.WorkoutKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import java.util.UUID

/** A queue entry is a real workout with an independently editable plan and an athlete owner. */
class RollingWorkoutRepository(
    private val database: AppDatabase,
    private val settings: SettingsStore? = null,
) {
    private val workouts = database.workoutDao()
    private val exercises = database.exerciseDao()

    fun observeUpcoming(athleteId: Long): Flow<List<RollingVisit>> {
        val changes = database.invalidationTrackerFlow(
            "workouts", "workout_sets", "workout_exercises", "exercises",
            "favorite_exercises", "disliked_exercises", "activity_plans",
        )
        val exclusions = settings?.observeUnavailableEquipmentExercises(athleteId) ?: flowOf(emptySet())
        return combine(changes, exclusions) { _, unavailable ->
            database.withTransaction {
                val catalog = exercises.getAllOnce()
                val queue = queueFor(athleteId, catalog, unavailable)
                val active = workouts.getActiveOnce(athleteId)
                val origin = active?.let(::originOf)
                if (active == null || origin == null) {
                    return@withTransaction List(3) { queue.visit(queue.nextIndex + it) }
                }
                val exerciseById = catalog.associateBy { it.id }
                val currentItems = workouts.getPlanOnce(active.id).filter { it.skippedAt == null }.map { item ->
                    RollingExercise(exerciseById.getValue(item.exerciseId), item.targetSets, item.targetReps, item.note)
                }
                // Installing a new program during a workout leaves that workout's snapshot intact.
                val nextIndex = if (origin.source == queue.source) origin.index + 1 else queue.nextIndex
                listOf(RollingVisit(origin.title, currentItems), queue.visit(nextIndex), queue.visit(nextIndex + 1))
            }
        }.distinctUntilChanged()
    }

    /** A retry returns the existing sessions. Reading the queue and copying the plan are one transaction. */
    suspend fun start(athleteIds: List<Long>, now: Long = System.currentTimeMillis()): List<Workout> {
        val ids = athleteIds.distinct()
        require(ids.isNotEmpty() && ids.all { it > 0 }) { "Выберите участников" }
        return database.withTransaction {
            val active = ids.associateWith { workouts.getActiveOnce(it) }
            val legacySession = active[ids.first()]?.let { !isQueued(it) } == true
            val sessions = workouts.startGroup(ids, now, UUID.randomUUID().toString(), copyInitiatorPlan = legacySession)
            if (legacySession) return@withTransaction sessions
            val catalog = exercises.getAllOnce()
            sessions.map { workout ->
                if (active[workout.athleteId] != null || workout.endedAt != null) return@map workout
                val excluded = settings?.unavailableEquipmentExercises(workout.athleteId).orEmpty()
                val queue = queueFor(workout.athleteId, catalog, excluded)
                val visit = queue.visit(queue.nextIndex)
                require(visit.items.isNotEmpty()) {
                    "Нет доступных упражнений для этого занятия. Проверьте каталог и отметки упражнений."
                }
                val marked = workout.copy(note = Origin(queue.source, queue.nextIndex, visit.title).encode())
                workouts.update(marked)
                visit.items.forEachIndexed { index, item ->
                    workouts.insertPlan(WorkoutExercise(workout.id, item.exercise.id, index + 1,
                        item.targetSets, item.targetReps, item.note))
                }
                marked
            }
        }
    }

    private suspend fun queueFor(athleteId: Long, catalog: List<Exercise>, unavailable: Set<Long>): Queue {
        val delivered = DeliveredStrengthQueue.from(database.activityDao().getPlans(athleteId))
        val source = delivered?.let { "plan/${it.key}" } ?: "default"
        val last = workouts.lastCompletedQueueVisit(athleteId, "${PREFIX}${source}/${INDEX_GLOB}\n*")
        val nextIndex = last?.let(Origin::decode)?.index?.plus(1) ?: 0
        val favorites = exercises.getFavoriteIds(athleteId).toSet()
        val excluded = exercises.getDislikedIds(athleteId).toSet() + unavailable
        val used = database.workoutSetDao().usedExerciseIds(athleteId)
        return Queue(source, nextIndex) { index ->
            delivered?.visit(index, catalog, favorites, excluded, used)
                ?: RollingStrengthPlan.visit(index, catalog, favorites, excluded, used)
        }
    }

    private data class Queue(val source: String, val nextIndex: Int, val visit: (Int) -> RollingVisit)

    /**
     * Portable v11 has a workout-level note, unused by the editor. Attach provenance only to sessions
     * created here. A repeated/template/legacy session has its own note, even with identical exercises.
     * Fixed-width digits allow an exact SQLite GLOB match without interpreting arbitrary diary notes.
     */
    private data class Origin(val source: String, val index: Int, val title: String) {
        fun encode() = "${PREFIX}${source}/${index.toString().padStart(9, '0')}\n${title}"

        companion object {
            fun decode(note: String): Origin? {
                val match = ORIGIN_PATTERN.matchEntire(note) ?: return null
                return Origin(match.groupValues[1], match.groupValues[2].toInt(), match.groupValues[3])
            }
        }
    }

    companion object {
        private const val PREFIX = "fitdiary:strength-queue/v1/"
        private val INDEX_GLOB = "[0-9]".repeat(9)
        private val ORIGIN_PATTERN = Regex(
            "${PREFIX}(default|plan/[a-z0-9][a-z0-9_-]{0,79})/([0-9]{9})\n(.+)", RegexOption.DOT_MATCHES_ALL,
        )
        private fun originOf(workout: Workout): Origin? =
            if (workout.kind == WorkoutKind.STRENGTH) workout.note?.let(Origin::decode) else null

        fun isQueued(workout: Workout): Boolean = originOf(workout) != null
    }
}
