package com.dtyan.fitdiary.ui.stats

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.FitDiaryApp
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.navigation.AppRoot
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w411dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalNavigationTest {
    @get:Rule val compose = createComposeRule()

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitUntil(10_000) {
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun opensSpecificHistoricalMealAndRestoresJournalDayAndFilter() {
        val container = ApplicationProvider.getApplicationContext<FitDiaryApp>().container
        val date = LocalDate.now().minusWeeks(1)
        val epoch = date.toEpochDay()
        val targetName = "Обед после зала"
        val editedName = "Обед после зала с рисом"
        val target = runBlocking(Dispatchers.IO) {
            container.database.clearAllTables()
            container.profiles.refreshSelection()
            val meal = Meal(epochDay = epoch, timestamp = date.atTime(13, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                name = targetName, calories = 0, proteinG = 0.0, fatG = 0.0, carbsG = 0.0,
                needsEstimate = true, athleteId = container.profiles.activeId.value)
            val id = container.database.mealDao().insert(meal)
            container.database.mealDao().insert(meal.copy(name = "Завтрак"))
            id
        }
        compose.setContent { FitDiaryTheme(darkTheme = false) { AppRoot() } }
        compose.onNodeWithTag("tab-journal").performClick()
        waitFor(hasContentDescription("Предыдущая неделя"))
        compose.onNodeWithContentDescription("Предыдущая неделя").performClick()
        compose.onNodeWithText("Еда").performClick()
        waitFor(hasText(targetName))
        compose.onNodeWithText(targetName).performScrollTo().performClick()
        waitFor(hasTestTag("meal-description") and hasText(targetName))
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag("meal-description").performTextReplacement(editedName)
        compose.onNodeWithTag("meal-description").assertTextContains(editedName)
        compose.onNodeWithTag("meal-editor-save").assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("meal-editor-save").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("tab-journal").performClick()
        waitFor(hasTestTag("tab-journal") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        waitFor(hasText(editedName))
        compose.onNodeWithText(Format.dateWithDayOfWeek(date)).assertExists()
        compose.onNodeWithText("Еда").assertIsSelected()
        runBlocking(Dispatchers.IO) {
            val meals = container.database.mealDao().getForDayOnce(epoch, container.profiles.activeId.value)
            assertThat(meals.associate { it.id to it.name }[target]).isEqualTo(editedName)
            assertThat(meals.map { it.name }).containsExactly(editedName, "Завтрак")
        }
    }
}
