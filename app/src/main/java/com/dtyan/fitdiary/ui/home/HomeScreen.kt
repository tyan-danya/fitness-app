package com.dtyan.fitdiary.ui.home

import com.dtyan.fitdiary.domain.prescribedLoad
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MonitorWeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import com.dtyan.fitdiary.data.repo.RollingWorkoutRepository
import com.dtyan.fitdiary.ui.common.ActionTile
import com.dtyan.fitdiary.ui.common.EmptyState
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.FitDimens
import com.dtyan.fitdiary.ui.common.FitSection
import com.dtyan.fitdiary.ui.common.FitSectionScope
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.common.IllustrationDumbbell
import com.dtyan.fitdiary.ui.common.SectionHeader
import com.dtyan.fitdiary.ui.common.StatChip
import com.dtyan.fitdiary.ui.common.TabHeader
import com.dtyan.fitdiary.ui.common.TileGrid
import com.dtyan.fitdiary.ui.common.WorkoutSummaryCard
import com.dtyan.fitdiary.ui.profile.LocalAppChrome
import com.dtyan.fitdiary.ui.profile.ProfileAvatar
import com.dtyan.fitdiary.ui.theme.fitAccents
import com.dtyan.fitdiary.ui.update.UpdateBanner
import java.time.LocalDate
import kotlinx.coroutines.flow.flowOf

/** Queued workout, recording actions and recent activity for the selected profile. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun HomeScreen(
    onOpenWorkout: (Long) -> Unit,
    onOpenWorkoutDetails: (Long) -> Unit,
    onOpenActivity: (() -> Unit)? = null,
    onOpenStats: (() -> Unit)? = null,
    onOpenBody: (() -> Unit)? = null,
    onVoiceMeal: (() -> Unit)? = null,
) = FitSectionScope(FitSection.WORKOUT) {
    val container = LocalContext.current.appContainer
    val chrome = LocalAppChrome.current
    val vm = homeViewModel()
    val upcoming by vm.upcoming.collectAsStateWithLifecycle()
    val pushUpsToday by vm.pushUpsToday.collectAsStateWithLifecycle()

    val activeWorkout by vm.activeWorkout.collectAsStateWithLifecycle()
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val latestWeight by vm.latestWeight.collectAsStateWithLifecycle()
    val profiles by container.profiles.profiles.collectAsStateWithLifecycle(emptyList())
    val activeId by container.profiles.activeId.collectAsStateWithLifecycle()
    val starting by vm.starting.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var choosingParticipants by rememberSaveable { mutableStateOf(false) }
    var chosenIds by rememberSaveable { mutableStateOf<List<Long>>(emptyList()) }
    var requiredIds by rememberSaveable { mutableStateOf<List<Long>>(emptyList()) }
    val groupFlow = remember(activeWorkout?.id) {
        activeWorkout?.id?.let { container.workoutRepository.observeGroupWorkouts(it) } ?: flowOf(emptyList())
    }
    val currentGroup by groupFlow.collectAsStateWithLifecycle(emptyList())
    val compactStats = LocalDensity.current.fontScale > 1.2f || LocalConfiguration.current.screenWidthDp < 360
    val activePlan = activePlanEntries(activeWorkout?.id)

    fun chooseParticipants() {
        if (profiles.size < 2) { chrome.openAccount(); return }
        requiredIds = (listOf(activeId) + currentGroup.map { it.athleteId }).distinct()
        chosenIds = if (activeWorkout == null) listOf(activeId) + profiles.map { it.id }.filter { it != activeId } else requiredIds
        choosingParticipants = true
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TabHeader(title = "Сегодня", subtitle = Format.dateWithDayOfWeek(LocalDate.now())) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("home-list"),
            contentPadding = PaddingValues(start = FitDimens.ScreenPadding, end = FitDimens.ScreenPadding, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(FitDimens.ItemGap),
        ) {
            item("hero") {
                val current = activeWorkout
                if (current == null && upcoming?.isEmpty() == true) {
                    WaitingForDailyPlan()
                    return@item
                }
                val visit = upcoming?.firstOrNull()
                val upcomingItem = visit?.items?.firstOrNull()
                val activeItem = activePlan.firstOrNull { it.completedAt == null && it.skippedAt == null }
                val next = if (current == null) upcomingItem?.exercise else activeItem?.exercise
                val load = (if (current == null) upcomingItem?.note else activeItem?.note).prescribedLoad()
                val title = when {
                    current?.kind == WorkoutKind.MORNING -> "Утреннее занятие"
                    current != null -> if (visit != null && RollingWorkoutRepository.isQueued(current)) DailyStrengthDelivery.displayTitle(visit.title) else "Тренировка идёт"
                    visit != null -> DailyStrengthDelivery.displayTitle(visit.title)
                    else -> "Силовая тренировка"
                }
                val detail = when {
                    next != null -> listOfNotNull("Следующее упражнение · ${next.name}", load).joinToString("\n")
                    current != null -> if (activePlan.isEmpty()) null else "Все упражнения пройдены"
                    upcoming == null -> "Загружаем упражнения…"
                    else -> NO_EXERCISES
                }
                TodayHero(title, if (current == null) "Следующая тренировка" else "Текущее занятие",
                    detail, next, if (current == null) "Начать" else "Продолжить",
                    enabled = !starting && (current != null || next != null)) {
                    if (current != null) onOpenWorkout(current.id) else vm.startWorkout(onOpenWorkout)
                }
            }
            item(key = "update") { UpdateBanner(container.updater, onOpen = chrome.openUpdates) }
            if (error != null) item("start_error") { Text(error.orEmpty(), color = MaterialTheme.colorScheme.error) }
            item("gym_actions") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitButton(if (activeWorkout == null) "Тренироваться вместе" else "Добавить участников",
                        ::chooseParticipants, kind = FitButtonKind.Outlined, icon = Icons.Rounded.Groups, compact = true,
                        enabled = !starting && (activeWorkout != null || !upcoming?.firstOrNull()?.items.isNullOrEmpty()))
                    if (activeWorkout == null) {
                        FitButton("Утреннее занятие", { vm.startMorningWorkout(onOpenWorkout) }, kind = FitButtonKind.Outlined,
                            icon = Icons.Rounded.WbTwilight, compact = true, enabled = !starting)
                    }
                }
            }
            item("quick_header") { Text("Быстрая запись", style = MaterialTheme.typography.titleLarge) }
            item("quick_actions") {
                TileGrid(buildList {
                    if (onVoiceMeal != null) add { m -> ActionTile("Еда голосом", Icons.Rounded.Mic, onVoiceMeal, m, subtitle = "Запись и фото") }
                    if (onOpenActivity != null) add { m -> ActionTile("Домашний подход", Icons.Rounded.Home, onOpenActivity, m,
                        subtitle = pushUpsToday?.let { "${it.cleanReps} из ${it.target} отжиманий" } ?: "Турник и планка") }
                })
            }
            item(key = "stats") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = if (compactStats) 2 else 3,
                ) {
                    StatChip(Icons.Rounded.LocalFireDepartment, fitAccents.nutrition, "${stats.weeklyStreak}",
                        Format.plural(stats.weeklyStreak, "неделя подряд", "недели подряд", "недель подряд"), Modifier.weight(1f),
                        onClick = onOpenStats, onClickLabel = "Открыть статистику")
                    StatChip(Icons.Rounded.FitnessCenter, fitAccents.workout, "${stats.workoutsLast7Days}",
                        "силовых за 7 дней", Modifier.weight(1f), onClick = onOpenStats, onClickLabel = "Открыть историю тренировок")
                    if (stats.morningsLast7Days > 0) StatChip(Icons.Rounded.WbTwilight, fitAccents.workout,
                        "${stats.morningsLast7Days}", "утренних за 7 дней", Modifier.weight(1f),
                        onClick = onOpenStats, onClickLabel = "Открыть историю утренних занятий")
                    StatChip(Icons.Rounded.MonitorWeight, fitAccents.measure,
                        latestWeight?.let { Format.weight(it.weightKg) } ?: "—", "вес, кг", Modifier.weight(1f),
                        onClick = onOpenBody, onClickLabel = "Открыть вес")
                }
            }

            item(key = "header_recent") {
                SectionHeader(icon = Icons.Rounded.History, title = "Последние тренировки")
            }

            if (summaries.isEmpty()) {
                item(key = "empty_history") {
                    EmptyState(
                        title = "Пока пусто",
                        subtitle = "Первая тренировка начинается с одной кнопки",
                        illustration = { IllustrationDumbbell() },
                    )
                }
            } else {
                items(summaries.take(5), key = { it.id }) { summary ->
                    WorkoutSummaryCard(summary = summary, onClick = { onOpenWorkoutDetails(summary.id) })
                }
            }
        }
    }

    if (choosingParticipants) AlertDialog(
        onDismissRequest = { if (!starting) choosingParticipants = false },
        title = { Text("Кто тренируется?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(when {
                    activeWorkout?.kind == WorkoutKind.MORNING -> "Выберите участников утреннего занятия."
                    activeWorkout != null -> "Участники продолжат занятие. У каждого своя очередь упражнений."
                    else -> "Каждый начнёт свою следующую тренировку и запишет свои результаты."
                }, style = MaterialTheme.typography.bodyMedium)
                profiles.forEach { athlete ->
                    val alreadyFinished = currentGroup.any { it.athleteId == athlete.id && it.endedAt != null }
                    val locked = starting || athlete.id in requiredIds
                    val checked = athlete.id in chosenIds
                    fun toggle(selected: Boolean) {
                        chosenIds = if (selected) (chosenIds + athlete.id).distinct() else chosenIds.filter { it != athlete.id }
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                            .clickable(enabled = !locked, role = Role.Checkbox) { toggle(!checked) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = checked, enabled = !locked, onCheckedChange = ::toggle)
                        ProfileAvatar(athlete.name, athlete.id)
                        Text(athlete.name + when {
                            activeWorkout == null || athlete.id !in requiredIds -> ""
                            alreadyFinished -> " · завершил"
                            else -> " · уже в тренировке"
                        }, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = chosenIds.isNotEmpty() && !starting, onClick = {
            val done: (Long) -> Unit = { choosingParticipants = false; onOpenWorkout(it) }
            val ids = listOf(activeId) + chosenIds.filter { it != activeId }
            vm.startTogether(ids, activeWorkout?.kind ?: WorkoutKind.STRENGTH, done)
        }) { Text(when { starting -> "Готовим…"; activeWorkout != null -> "Продолжить вместе"; else -> "Начать" }) } },
        dismissButton = { TextButton(enabled = !starting, onClick = { choosingParticipants = false }) { Text("Отмена") } },
    )
}
