package com.dtyan.fitdiary.ui.workout

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.AppContainer
import com.dtyan.fitdiary.FitDiaryApp
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.domain.WorkoutKind
import com.dtyan.fitdiary.ui.navigation.AppRoot
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w320dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MorningWorkoutUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var container: AppContainer
    private var friendId = 0L
    private var exerciseId = 0L

    @Before fun setup() {
        container = ApplicationProvider.getApplicationContext<FitDiaryApp>().container
        runBlocking(Dispatchers.IO) {
            container.database.clearAllTables()
            container.profiles.refreshSelection()
            container.profiles.rename(1, "Даня")
            container.profiles.select(1)
            friendId = container.profiles.create("Миша")
            exerciseId = container.database.exerciseDao().insert(
                Exercise(name = "Тяга верхнего блока", muscleGroup = "Спина", equipment = "Блок"))
        }
    }

    private fun waitFor(text: String) {
        try {
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: Throwable) {
            capture("morning-flow-failure-320dp-font130")
            File("build/ui-renders/morning-flow-failure-semantics.txt")
                .writeText("Waiting for: $text\n" + compose.onRoot().printToString())
            throw failure
        }
    }

    private fun capture(name: String) {
        val directory = File("build/ui-renders").apply { mkdirs() }
        compose.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 && it.isShown }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun explicitMorningStart_walkAndWeightSet_finishWithOneLinkedDailyRecord() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) { Box(Modifier.fillMaxSize()) { AppRoot() } }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("home-list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("home-list").performScrollToNode(hasText("Утреннее занятие"))
        compose.onNodeWithText("Утреннее занятие").performScrollTo().assertIsDisplayed().performClick()
        waitFor("Записать ходьбу")
        compose.onNodeWithText("Результат для: Даня").assertExists()
        val workoutId = runBlocking(Dispatchers.IO) { container.database.workoutDao().getActiveOnce(1)!!.id }
        capture("morning-empty-320dp-font130")
        compose.onNodeWithText("Записать ходьбу").performScrollTo().performClick()
        waitFor("Ходьба на дорожке")
        compose.onNodeWithText("Сохранить ходьбу · Даня").assertIsDisplayed().performClick()
        waitFor("Укажите километры, шаги или время этой прогулки")
        compose.onAllNodesWithText("Укажите километры, шаги или время этой прогулки").onLast().assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Время на дорожке, мин")).performScrollTo().performTextReplacement("20")
        compose.onNode(hasSetTextAction() and hasText("Расстояние, км")).performScrollTo().performTextReplacement("1,5")
        compose.onNode(hasSetTextAction() and hasText("Шаги за этот отрезок")).performScrollTo().performTextReplacement("1800")
        compose.onAllNodesWithText("Укажите километры, шаги или время этой прогулки").assertCountEquals(0)
        capture("morning-walk-form-320dp-font130")
        compose.onNodeWithText("Сохранить ходьбу · Даня").assertIsDisplayed().performClick()
        waitFor("Отрезок 1")
        compose.onNodeWithText("Ходьба на дорожке").assertDoesNotExist()
        capture("morning-walk-saved-320dp-font130")

        // The ordinary catalogue and the same actual weight × reps input are reused.
        compose.onNodeWithText("Добавить упражнение").assertIsDisplayed().performClick()
        waitFor("Тяга верхнего блока")
        compose.onNodeWithText("Тяга верхнего блока").performScrollTo().assertIsDisplayed()
        capture("morning-picker-before-select-320dp-font130")
        File("build/ui-renders/morning-picker-before-select-semantics.txt").writeText(compose.onRoot().printToString())
        compose.onNodeWithText("Тяга верхнего блока").performClick()
        waitFor("Подход для: Даня")
        compose.onNode(hasSetTextAction() and hasText("Вес, кг")).performScrollTo().performTextReplacement("25")
        compose.onNode(hasSetTextAction() and hasText("Повторы")).performTextReplacement("12")
        compose.onNodeWithText("Записать · Даня").performScrollTo().assertIsEnabled().performClick()
        waitFor("Даня: 25 × 12 записано")
        compose.onNodeWithContentDescription("Назад").performClick()
        waitFor("Завершить занятие")
        compose.onNodeWithText("Завершить занятие").assertIsDisplayed().performClick()
        waitFor("Завершение утреннего занятия")
        compose.onNodeWithText("Завершить", substring = false).assertIsEnabled().performClick()
        waitFor("Начать тренировку")
        capture("morning-finished-320dp-font130")

        runBlocking(Dispatchers.IO) {
            val workout = container.workoutRepository.getWorkoutOnce(workoutId)!!
            assertThat(workout.athleteId).isEqualTo(1)
            assertThat(workout.kind).isEqualTo(WorkoutKind.MORNING)
            assertThat(workout.endedAt).isNotNull()
            assertThat(container.database.workoutDao().getActiveOnce(1)).isNull()
            val walk = container.activityRepository.getAllEntries(1).single()
            assertThat(walk.workoutId).isEqualTo(workoutId)
            assertThat(walk.durationSeconds).isEqualTo(1200)
            assertThat(walk.distanceKm).isEqualTo(1.5)
            assertThat(walk.steps).isEqualTo(1800)
            assertThat(container.activityRepository.observeEntriesForDay(walk.epochDay, 1).first()).hasSize(1)
            assertThat(container.activityRepository.getAllEntries(friendId)).isEmpty()
            val set = container.workoutRepository.getSetsForWorkoutOnce(workoutId).single()
            assertThat(set.exerciseId).isEqualTo(exerciseId)
            assertThat(set.weightKg).isEqualTo(25.0)
            assertThat(set.reps).isEqualTo(12)
            assertThat(container.database.workoutDao().getActiveOnce(friendId)).isNull()
        }
    }
}
