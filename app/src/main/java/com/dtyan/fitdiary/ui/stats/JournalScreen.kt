package com.dtyan.fitdiary.ui.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.db.*
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.domain.title
import com.dtyan.fitdiary.ui.activity.activityNumber
import com.dtyan.fitdiary.ui.activity.entryDescription
import com.dtyan.fitdiary.ui.common.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

internal enum class JournalCategory(val label: String) { GYM("Зал"), HOME("Дома"), FOOD("Еда"), BODY("Тело") }
internal enum class JournalLink { WORKOUT, ACTIVITY, MEAL, BODY }
internal data class JournalItem(
    val id: Long, val date: LocalDate, val timestamp: Long, val category: JournalCategory,
    val title: String, val detail: String, val link: JournalLink,
)

internal fun journalItems(
    workouts: List<JournalWorkout>, activities: List<JournalActivity>, meals: List<Meal>,
    weights: List<WeightEntry>, measures: List<BodyMeasurement>, zone: ZoneId,
): Map<LocalDate, List<JournalItem>> = buildList {
    workouts.forEach { w ->
        val detail = listOfNotNull(
            (w.endedAt - w.startedAt).takeIf { it >= 60_000 }?.let(Format::durationHuman),
            w.setCount.takeIf { it > 0 }?.let { "$it ${Format.plural(it, "подход", "подхода", "подходов")}" },
            w.walkingKm?.let { "${activityNumber(it)} км" },
            w.walkingSteps?.let { "$it ${Format.plural(it, "шаг", "шага", "шагов")}" },
            w.walkingSeconds?.let { "${activityNumber(it / 60.0)} мин ходьбы" },
        ).joinToString(" · ")
        add(JournalItem(w.id, Format.local(w.startedAt, zone).toLocalDate(), w.startedAt,
            JournalCategory.GYM, w.kind.title, detail, JournalLink.WORKOUT))
    }
    activities.forEach { a ->
        val e = a.entry
        val category = if (a.kind == ActivityKind.WALK) JournalCategory.GYM else JournalCategory.HOME
        add(JournalItem(e.id, LocalDate.ofEpochDay(e.epochDay), e.timestamp, category, a.name,
            entryDescription(e, a.kind), JournalLink.ACTIVITY))
    }
    meals.forEach { m ->
        val detail = if (m.needsEstimate) m.mealType.title else "${m.mealType.title} · ${Format.kcal(m.calories)} ккал"
        add(JournalItem(m.id, LocalDate.ofEpochDay(m.epochDay), m.timestamp, JournalCategory.FOOD,
            m.name.ifBlank { m.mealType.title }, detail, JournalLink.MEAL))
    }
    weights.forEach { w ->
        add(JournalItem(w.id, Format.local(w.timestamp, zone).toLocalDate(), w.timestamp, JournalCategory.BODY,
            "Вес", "${Format.weight(w.weightKg)} кг", JournalLink.BODY))
    }
    measures.forEach { m ->
        add(JournalItem(m.id, LocalDate.ofEpochDay(m.epochDay), m.timestamp, JournalCategory.BODY,
            m.type.title, "${Format.weight(m.valueCm)} см", JournalLink.BODY))
    }
}.sortedByDescending { it.timestamp }.groupBy { it.date }

@Composable
fun JournalScreen(
    onOpenWorkout: (Long) -> Unit,
    onOpenActivity: (Long) -> Unit,
    onOpenMeal: (Long, Long?) -> Unit,
    onOpenBody: () -> Unit,
    onOpenStats: () -> Unit,
) = FitSectionScope(FitSection.STATS) {
    val container = LocalContext.current.appContainer
    val owner by container.profiles.activeId.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    var selectedEpoch by rememberSaveable(owner) { mutableLongStateOf(today.toEpochDay()) }
    var monthExpanded by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf<JournalCategory?>(null) }
    val date = LocalDate.ofEpochDay(selectedEpoch)
    val month = YearMonth.from(date)
    val first = if (monthExpanded) month.atDay(1) else date.minusDays((date.dayOfWeek.value - 1).toLong())
    val last = if (monthExpanded) month.atEndOfMonth() else first.plusDays(6)
    val zone = ZoneId.systemDefault()
    val source = remember(owner, first, last, zone) {
        val dao = container.database.journalDao()
        val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        combine(dao.workouts(owner, start, end), dao.activities(owner, first.toEpochDay(), last.toEpochDay()),
            dao.meals(owner, first.toEpochDay(), last.toEpochDay()), dao.weights(owner, start, end),
            dao.measurements(owner, first.toEpochDay(), last.toEpochDay())) { w, a, m, kg, cm ->
            journalItems(w, a, m, kg, cm, zone)
        }.flowOn(Dispatchers.Default)
    }
    val data = key(source) { source.collectAsStateWithLifecycle(initialValue = null).value }
    val marks = remember(data) {
        data.orEmpty().values.flatten().groupBy { it.category }.mapValues { (_, rows) -> rows.map { it.date }.toSet() }
    }
    fun shift(amount: Long) {
        selectedEpoch = (if (monthExpanded) date.plusMonths(amount) else date.plusWeeks(amount)).coerceAtMost(today).toEpochDay()
    }
    Scaffold(contentWindowInsets = WindowInsets(0.dp), topBar = { TabHeader(title = "Дневник", subtitle = "История") }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(FitDimens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(FitDimens.ItemGap)) {
            item {
                FitCard(contentPadding = PaddingValues(8.dp)) {
                    MonthCalendar(month, marks[JournalCategory.GYM].orEmpty(), marks[JournalCategory.FOOD].orEmpty(),
                        { shift(-1) }, { shift(1) }, { selectedEpoch = it.toEpochDay() },
                        homeDays = marks[JournalCategory.HOME].orEmpty(), bodyDays = marks[JournalCategory.BODY].orEmpty(),
                        selectedDate = date, weekOf = date.takeUnless { monthExpanded },
                        onToggleExpanded = { monthExpanded = !monthExpanded }, latestSelectable = today)
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(category == null, { category = null }, label = { Text("Все") })
                    JournalCategory.entries.forEach { c ->
                        FilterChip(category == c, { category = c }, label = { Text(c.label) })
                    }
                }
            }
            item {
                var showActions by remember { mutableStateOf(false) }
                FitCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val title = if (date == today) "Сегодня · ${Format.dateShort(date)}" else Format.dateWithDayOfWeek(date)
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Box {
                            TextButton(onClick = { showActions = true }) {
                                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                                Text("Запись")
                            }
                            DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                                DropdownMenuItem(text = { Text("Питание") }, onClick = {
                                    showActions = false; onOpenMeal(selectedEpoch, null)
                                })
                                DropdownMenuItem(text = { Text("Домашний подход или ходьба") }, onClick = {
                                    showActions = false; onOpenActivity(selectedEpoch)
                                })
                            }
                        }
                    }
                    val rows = data?.get(date).orEmpty().filter { category == null || category == it.category }
                    if (data == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    else if (rows.isEmpty()) Text("За этот день таких записей пока нет.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    rows.forEach { row ->
                        HorizontalDivider()
                        val (icon, section) = when (row.category) {
                            JournalCategory.GYM -> Icons.Rounded.FitnessCenter to FitSection.WORKOUT
                            JournalCategory.HOME -> Icons.Rounded.Home to FitSection.STATS
                            JournalCategory.FOOD -> Icons.Rounded.Restaurant to FitSection.NUTRITION
                            JournalCategory.BODY -> Icons.Rounded.Straighten to FitSection.BODY
                        }
                        JournalLine(row.title, listOf(Format.time(row.timestamp), row.detail).filter(String::isNotEmpty).joinToString(" · "),
                            icon, section) {
                            when (row.link) {
                                JournalLink.WORKOUT -> onOpenWorkout(row.id)
                                JournalLink.ACTIVITY -> onOpenActivity(selectedEpoch)
                                JournalLink.MEAL -> onOpenMeal(selectedEpoch, row.id)
                                JournalLink.BODY -> onOpenBody()
                            }
                        }
                    }
                }
            }
            item {
                FitCard(spacing = 0.dp) {
                    JournalLine("Вес и замеры", "Динамика веса и обхватов", Icons.Rounded.MonitorWeight, FitSection.BODY, onOpenBody)
                    HorizontalDivider()
                    JournalLine("Прогресс в зале", "Силовые показатели и история занятий", Icons.Rounded.FitnessCenter, FitSection.WORKOUT, onOpenStats)
                    HorizontalDivider()
                    JournalLine("Домашние подходы", "Отжимания, турник и планка", Icons.Rounded.Home, FitSection.STATS) {
                        onOpenActivity(selectedEpoch)
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalLine(title: String, detail: String, icon: ImageVector, section: FitSection, onClick: () -> Unit) {
    val colors = sectionColors(section)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = MaterialTheme.shapes.medium, color = colors.container, contentColor = colors.onContainer) {
            Icon(icon, null, Modifier.padding(8.dp).size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
