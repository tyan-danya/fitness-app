package com.dtyan.fitdiary.ui.nutrition

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.domain.MacroTotals
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.theme.fitAccents
import java.time.LocalDate
import kotlin.math.roundToInt

internal data class NutritionStats(
    val loggedDays: Int,
    val completeDays: Int,
    val pending: Int,
    val total: MacroTotals?,
    val dailyAverage: MacroTotals?,
)

/** Missing days and days with pending meals must not depress the daily average. */
internal fun nutritionStats(meals: List<Meal>, endDay: Long, days: Int): NutritionStats {
    val range = endDay - days + 1..endDay
    val inRange = meals.filter { it.epochDay in range }
    val pending = inRange.filter { it.needsEstimate }
    val pendingDays = pending.mapTo(mutableSetOf()) { it.epochDay }
    val loggedDays = inRange.distinctBy { it.epochDay }.size
    val completeDays = loggedDays - pendingDays.size
    fun values(entries: List<Meal>, divisor: Int = 1) = if (entries.isEmpty()) null else MacroTotals(
        calories = (entries.sumOf { it.calories.toDouble() } / divisor).roundToInt(),
        proteinG = entries.sumOf { it.proteinG } / divisor,
        fatG = entries.sumOf { it.fatG } / divisor,
        carbsG = entries.sumOf { it.carbsG } / divisor,
    )
    return NutritionStats(
        loggedDays, completeDays, pending.size,
        total = values(inRange.filterNot { it.needsEstimate }),
        dailyAverage = values(inRange.filterNot { it.epochDay in pendingDays }, completeDays),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NutritionStatsDialog(end: LocalDate, meals: List<Meal>?, onDismiss: () -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    val stats = remember(end, meals, days) { meals?.let { nutritionStats(it, end.toEpochDay(), days) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Статистика питания") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(7, 30).forEachIndexed { index, period ->
                        SegmentedButton(
                            selected = days == period,
                            onClick = { days = period },
                            shape = SegmentedButtonDefaults.itemShape(index, 2),
                            label = { Text("$period дней") },
                            icon = {},
                        )
                    }
                }
                Text("${Format.dateShort(end.minusDays(days - 1L))} — ${Format.dateFull(end)}",
                    style = MaterialTheme.typography.titleSmall)
                when {
                    stats == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    stats.loggedDays == 0 -> Text("За этот период нет записей.")
                    else -> {
                        Text("Дней с записями ${stats.loggedDays} из $days")
                        if (stats.pending > 0) Text("Без расчёта ${stats.pending} " +
                            Format.plural(stats.pending, "запись", "записи", "записей") + ". В сумму входят только рассчитанные записи.")
                        stats.total?.let { totals ->
                            HorizontalDivider()
                            NutritionValues("Всего за период", totals)
                            HorizontalDivider()
                            if (stats.dailyAverage == null) {
                                Text("Среднее появится, когда хотя бы за один день будут рассчитаны все записи.")
                            } else {
                                NutritionValues("В среднем за день", stats.dailyAverage)
                                Text("Для среднего взяты только дни с полностью рассчитанными записями (${stats.completeDays}).",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun NutritionValues(title: String, totals: MacroTotals) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text("${Format.kcal(totals.calories)} ккал", color = fitAccents.nutrition, style = MaterialTheme.typography.titleLarge)
        Text("Б ${Format.weight(totals.proteinG)} г  ·  Ж ${Format.weight(totals.fatG)} г  ·  У ${Format.weight(totals.carbsG)} г")
    }
}
