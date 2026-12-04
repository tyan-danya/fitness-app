package com.dtyan.fitdiary.data.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.dtyan.fitdiary.domain.MealType
import com.dtyan.fitdiary.domain.MeasurementType
import com.dtyan.fitdiary.domain.WorkoutKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import org.robolectric.RobolectricTestRunner

/**
 * Тесты миграций 1→2 … 10→11 (каждый Room-тест доводит файл до текущей версии 11).
 *
 * MigrationTestHelper под Robolectric не работает: AGP не кладёт assets
 * test-sourceSet-а в android_merged_assets / apk-for-local-test, поэтому
 * helper не находит "com.dtyan.fitdiary.data.db.AppDatabase/1.json".
 * Вместо него — fallback: БД версии 1 собирается вручную (CREATE TABLE
 * дословно из app/schemas/.../1.json) на FrameworkSQLiteOpenHelperFactory,
 * затем прогоняется настоящая AppDatabase.MIGRATION_1_2.
 *
 * Валидация схемы двухслойная:
 *  - migrate_...: MIGRATION_1_2.migrate(db) напрямую + PRAGMA table_info + SELECT;
 *  - roomOpens_...: тот же v1-файл открывает настоящая Room с addMigrations.
 *    room_master_table в файле нет, поэтому Room после миграции выполняет
 *    сгенерированный onValidateSchema (строгая сверка со схемой версии 2 —
 *    эквивалент runMigrationsAndValidate), а данные читаются типизированными DAO.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    private companion object {
        const val TEST_DB = "migration-test.db"

        /** createSql дословно из app/schemas/com.dtyan.fitdiary.data.db.AppDatabase/1.json. */
        val V1_SCHEMA_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `exercises` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `muscleGroup` TEXT NOT NULL, `isCustom` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `workouts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER, `bodyWeightKg` REAL, `note` TEXT)",
            "CREATE TABLE IF NOT EXISTS `workout_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `workoutId` INTEGER NOT NULL, `exerciseId` INTEGER NOT NULL, `setIndex` INTEGER NOT NULL, `weightKg` REAL NOT NULL, `reps` INTEGER NOT NULL, `completedAt` INTEGER NOT NULL, FOREIGN KEY(`workoutId`) REFERENCES `workouts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`exerciseId`) REFERENCES `exercises`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
            "CREATE INDEX IF NOT EXISTS `index_workout_sets_workoutId` ON `workout_sets` (`workoutId`)",
            "CREATE INDEX IF NOT EXISTS `index_workout_sets_exerciseId` ON `workout_sets` (`exerciseId`)",
            "CREATE TABLE IF NOT EXISTS `meals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `epochDay` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `name` TEXT NOT NULL, `calories` INTEGER NOT NULL, `proteinG` REAL NOT NULL, `fatG` REAL NOT NULL, `carbsG` REAL NOT NULL)",
            "CREATE INDEX IF NOT EXISTS `index_meals_epochDay` ON `meals` (`epochDay`)",
            "CREATE TABLE IF NOT EXISTS `weight_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `weightKg` REAL NOT NULL, `fromWorkout` INTEGER NOT NULL)",
        )
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val openHelpers = mutableListOf<SupportSQLiteOpenHelper>()

    @After
    fun tearDown() {
        openHelpers.forEach { it.close() }
    }

    /**
     * Создаёт файл БД версии 1 и наполняет данными «до обновления»:
     * два сидовых упражнения, кастомное, кастомное с сидовым именем,
     * завершённая тренировка с подходом и приём пищи.
     */
    private fun createV1DatabaseWithData(): SupportSQLiteDatabase {
        context.deleteDatabase(TEST_DB)
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(TEST_DB)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    V1_SCHEMA_SQL.forEach(db::execSQL)
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    error("В тесте версия фиксирована: $oldVersion→$newVersion не ожидается")
                }
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        openHelpers += helper
        return helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO exercises (id, name, muscleGroup, isCustom, isArchived) VALUES (1, ?, ?, 0, 0)",
                arrayOf<Any>("Жим ногами", "Ноги"),
            )
            execSQL(
                "INSERT INTO exercises (id, name, muscleGroup, isCustom, isArchived) VALUES (2, ?, ?, 0, 0)",
                arrayOf<Any>("Тяга верхнего блока", "Спина"),
            )
            execSQL(
                "INSERT INTO exercises (id, name, muscleGroup, isCustom, isArchived) VALUES (3, ?, ?, 1, 0)",
                arrayOf<Any>("Моя тяга", "Спина"),
            )
            // Кастомное с «сидовым» именем — backfill не должен его трогать (WHERE isCustom = 0).
            execSQL(
                "INSERT INTO exercises (id, name, muscleGroup, isCustom, isArchived) VALUES (4, ?, ?, 1, 0)",
                arrayOf<Any>("Жим ногами", "Ноги"),
            )
            execSQL("INSERT INTO workouts (id, startedAt, endedAt, bodyWeightKg, note) VALUES (1, 1000, 5000, 82.5, NULL)")
            execSQL("INSERT INTO workout_sets (id, workoutId, exerciseId, setIndex, weightKg, reps, completedAt) VALUES (1, 1, 1, 1, 100.0, 5, 1500)")
            execSQL(
                "INSERT INTO meals (id, epochDay, timestamp, name, calories, proteinG, fatG, carbsG) VALUES (1, 20000, 123456, ?, 650, 45.0, 20.0, 10.0)",
                arrayOf<Any>("Курица"),
            )
        }
    }

    /** Строка PRAGMA table_info: тип, NOT NULL, значение по умолчанию. */
    private data class ColumnInfo(val type: String, val notNull: Boolean, val default: String?)

    private fun SupportSQLiteDatabase.tableInfo(table: String): Map<String, ColumnInfo> =
        query("PRAGMA table_info(`$table`)").use { c ->
            buildMap {
                while (c.moveToNext()) {
                    put(
                        c.getString(c.getColumnIndexOrThrow("name")),
                        ColumnInfo(
                            type = c.getString(c.getColumnIndexOrThrow("type")),
                            notNull = c.getInt(c.getColumnIndexOrThrow("notnull")) == 1,
                            default = c.getColumnIndexOrThrow("dflt_value")
                                .let { if (c.isNull(it)) null else c.getString(it) },
                        ),
                    )
                }
            }
        }

    private fun SupportSQLiteDatabase.exerciseRow(id: Long): Pair<String, String?> =
        query("SELECT equipment, photoPath FROM exercises WHERE id = $id").use { c ->
            assertThat(c.moveToFirst()).isTrue()
            c.getString(0) to (if (c.isNull(1)) null else c.getString(1))
        }

    @Test
    fun migrate_addsColumns_backfillsSeedEquipment_keepsOldData() {
        val db = createV1DatabaseWithData()
        assertThat(db.tableInfo("exercises")).doesNotContainKey("equipment")

        AppDatabase.MIGRATION_1_2.migrate(db)

        // Схема: новые колонки с правильными типом/NOT NULL/дефолтом.
        val columns = db.tableInfo("exercises")
        val equipment = columns.getValue("equipment")
        assertThat(equipment.type).isEqualTo("TEXT")
        assertThat(equipment.notNull).isTrue()
        assertThat(equipment.default).isEqualTo("'Другое'")
        val photoPath = columns.getValue("photoPath")
        assertThat(photoPath.type).isEqualTo("TEXT")
        assertThat(photoPath.notNull).isFalse()
        assertThat(photoPath.default).isNull()

        // Backfill: сидовые получили вид оборудования из каталога.
        val (legPressEquipment, legPressPhoto) = db.exerciseRow(1)
        assertThat(legPressEquipment).isEqualTo("Тренажёр")
        assertThat(legPressPhoto).isNull()
        assertThat(db.exerciseRow(2).first).isEqualTo("Блок")

        // Кастомные — дефолт «Другое» и без фото, даже если имя совпало с сидовым.
        val (customEquipment, customPhoto) = db.exerciseRow(3)
        assertThat(customEquipment).isEqualTo("Другое")
        assertThat(customPhoto).isNull()
        assertThat(db.exerciseRow(4).first).isEqualTo("Другое")

        // Старые данные пережили миграцию.
        db.query("SELECT workoutId, exerciseId, setIndex, weightKg, reps, completedAt FROM workout_sets").use { c ->
            assertThat(c.count).isEqualTo(1)
            assertThat(c.moveToFirst()).isTrue()
            assertThat(c.getLong(0)).isEqualTo(1L)
            assertThat(c.getLong(1)).isEqualTo(1L)
            assertThat(c.getInt(2)).isEqualTo(1)
            assertThat(c.getDouble(3)).isEqualTo(100.0)
            assertThat(c.getInt(4)).isEqualTo(5)
            assertThat(c.getLong(5)).isEqualTo(1500L)
        }
        db.query("SELECT name, calories, proteinG FROM meals").use { c ->
            assertThat(c.count).isEqualTo(1)
            assertThat(c.moveToFirst()).isTrue()
            assertThat(c.getString(0)).isEqualTo("Курица")
            assertThat(c.getInt(1)).isEqualTo(650)
            assertThat(c.getDouble(2)).isEqualTo(45.0)
        }
        db.query("SELECT startedAt, endedAt, bodyWeightKg FROM workouts").use { c ->
            assertThat(c.count).isEqualTo(1)
            assertThat(c.moveToFirst()).isTrue()
            assertThat(c.getLong(0)).isEqualTo(1000L)
            assertThat(c.getLong(1)).isEqualTo(5000L)
            assertThat(c.getDouble(2)).isEqualTo(82.5)
        }
    }

    @Test
    fun roomOpens_v1File_runsMigration_validatesSchema_andReadsViaDao() = runTest {
        // Файл версии 1 с данными; room_master_table отсутствует, поэтому Room
        // после MIGRATION_1_2 прогонит сгенерированный onValidateSchema —
        // строгую сверку фактической схемы со схемой версии 2.
        createV1DatabaseWithData()
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11)
            .allowMainThreadQueries()
            .build()
        try {
            val legPress = db.exerciseDao().getById(1)!!
            assertThat(legPress.equipment).isEqualTo("Тренажёр")
            assertThat(legPress.photoPath).isNull()
            assertThat(legPress.isCustom).isFalse()

            val custom = db.exerciseDao().getById(3)!!
            assertThat(custom.equipment).isEqualTo("Другое")
            assertThat(custom.photoPath).isNull()

            // Старые данные читаются DAO, включая JOIN с новым photoPath.
            val sets = db.workoutSetDao().getForWorkoutOnce(1)
            assertThat(sets).hasSize(1)
            assertThat(sets.single().weightKg).isEqualTo(100.0)
            assertThat(sets.single().reps).isEqualTo(5)
            assertThat(sets.single().exerciseName).isEqualTo("Жим ногами")
            assertThat(sets.single().photoPath).isNull()

            val meals = db.mealDao().getForDayOnce(20000)
            assertThat(meals).hasSize(1)
            assertThat(meals.single().name).isEqualTo("Курица")
            assertThat(meals.single().calories).isEqualTo(650)
            // v3: тип восстановлен по часу timestamp, новые поля пустые, флаг расчёта снят
            assertThat(meals.single().mealType).isEqualTo(MealType.forTimestamp(123456L))
            assertThat(meals.single().servingG).isNull()
            assertThat(meals.single().per100).isNull()
            assertThat(meals.single().needsEstimate).isFalse()
        } finally {
            db.close()
        }
    }

    // ---------- 2 → 3: приёмы пищи ----------

    /** Схема версии 2 (после MIGRATION_1_2) — meals не менялась, exercises уже с equipment/photoPath. */
    private fun createV2DatabaseWithMeals(timestamps: List<Long>): SupportSQLiteDatabase {
        context.deleteDatabase(TEST_DB)
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(TEST_DB)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    V1_SCHEMA_SQL.forEach(db::execSQL)
                    db.execSQL("ALTER TABLE exercises ADD COLUMN equipment TEXT NOT NULL DEFAULT 'Другое'")
                    db.execSQL("ALTER TABLE exercises ADD COLUMN photoPath TEXT")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    error("В тесте версия фиксирована: $oldVersion→$newVersion не ожидается")
                }
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        openHelpers += helper
        return helper.writableDatabase.apply {
            timestamps.forEachIndexed { i, ts ->
                execSQL(
                    "INSERT INTO meals (id, epochDay, timestamp, name, calories, proteinG, fatG, carbsG) VALUES (${i + 1}, 20000, $ts, ?, 100, 1.0, 2.0, 3.0)",
                    arrayOf<Any>("Блюдо ${i + 1}"),
                )
            }
        }
    }

    private fun localMillis(hour: Int): Long =
        LocalDate.of(2026, 9, 4).atTime(hour, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun migrate2to3_addsMealColumns_andBackfillsTypeByLocalHour() {
        // 08:30 завтрак, 13:30 обед, 19:30 ужин, 23:30 перекус — в локальной зоне устройства
        val db = createV2DatabaseWithMeals(listOf(localMillis(8), localMillis(13), localMillis(19), localMillis(23)))
        assertThat(db.tableInfo("meals")).doesNotContainKey("mealType")

        AppDatabase.MIGRATION_2_3.migrate(db)

        val columns = db.tableInfo("meals")
        val mealType = columns.getValue("mealType")
        assertThat(mealType.type).isEqualTo("TEXT")
        assertThat(mealType.notNull).isTrue()
        assertThat(mealType.default).isEqualTo("'SNACK'")
        for (nullable in listOf("servingG", "caloriesPer100", "proteinPer100", "fatPer100", "carbsPer100")) {
            val c = columns.getValue(nullable)
            assertThat(c.type).isEqualTo("REAL")
            assertThat(c.notNull).isFalse()
        }
        val needs = columns.getValue("needsEstimate")
        assertThat(needs.type).isEqualTo("INTEGER")
        assertThat(needs.notNull).isTrue()
        assertThat(needs.default).isEqualTo("0")

        db.query("SELECT id, mealType, servingG, needsEstimate, calories FROM meals ORDER BY id").use { c ->
            val types = mutableListOf<String>()
            while (c.moveToNext()) {
                types += c.getString(1)
                assertThat(c.isNull(2)).isTrue()
                assertThat(c.getInt(3)).isEqualTo(0)
                assertThat(c.getInt(4)).isEqualTo(100) // старые данные целы
            }
            assertThat(types).containsExactly("BREAKFAST", "LUNCH", "DINNER", "SNACK").inOrder()
        }
    }

    @Test
    fun roomOpens_v2File_runsMigration2to3_validatesSchema_andReadsViaDao() = runTest {
        createV2DatabaseWithMeals(listOf(localMillis(13)))
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11)
            .allowMainThreadQueries()
            .build()
        try {
            val meal = db.mealDao().getForDayOnce(20000).single()
            assertThat(meal.mealType).isEqualTo(MealType.LUNCH)
            assertThat(meal.needsEstimate).isFalse()
            assertThat(meal.servingG).isNull()

            // Новые DAO-запросы работают на мигрированной схеме
            db.mealDao().setMealType(meal.id, MealType.DINNER)
            assertThat(db.mealDao().getByIds(listOf(meal.id)).single().mealType).isEqualTo(MealType.DINNER)
            assertThat(db.mealDao().getPendingEstimatesOnce()).isEmpty()
        } finally {
            db.close()
        }
    }

    // ---------- 3 → 4: замеры тела ----------

    @Test
    fun migrate3to4_createsMeasurementsTable_withIndices() {
        // Схема v3 = v2 + колонки meals; строим v2 и прогоняем 2→3 настоящей миграцией
        val db = createV2DatabaseWithMeals(listOf(localMillis(13)))
        AppDatabase.MIGRATION_2_3.migrate(db)
        assertThat(db.tableInfo("body_measurements")).isEmpty()

        AppDatabase.MIGRATION_3_4.migrate(db)

        val columns = db.tableInfo("body_measurements")
        assertThat(columns.keys).containsExactly("id", "epochDay", "timestamp", "type", "valueCm", "note")
        assertThat(columns.getValue("type").type).isEqualTo("TEXT")
        assertThat(columns.getValue("type").notNull).isTrue()
        assertThat(columns.getValue("valueCm").type).isEqualTo("REAL")
        assertThat(columns.getValue("note").notNull).isFalse()
        db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'body_measurements'").use { c ->
            val names = mutableListOf<String>()
            while (c.moveToNext()) names += c.getString(0)
            assertThat(names).containsAtLeast("index_body_measurements_epochDay", "index_body_measurements_type")
        }
        // Старые данные целы
        db.query("SELECT COUNT(*) FROM meals").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
    }

    @Test
    fun roomOpens_v2File_runsAllMigrations_andMeasurementDaoWorks() = runTest {
        createV2DatabaseWithMeals(listOf(localMillis(9)))
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11)
            .allowMainThreadQueries()
            .build()
        try {
            // onValidateSchema прошёл — таблица замеров совпала со схемой v4; DAO пишет и читает enum
            assertThat(db.measurementDao().lastEpochDay()).isNull()
            db.measurementDao().insertAll(
                listOf(BodyMeasurement(epochDay = 20100, timestamp = 5L, type = MeasurementType.WAIST, valueCm = 91.5))
            )
            val stored = db.measurementDao().getForType(MeasurementType.WAIST).single()
            assertThat(stored.valueCm).isEqualTo(91.5)
            assertThat(db.measurementDao().lastEpochDay()).isEqualTo(20100L)
            assertThat(db.mealDao().getForDayOnce(20000).single().mealType).isEqualTo(MealType.BREAKFAST)
        } finally {
            db.close()
        }
    }

    @Test
    fun roomOpens_v4File_preservesOwnershipMeasurementsAndRepairsDuplicateIndices() = runTest {
        val old = createV1DatabaseWithData()
        AppDatabase.MIGRATION_1_2.migrate(old)
        AppDatabase.MIGRATION_2_3.migrate(old)
        AppDatabase.MIGRATION_3_4.migrate(old)
        old.execSQL("UPDATE exercises SET photoPath = 'exercise-legacy.jpg' WHERE id = 1")
        old.execSQL("INSERT INTO workout_sets (id, workoutId, exerciseId, setIndex, weightKg, reps, completedAt) VALUES (2, 1, 1, 3, 105.0, 5, 2000), (3, 1, 1, 3, 110.0, 3, 2500)")
        old.execSQL("INSERT INTO weight_entries (id, timestamp, weightKg, fromWorkout) VALUES (1, 5000, 82.5, 1), (2, 5000, 82.5, 0)")
        old.execSQL("INSERT INTO body_measurements (id, epochDay, timestamp, type, valueCm, note) VALUES (1, 20000, 5000, 'WAIST', 91.5, 'Старый замер')")
        old.version = 4
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11)
            .allowMainThreadQueries().build()
        try {
            assertThat(db.athleteDao().getById(1)!!.name).isEqualTo("Я")
            assertThat(db.workoutDao().getById(1)!!.athleteId).isEqualTo(1L)
            assertThat(db.mealDao().getForDayOnce(20000).single().athleteId).isEqualTo(1L)
            assertThat(db.exerciseDao().getById(1)!!.photoPath).isEqualTo("exercise-legacy.jpg")
            assertThat(db.exerciseDao().getById(1)!!.weightStepKg).isEqualTo(2.5)
            val sets = db.workoutSetDao().getForWorkoutOnce(1)
            assertThat(sets.map { it.id }).containsExactly(1L, 2L, 3L).inOrder()
            assertThat(sets.map { it.setIndex }).containsExactly(1, 2, 3).inOrder()
            assertThat(sets.map { it.weightKg }).containsExactly(100.0, 105.0, 110.0).inOrder()
            val weights = db.weightDao().getAllOnce()
            assertThat(weights.first().sourceWorkoutId).isEqualTo(1L)
            assertThat(weights.last().sourceWorkoutId).isNull()
            val measurement = db.measurementDao().getAllOnce().single()
            assertThat(measurement.athleteId).isEqualTo(1L)
            assertThat(measurement.valueCm).isEqualTo(91.5)
            assertThat(measurement.note).isEqualTo("Старый замер")
            assertThat(db.workoutDao().plannedExerciseIds(1)).containsExactly(1L)
        } finally { db.close() }
    }

    @Test
    fun roomOpens_v3File_keepsLegacyHistoryWhenUpgradingThroughV4ToV5() = runTest {
        val old = createV1DatabaseWithData()
        AppDatabase.MIGRATION_1_2.migrate(old)
        AppDatabase.MIGRATION_2_3.migrate(old)
        old.version = 3
        openHelpers.removeAt(openHelpers.lastIndex).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11)
            .allowMainThreadQueries().build()
        try {
            assertThat(db.athleteDao().getActiveOnce().single().id).isEqualTo(1L)
            assertThat(db.workoutDao().getAllFinishedOnce().single().bodyWeightKg).isEqualTo(82.5)
            assertThat(db.mealDao().getForDayOnce(20000).single().name).isEqualTo("Курица")
            assertThat(db.measurementDao().getAllOnce()).isEmpty()
        } finally { db.close() }
    }

    @Test
    fun roomOpens_v5File_preservesIndividualPlansSetsAndPhotosWithoutInventingGoalsOrCompletion() = runTest {
        val old = createV1DatabaseWithData()
        AppDatabase.MIGRATION_1_2.migrate(old)
        AppDatabase.MIGRATION_2_3.migrate(old)
        AppDatabase.MIGRATION_3_4.migrate(old)
        AppDatabase.MIGRATION_4_5.migrate(old)
        old.execSQL("UPDATE exercises SET photoPath = 'exercise-old.jpg', weightStepKg = 1.25 WHERE id = 1")
        old.execSQL("INSERT INTO athletes(id, name, isArchived) VALUES(2, 'Друг', 0)")
        old.execSQL("INSERT INTO workouts(id, startedAt, athleteId, groupSessionId) VALUES(2, 6000, 2, 'old-group')")
        old.execSQL("INSERT INTO workout_exercises(workoutId, exerciseId, position) VALUES(2, 3, 1), (2, 1, 2)")
        old.execSQL("INSERT INTO workout_sets(id, workoutId, exerciseId, setIndex, weightKg, reps, completedAt) VALUES(2, 2, 1, 1, 60.0, 10, 7000)")
        old.version = 5
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).allowMainThreadQueries().build()
        try {
            // Opening via Room also checks every column, index and foreign key in schema 6.
            val plan = db.workoutDao().observePlan(2).first()
            assertThat(plan.map { it.exerciseId }).containsExactly(3L, 1L).inOrder()
            assertThat(plan.map { it.position }).containsExactly(1, 2).inOrder()
            assertThat(plan.map { it.targetSets }).containsExactly(null, null)
            assertThat(plan.map { it.targetReps }).containsExactly(null, null)
            assertThat(plan.map { it.completedAt }).containsExactly(null, null)
            assertThat(plan.map { it.note }).containsExactly(null, null)
            assertThat(plan.map { it.setCount }).containsExactly(0, 1).inOrder()
            assertThat(plan.last().exercise.photoPath).isEqualTo("exercise-old.jpg")
            assertThat(plan.last().exercise.weightStepKg).isEqualTo(1.25)
            assertThat(db.workoutDao().getById(2)!!.athleteId).isEqualTo(2L)
            assertThat(db.workoutDao().getById(2)!!.groupSessionId).isEqualTo("old-group")
            assertThat(db.workoutSetDao().getForWorkoutOnce(2).single().weightKg).isEqualTo(60.0)
            assertThat(db.workoutSetDao().getForWorkoutOnce(1).single().weightKg).isEqualTo(100.0)
            assertThat(db.mealDao().getForDayOnce(20000).single().name).isEqualTo("Курица")
            assertThat(db.templateDao().observeTemplates(1).first()).isEmpty()
            val templateId = db.templateDao().insert(WorkoutTemplate(athleteId = 2, name = "Личный план"))
            db.templateDao().insertItems(listOf(TemplateExercise(templateId, 1, 1)))
            assertThat(db.templateDao().getItems(templateId).single().targetSets).isEqualTo(3)
            assertThat(db.templateDao().observeTemplates(1).first()).isEmpty()
            assertThat(db.templateDao().observeTemplates(2).first().single().name).isEqualTo("Личный план")
        } finally { db.close() }
    }

    @Test
    fun roomOpens_v6File_preservesWorkoutProgramsAndAddsEmptyPersonalActivityTables() = runTest {
        val old = createV1DatabaseWithData()
        AppDatabase.MIGRATION_1_2.migrate(old)
        AppDatabase.MIGRATION_2_3.migrate(old)
        AppDatabase.MIGRATION_3_4.migrate(old)
        AppDatabase.MIGRATION_4_5.migrate(old)
        AppDatabase.MIGRATION_5_6.migrate(old)
        old.execSQL("INSERT INTO athletes(id, name, isArchived) VALUES(2, 'Друг', 0)")
        old.execSQL("INSERT INTO workout_templates(id, athleteId, name) VALUES(1, 2, 'Сохранённый план')")
        old.execSQL("INSERT INTO template_exercises(templateId, exerciseId, position, targetSets, targetReps, note) VALUES(1, 1, 1, 4, 8, 'Подсказка')")
        old.execSQL("UPDATE workout_exercises SET targetSets=4, targetReps=8, completedAt=3000, note='Записанная цель' WHERE workoutId=1")
        old.version = 6
        openHelpers.removeAt(openHelpers.lastIndex).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).allowMainThreadQueries().build()
        try {
            // Real Room validates schema 7, including composite foreign keys and uniqueness.
            assertThat(db.templateDao().getById(1, 2)!!.name).isEqualTo("Сохранённый план")
            assertThat(db.templateDao().getItems(1).single().targetSets).isEqualTo(4)
            assertThat(db.workoutDao().getPlanOnce(1).single().completedAt).isEqualTo(3000L)
            assertThat(db.workoutDao().getPlanOnce(1).single().note).isEqualTo("Записанная цель")
            assertThat(db.workoutSetDao().getForWorkoutOnce(1).single().weightKg).isEqualTo(100.0)
            assertThat(db.mealDao().getForDayOnce(20000).single().name).isEqualTo("Курица")
            assertThat(db.activityDao().getAllDefinitions(1)).isEmpty()
            assertThat(db.activityDao().getAllEntries(1)).isEmpty()
            assertThat(db.activityDao().observeTimers(1).first()).isEmpty()
            assertThat(db.activityDao().observePlans(1).first()).isEmpty()
            val definitionId = db.activityDao().insertDefinition(ActivityDefinition(
                athleteId = 2, key = "synthetic", name = "Активность",
                kind = com.dtyan.fitdiary.domain.ActivityKind.REPS,
                goalMetric = com.dtyan.fitdiary.domain.ActivityMetric.REPS,
                goalsJson = "[4,8]",
            ))
            db.activityDao().insertEntry(ActivityEntry(athleteId = 2, activityId = definitionId,
                epochDay = 20_000, timestamp = 6000, reps = 4, clientToken = "migration-entry"))
            assertThat(db.activityDao().getAllEntries(2).single().reps).isEqualTo(4)
            assertThat(db.activityDao().getAllEntries(1)).isEmpty()
            assertThat(db.workoutDao().getAllFinishedOnce(1)).hasSize(1)
            assertThat(db.workoutDao().getAllFinishedOnce(2)).isEmpty()
        } finally { db.close() }
    }

    // ---------- 7 → 8: личное избранное ----------

    /** Схема v7 настоящими миграциями 1→7 поверх v1-файла; второй профиль с программой и активностью. */
    private fun createV7DatabaseWithData(): SupportSQLiteDatabase {
        val old = createV1DatabaseWithData()
        listOf(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7).forEach { it.migrate(old) }
        old.execSQL("INSERT INTO athletes(id, name, isArchived) VALUES(2, 'Друг', 0)")
        old.execSQL("INSERT INTO workout_templates(id, athleteId, name) VALUES(1, 2, 'План друга')")
        old.execSQL("INSERT INTO template_exercises(templateId, exerciseId, position, targetSets) VALUES(1, 2, 1, 4)")
        old.execSQL("""INSERT INTO activity_definitions(id, athleteId, `key`, name, kind, goalMetric, goalsJson, instructions)
            VALUES(1, 2, 'plank', 'Планка', 'DURATION', 'DURATION_SECONDS', '[10,20]', '')""")
        return old
    }

    @Test
    fun migrate7to8_createsFavoritesTable_withCompositeKeyIndexAndForeignKeys() {
        val db = createV7DatabaseWithData()
        assertThat(db.tableInfo("favorite_exercises")).isEmpty()

        AppDatabase.MIGRATION_7_8.migrate(db)

        val columns = db.tableInfo("favorite_exercises")
        assertThat(columns.keys).containsExactly("athleteId", "exerciseId", "createdAt")
        columns.values.forEach {
            assertThat(it.type).isEqualTo("INTEGER")
            assertThat(it.notNull).isTrue()
            assertThat(it.default).isNull()
        }
        // Составной первичный ключ (athleteId, exerciseId) — именно в этом порядке.
        db.query("PRAGMA table_info(`favorite_exercises`)").use { c ->
            val pk = buildMap { while (c.moveToNext()) put(c.getString(c.getColumnIndexOrThrow("name")), c.getInt(c.getColumnIndexOrThrow("pk"))) }
            assertThat(pk).containsExactly("athleteId", 1, "exerciseId", 2, "createdAt", 0)
        }
        db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'favorite_exercises' AND sql IS NOT NULL").use { c ->
            val names = buildList { while (c.moveToNext()) add(c.getString(0)) }
            assertThat(names).containsExactly("index_favorite_exercises_exerciseId")
        }
        db.query("PRAGMA foreign_key_list(`favorite_exercises`)").use { c ->
            val references = buildSet {
                while (c.moveToNext()) add(Triple(c.getString(c.getColumnIndexOrThrow("table")),
                    c.getString(c.getColumnIndexOrThrow("from")), c.getString(c.getColumnIndexOrThrow("on_delete"))))
            }
            assertThat(references).containsExactly(Triple("athletes", "athleteId", "NO ACTION"), Triple("exercises", "exerciseId", "NO ACTION"))
        }
        // Старые данные целы, избранного пока нет ни у кого.
        db.query("SELECT COUNT(*) FROM favorite_exercises").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(0) }
        db.query("SELECT COUNT(*) FROM workout_sets").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
        db.query("SELECT COUNT(*) FROM activity_definitions").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
    }

    @Test
    fun roomOpens_v7File_keepsDiaryAndAddsEmptyPerProfileFavorites() = runTest {
        val old = createV7DatabaseWithData()
        old.version = 7
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).allowMainThreadQueries().build()
        try {
            // Room сверяет схему 9 целиком (колонки, ключ, индекс, внешние ключи) — иначе открытие упадёт.
            assertThat(db.workoutSetDao().getForWorkoutOnce(1).single().weightKg).isEqualTo(100.0)
            assertThat(db.mealDao().getForDayOnce(20000).single().name).isEqualTo("Курица")
            assertThat(db.templateDao().getItems(1).single().targetSets).isEqualTo(4)
            assertThat(db.activityDao().getAllDefinitions(2).single().key).isEqualTo("plank")
            assertThat(db.exerciseDao().getFavoriteIds(1)).isEmpty()
            assertThat(db.exerciseDao().getFavoriteIds(2)).isEmpty()

            db.exerciseDao().insertFavorite(FavoriteExercise(athleteId = 1, exerciseId = 2, createdAt = 20))
            db.exerciseDao().insertFavorite(FavoriteExercise(athleteId = 1, exerciseId = 1, createdAt = 10))
            db.exerciseDao().insertFavorite(FavoriteExercise(athleteId = 2, exerciseId = 3, createdAt = 30))
            // Повтор игнорируется и не сдвигает время добавления.
            db.exerciseDao().insertFavorite(FavoriteExercise(athleteId = 1, exerciseId = 2, createdAt = 99))
            assertThat(db.exerciseDao().getFavoriteIds(1)).containsExactly(1L, 2L).inOrder()
            assertThat(db.exerciseDao().observeFavoriteIds(2).first()).containsExactly(3L)
            // Внешние ключи включены: нельзя отметить несуществующее упражнение или профиль.
            assertThat(runCatching { db.exerciseDao().insertFavorite(FavoriteExercise(1, 999, 40)) }.isFailure).isTrue()
            assertThat(runCatching { db.exerciseDao().insertFavorite(FavoriteExercise(999, 1, 40)) }.isFailure).isTrue()
            db.exerciseDao().deleteFavorite(athleteId = 1, exerciseId = 2)
            assertThat(db.exerciseDao().getFavoriteIds(1)).containsExactly(1L)
            assertThat(db.exerciseDao().getFavoriteIds(2)).containsExactly(3L)
        } finally { db.close() }
    }

    @Test
    fun roomOpens_v9File_preservesHistoryAndAddsExplicitTypeAndCascadingWalkingLink() = runTest {
        val old = createV8DatabaseWithData()
        AppDatabase.MIGRATION_8_9.migrate(old)
        old.execSQL("INSERT INTO disliked_exercises(athleteId, exerciseId, createdAt) VALUES(1, 3, 20)")
        old.execSQL("UPDATE workout_exercises SET skippedAt=3000 WHERE workoutId=1")
        old.execSQL("""INSERT INTO activity_entries(id, athleteId, activityId, epochDay, timestamp, durationSeconds, isClean, clientToken)
            VALUES(1, 2, 1, 20000, 6000, 30, 1, 'old-plank')""")
        old.version = 9
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).allowMainThreadQueries().build()
        try {
            // Opening validates Room's full schema, including the new FK and index after ALTER TABLE.
            assertThat(db.workoutDao().getById(1)!!.kind).isEqualTo(WorkoutKind.STRENGTH)
            assertThat(db.workoutSetDao().getForWorkoutOnce(1).single().weightKg).isEqualTo(100.0)
            assertThat(db.workoutDao().getPlanOnce(1).single().skippedAt).isEqualTo(3000L)
            assertThat(db.exerciseDao().getFavoriteIds(2)).containsExactly(2L)
            assertThat(db.exerciseDao().getDislikedIds(1)).containsExactly(3L)
            val oldEntry = db.activityDao().getAllEntries(2).single()
            assertThat(oldEntry.durationSeconds).isEqualTo(30L)
            assertThat(oldEntry.workoutId).isNull()
            val walking = db.activityDao().insertDefinition(ActivityDefinition(athleteId = 1,
                key = "walking", name = "Walking", kind = com.dtyan.fitdiary.domain.ActivityKind.WALK,
                goalMetric = com.dtyan.fitdiary.domain.ActivityMetric.DURATION_SECONDS, goalsJson = "[]"))
            db.workoutDao().setKindForAthlete(1, WorkoutKind.MORNING, 1)
            val linked = ActivityEntry(athleteId = 1, activityId = walking, epochDay = 20000,
                timestamp = 7000, durationSeconds = 1200, clientToken = "linked", workoutId = 1)
            db.activityDao().insertEntry(linked)
            db.activityDao().insertEntry(linked.copy(clientToken = "daily", workoutId = null))
            assertThat(runCatching { db.activityDao().insertEntry(linked.copy(clientToken = "missing-parent", workoutId = 999)) }.isFailure).isTrue()
            db.workoutDao().deleteWithWeight(1)
            assertThat(db.activityDao().getAllEntries(1).single().clientToken).isEqualTo("daily")
            assertThat(db.activityDao().getAllEntries(2).single()).isEqualTo(oldEntry)
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertThat(it.moveToFirst()).isFalse() }
        } finally { db.close() }
    }

    @Test
    fun roomOpens_v10File_preservesMealsAndAddsNullableAttachments() = runTest {
        val old = createV8DatabaseWithData()
        AppDatabase.MIGRATION_8_9.migrate(old)
        AppDatabase.MIGRATION_9_10.migrate(old)
        old.execSQL("UPDATE meals SET needsEstimate=1, servingG=NULL WHERE id=1")
        old.version = 10
        openHelpers.removeAt(openHelpers.lastIndex).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_10_11).allowMainThreadQueries().build()
        try {
            val meal = db.mealDao().getForDayOnce(20000).single()
            assertThat(meal.name).isEqualTo("Курица")
            assertThat(meal.needsEstimate).isTrue()
            assertThat(meal.servingG).isNull()
            assertThat(meal.photoPath).isNull()
            assertThat(meal.audioPath).isNull()
            assertThat(meal.audioDurationMs).isNull()
            assertThat(db.workoutSetDao().getForWorkoutOnce(1).single().weightKg).isEqualTo(100.0)
            assertThat(db.exerciseDao().getFavoriteIds(2)).containsExactly(2L)
            val columns = db.openHelper.readableDatabase.tableInfo("meals")
            listOf("photoPath", "audioPath", "audioDurationMs").forEach { column ->
                assertThat(columns.getValue(column).notNull).isFalse()
                assertThat(columns.getValue(column).default).isNull()
            }
            db.mealDao().update(meal.copy(audioPath = "meal_audio/00000000-0000-0000-0000-000000000001.wav", audioDurationMs = 1000))
            assertThat(db.mealDao().getForDayOnce(20000).single().audioDurationMs).isEqualTo(1000L)
        } finally { db.close() }
    }

    // ---------- 8 → 9: «Не нравится» и пропуск в одной тренировке ----------

    /** Схема v8 настоящими миграциями поверх v1-файла: у второго профиля есть избранное. */
    private fun createV8DatabaseWithData(): SupportSQLiteDatabase {
        val old = createV7DatabaseWithData()
        AppDatabase.MIGRATION_7_8.migrate(old)
        old.execSQL("INSERT INTO favorite_exercises(athleteId, exerciseId, createdAt) VALUES(2, 2, 10)")
        return old
    }

    @Test
    fun migrate8to9_addsDislikesTableAndNullableSkip_keepingPlansAndFavorites() {
        val db = createV8DatabaseWithData()
        assertThat(db.tableInfo("disliked_exercises")).isEmpty()

        AppDatabase.MIGRATION_8_9.migrate(db)

        val columns = db.tableInfo("disliked_exercises")
        assertThat(columns.keys).containsExactly("athleteId", "exerciseId", "createdAt")
        columns.values.forEach {
            assertThat(it.type).isEqualTo("INTEGER")
            assertThat(it.notNull).isTrue()
        }
        db.query("PRAGMA table_info(`disliked_exercises`)").use { c ->
            val pk = buildMap { while (c.moveToNext()) put(c.getString(c.getColumnIndexOrThrow("name")), c.getInt(c.getColumnIndexOrThrow("pk"))) }
            assertThat(pk).containsExactly("athleteId", 1, "exerciseId", 2, "createdAt", 0)
        }
        db.query("PRAGMA foreign_key_list(`disliked_exercises`)").use { c ->
            val references = buildSet {
                while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("table")) to c.getString(c.getColumnIndexOrThrow("from")))
            }
            assertThat(references).containsExactly("athletes" to "athleteId", "exercises" to "exerciseId")
        }
        val skipped = db.tableInfo("workout_exercises").getValue("skippedAt")
        assertThat(skipped.type).isEqualTo("INTEGER")
        assertThat(skipped.notNull).isFalse()
        assertThat(skipped.default).isNull()
        // План старой тренировки цел и ничего не помечено пропущенным; избранное на месте.
        db.query("SELECT COUNT(*), SUM(skippedAt IS NULL) FROM workout_exercises").use { c ->
            c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1); assertThat(c.getInt(1)).isEqualTo(1)
        }
        db.query("SELECT COUNT(*) FROM favorite_exercises").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
    }

    @Test
    fun roomOpens_v8File_validatesSchema9_andMarksStayExclusive() = runTest {
        val old = createV8DatabaseWithData()
        old.version = 8
        openHelpers.removeAt(openHelpers.lastIndex).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).allowMainThreadQueries().build()
        try {
            assertThat(db.workoutDao().getPlanOnce(1).single().skippedAt).isNull()
            assertThat(db.exerciseDao().getFavoriteIds(2)).containsExactly(2L)
            assertThat(db.exerciseDao().getDislikedIds(2)).isEmpty()

            // «Не нравится» снимает избранное, избранное — «Не нравится»; у другого профиля ничего не меняется.
            db.exerciseDao().markDisliked(athleteId = 2, exerciseId = 2, now = 20)
            db.exerciseDao().markDisliked(athleteId = 1, exerciseId = 3, now = 30)
            assertThat(db.exerciseDao().getFavoriteIds(2)).isEmpty()
            assertThat(db.exerciseDao().getDislikedIds(2)).containsExactly(2L)
            db.exerciseDao().markFavorite(athleteId = 2, exerciseId = 2, now = 40)
            assertThat(db.exerciseDao().getDislikedIds(2)).isEmpty()
            assertThat(db.exerciseDao().getFavoriteIds(2)).containsExactly(2L)
            assertThat(db.exerciseDao().observeDislikedIds(1).first()).containsExactly(3L)
            assertThat(runCatching { db.exerciseDao().insertDislike(DislikedExercise(1, 999, 50)) }.isFailure).isTrue()
        } finally { db.close() }
    }
}
