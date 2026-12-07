package com.dtyan.fitdiary.ui.stats

import com.dtyan.fitdiary.data.db.WeightEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class WeightChartPeriod(val label: String) {
    WEEK("7 дней"), MONTH("Месяц"), QUARTER("3 месяца"), YEAR("Год"), ALL("Всё"),
}

data class WeightDay(val date: LocalDate, val averageKg: Double)

data class WeightChartData(
    val period: WeightChartPeriod,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val timeRange: LongRange,
    val entries: List<WeightEntry>,
    val days: List<WeightDay>,
    val points: List<Pair<Long, Double>>,
    val changeKg: Double?,
    val trendKgPerWeek: Double?,
)

/** Calendar dates, not fixed millisecond windows: February and DST keep their real length. */
fun buildWeightChart(
    entries: List<WeightEntry>,
    period: WeightChartPeriod,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): WeightChartData {
    fun date(entry: WeightEntry) = Instant.ofEpochMilli(entry.timestamp).atZone(zone).toLocalDate()
    val valid = entries.filter { it.weightKg.isFinite() && it.weightKg > 0 && date(it) <= today }
        .sortedWith(compareBy<WeightEntry> { it.timestamp }.thenBy { it.id })
    val start = when (period) {
        WeightChartPeriod.WEEK -> today.minusDays(6)
        WeightChartPeriod.MONTH -> today.minusMonths(1)
        WeightChartPeriod.QUARTER -> today.minusMonths(3)
        WeightChartPeriod.YEAR -> today.minusYears(1)
        WeightChartPeriod.ALL -> valid.firstOrNull()?.let(::date) ?: today
    }
    val selected = valid.filter { date(it) >= start }
    val days = selected.groupBy(::date).map { (day, measurements) ->
        WeightDay(day, measurements.map { it.weightKg }.average())
    }
    // Every day has equal weight, even when somebody weighs themselves several times that day.
    val trend = if (days.size >= 3 && days.last().date.toEpochDay() - days.first().date.toEpochDay() >= 7) {
        val firstDay = days.first().date.toEpochDay()
        val xs = days.map { (it.date.toEpochDay() - firstDay).toDouble() }
        val meanX = xs.average()
        val meanY = days.map { it.averageKg }.average()
        val numerator = days.indices.sumOf { (xs[it] - meanX) * (days[it].averageKg - meanY) }
        val denominator = xs.sumOf { (it - meanX) * (it - meanX) }
        numerator / denominator * 7
    } else null
    return WeightChartData(
        period = period,
        startDate = start,
        endDate = today,
        timeRange = start.atStartOfDay(zone).toInstant().toEpochMilli()..
            (today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1),
        entries = selected,
        days = days,
        points = days.map { it.date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli() to it.averageKg },
        changeKg = if (days.size >= 2) days.last().averageKg - days.first().averageKg else null,
        trendKgPerWeek = trend,
    )
}
