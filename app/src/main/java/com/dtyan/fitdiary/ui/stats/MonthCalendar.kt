package com.dtyan.fitdiary.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.ui.common.pressScale
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.theme.fitAccents
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RU = Locale("ru")
private val MONTH_TITLE: DateTimeFormatter = DateTimeFormatter.ofPattern("LLLL yyyy", RU)
private val WEEKDAYS = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

@Composable
fun MonthCalendar(
    month: YearMonth,
    workoutDays: Set<LocalDate>,
    mealDays: Set<LocalDate>,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onDayClick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    homeDays: Set<LocalDate> = emptySet(),
    bodyDays: Set<LocalDate> = emptySet(),
    selectedDate: LocalDate? = null,
    weekOf: LocalDate? = null,
    onToggleExpanded: (() -> Unit)? = null,
    latestSelectable: LocalDate? = null,
) {
    val today = LocalDate.now()
    val weekStart = weekOf?.minusDays((weekOf.dayOfWeek.value - 1).toLong())
    val nextAllowed = latestSelectable == null ||
        if (weekStart != null) weekStart.plusWeeks(1) <= latestSelectable else month < YearMonth.from(latestSelectable)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CalendarArrow(
                onClick = onPreviousMonth,
                icon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, if (weekOf == null) "Предыдущий месяц" else "Предыдущая неделя") },
            )
            val title = month.format(MONTH_TITLE).replaceFirstChar { it.titlecase(RU) }
            if (onToggleExpanded != null) {
                TextButton(onClick = onToggleExpanded, modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Icon(if (weekOf == null) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        if (weekOf == null) "Показать неделю" else "Показать месяц")
                }
            } else Text(title, style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            CalendarArrow(
                onClick = onNextMonth,
                enabled = nextAllowed,
                icon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, if (weekOf == null) "Следующий месяц" else "Следующая неделя") },
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            WEEKDAYS.forEach { day ->
                Text(
                    text = day,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        val firstDay = month.atDay(1)
        // Смещение первого дня в сетке Пн..Вс (ISO: понедельник = 1)
        val offset = firstDay.dayOfWeek.value - 1
        val totalCells = offset + month.lengthOfMonth()
        val weeks = if (weekStart != null) 1 else (totalCells + 6) / 7

        repeat(weeks) { week ->
            Row(modifier = Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val dayOfMonth = week * 7 + column - offset + 1
                    if (weekStart != null || dayOfMonth in 1..month.lengthOfMonth()) {
                        val date = weekStart?.plusDays(column.toLong()) ?: month.atDay(dayOfMonth)
                        DayCell(
                            date = date,
                            isToday = date == today,
                            hasWorkout = date in workoutDays,
                            hasMeals = date in mealDays,
                            hasHome = date in homeDays,
                            hasBody = date in bodyDays,
                            isSelected = date == selectedDate,
                            selectable = selectedDate != null && (latestSelectable == null || date <= latestSelectable),
                            onClick = { onDayClick(date) },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Box(modifier = Modifier.weight(1f).height(48.dp))
                    }
                }
            }
        }
    }
}

/** Круглая тональная стрелка навигации по месяцам. */
@Composable
private fun CalendarArrow(
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        content = icon,
    )
}

@Composable
private fun DayCell(
    date: LocalDate,
    isToday: Boolean,
    hasWorkout: Boolean,
    hasMeals: Boolean,
    hasHome: Boolean,
    hasBody: Boolean,
    isSelected: Boolean,
    selectable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = fitAccents
    val hasData = hasWorkout || hasMeals || hasHome || hasBody
    val clickable = selectable || hasData
    val summary = listOfNotNull("зал".takeIf { hasWorkout }, "дома".takeIf { hasHome },
        "еда".takeIf { hasMeals }, "тело".takeIf { hasBody }).joinToString(", ")
    val isWeekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
    Box(
        modifier = modifier.height(48.dp).padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .size(42.dp)
                .then(if (clickable) Modifier.pressScale(0.9f) else Modifier)
                .clip(CircleShape)
                // День с тренировкой — залитый круг фирменного зелёного контейнера
                .then(when {
                    isSelected -> Modifier.background(MaterialTheme.colorScheme.primary)
                    hasWorkout -> Modifier.background(accents.workoutContainer)
                    else -> Modifier
                })
                // Сегодняшний день — рамка акцентом раздела «Статистика»
                .then(if (isToday && !isSelected) Modifier.border(2.dp, accents.stats, CircleShape) else Modifier)
                .semantics {
                    contentDescription = listOf(Format.dateFull(date), summary).filter(String::isNotBlank).joinToString(", ")
                    selected = isSelected
                }
                .then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier),
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    isSelected -> MaterialTheme.colorScheme.onPrimary
                    hasWorkout -> accents.onWorkoutContainer
                    isToday -> accents.stats
                    isWeekend -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            // Слот под маркеры всегда занят — числа всех ячеек на одной высоте
            Row(
                modifier = Modifier.height(5.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val selectedDot = MaterialTheme.colorScheme.onPrimary
                if (hasWorkout) Dot(if (isSelected) selectedDot else accents.workout)
                if (hasHome) Dot(if (isSelected) selectedDot else accents.stats)
                if (hasMeals) Dot(if (isSelected) selectedDot else accents.nutrition)
                if (hasBody) Dot(if (isSelected) selectedDot else accents.measure)
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(
        modifier = Modifier
            .size(5.dp)
            .clip(CircleShape)
            .background(color),
    )
}
