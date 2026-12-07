package com.dtyan.fitdiary.ui.measure

import android.content.Context
import androidx.room.Room
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.MainDispatcherRule
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.repo.StatsRepository
import com.dtyan.fitdiary.ui.stats.WeightChartPeriod
import java.time.LocalDate
import java.time.ZoneId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Периоды и обновление календарной даты поверх реальной in-memory Room. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WeightViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var db: AppDatabase
    private lateinit var statsRepo: StatsRepository

    private val hour = 3_600_000L
    private val day = 24 * hour

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val executor = mainRule.dispatcher.asExecutor()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(executor)
            .setTransactionExecutor(executor)
            .build()
        statsRepo = StatsRepository(db.workoutDao(), db.workoutSetDao(), db.weightDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun defaultMonth_doesNotBorrowOldBaseline_andAllRecoversOlderEntries() = runTest {
        val now = System.currentTimeMillis()
        statsRepo.addWeightEntry(70.0, now = now - 100 * day) // Доступно в «Всё».
        statsRepo.addWeightEntry(80.0, now = now - 40 * day) // Не подменяет месячную базу.
        statsRepo.addWeightEntry(82.5, now = now - 1 * day) // текущий

        val vm = WeightViewModel(statsRepo, now = { now })
        backgroundScope.launch { vm.weight.collect { } }
        advanceUntilIdle()

        val weight = vm.weight.value
        assertThat(weight.current?.weightKg).isEqualTo(82.5)
        assertThat(weight.chart.period).isEqualTo(WeightChartPeriod.MONTH)
        assertThat(weight.chart.changeKg).isNull()
        assertThat(weight.chart.points.map { it.second }).containsExactly(82.5)
        vm.selectPeriod(WeightChartPeriod.ALL)
        advanceUntilIdle()
        assertThat(vm.weight.value.chart.points.map { it.second }).containsExactly(70.0, 80.0, 82.5).inOrder()
        assertThat(vm.weight.value.chart.changeKg!!).isWithin(1e-9).of(12.5)
    }

    @Test
    fun selectedPeriodRestores_andCalendarWindowMovesAfterMidnight() = runTest {
        val zone = ZoneId.of("Europe/Moscow")
        var date = LocalDate.of(2026, 12, 7)
        fun millis(day: LocalDate) = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        statsRepo.addWeightEntry(90.0, now = millis(date.minusDays(6)))
        statsRepo.addWeightEntry(85.5, now = millis(date))
        val savedState = SavedStateHandle(mapOf("weightChartPeriod" to WeightChartPeriod.WEEK.name))
        val vm = WeightViewModel(statsRepo, now = { millis(date) }, savedState = savedState, zone = zone)
        backgroundScope.launch { vm.weight.collect { } }
        advanceUntilIdle()
        assertThat(vm.weight.value.chart.period).isEqualTo(WeightChartPeriod.WEEK)
        assertThat(vm.weight.value.chart.changeKg!!).isWithin(1e-9).of(-4.5)
        date = date.plusDays(1)
        vm.refreshDay()
        advanceUntilIdle()
        assertThat(vm.weight.value.chart.endDate).isEqualTo(date)
        assertThat(vm.weight.value.chart.entries).hasSize(1)
        assertThat(vm.weight.value.chart.changeKg).isNull()
        vm.selectPeriod(WeightChartPeriod.YEAR)
        assertThat(savedState.get<String>("weightChartPeriod")).isEqualTo("YEAR")
    }

    @Test
    fun emptyWindowKeepsLatestMeasurementWithItsRealDate() = runTest {
        val now = System.currentTimeMillis()
        statsRepo.addWeightEntry(90.0, now = now - 35 * day)

        val vm = WeightViewModel(statsRepo, now = { now })
        backgroundScope.launch { vm.weight.collect { } }
        advanceUntilIdle()

        val weight = vm.weight.value
        assertThat(weight.current?.weightKg).isEqualTo(90.0)
        assertThat(weight.current?.timestamp).isEqualTo(now - 35 * day)
        assertThat(weight.chart.entries).isEmpty()
        assertThat(weight.chart.changeKg).isNull()
    }

    @Test
    fun addWeight_recordsSingleEntryAtClickTime() = runTest {
        val vm = WeightViewModel(statsRepo, now = { 5_000L })
        vm.addWeight(77.7)
        advanceUntilIdle()

        val saved = statsRepo.getWeightHistoryOnce(1L).single()
        assertThat(saved.weightKg).isEqualTo(77.7)
        assertThat(saved.timestamp).isEqualTo(5_000L)
    }
}
