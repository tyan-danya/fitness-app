package com.dtyan.fitdiary.ui.stats

import com.dtyan.fitdiary.data.db.WeightEntry
import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test

class WeightChartModelTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun entry(date: String, value: Double, hour: Int = 8) = WeightEntry(
        timestamp = LocalDate.parse(date).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), weightKg = value,
    )
    private fun chart(entries: List<WeightEntry>, today: String, period: WeightChartPeriod = WeightChartPeriod.MONTH) =
        buildWeightChart(entries, period, LocalDate.parse(today), zone)

    @Test fun monthUsesCalendarAcrossLeapDayAndDst_withInclusiveBoundary() {
        val data = chart(listOf(entry("2024-02-28", 90.0), entry("2024-02-29", 89.0), entry("2024-03-31", 88.0)), "2024-03-31")
        assertThat(data.startDate).isEqualTo(LocalDate.of(2024, 2, 29))
        assertThat(data.entries.map { it.weightKg }).containsExactly(89.0, 88.0).inOrder()
        assertThat(data.timeRange.last + 1).isEqualTo(LocalDate.of(2024, 4, 1).atStartOfDay(zone).toInstant().toEpochMilli())
        assertThat(chart(emptyList(), "2026-03-31").startDate).isEqualTo(LocalDate.of(2026, 2, 28))
    }

    @Test fun allIncludesOldHistory_butNoFutureOrInvalidData() {
        val data = chart(listOf(entry("2022-01-01", 91.0), entry("2026-12-07", 85.0), entry("2026-12-08", 80.0),
            entry("2026-12-01", Double.NaN), entry("2026-12-02", 0.0)), "2026-12-07", WeightChartPeriod.ALL)
        assertThat(data.startDate).isEqualTo(LocalDate.of(2022, 1, 1))
        assertThat(data.entries).hasSize(2)
        assertThat(data.changeKg).isEqualTo(-6.0)
        assertThat(data.trendKgPerWeek).isNull() // Two sparse points do not establish a trend.
    }

    @Test fun dailyAveragesKeepRawRecords_andTrendDoesNotOverweightRepeatedWeighIns() {
        val entries = listOf(entry("2026-12-01", 80.0), entry("2026-12-01", 82.0, 20),
            entry("2026-12-08", 80.0), entry("2026-12-15", 79.0))
        val data = chart(entries.reversed(), "2026-12-15")
        assertThat(data.entries).hasSize(4)
        assertThat(data.days.map { it.averageKg }).containsExactly(81.0, 80.0, 79.0).inOrder()
        assertThat(data.changeKg).isEqualTo(-2.0)
        assertThat(data.trendKgPerWeek!!).isWithin(1e-9).of(-1.0)
        assertThat(data.days.first().date).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(data.days.last().date).isEqualTo(LocalDate.of(2026, 12, 15))
    }

    @Test fun emptySingleAndTooShortHistoryDoNotInventChangeOrTrend() {
        val empty = chart(emptyList(), "2026-12-07", WeightChartPeriod.ALL)
        assertThat(empty.timeRange.isEmpty()).isFalse()
        assertThat(empty.changeKg).isNull()
        val single = chart(listOf(entry("2026-12-07", 80.0), entry("2026-12-07", 82.0, 20)), "2026-12-07")
        assertThat(single.points).hasSize(1)
        assertThat(single.changeKg).isNull()
        assertThat(single.trendKgPerWeek).isNull()
        val short = chart(listOf(entry("2026-12-05", 81.0), entry("2026-12-06", 80.0), entry("2026-12-07", 79.0)), "2026-12-07")
        assertThat(short.trendKgPerWeek).isNull()
    }
}
