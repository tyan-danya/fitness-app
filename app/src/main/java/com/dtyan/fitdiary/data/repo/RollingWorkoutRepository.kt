package com.dtyan.fitdiary.data.repo

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.Workout
import com.dtyan.fitdiary.data.db.WorkoutExercise
import com.dtyan.fitdiary.domain.ExercisePreferences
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
        val stars = settings?.observeExerciseRatings(athleteId) ?: flowOf(emptyMap())
        return combine(changes, exclusions, stars) { _, unavailable, ratings ->
            database.withTransaction {
                val catalog = exercises.getAllOnce()
                val active = workouts.getActiveOnce(athleteId)
                val origin = active?.let(::originOf)
                val pending = pendingVisits(athleteId, catalog, unavailable, ratings, origin).map { it.visit }
                if (active == null || origin == null) {
                    return@withTransaction pending
                }
                val exerciseById = catalog.associateBy { it.id }
                val currentItems = workouts.getPlanOnce(active.id).filter { it.skippedAt == null }.map { item ->
                    RollingExercise(exerciseById.getValue(item.exerciseId), item.targetSets, item.targetReps, item.note)
                }
                // Installing a new program during a workout leaves that workout's snapshot intact.
                listOf(RollingVisit(origin.title, currentItems)) + pending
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
                val ratings = settings?.exerciseRatings(workout.athleteId).orEmpty()
                val entry = pendingVisits(workout.athleteId, catalog, excluded, ratings).firstOrNull()
                val participant = if (ids.size > 1) database.athleteDao().getById(workout.athleteId)?.name else null
                val prefix = participant?.let { "Участник «$it»: " }.orEmpty()
                requireNotNull(entry) { "${prefix}Все занятия плана завершены. Ожидаем следующие назначения." }
                val visit = entry.visit
                require(visit.items.isNotEmpty()) {
                    "${prefix}Нет доступных упражнений для этого занятия. Проверьте каталог и отметки упражнений."
                }
                val marked = workout.copy(note = entry.origin.encode())
                workouts.update(marked)
                visit.items.forEachIndexed { index, item ->
                    workouts.insertPlan(WorkoutExercise(workout.id, item.exercise.id, index + 1,
                        item.targetSets, item.targetReps, item.note))
                }
                marked
            }
        }
    }

    private suspend fun pendingVisits(
        athleteId: Long, catalog: List<Exercise>, unavailable: Set<Long>,
        ratings: Map<Long, Int>, ongoing: Origin? = null,
    ): List<PendingVisit> {
        val delivered = DeliveredStrengthQueue.from(database.activityDao().getPlans(athleteId))
        val favorites = ExercisePreferences.effectiveFavorites(exercises.getFavoriteIds(athleteId).toSet(), ratings)
        val excluded = ExercisePreferences.effectiveDislikes(exercises.getDislikedIds(athleteId).toSet(), ratings) + unavailable
        val used = database.workoutSetDao().usedExerciseIds(athleteId)
        // The daily package key changes on refresh. An individual prescription keeps its UUID.
        val daily = delivered?.isDaily == true
        val source = if (daily) "daily/*" else delivered?.let { "plan/${it.key}" } ?: "default"
        val completed = workouts.completedQueueVisits(athleteId, "${PREFIX}${source}/${INDEX_GLOB}\n*")
            .mapNotNull(Origin::decode)
        val taken = if (ongoing == null) completed else completed + ongoing
        val entries = if (delivered != null && daily) {
            val keys = taken.mapNotNullTo(mutableSetOf()) { it.dailyKey }
            delivered.pendingVisits(catalog, favorites, excluded, used, keys, ratings).map { (id, visit) ->
                PendingVisit(Origin("daily/$id", 0, visit.title), visit)
            }
        } else {
            val filled = taken.filter { it.source == source }.mapTo(mutableSetOf()) { it.index }
            (0 until (delivered?.size ?: RollingStrengthPlan.size)).filterNot { it in filled }.mapNotNull { index ->
                val visit = if (delivered != null) delivered.visit(index, catalog, favorites, excluded, used, ratings)
                    else RollingStrengthPlan.visit(index, catalog, favorites, excluded, used, ratings) ?: return@mapNotNull null
                PendingVisit(Origin(source, index, visit.title), visit)
            }
        }
        return entries.sortedBy { it.visit.items.isEmpty() }.take(3)
    }

    private data class PendingVisit(val origin: Origin, val visit: RollingVisit)

    /**
     * Portable v11 has a workout-level note, unused by the editor. Attach provenance only to sessions
     * created here. A repeated/template/legacy session has its own note, even with identical exercises.
     * Fixed-width digits allow an exact SQLite GLOB match without interpreting arbitrary diary notes.
     */
    private data class Origin(val source: String, val index: Int, val title: String) {
        val dailyKey get() = source.takeIf { it.startsWith("daily/") }?.substringAfter('/')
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
            "${PREFIX}(default|plan/[a-z0-9][a-z0-9_-]{0,79}|daily/[a-f0-9-]{36})/([0-9]{9})\n(.+)",
            RegexOption.DOT_MATCHES_ALL,
        )
        private fun originOf(workout: Workout): Origin? =
            if (workout.kind == WorkoutKind.STRENGTH) workout.note?.let(Origin::decode) else null

        fun isQueued(workout: Workout): Boolean = originOf(workout) != null
    }
}
