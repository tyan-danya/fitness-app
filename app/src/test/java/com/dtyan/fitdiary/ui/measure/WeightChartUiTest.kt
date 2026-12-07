package com.dtyan.fitdiary.ui.measure

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.FitDiaryApp
import com.dtyan.fitdiary.data.db.WeightEntry
import com.dtyan.fitdiary.ui.stats.WeightChartPeriod
import com.dtyan.fitdiary.ui.stats.buildWeightChart
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w320dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeightChartUiTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.of(2026, 12, 7)
    private val zone = ZoneId.systemDefault()
    private fun entry(daysAgo: Long, kg: Double) = WeightEntry(
        timestamp = today.minusDays(daysAgo).atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), weightKg = kg,
    )

    private fun show(entries: List<WeightEntry>) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) {
                    var period by remember { mutableStateOf(WeightChartPeriod.MONTH) }
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        WeightCard(WeightUiState(entries.maxByOrNull { it.timestamp }, buildWeightChart(entries, period, today, zone)),
                            onAdd = {}, onPeriod = { period = it })
                    }
                }
            }
        }
    }

    private fun capture(name: String) {
        compose.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 && it.isShown }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File("build/ui-renders").mkdirs()
            File("build/ui-renders/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun monthAllAndWeekRemainUsable_andRawValuesAreAccessible() {
        show(listOf(entry(100, 86.0), entry(28, 84.0), entry(14, 83.4), entry(1, 82.8)))
        compose.onNodeWithTag("weight-period-MONTH").assertIsSelected()
        compose.onNodeWithText("07.11.2026 — 07.12.2026").assertIsDisplayed()
        compose.onNodeWithTag("weight-chart").assertIsDisplayed()
        capture("weight-month-320dp-font130")
        compose.onNodeWithTag("weight-period-ALL").performClick().assertIsSelected()
        compose.onNodeWithText("Изменение: −3,2 кг").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("weight-period-WEEK").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Пока один день измерений — динамика появится после следующего взвешивания.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("weight-chart").performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Значения графика").assertIsDisplayed()
        compose.onNodeWithText("06.12.2026 08:00").assertIsDisplayed()
        compose.onNodeWithText("82,8").assertIsDisplayed()
        compose.onNodeWithText("Закрыть").performClick()
        capture("weight-single-week-320dp-font130")
    }

    @Test fun emptyMonthCanShowOldSingleMeasurementWithoutInventingTrend() {
        show(listOf(entry(100, 86.0)))
        compose.onNodeWithText("За этот период взвешиваний нет").assertIsDisplayed()
        compose.onNodeWithTag("weight-period-ALL").performClick()
        compose.onNodeWithTag("weight-chart").assertIsDisplayed()
        compose.onAllNodesWithText("Изменение:", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Тренд:", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Записать вес").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }
}
