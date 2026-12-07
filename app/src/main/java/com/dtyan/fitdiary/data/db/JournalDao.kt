package com.dtyan.fitdiary.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.domain.WorkoutKind
import kotlinx.coroutines.flow.Flow

data class JournalWorkout(
    val id: Long, val startedAt: Long, val endedAt: Long, val kind: WorkoutKind,
    val setCount: Int, val walkingKm: Double?, val walkingSteps: Long?, val walkingSeconds: Long?,
)

data class JournalActivity(@Embedded val entry: ActivityEntry, val name: String, val kind: ActivityKind)

/** The visible week/month only. Explicit owner parameters keep cached calendars independent. */
@Dao
interface JournalDao {
    @Query("""SELECT w.id, w.startedAt, w.endedAt, w.kind,
        (SELECT COUNT(*) FROM workout_sets s WHERE s.workoutId = w.id) AS setCount,
        SUM(a.distanceKm) AS walkingKm, SUM(a.steps) AS walkingSteps, SUM(a.durationSeconds) AS walkingSeconds
        FROM workouts w LEFT JOIN activity_entries a ON a.workoutId = w.id AND a.athleteId = w.athleteId
        AND a.activityId IN (SELECT id FROM activity_definitions WHERE athleteId = :owner AND kind = 'WALK')
        WHERE w.athleteId = :owner AND w.endedAt IS NOT NULL AND w.startedAt >= :start AND w.startedAt < :end
        GROUP BY w.id""")
    fun workouts(owner: Long, start: Long, end: Long): Flow<List<JournalWorkout>>

    @Query("""SELECT a.*, d.name, d.kind FROM activity_entries a JOIN activity_definitions d
        ON d.id = a.activityId AND d.athleteId = a.athleteId
        WHERE a.athleteId = :owner AND a.workoutId IS NULL AND a.epochDay BETWEEN :first AND :last""")
    fun activities(owner: Long, first: Long, last: Long): Flow<List<JournalActivity>>

    @Query("SELECT * FROM meals WHERE athleteId = :owner AND epochDay BETWEEN :first AND :last")
    fun meals(owner: Long, first: Long, last: Long): Flow<List<Meal>>

    @Query("SELECT * FROM weight_entries WHERE athleteId = :owner AND timestamp >= :start AND timestamp < :end")
    fun weights(owner: Long, start: Long, end: Long): Flow<List<WeightEntry>>

    @Query("SELECT * FROM body_measurements WHERE athleteId = :owner AND epochDay BETWEEN :first AND :last")
    fun measurements(owner: Long, first: Long, last: Long): Flow<List<BodyMeasurement>>
}
