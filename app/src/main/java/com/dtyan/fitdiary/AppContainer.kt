package com.dtyan.fitdiary

import android.content.Context
import com.dtyan.fitdiary.data.PhotoStore
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.ai.NutritionEstimator
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.repo.ExerciseRepository
import com.dtyan.fitdiary.data.repo.ProfileRepository
import com.dtyan.fitdiary.data.repo.MeasurementRepository
import com.dtyan.fitdiary.data.repo.NutritionRepository
import com.dtyan.fitdiary.data.repo.StatsRepository
import com.dtyan.fitdiary.data.repo.WorkoutRepository
import com.dtyan.fitdiary.data.repo.RollingWorkoutRepository
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import com.dtyan.fitdiary.data.repo.TemplateRepository
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.data.repo.AndroidActivityClock
import com.dtyan.fitdiary.data.update.AppUpdater
import com.dtyan.fitdiary.export.EstimateExchange
import com.dtyan.fitdiary.export.BackupManager
import com.dtyan.fitdiary.data.sync.DiarySync

/** Ручной DI-контейнер приложения. */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val database: AppDatabase = AppDatabase.build(appContext)
    val profiles = ProfileRepository(appContext, database.athleteDao())
    val settings: SettingsStore = SettingsStore(appContext, profiles.activeId)
    val photoStore: PhotoStore = PhotoStore(appContext)
    val mealMediaStore = MealMediaStore(appContext)
    val updater = AppUpdater(appContext)
    val templateRepository = TemplateRepository(database, profiles.activeId)
    val activityRepository = ActivityRepository(database, profiles.activeId, AndroidActivityClock(appContext))
    val planBundles = PlanBundleRepository(database, templateRepository, activityRepository)
    val rollingWorkouts = RollingWorkoutRepository(database, settings)

    val workoutRepository = WorkoutRepository(
        workoutDao = database.workoutDao(),
        setDao = database.workoutSetDao(),
        weightDao = database.weightDao(),
        activeAthleteId = profiles.activeId,
    )
    val exerciseRepository = ExerciseRepository(
        exerciseDao = database.exerciseDao(),
        setDao = database.workoutSetDao(),
        activeAthleteId = profiles.activeId,
        settings = settings,
        athleteDao = database.athleteDao(),
    )
    val nutritionRepository = NutritionRepository(mealDao = database.mealDao(), activeAthleteId = profiles.activeId, database = database, mediaStore = mealMediaStore)
    val measurementRepository = MeasurementRepository(dao = database.measurementDao(), activeAthleteId = profiles.activeId)
    val statsRepository = StatsRepository(
        workoutDao = database.workoutDao(),
        setDao = database.workoutSetDao(),
        weightDao = database.weightDao(),
        activeAthleteId = profiles.activeId,
    )

    /** Расчёт КБЖУ через ИИ (настройки читаются при каждом запросе) и файл-обмен для ручного расчёта. */
    val nutritionEstimator = NutritionEstimator(settings = { settings.settings.value })
    val estimateExchange = EstimateExchange(appContext, { settings.diaryId }, { profiles.activeId.value })
    val backupManager = BackupManager(appContext, database, settings)
    val diarySync = DiarySync(appContext, database, backupManager, settings, plans = planBundles)
}

/** Доступ к контейнеру из Compose/классов по Context. */
val Context.appContainer: AppContainer
    get() = (applicationContext as FitDiaryApp).container
