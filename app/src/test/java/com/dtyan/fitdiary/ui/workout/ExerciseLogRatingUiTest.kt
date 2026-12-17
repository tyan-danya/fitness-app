package com.dtyan.fitdiary.ui.workout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.AppContainer
import com.dtyan.fitdiary.FitDiaryApp
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.WorkoutExercise
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w320dp-h900dp-mdpi")
class ExerciseLogRatingUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var container: AppContainer
    private var friendId = 0L
    private var friendWorkout = 0L
    private var benchId = 0L
    private val rate = "Оценить упражнение «Жим лёжа»"

    @Before fun prepare() {
        container = ApplicationProvider.getApplicationContext<FitDiaryApp>().container
        runBlocking(Dispatchers.IO) {
            container.database.clearAllTables()
            container.profiles.refreshSelection()
            container.profiles.rename(1, "Даня")
            friendId = container.profiles.create("Миша")
            container.profiles.select(1)
            val dao = container.database.exerciseDao()
            benchId = dao.insert(Exercise(name = "Жим лёжа", muscleGroup = "Грудь", equipment = "Штанга"))
            dao.insert(Exercise(name = "Тяга блока", muscleGroup = "Спина", equipment = "Блок"))
            friendWorkout = container.workoutRepository.startGroupWorkout(listOf(1L, friendId))
                .first { it.athleteId == friendId }.id
        }
    }

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) { content() }
            }
        }
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun pickerCanFindAndClearOneStarWithoutAddingExercise() {
        render { ExercisePickerScreen(friendWorkout, onExerciseChosen = { error("Не выбирали упражнение") }, onBack = {}) }
        waitFor(hasContentDescription(rate))
        compose.onNodeWithContentDescription(rate).performClick()
        waitFor(hasText("Профиль · Миша"))
        listOf("1 звезда", "2 звезды", "3 звезды", "4 звезды", "5 звёзд").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction()
        }
        compose.onNodeWithContentDescription("1 звезда").performClick()
        waitFor(hasText("1 звезда"))
        compose.onNodeWithText("1 звезда").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Тяга блока").fetchSemanticsNodes().isEmpty() }
        runBlocking(Dispatchers.IO) {
            assertThat(container.exerciseRepository.observeRatings(friendId).first()).containsExactly(benchId, 1)
            assertThat(container.exerciseRepository.observeRatings(1).first()).isEmpty()
            assertThat(container.workoutRepository.observePlan(friendWorkout).first()).isEmpty()
        }
        compose.onNodeWithText("1 из 5").performClick()
        waitFor(hasText("Снять оценку"))
        compose.onNodeWithContentDescription("1 звезда").assertIsSelected()
        compose.onNodeWithText("Снять оценку").performClick()
        waitFor(hasText("Ничего не найдено"))
        compose.onNodeWithText("1 звезда").performClick()
        waitFor(hasContentDescription(rate))
        runBlocking(Dispatchers.IO) {
            assertThat(container.exerciseRepository.observeRatings(friendId).first()).isEmpty()
            assertThat(container.exerciseRepository.observeDislikedIds(friendId).first()).isEmpty()
        }
    }

    @Test fun ratingFollowsSelectedParticipantInGroupLog() {
        render { ExerciseLogScreen(friendWorkout, benchId, onBack = {}) }
        waitFor(hasText("Подход для: Миша"))
        waitFor(hasContentDescription(rate))
        compose.onNodeWithContentDescription(rate).performClick()
        waitFor(hasText("Профиль · Миша"))
        compose.onNodeWithContentDescription("5 звёзд").performClick()
        waitFor(hasContentDescription("Убрать из избранного: Жим лёжа"))
        waitFor(hasText("5 из 5"))
        compose.onNodeWithText("Даня").performClick()
        waitFor(hasText("Подход для: Даня"))
        waitFor(hasContentDescription(rate))
        compose.onNodeWithContentDescription(rate).performClick()
        waitFor(hasText("Профиль · Даня"))
        compose.onNodeWithContentDescription("3 звезды").performClick()
        waitFor(hasText("3 из 5"))
        runBlocking(Dispatchers.IO) {
            assertThat(container.exerciseRepository.observeRatings(friendId).first()).containsExactly(benchId, 5)
            assertThat(container.exerciseRepository.observeRatings(1).first()).containsExactly(benchId, 3)
        }
    }

    @Test fun medicalPrefixStaysWithTargetAndDoesNotReplaceTypedWeight() {
        val target = "После допуска врача — 55 кг · 3×10 · запас 3 повтора"
        val note = "$target\nСохраните привычный темп."
        runBlocking(Dispatchers.IO) {
            container.database.workoutDao().insertPlan(WorkoutExercise(friendWorkout, benchId, 0, 3, 10, note))
        }
        render { ExerciseLogScreen(friendWorkout, benchId, onBack = {}) }
        waitFor(hasText(note))
        compose.onNodeWithText(planTarget(3, 10)!!).assertDoesNotExist()
        compose.onNodeWithTag("exercise-log-list").performScrollToKey("input")
        compose.onNodeWithText(target).assertIsDisplayed()
        val weight = compose.onNode(hasSetTextAction() and hasText("Вес, кг"))
        weight.performTextReplacement("42")
        compose.onNodeWithContentDescription("Увеличить: Повторы").performClick()
        weight.assert(hasText("42"))
        compose.onNodeWithText(target).assertExists()
    }
}
