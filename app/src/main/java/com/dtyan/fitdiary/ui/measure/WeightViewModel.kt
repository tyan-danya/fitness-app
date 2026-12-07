package com.dtyan.fitdiary.ui.measure

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.dtyan.fitdiary.data.db.WeightEntry
import com.dtyan.fitdiary.data.repo.StatsRepository
import com.dtyan.fitdiary.ui.stats.WeightChartData
import com.dtyan.fitdiary.ui.stats.WeightChartPeriod
import com.dtyan.fitdiary.ui.stats.buildWeightChart
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Последний замер независимо от фильтра и динамика только внутри выбранного периода. */
data class WeightUiState(
    val current: WeightEntry? = null,
    val chart: WeightChartData = buildWeightChart(emptyList(), WeightChartPeriod.MONTH, LocalDate.now()),
)

/** Вес тела на вкладке «Тело»: история взвешиваний и ручная запись. */
class WeightViewModel(
    private val statsRepository: StatsRepository,
    private val now: () -> Long = System::currentTimeMillis,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    private fun currentDate() = Instant.ofEpochMilli(now()).atZone(zone).toLocalDate()
    private val today = MutableStateFlow(currentDate())
    private val period = savedState.getStateFlow("weightChartPeriod", WeightChartPeriod.MONTH.name)

    val weight: StateFlow<WeightUiState> = combine(statsRepository.observeWeightHistory(), period, today) { entries, name, date ->
        val selected = WeightChartPeriod.entries.firstOrNull { it.name == name } ?: WeightChartPeriod.MONTH
        WeightUiState(
            current = entries.filter { it.weightKg.isFinite() && it.weightKg > 0 &&
                Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() <= date }.maxByOrNull { it.timestamp },
            chart = buildWeightChart(entries, selected, date, zone),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeightUiState(
        chart = buildWeightChart(emptyList(), WeightChartPeriod.MONTH, today.value, zone),
    ))

    fun selectPeriod(value: WeightChartPeriod) { savedState["weightChartPeriod"] = value.name }

    fun refreshDay() { today.value = currentDate() }

    /** Владелец и время фиксируются в момент нажатия, даже если профиль сменится до записи. */
    fun addWeight(weightKg: Double) {
        val owner = statsRepository.currentAthleteId
        val timestamp = now()
        viewModelScope.launch { statsRepository.addWeightEntry(weightKg, now = timestamp, athleteId = owner) }
    }

}
