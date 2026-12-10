package com.dtyan.fitdiary.ui.workout

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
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
import com.dtyan.fitdiary.data.db.ExerciseSeed
import com.dtyan.fitdiary.data.repo.TemplatePlanItem
import com.dtyan.fitdiary.export.examplePlan
import com.dtyan.fitdiary.ui.navigation.AppRoot
import com.dtyan.fitdiary.ui.templates.TemplatesScreen
import com.dtyan.fitdiary.ui.theme.FitDiaryTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real Compose rendering with synthetic local data; no network or physical device required. */
@RunWith(RobolectricTestRunner::class)
@Config(application = FitDiaryApp::class, qualifiers = "w320dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkoutUiSmokeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var container: AppContainer
    private var friendId = 0L
    private var otherId = 0L
    private var exerciseId = 0L

    @Before fun prepareSyntheticDiary() {
        container = ApplicationProvider.getApplicationContext<FitDiaryApp>().container
        runBlocking(Dispatchers.IO) {
            container.database.clearAllTables()
            container.profiles.refreshSelection()
            container.profiles.rename(1, "Даня")
            container.profiles.select(1)
            friendId = container.profiles.create("Миша")
            otherId = container.profiles.create("Саша")
            ExerciseSeed.seed(container.database.openHelper.writableDatabase)
            exerciseId = container.database.exerciseDao().insert(Exercise(name = "Жим лёжа", muscleGroup = "Грудь"))
        }
    }

    private fun render(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                FitDiaryTheme(darkTheme = false) { Box(Modifier.fillMaxSize()) { content() } }
            }
        }
    }

    private fun waitForText(text: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        val output = File("build/ui-renders").apply { mkdirs() }
        // PixelCopy/captureToImage requires a hardware redraw signal absent in Robolectric.
        // Draw the actual visible native View tree, including a dialog when it is topmost.
        compose.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 && it.isShown }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun home_startsGroupFromParticipantChooser() {
        render { AppRoot() }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("home-list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("home-list").performScrollToNode(hasText("Тренироваться вместе"))
        capture("home-320dp-font130")
        compose.onNodeWithText("Тренироваться вместе").performScrollTo().performClick()
        waitForText("Кто тренируется?")
        compose.onNodeWithText("Миша").assertExists()
        compose.onNodeWithText("Саша").assertExists()
        capture("group-chooser-320dp-font130")
        compose.onNode(hasText("Начать") and hasAnyAncestor(isDialog())).performClick()
        waitForText("Добавить упражнение")
        compose.onNodeWithText("Миша", substring = false).assertExists()
        compose.onNodeWithText("Саша", substring = false).assertExists()
        runBlocking(Dispatchers.IO) {
            assertThat(container.database.workoutDao().getActiveOnce(1)).isNotNull()
            assertThat(container.database.workoutDao().getActiveOnce(friendId)).isNotNull()
            assertThat(container.database.workoutDao().getActiveOnce(otherId)).isNotNull()
        }
        capture("group-workout-320dp-font130")
    }

    @Test fun updateNotificationOpensDialog_onceAcrossGlobalProfileChange() {
        render { AppRoot(updateRequestNonce = 1) }
        val updateTitle = hasText("Обновления") and hasAnyAncestor(isDialog())
        waitForText("Установленная версия")
        compose.onNode(updateTitle).assertIsDisplayed()
        compose.onNodeWithText("Установленная версия").assertIsDisplayed()
        capture("update-dialog-320dp-font130")
        compose.onNode(hasContentDescription("Назад") and hasAnyAncestor(isDialog())).performClick()
        compose.onNode(updateTitle).assertDoesNotExist()
        runBlocking(Dispatchers.IO) { container.profiles.select(friendId) }
        waitForText("Миша")
        compose.waitForIdle()
        compose.onNode(updateTitle).assertDoesNotExist()
        compose.onNodeWithTag("tab-plan").assertExists()
    }

    @Test fun planShowsTwoStarterVisitsAndTargets_andHomeStartsOnlyOwnerInOneTap() {
        val visits = runBlocking(Dispatchers.IO) {
            container.templateRepository.create("Старый личный шаблон", listOf(TemplatePlanItem(exerciseId, 3, 8)), athleteId = 1)
            container.rollingWorkouts.observeUpcoming(1).first()
        }
        assertThat(visits).hasSize(2)
        val first = visits.first()
        render { AppRoot() }
        waitForText(first.title)
        compose.onNodeWithText("Следующее упражнение · ${first.items.first().exercise.name}").assertIsDisplayed()
        compose.onNodeWithTag("tab-plan").performClick()
        waitForText("Очередь тренировок")
        // The tab header is present before Room delivers the owner's queue.
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("queue-visit-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Создать программу").assertDoesNotExist()
        compose.onNodeWithText("Старый личный шаблон").assertDoesNotExist()
        visits.forEachIndexed { index, visit ->
            compose.onNodeWithTag("queue-list").performScrollToNode(hasTestTag("queue-visit-$index"))
            compose.onNode(hasText(visit.title) and hasAnyAncestor(hasTestTag("queue-visit-$index"))).assertExists()
        }
        compose.onNodeWithTag("queue-list").performScrollToNode(hasTestTag("queue-visit-0"))
        compose.onNode(hasText("Все упражнения") and hasAnyAncestor(hasTestTag("queue-visit-0"))).performClick()
        waitForText(first.items.first().exercise.name)
        compose.onNodeWithContentDescription("Схема и техника: ${first.items.first().exercise.name}").assertExists()
        capture("queue-plan-320dp-font130")
        compose.onNodeWithTag("tab-home").performClick()
        waitForText(first.title)
        compose.onNodeWithText("Начать").assertIsEnabled().performClick()
        waitForText("Добавить упражнение")
        compose.onNodeWithText("Кто тренируется?").assertDoesNotExist()
        runBlocking(Dispatchers.IO) {
            val session = container.database.workoutDao().getActiveOnce(1)!!
            val plan = container.workoutRepository.observePlan(session.id).first()
            assertThat(plan.map { it.exerciseId }).containsExactlyElementsIn(first.items.map { it.exercise.id }).inOrder()
            assertThat(container.database.workoutDao().getActiveOnce(friendId)).isNull()
        }
    }

    @Test fun fullPlanFileShowsRecipientBeforeApplying_andAnotherFileCanFollowAnError() {
        val context = ApplicationProvider.getApplicationContext<FitDiaryApp>()
        val template = Uri.parse("content://test.documents/template.json")
        val plan = Uri.parse("content://test.documents/plan.json")
        val sessionId = "4ed061c9-f331-4532-a3b7-15e72ddd84bb"
        val example = examplePlan()
        val rawVisit = example.getValue("templates").jsonArray.single().jsonObject
        val daily = JsonObject(example + mapOf(
            "key" to JsonPrimitive("daily-queue-20261210"),
            "strengthMode" to JsonPrimitive("sequence"),
            "activities" to JsonArray(emptyList()),
            "templates" to JsonArray(listOf(JsonObject(rawVisit + ("name" to JsonPrimitive("$sessionId | Пример силовой"))))),
        ))
        val resolver = shadowOf(context.contentResolver)
        resolver.registerInputStreamSupplier(template) { """{"format":"fitdiary-template/1"}""".byteInputStream() }
        resolver.registerInputStreamSupplier(plan) { daily.toString().byteInputStream() }
        var selectedFile = template
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(selectedFile))
                }
            }
        }
        render { CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) { AppRoot() } }
        compose.onNodeWithTag("tab-plan").performClick()
        compose.onNodeWithTag("queue-list").performScrollToNode(hasText("План из файла"))
        compose.onNodeWithText("План из файла").performClick()
        waitForText("Профиль · Даня")
        compose.onNodeWithText("Выбрать файл").performClick()
        waitForText("Выберите полный план в формате fitdiary-plan/1. Отдельный шаблон тренировки здесь загрузить нельзя.")
        compose.onNodeWithText("Применить план").assertDoesNotExist()
        selectedFile = plan
        compose.onNodeWithText("Выбрать файл").performClick()
        waitForText("Пример недели")
        compose.onNodeWithText("1. Пример силовой").assertExists()
        compose.onAllNodesWithText(sessionId, substring = true).assertCountEquals(0)
        runBlocking(Dispatchers.IO) { assertThat(container.database.activityDao().getPlans(1)).isEmpty() }
        compose.onNodeWithText("Применить план").performClick()
        waitForText("План применён для профиля «Даня».")
        compose.onNodeWithText("Готово").performClick()
        compose.onNodeWithTag("queue-list").performScrollToNode(hasText("Комментарий к плану"))
        compose.onNodeWithText("Комментарий к плану").performClick()
        waitForText("Индивидуальные ориентиры можно изменить.")
        compose.onNodeWithTag("tab-home").performClick()
        waitForText("Пример силовой")
        compose.onAllNodesWithText(sessionId, substring = true).assertCountEquals(0)
        runBlocking(Dispatchers.IO) {
            assertThat(container.rollingWorkouts.observeUpcoming(1).first().first().title).isEqualTo("Пример силовой")
            assertThat(container.database.activityDao().getPlans(friendId)).isEmpty()
        }
    }

    @Test fun exhaustedQueueWaitsForDailyDeliveryAndStillResumesAnExistingMorning() {
        runBlocking(Dispatchers.IO) {
            repeat(2) {
                val session = container.rollingWorkouts.start(listOf(1L)).single()
                val exercise = container.workoutRepository.observePlan(session.id).first().first().exerciseId
                container.workoutRepository.addSet(session.id, exercise, 20.0, 8)
                container.workoutRepository.finishWorkout(session.id)
            }
        }
        render { AppRoot() }
        waitForText("Ждём ежедневный план")
        compose.onNodeWithText("Начать").assertDoesNotExist()
        compose.onNodeWithText("Подключить аккаунт").assertExists()
        compose.onNodeWithTag("tab-plan").performClick()
        waitForText("Ждём ежедневный план")
        compose.onAllNodesWithTag("queue-visit-0").assertCountEquals(0)
        runBlocking(Dispatchers.IO) {
            assertThat(container.database.workoutDao().getActiveOnce(1)).isNull()
            container.workoutRepository.startWorkout(athleteId = 1, kind = com.dtyan.fitdiary.domain.WorkoutKind.MORNING)
        }
        waitForText("Продолжить текущее занятие")
        compose.onNodeWithTag("tab-home").performClick()
        waitForText("Продолжить")
        compose.onNodeWithText("Продолжить").performClick()
        waitForText("Завершить занятие")
    }

    @Test fun resumedLegacyGroup_recordsActualResult_andAdvancesOnlyCurrentParticipant() {
        val secondId = runBlocking(Dispatchers.IO) {
            val second = container.database.exerciseDao().insert(Exercise(name = "Тяга блока", muscleGroup = "Спина"))
            val templateId = container.templateRepository.create("День А", listOf(
                TemplatePlanItem(exerciseId, 3, 8, "Контролируйте движение"),
                TemplatePlanItem(second, 2, 10),
            ), athleteId = 1)
            container.templateRepository.startTemplate(templateId, listOf(1, friendId), athleteId = 1)
            second
        }
        render { AppRoot() }
        waitForText("Продолжить")
        compose.onNodeWithText("Продолжить").performClick()
        waitForText("Следующее: Жим лёжа")
        compose.onNodeWithText("План: 0 из 2").assertExists()
        capture("guided-workout-320dp-font130")
        compose.onNodeWithText("Следующее: Жим лёжа").performScrollTo().performClick()
        waitForText("Подход для: Даня")
        // Participant identity is rendered before Room emits the exercise plan. Wait for
        // that independent query before scrolling to the conditionally inserted action.
        waitForText("План: упражнение 1 из 2")
        compose.onNodeWithText("Цель: 3 подхода по 8").assertExists()
        compose.onNodeWithTag("exercise-log-list").performScrollToNode(hasText("Упражнение выполнено, дальше"))
        compose.onNodeWithText("Упражнение выполнено, дальше").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Вес, кг")).performScrollTo().performTextReplacement("41")
        compose.onNode(hasSetTextAction() and hasText("Повторы")).performTextReplacement("6")
        compose.onNodeWithText("Записать · Даня").performScrollTo().assertIsEnabled().assertIsDisplayed()
        capture("guided-before-save-320dp-font130")
        compose.onNodeWithText("Записать · Даня").performClick()
        try {
            // A semantics read drains pending Main/Room continuations in Robolectric. Polling
            // only the database leaves the click's main-thread coroutine queued indefinitely.
            waitForText("Даня: 41 × 6 записано")
        } catch (failure: Throwable) {
            capture("guided-save-failure-320dp-font130")
            File("build/ui-renders/guided-save-semantics.txt").writeText(compose.onRoot().printToString())
            throw failure
        }
        runBlocking(Dispatchers.IO) {
            val id = container.database.workoutDao().getActiveOnce(1)!!.id
            assertThat(container.database.workoutSetDao().getForWorkoutOnce(id)).hasSize(1)
        }
        File("build/ui-renders/guided-before-completion-semantics.txt").writeText(compose.onRoot().printToString())
        try {
            // Scroll the lazy container to discover virtualized rows; performScrollTo on a
            // text node only works while that row is already composed in the viewport.
            compose.onNodeWithTag("exercise-log-list").performScrollToNode(hasText("Упражнение выполнено, дальше"))
            compose.onNodeWithText("Упражнение выполнено, дальше").assertIsEnabled().assertIsDisplayed()
            File("build/ui-renders/guided-completion-semantics.txt").writeText(compose.onRoot().printToString())
            capture("guided-exercise-320dp-font130")
            compose.onNodeWithText("Упражнение выполнено, дальше").performClick()
            waitForText("Тяга блока")
        } catch (failure: Throwable) {
            capture("guided-completion-failure-320dp-font130")
            File("build/ui-renders/guided-completion-failure-semantics.txt").writeText(compose.onRoot().printToString())
            throw failure
        }
        waitForText("План: упражнение 2 из 2")
        runBlocking(Dispatchers.IO) {
            val mine = container.database.workoutDao().getActiveOnce(1)!!.id
            val friend = container.database.workoutDao().getActiveOnce(friendId)!!.id
            val myPlan = container.workoutRepository.observePlan(mine).first()
            assertThat(myPlan.first().completedAt).isNotNull()
            assertThat(myPlan.last().exerciseId).isEqualTo(secondId)
            assertThat(myPlan.last().completedAt).isNull()
            assertThat(container.workoutRepository.observePlan(friend).first().all { it.completedAt == null }).isTrue()
            val set = container.database.workoutSetDao().getForWorkoutOnce(mine).single()
            assertThat(set.weightKg).isEqualTo(41.0)
            assertThat(set.reps).isEqualTo(6)
            assertThat(container.database.workoutSetDao().getForWorkoutOnce(friend)).isEmpty()
        }
    }

    @Test fun saveFriendsWorkoutAsProgram_usesWorkoutOwnerEvenWithDifferentGlobalProfile() {
        val friendWorkoutId = runBlocking(Dispatchers.IO) {
            val id = container.workoutRepository.startWorkout(athleteId = friendId)
            container.workoutRepository.planExercise(id, exerciseId)
            id
        }
        render { TemplatesScreen(onBack = {}, onOpenWorkout = {}, sourceWorkoutId = friendWorkoutId) }
        waitForText("Профиль: Миша")
        compose.onNodeWithText("Сохранить", substring = false).performClick()
        waitForText("Программа сохранена. Можно уточнить ориентиры.")
        runBlocking(Dispatchers.IO) {
            assertThat(container.templateRepository.observeTemplates(friendId).first()).hasSize(1)
            assertThat(container.templateRepository.observeTemplates(1).first()).isEmpty()
            assertThat(container.profiles.activeId.value).isEqualTo(1)
        }
    }

    @Test fun switchingPeopleInAQueuedGroupOpensEachPersonsPendingExercise() {
        val (myFirst, friendFirst) = runBlocking(Dispatchers.IO) {
            val previous = container.rollingWorkouts.start(listOf(friendId)).single()
            val initial = container.workoutRepository.observePlan(previous.id).first().first()
            container.workoutRepository.addSet(previous.id, initial.exerciseId, 25.0, 8)
            container.workoutRepository.finishWorkout(previous.id, null)
            val group = container.rollingWorkouts.start(listOf(1L, friendId))
            val mine = container.workoutRepository.observePlan(group.first().id).first().first().exercise
            val friend = container.workoutRepository.observePlan(group.last().id).first().first().exercise
            assertThat(friend.id).isNotEqualTo(mine.id)
            mine to friend
        }
        render { AppRoot() }
        waitForText("Продолжить")
        compose.onNodeWithText("Продолжить").performClick()
        waitForText("Следующее: ${myFirst.name}")
        compose.onNodeWithText("Следующее: ${myFirst.name}").performScrollTo().performClick()
        waitForText("Подход для: Даня")
        compose.onNodeWithText("Миша", substring = false).performScrollTo().performClick()
        waitForText("Подход для: Миша")
        waitForText(friendFirst.name)
        compose.onNodeWithTag("exercise-log-list").performScrollToKey("input")
        compose.onNodeWithText("Записать · Миша").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            runBlocking(Dispatchers.IO) {
                val friendIdNow = container.database.workoutDao().getActiveOnce(friendId)!!.id
                container.database.workoutSetDao().getForWorkoutOnce(friendIdNow).singleOrNull()?.exerciseId == friendFirst.id
            }
        }
    }

    @Test fun exercise_preservesDrafts_switchesAfterSave_andUndoTargetsOriginalAthlete() {
        val members = runBlocking(Dispatchers.IO) {
            container.workoutRepository.startGroupWorkout(listOf(1, friendId, otherId))
        }
        val myWorkoutId = members.first { it.athleteId == 1L }.id
        val friendsWorkoutId = members.first { it.athleteId == friendId }.id
        render { ExerciseLogScreen(myWorkoutId, exerciseId, onBack = {}) }
        waitForText("Подход для: Даня")
        compose.onNode(hasSetTextAction() and hasText("Вес, кг")).performScrollTo().performTextReplacement("37,5")
        compose.onNode(hasSetTextAction() and hasText("Повторы")).performTextReplacement("7")
        compose.onNodeWithText("Миша", substring = false).performScrollTo().performClick()
        waitForText("Подход для: Миша")
        compose.onNode(hasSetTextAction() and hasText("Вес, кг")).performScrollTo().performTextReplacement("22,5")
        compose.onNodeWithText("Даня", substring = false).performScrollTo().performClick()
        waitForText("Подход для: Даня")
        compose.onNode(hasSetTextAction() and hasText("37,5")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("7")).assertExists()
        compose.onNodeWithText("Записать · Даня").performScrollTo().assertIsDisplayed()
        capture("exercise-320dp-font130")
        compose.onNodeWithText("Записать и следующий").performScrollTo().performClick()
        waitForText("Подход для: Миша")
        compose.onNode(hasSetTextAction() and hasText("22,5")).assertExists()
        waitForText("Отменить")
        compose.onNodeWithText("Отменить", substring = false).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking(Dispatchers.IO) { container.database.workoutSetDao().getForWorkoutOnce(myWorkoutId).isEmpty() }
        }
        runBlocking(Dispatchers.IO) {
            assertThat(container.database.workoutSetDao().getForWorkoutOnce(friendsWorkoutId)).isEmpty()
        }
    }
}
