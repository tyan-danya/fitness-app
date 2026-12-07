package com.dtyan.fitdiary.ui.stats

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.MainDispatcherRule
import com.dtyan.fitdiary.data.db.*
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.domain.ActivityMetric
import com.dtyan.fitdiary.domain.MeasurementType
import com.dtyan.fitdiary.domain.WorkoutKind
import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JournalDayTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun combinesOnlyThisAthleteAndDayAndCountsTreadmillOnce() = runTest {
        val day = LocalDate.of(2026, 12, 7)
        val zone = ZoneId.of("Asia/Tokyo")
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val epoch = day.toEpochDay()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = main.dispatcher.asExecutor()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries()
            .setQueryExecutor(executor).setTransactionExecutor(executor).build()
        try {
            val owner = db.athleteDao().insert(Athlete(name = "Я"))
            val other = db.athleteDao().insert(Athlete(name = "Друг"))
            val morning = db.workoutDao().insert(Workout(startedAt = start, endedAt = start + 3_600_000,
                athleteId = owner, kind = WorkoutKind.MORNING))
            db.workoutDao().insert(Workout(startedAt = start + 50, athleteId = owner))
            db.workoutDao().insert(Workout(startedAt = start, endedAt = end, athleteId = other))
            val def = ActivityDefinition(athleteId = owner, key = "walking", name = "Дорожка",
                kind = ActivityKind.WALK, goalMetric = ActivityMetric.STEPS, goalsJson = "[]")
            val treadmill = db.activityDao().insertDefinition(def)
            val chinUps = db.activityDao().insertDefinition(def.copy(key = "pullups", name = "Турник",
                kind = ActivityKind.REPS, goalMetric = ActivityMetric.REPS, isArchived = true))
            val walking = ActivityEntry(athleteId = owner, activityId = treadmill, epochDay = epoch,
                timestamp = start + 100, steps = 4000, distanceKm = 3.5, durationSeconds = 2400,
                clientToken = "linked", workoutId = morning)
            db.activityDao().insertEntry(walking)
            db.activityDao().insertEntry(walking.copy(clientToken = "standalone", workoutId = null, steps = 200))
            db.activityDao().insertEntry(ActivityEntry(athleteId = owner, activityId = chinUps, epochDay = epoch,
                timestamp = start + 200, reps = 2, clientToken = "home"))
            val meal = Meal(epochDay = epoch, timestamp = start + 500, name = "Омлет",
                calories = 0, proteinG = 0.0, fatG = 0.0, carbsG = 0.0, needsEstimate = true, athleteId = owner)
            val mealId = db.mealDao().insert(meal)
            db.mealDao().insert(meal.copy(athleteId = other))
            db.mealDao().insert(meal.copy(epochDay = epoch - 1))
            val weight = WeightEntry(timestamp = end - 1, weightKg = 89.6, athleteId = owner)
            db.weightDao().insert(weight)
            db.weightDao().insert(weight.copy(timestamp = end))
            db.weightDao().insert(weight.copy(athleteId = other))
            db.measurementDao().insertAll(listOf(BodyMeasurement(epochDay = epoch, timestamp = start + 400,
                type = MeasurementType.WAIST, valueCm = 99.0, athleteId = owner)))
            val dao = db.journalDao()
            val rows = journalItems(dao.workouts(owner, start, end).first(), dao.activities(owner, epoch, epoch).first(),
                dao.meals(owner, epoch, epoch).first(), dao.weights(owner, start, end).first(),
                dao.measurements(owner, epoch, epoch).first(), zone).getValue(day)
            assertThat(rows).hasSize(6)
            assertThat(rows.map { it.timestamp }).isEqualTo(rows.map { it.timestamp }.sortedDescending())
            val gym = rows.filter { it.category == JournalCategory.GYM }
            assertThat(gym).hasSize(2)
            assertThat(gym.single { it.link == JournalLink.WORKOUT }.detail).contains("4000 шагов")
            assertThat(gym.single { it.link == JournalLink.ACTIVITY }.detail).contains("200 шагов")
            assertThat(rows.single { it.category == JournalCategory.HOME }.detail).contains("2")
            assertThat(rows.single { it.category == JournalCategory.FOOD }.id).isEqualTo(mealId)
            assertThat(rows.single { it.category == JournalCategory.FOOD }.detail).doesNotContain("ккал")
            assertThat(rows.filter { it.category == JournalCategory.BODY }.map { it.detail }).containsExactly("89,6 кг", "99 см")
        } finally { db.close() }
    }
}
