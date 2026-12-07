package com.dtyan.fitdiary.ui.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.ui.common.Format
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal fun weightChartDateRange(first: LocalDate, last: LocalDate): String {
    val format = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    return if (first == last) first.format(format) else "${first.format(format)} — ${last.format(format)}"
}

private fun signedWeight(value: Double): String = when {
    abs(value) < 0.05 -> "0"
    value < 0 -> "−${Format.weight(abs(value))}"
    else -> "+${Format.weight(value)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeightChartContent(data: WeightChartData, color: Color, onPeriod: (WeightChartPeriod) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WeightChartPeriod.entries.forEach { period ->
                FilterChip(
                    selected = data.period == period,
                    onClick = { onPeriod(period) },
                    label = { Text(period.label) },
                    modifier = Modifier.testTag("weight-period-${period.name}"),
                )
            }
        }
        Text(weightChartDateRange(data.startDate, data.endDate), style = MaterialTheme.typography.labelMedium)
        if (data.days.isEmpty()) {
            Text("За этот период взвешиваний нет", style = MaterialTheme.typography.bodyMedium)
            Text("Выберите другой период или запишите вес.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("Вес, кг", style = MaterialTheme.typography.labelMedium)
            LineChart(
                points = data.points,
                color = color,
                modifier = Modifier.fillMaxWidth().height(210.dp).testTag("weight-chart"),
                minSpan = 2.0,
                valueFormatter = Format::weight,
                timeRange = data.timeRange,
                detailPoints = data.entries.map { it.timestamp to it.weightKg },
            )
            data.changeKg?.let { change ->
                Text("Изменение: ${signedWeight(change)} кг", style = MaterialTheme.typography.titleSmall)
                Text("Между ${weightChartDateRange(data.days.first().date, data.days.last().date)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (data.days.size == 1) {
                Text("Пока один день измерений — динамика появится после следующего взвешивания.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            data.trendKgPerWeek?.let { trend ->
                Text("Тренд: ≈${signedWeight(trend)} кг/нед", style = MaterialTheme.typography.titleSmall)
                Text("По дням с записями, без прогноза.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("На графике — среднее за день. Нажмите, чтобы увидеть все взвешивания.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
