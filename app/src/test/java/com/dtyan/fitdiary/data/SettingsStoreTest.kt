package com.dtyan.fitdiary.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.MainDispatcherRule
import com.dtyan.fitdiary.domain.MeasurementType
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {
    @get:Rule val main = MainDispatcherRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val active = MutableStateFlow(1L)
    private val prefs get() = context.getSharedPreferences("fitdiary_settings", Context.MODE_PRIVATE)

    @Test fun unavailableEquipmentIsPersonalReversibleAndRestored() = runTest {
        val store = SettingsStore(context, active)
        store.setEquipmentUnavailable(1, 31, true)
        store.setEquipmentUnavailable(1, 35, true)
        store.setEquipmentUnavailable(2, 31, true)
        val backup = store.exportSafeSettings()
        store.setEquipmentUnavailable(1, 31, false)
        assertThat(store.observeUnavailableEquipmentExercises(1).first()).containsExactly(35L)
        assertThat(store.unavailableEquipmentExercises(2)).containsExactly(31L)
        store.restoreSafeSettings(backup)
        assertThat(SettingsStore(context, active).unavailableEquipmentExercises(1)).containsExactly(31L, 35L)
    }

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        active.value = 1L
    }

    @Test fun exerciseRatingsStayWithOwnerAndNotifySyncEvenWhenAnotherProfileIsActive() = runTest {
        val store = SettingsStore(context, active)
        val oldBackup = store.exportSafeSettings()
        val observed = mutableListOf<Map<Long, Int>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.observeExerciseRatings(1).collect { observed.add(it) }
        }
        active.value = 2L
        val revision = store.exerciseRatingsRevision.value
        store.setExerciseRating(1, 20, 2)
        store.setExerciseRating(1, 20, 2)
        assertThat(store.exerciseRatingsRevision.value).isEqualTo(revision + 1)
        store.setExerciseRating(2, 20, 5)
        store.setExerciseRating(1, 15, 4)
        val backup = store.exportSafeSettings()
        assertThat(Json.parseToJsonElement(backup).jsonObject["athlete.1.exerciseRatings"])
            .isEqualTo(JsonPrimitive("15:4,20:2"))
        assertThat(SettingsStore(context, active).exerciseRatings(2)).containsExactly(20L, 5)

        store.setExerciseRating(1, 15, null)
        store.setExerciseRating(1, 20, null)
        assertThat(prefs.contains("athlete.1.exerciseRatings")).isFalse()
        store.restoreSafeSettings(backup)
        assertThat(store.exerciseRatings(1)).containsExactly(15L, 4, 20L, 2)
        assertThat(store.exerciseRatings(2)).containsExactly(20L, 5)
        store.restoreSafeSettings(oldBackup)
        assertThat(store.exerciseRatings(2)).isEmpty()
        assertThat(observed).containsExactly(emptyMap<Long, Int>(), mapOf(20L to 2), mapOf(20L to 2, 15L to 4),
            mapOf(20L to 2), emptyMap<Long, Int>(), mapOf(15L to 4, 20L to 2), emptyMap<Long, Int>()).inOrder()
    }

    @Test fun invalidExerciseRatingsCannotChangeSettings() = runTest {
        val store = SettingsStore(context, active)
        store.setExerciseRating(2, 20, 3)
        val before = prefs.all.toMap()
        for ((owner, id, stars) in listOf(Triple(0L, 20L, 1), Triple(2L, -1L, 2), Triple(2L, 20L, 0), Triple(2L, 20L, 6))) {
            assertThat(runCatching { store.setExerciseRating(owner, id, stars) }.isFailure).isTrue()
        }
        val valid = Json.parseToJsonElement(store.exportSafeSettings()).jsonObject
        val malformed = listOf("", "0:1", "+1:2", "01:3", "1:0", "1:6", "1:05", "1:2,1:3", "1:2,", ",1:1",
            "1: 2", "1:3:4", "9223372036854775808:5", "1".repeat(100_001))
        for (value in malformed.map { JsonPrimitive(it) } + listOf(JsonNull, JsonPrimitive(4))) {
            val invalid = buildJsonObject { valid.forEach { (k, v) -> put(k, v) }; put("athlete.2.exerciseRatings", value) }
            assertThat(runCatching { store.restoreSafeSettings(invalid.toString()) }.isFailure).isTrue()
        }
        assertThat(prefs.all).isEqualTo(before)
        assertThat(store.exerciseRatings(2)).containsExactly(20L, 3)
    }

    @Test
    fun legacyPreferencesRemainWithOriginalProfileAndAreNeverInheritedByFriend() = runTest {
        prefs.edit()
            .putInt("calorieGoal", 1875)
            .putInt("proteinGoalG", 125)
            .putString("trackedMeasurements", "WAIST,CHEST")
            .putBoolean("measurementReminderEnabled", false)
            .putInt("measurementReminderDays", 7)
            .putInt("measurementReminderHour", 9)
            .putLong("measurementReminderSinceDay", 20100)
            .commit()
        val store = SettingsStore(context, active)
        runCurrent()
        val legacy = store.settingsFor(1L)
        assertThat(legacy.calorieGoal).isEqualTo(1875)
        assertThat(legacy.proteinGoalG).isEqualTo(125)
        assertThat(legacy.trackedMeasurements).containsExactly(MeasurementType.WAIST, MeasurementType.CHEST)
        assertThat(legacy.measurementReminderEnabled).isFalse()
        assertThat(legacy.measurementReminderDays).isEqualTo(7)
        assertThat(legacy.measurementReminderHour).isEqualTo(9)
        assertThat(legacy.measurementReminderSinceDay).isEqualTo(20100L)

        active.value = 2L
        runCurrent()
        assertThat(store.settings.value.calorieGoal).isEqualTo(SettingsStore.Settings().calorieGoal)
        assertThat(store.settings.value.proteinGoalG).isEqualTo(SettingsStore.Settings().proteinGoalG)
        assertThat(store.settings.value.measurementReminderEnabled).isTrue()
        store.update { it.copy(calorieGoal = 3100) }
        assertThat(store.settingsFor(1L)).isEqualTo(legacy)
        active.value = 1L
        runCurrent()
        store.update { it.copy(calorieGoal = 1950) }
        assertThat(prefs.getInt("athlete.1.calorieGoal", -1)).isEqualTo(1950)
        assertThat(prefs.getInt("calorieGoal", -1)).isEqualTo(1875)
        assertThat(store.settingsFor(2L).calorieGoal).isEqualTo(3100)
    }

    @Test
    fun immediateProfileSwitchUsesNewOwnersSettingsBeforeCollectorRuns() = runTest {
        val store = SettingsStore(context, active)
        runCurrent()
        store.update { it.copy(calorieGoal = 1800, proteinGoalG = 100) }
        active.value = 2L
        // Intentionally do not advance the active-profile flow collector here.
        store.update { it.copy(proteinGoalG = 190) }
        assertThat(store.settingsFor(2L).calorieGoal).isEqualTo(2200)
        assertThat(store.settingsFor(2L).proteinGoalG).isEqualTo(190)
        assertThat(store.settingsFor(1L).calorieGoal).isEqualTo(1800)
        assertThat(store.settingsFor(1L).proteinGoalG).isEqualTo(100)
        runCurrent()
        assertThat(store.settings.value).isEqualTo(store.settingsFor(2L))
        active.value = 1L
        runCurrent()
        assertThat(store.settings.value.calorieGoal).isEqualTo(1800)
    }

    @Test
    fun dailyPushUpGoalsStayWithExplicitOwnerAcrossSwitchesRestartAndUnrelatedUpdates() = runTest {
        val store = SettingsStore(context, active)
        val firstValues = mutableListOf<Int?>()
        val friendValues = mutableListOf<Int?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.observePushUpDailyGoal(1).collect { firstValues.add(it) }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.observePushUpDailyGoal(2).collect { friendValues.add(it) }
        }
        assertThat(store.settingsFor(1).pushUpDailyGoal).isNull()
        assertThat(store.settingsFor(2).pushUpDailyGoal).isNull()
        store.setPushUpDailyGoal(50, 1)
        active.value = 2L
        // A pending save for the first owner must not follow the selected profile.
        store.setPushUpDailyGoal(60, 1)
        store.setPushUpDailyGoal(100_000, 2)
        store.update { it.copy(calorieGoal = 1900) }
        runCurrent()
        assertThat(firstValues).containsExactly(null, 50, 60).inOrder()
        assertThat(friendValues).containsExactly(null, 100_000).inOrder()
        assertThat(store.settings.value.pushUpDailyGoal).isEqualTo(100_000)
        assertThat(store.settingsFor(1).pushUpDailyGoal).isEqualTo(60)

        val restarted = SettingsStore(context, active)
        assertThat(restarted.observePushUpDailyGoal(1).first()).isEqualTo(60)
        assertThat(restarted.observePushUpDailyGoal(2).first()).isEqualTo(100_000)
        restarted.setPushUpDailyGoal(null, 1)
        assertThat(restarted.observePushUpDailyGoal(1).first()).isNull()
        assertThat(restarted.observePushUpDailyGoal(2).first()).isEqualTo(100_000)
        assertThat(prefs.contains("athlete.1.pushUpDailyGoal")).isFalse()
        assertThat(prefs.getInt("athlete.2.calorieGoal", 0)).isEqualTo(1900)
        assertThat(SettingsStore(context).settingsFor(1).pushUpDailyGoal).isNull()
    }

    @Test
    fun dailyPushUpGoalBoundsAndOwnersAreValidatedBeforeWriting() = runTest {
        val store = SettingsStore(context, active)
        store.setPushUpDailyGoal(1, 1)
        assertThat(store.observePushUpDailyGoal(1).first()).isEqualTo(1)
        val before = prefs.all.toMap()
        for (goal in listOf(-1, 0, 100_001, Int.MAX_VALUE)) {
            assertThat(runCatching { store.setPushUpDailyGoal(goal, 1) }.isFailure).isTrue()
            assertThat(prefs.all).isEqualTo(before)
            assertThat(store.observePushUpDailyGoal(1).first()).isEqualTo(1)
        }
        for (owner in listOf(-1L, 0L)) {
            assertThat(runCatching { store.setPushUpDailyGoal(50, owner) }.isFailure).isTrue()
            assertThat(runCatching { store.observePushUpDailyGoal(owner) }.isFailure).isTrue()
            assertThat(prefs.all).isEqualTo(before)
        }
    }

    @Test
    fun oldBackupWithoutDailyGoalsClearsAllProfilesAndNotifiesObservers() = runTest {
        val store = SettingsStore(context, active)
        val backup = store.exportSafeSettings()
        assertThat(backup).doesNotContain("pushUpDailyGoal")
        val observed = mutableListOf<Int?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.observePushUpDailyGoal(1).collect { observed.add(it) }
        }
        store.setPushUpDailyGoal(40, 1)
        store.setPushUpDailyGoal(90, 2)
        store.restoreSafeSettings(backup)
        assertThat(observed).containsExactly(null, 40, null).inOrder()
        assertThat(store.observePushUpDailyGoal(1).first()).isNull()
        assertThat(store.observePushUpDailyGoal(2).first()).isNull()
        assertThat(store.settings.value.pushUpDailyGoal).isNull()
        assertThat(SettingsStore(context).settingsFor(2).pushUpDailyGoal).isNull()
    }

    @Test
    fun safeBackupRoundTripsAllProfilesAndDiaryIdentityWithoutAnyAiConnectionData() = runTest {
        val store = SettingsStore(context, active)
        runCurrent()
        store.update { it.copy(calorieGoal = 1800, trackedMeasurements = setOf(MeasurementType.WAIST),
            pushUpDailyGoal = 75,
            aiApiKey = "test-source-secret", aiBaseUrl = "https://source.example.test/private", aiModel = "private-source-model",
            measurementReminderSinceDay = 20001L) }
        active.value = 2L
        store.update { it.copy(calorieGoal = 3300, proteinGoalG = 190,
            pushUpDailyGoal = 150,
            trackedMeasurements = setOf(MeasurementType.CHEST, MeasurementType.BICEPS_R),
            measurementReminderDays = 5, measurementReminderHour = 8, measurementReminderSinceDay = 20002L) }
        // Historical or unexpected secret names also must never enter the allow-listed export.
        prefs.edit().putString("athlete.2.aiApiKey", "test-profile-secret").putString("customSecret", "test-other-secret").commit()
        val expectedOne = store.settingsFor(1L)
        val expectedTwo = store.settingsFor(2L)
        val originalDiary = store.diaryId
        val backup = store.exportSafeSettings()
        val exported = Json.parseToJsonElement(backup).jsonObject
        assertThat(exported.keys).doesNotContain("aiApiKey")
        assertThat(exported.keys).doesNotContain("aiBaseUrl")
        assertThat(exported.keys).doesNotContain("aiModel")
        assertThat(exported.keys).doesNotContain("athlete.2.aiApiKey")
        assertThat(exported.keys).doesNotContain("customSecret")
        assertThat(backup).doesNotContain("test-source-secret")
        assertThat(backup).doesNotContain("source.example.test")
        assertThat(backup).doesNotContain("private-source-model")

        active.value = 1L
        store.update { it.copy(calorieGoal = 999, aiApiKey = "test-destination-secret",
            pushUpDailyGoal = null,
            aiBaseUrl = "https://destination.example.test/private", aiModel = "destination-model") }
        prefs.edit().putString("diaryId", UUID.randomUUID().toString()).putInt("athlete.3.calorieGoal", 4444).commit()
        store.restoreSafeSettings(backup)
        runCurrent()
        assertThat(store.diaryId).isEqualTo(originalDiary)
        assertThat(store.settingsFor(1L).calorieGoal).isEqualTo(expectedOne.calorieGoal)
        assertThat(store.settingsFor(1L).trackedMeasurements).isEqualTo(expectedOne.trackedMeasurements)
        assertThat(store.settingsFor(1L).measurementReminderSinceDay).isEqualTo(20001L)
        assertThat(store.settingsFor(2L).calorieGoal).isEqualTo(expectedTwo.calorieGoal)
        assertThat(store.settingsFor(2L).proteinGoalG).isEqualTo(190)
        assertThat(store.settingsFor(2L).trackedMeasurements).isEqualTo(expectedTwo.trackedMeasurements)
        assertThat(store.settingsFor(2L).measurementReminderSinceDay).isEqualTo(20002L)
        assertThat(store.settingsFor(1L).pushUpDailyGoal).isEqualTo(75)
        assertThat(store.observePushUpDailyGoal(1L).first()).isEqualTo(75)
        assertThat(store.settingsFor(2L).pushUpDailyGoal).isEqualTo(150)
        assertThat(store.observePushUpDailyGoal(2L).first()).isEqualTo(150)
        assertThat(prefs.contains("athlete.3.calorieGoal")).isFalse()
        assertThat(store.settings.value.aiApiKey).isEqualTo("test-destination-secret")
        assertThat(store.settings.value.aiBaseUrl).isEqualTo("https://destination.example.test/private")
        assertThat(store.settings.value.aiModel).isEqualTo("destination-model")
        assertThat(store.exportSafeSettings()).isEqualTo(backup)
    }

    @Test
    fun invalidRestoreNeverPartiallyMutatesPreferencesOrState() = runTest {
        val store = SettingsStore(context, active)
        runCurrent()
        store.update { it.copy(calorieGoal = 2000, aiApiKey = "test-unchanged-secret", pushUpDailyGoal = 25) }
        val valid = Json.parseToJsonElement(store.exportSafeSettings()).jsonObject
        val beforePrefs = prefs.all.toMap()
        val beforeState = store.settings.value
        val invalidValues: List<Pair<String, JsonElement>> = listOf(
            "athlete.1.calorieGoal" to JsonPrimitive(-1),
            "athlete.1.measurementReminderDays" to JsonPrimitive(0),
            "athlete.1.measurementReminderHour" to JsonPrimitive(24),
            "athlete.1.proteinGoalG" to JsonPrimitive("100"),
            "athlete.1.pushUpDailyGoal" to JsonPrimitive(0),
            "athlete.1.pushUpDailyGoal" to JsonPrimitive(-1),
            "athlete.1.pushUpDailyGoal" to JsonPrimitive(100_001),
            "athlete.1.pushUpDailyGoal" to JsonPrimitive("50"),
            "athlete.1.pushUpDailyGoal" to JsonPrimitive(1.5),
            "athlete.1.pushUpDailyGoal" to JsonPrimitive(true),
            "athlete.1.pushUpDailyGoal" to JsonNull,
            "athlete.0.pushUpDailyGoal" to JsonPrimitive(50),
            "athlete.9223372036854775808.pushUpDailyGoal" to JsonPrimitive(50),
            "pushUpDailyGoal" to JsonPrimitive(50),
            "exerciseRatings" to JsonPrimitive("1:5"),
            "athlete.0.exerciseRatings" to JsonPrimitive("1:5"),
            "athlete.01.exerciseRatings" to JsonPrimitive("1:5"),
            "athlete.9223372036854775808.exerciseRatings" to JsonPrimitive("1:5"),
            "athlete.1.trackedMeasurements" to JsonPrimitive("UNKNOWN_ZONE"),
            "diaryId" to JsonPrimitive("not-a-uuid"),
            "aiApiKey" to JsonPrimitive("untrusted-secret"),
            "unrecognized" to JsonPrimitive(1),
        )
        for ((key, value) in invalidValues) {
            val invalid = buildJsonObject { valid.forEach { (k, v) -> put(k, v) }; put(key, value) }.toString()
            assertThat(runCatching { store.restoreSafeSettings(invalid) }.isFailure).isTrue()
            assertThat(prefs.all).isEqualTo(beforePrefs)
            assertThat(store.settings.value).isEqualTo(beforeState)
            assertThat(store.observePushUpDailyGoal(1L).first()).isEqualTo(25)
        }
    }

    @Test
    fun invalidUpdateIsRejectedBeforeAnyPreferenceOrStateChange() = runTest {
        val store = SettingsStore(context, active)
        runCurrent()
        store.update { it.copy(calorieGoal = 2000) }
        val beforePrefs = prefs.all.toMap()
        val beforeState = store.settings.value
        val invalid: List<(SettingsStore.Settings) -> SettingsStore.Settings> = listOf(
            { it.copy(calorieGoal = -1) },
            { it.copy(proteinGoalG = -1) },
            { it.copy(measurementReminderDays = 0) },
            { it.copy(measurementReminderHour = 24) },
            { it.copy(pushUpDailyGoal = 0) },
            { it.copy(pushUpDailyGoal = 100_001) },
        )
        for (transform in invalid) {
            assertThat(runCatching { store.update(transform) }.isFailure).isTrue()
            assertThat(prefs.all).isEqualTo(beforePrefs)
            assertThat(store.settings.value).isEqualTo(beforeState)
        }
    }

    @Test
    fun manualWeightStepsPersistOnDeviceButStayOutOfBackups() = runTest {
        val store = SettingsStore(context, MutableStateFlow(1L))
        assertThat(store.isWeightStepManual(7)).isFalse()
        store.markWeightStepManual(7)
        store.markWeightStepManual(3)
        store.markWeightStepManual(7)
        val reopened = SettingsStore(context, MutableStateFlow(1L))
        assertThat(reopened.isWeightStepManual(7)).isTrue()
        assertThat(reopened.isWeightStepManual(3)).isTrue()
        assertThat(reopened.isWeightStepManual(5)).isFalse()
        assertThat(reopened.exportSafeSettings()).doesNotContain("manualWeightSteps")
        reopened.restoreSafeSettings(reopened.exportSafeSettings())
        assertThat(reopened.isWeightStepManual(7)).isTrue()
    }
}
