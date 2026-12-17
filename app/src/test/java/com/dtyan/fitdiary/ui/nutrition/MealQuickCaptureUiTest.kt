package com.dtyan.fitdiary.ui.nutrition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.AppContainer
import com.dtyan.fitdiary.FitDiaryApp
import com.dtyan.fitdiary.domain.MealType
import com.dtyan.fitdiary.export.PlanBundleExchange
import com.dtyan.fitdiary.export.examplePlan
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w320dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealQuickCaptureUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var container: AppContainer
    @Before fun setup() {
        container = ApplicationProvider.getApplicationContext<FitDiaryApp>().container
        runBlocking(Dispatchers.IO) {
            container.database.clearAllTables()
            container.profiles.refreshSelection()
            container.profiles.select(1)
        }
        container.settings.update { it.copy(aiApiKey = "") }
    }
    private fun waitFor(text: String, description: Boolean = false) {
        try {
            compose.waitUntil(10_000) {
                val matches = if (description) compose.onAllNodesWithContentDescription(text) else compose.onAllNodesWithText(text)
                matches.fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            capture("meal-capture-failure")
            val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true)
            File("build/ui-renders/meal-capture-failure-semantics.txt").writeText(
                "Waiting for: $text\n" + roots.fetchSemanticsNodes().indices.joinToString("\n\n") { roots[it].printToString() })
            throw failure
        }
    }
    private fun capture(name: String) {
        compose.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 && it.isShown }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val folder = File("build/ui-renders").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun descriptionSavesWithoutWeightOrAi_andSummaryClearlyStaysIncomplete() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) { Box(Modifier.fillMaxSize()) { NutritionScreen() } }
            }
        }
        compose.waitForIdle()
        capture("meal-home-before-add-320dp-font130")
        waitFor("Записать приём пищи")
        compose.onNodeWithText("Записать приём пищи").performScrollTo().assertIsDisplayed().performClick()
        waitFor("Что съели?")
        compose.onNodeWithTag("meal-description").performTextReplacement("Суп, хлеб и чай")
        compose.onNodeWithContentDescription("Записать голосовое описание еды").assertExists()
        compose.onNodeWithTag("meal-editor-save").assertIsDisplayed().assertIsEnabled()
        capture("meal-quick-capture-320dp-font130")
        compose.onNodeWithTag("meal-editor-save").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("meal-description").fetchSemanticsNodes().isEmpty() }
        waitFor("КБЖУ пока не рассчитаны")
        compose.onNodeWithText("Учтено 0 из 1 · без расчёта 1").assertExists()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        runBlocking(Dispatchers.IO) {
            val meal = container.nutritionRepository.getAllOnce(1).single()
            assertThat(meal.name).isEqualTo("Суп, хлеб и чай")
            assertThat(meal.needsEstimate).isTrue()
            assertThat(meal.servingG).isNull()
        }
        capture("meal-pending-summary-320dp-font130")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Синхронизация и разборы"))
        compose.onNodeWithText("Подключите аккаунт для расчёта").assertExists()
        compose.onNodeWithText("Синхронизация и разборы").performScrollTo().assertIsDisplayed().performClick()
        compose.onNode(hasText("Синхронизация и разборы") and hasAnyAncestor(isDialog())).assertExists()
    }

    @Test fun arrivingEstimateUpdatesVisibleDailyAndPeriodStatsWithoutReopening() {
        val repo = container.nutritionRepository
        val today = java.time.LocalDate.now().toEpochDay()
        val pending = runBlocking(Dispatchers.IO) {
            repo.addMeal(today, "Каша", 0, 0.0, 0.0, 0.0, mealType = MealType.BREAKFAST, needsEstimate = true)
            repo.getAllOnce().single()
        }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) { NutritionScreen() }
            }
        }
        waitFor("КБЖУ пока не рассчитаны")
        compose.onNodeWithText("Статистика").performClick()
        waitFor("Дней с записями 1 из 7")
        runBlocking(Dispatchers.IO) {
            repo.updateMeal(pending.copy(calories = 320, proteinG = 10.5, fatG = 12.0, carbsG = 45.0, needsEstimate = false))
        }
        waitFor("В среднем за день")
        compose.onNodeWithText("30 дней").performScrollTo().performClick()
        waitFor("Дней с записями 1 из 30")
        capture("meal-period-stats-320dp-font130")
        compose.onNodeWithText("Закрыть").performClick()
        val settings = container.settings.settings.value
        waitFor("320 / ${Format.kcal(settings.calorieGoal)} ккал")
        compose.onNodeWithText("10,5 / ${settings.proteinGoalG} г").assertExists()
        compose.onNodeWithText("12 / ${settings.fatGoalG} г").assertExists()
        compose.onNodeWithText("45 / ${settings.carbGoalG} г").assertExists()
        capture("meal-daily-stats-320dp-font130")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Каша"))
        compose.onNodeWithText("Б 10,5 · Ж 12 · У 45 г").assertExists()
        compose.onNodeWithText("Ждёт расчёта").assertDoesNotExist()
    }

    @Test fun dailyGoalsRequireExplicitFillAndSave() {
        container.settings.update { it.copy(calorieGoal = 2400, proteinGoalG = 150, fatGoalG = 80, carbGoalG = 270) }
        val original = container.settings.settings.value
        compose.setContent { FitDiaryTheme { NutritionScreen() } }
        waitFor("Цели на день", description = true)
        val plan = examplePlan()
        val visit = JsonObject(plan.getValue("templates").jsonArray.single().jsonObject +
            ("name" to JsonPrimitive("45d260fe-58d8-43b2-baa3-3b800ae87c42 | Силовая")))
        val daily = JsonObject(plan + mapOf(
            "key" to JsonPrimitive("daily-queue-20261210"), "strengthMode" to JsonPrimitive("sequence"),
            "activities" to JsonArray(emptyList()), "templates" to JsonArray(listOf(visit)),
            "overview" to JsonPrimitive("Цели питания на день — 2100 ккал, белки 160 г, жиры 68 г, углеводы 212 г."),
        ))
        runBlocking(Dispatchers.IO) { container.planBundles.importPlan(PlanBundleExchange.parse(daily.toString()), 1L) }
        waitFor("Сравнить цели с планом")
        compose.onNodeWithText("Сравнить цели с планом").performScrollTo().performClick()
        compose.onNodeWithText("2400").assertExists()
        compose.onNodeWithText("Подставить из плана").performClick()
        listOf("2100", "160", "68", "212").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("Отмена").performClick()
        assertThat(container.settings.settings.value).isEqualTo(original)

        compose.onNodeWithContentDescription("Цели на день").performClick()
        compose.onNodeWithText("2400").assertExists()
        compose.onNodeWithText("Подставить из плана").performClick()
        compose.onNodeWithText("Сохранить").performClick()
        compose.onNodeWithText("Сравнить цели с планом").assertDoesNotExist()
        assertThat(container.settings.settingsFor(1L)).isEqualTo(original.copy(
            calorieGoal = 2100, proteinGoalG = 160, fatGoalG = 68, carbGoalG = 212,
        ))
    }

    @Test fun recordingHasVisibleStop_andTranscriptNeverReplacesTypedDescription() {
        var saved = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) {
                    var state by remember { mutableStateOf(MealEditorState(recording = true, name = "Мой обед",
                        audioPath = "meal_audio/11111111-1111-1111-1111-111111111111.wav", audioDurationMs = 12_000)) }
                    MealEditorSheet(state, emptyList(), false, MealEditorActions(
                        onNameChange = { state = state.copy(name = it) }, onMealTypeChange = {}, onServingChange = {},
                        onBasisChange = {}, onCaloriesChange = {}, onProteinChange = {}, onFatChange = {}, onCarbsChange = {},
                        onEstimateLaterChange = {}, onEstimateAi = {}, onOpenAiSettings = {}, onApplyRecent = {},
                        onSave = { saved = true }, onDismiss = {}, onStopRecording = { state = state.copy(recording = false) },
                        onTranscribe = { state = state.copy(transcript = "Суп и хлеб") },
                        onAppendTranscript = { state = state.copy(name = state.name + "\n" + state.transcript, transcript = null) },
                    ), mediaStore = container.mealMediaStore)
                }
            }
        }
        waitFor("Остановить запись")
        compose.onNodeWithTag("meal-editor-save").assertIsNotEnabled()
        compose.onNodeWithText("Остановить запись").assertIsDisplayed()
        capture("meal-audio-recording-320dp-font130")
        compose.onNodeWithText("Остановить запись").performClick()
        waitFor("Голосовое описание · 0:12")
        compose.onNodeWithText("Расшифровать офлайн").performScrollTo().performClick()
        waitFor("Распознанный текст")
        compose.onNodeWithTag("meal-description").assertTextContains("Мой обед")
        compose.onNodeWithText("Добавить к описанию").performScrollTo().assertIsDisplayed()
        capture("meal-offline-transcript-320dp-font130")
        compose.onNodeWithText("Добавить к описанию").performClick()
        compose.onNodeWithTag("meal-description").assertTextContains("Мой обед\nСуп и хлеб")
        compose.onNodeWithTag("meal-editor-save").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertThat(saved).isTrue() }
    }
}
