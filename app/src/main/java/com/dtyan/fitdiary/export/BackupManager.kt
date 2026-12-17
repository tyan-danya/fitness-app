package com.dtyan.fitdiary.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.dtyan.fitdiary.data.SettingsStore
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.data.db.AppDatabase
import com.dtyan.fitdiary.data.db.ExerciseSeed
import com.dtyan.fitdiary.data.repo.ActivityDefinitionInput
import com.dtyan.fitdiary.data.repo.ActivityEntryInput
import com.dtyan.fitdiary.data.repo.ActivityRepository
import com.dtyan.fitdiary.domain.ActivityKind
import com.dtyan.fitdiary.domain.ActivityMetric
import com.dtyan.fitdiary.domain.ActivityProgression
import com.dtyan.fitdiary.domain.WorkoutKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Full local backup. The archive never contains AI credentials or connection settings. */
class BackupManager(
    private val context: Context,
    private val database: AppDatabase,
    private val settings: SettingsStore,
) {
    class BackupPreview internal constructor(
        internal val staging: File,
        internal val document: JsonObject,
        val profiles: Int,
        val workouts: Int,
        val meals: Int,
        val photos: Int,
        val measurements: Int,
        val templates: Int = 0,
        val activities: Int = 0,
        val audioNotes: Int = 0,
    )

    private val mutex = Mutex()
    private val json = Json { prettyPrint = true }
    private val stagingRoot get() = File(context.cacheDir, "backup-import").apply { mkdirs() }

    companion object {
        private const val FORMAT = "fitdiary-backup/1"
        private const val MANIFEST = "diary.json"
        private const val MAX_MANIFEST = 16 * 1024 * 1024
        private const val MAX_PHOTO = 10 * 1024 * 1024
        private const val MAX_TOTAL = 256L * 1024 * 1024
        private const val MAX_ENTRIES = 2001
        private const val MAX_ROWS = 200_000
        private val V6_TABLES = listOf("athletes", "exercises", "workout_templates", "template_exercises", "workouts", "workout_sets", "workout_exercises", "meals", "weight_entries", "body_measurements")
        private val ACTIVITY_TABLES = listOf("activity_definitions", "activity_plans", "activity_entries", "activity_timers")
        private val V7_TABLES = V6_TABLES + ACTIVITY_TABLES
        // Restored after athletes and exercises; deleted first (TABLES is cleared in reverse).
        private const val FAVORITES = "favorite_exercises"
        private const val DISLIKES = "disliked_exercises"
        private val V8_TABLES = V7_TABLES + FAVORITES
        private val TABLES = V8_TABLES + DISLIKES
        private val MARK_TABLES = setOf(FAVORITES, DISLIKES)
        private val V5_TABLES = V6_TABLES.filterNot { it in setOf("workout_templates", "template_exercises") }.toSet()
        /** Schema this build writes and restores; older portable documents are upgraded to it first. */
        private const val SCHEMA_VERSION = 11
        /** Older schema 5/6 backups, those of app 1.7–1.10 (schema 7) and 1.11–1.12 (schema 8) stay restorable. */
        private val UPGRADABLE_VERSIONS = setOf(5, 6, 7, 8, 9, 10)
        private val PHOTO_PATH = Regex("exercise_photos/[A-Za-z0-9_-]+\\.jpg")
    }

    suspend fun createBackup(): Intent = withContext(Dispatchers.IO) {
        mutex.withLock {
            val exports = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(exports, "fitdiary-backup-${System.currentTimeMillis()}.zip")
            writeArchive(file)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(send, "Сохранить резервную копию").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    /** Also used by round-trip tests; only writes the requested local archive. */
    suspend fun writeArchive(destination: File) = withContext(Dispatchers.IO) {
        val document = snapshot()
        validate(document) // Never export an archive that this version would reject.
        val manifest = json.encodeToString(JsonObject.serializer(), document).toByteArray(Charsets.UTF_8)
        require(manifest.size <= MAX_MANIFEST) { "Дневник слишком большой для этой версии резервной копии" }
        val media = mediaPaths(document)
        require(media.size < MAX_ENTRIES) { "Слишком много вложений" }
        validateMedia(document, context.filesDir)
        val temporary = File(destination.parentFile, "${destination.name}.${UUID.randomUUID()}.tmp")
        destination.parentFile?.mkdirs()
        try {
            var total = manifest.size.toLong()
            ZipOutputStream(temporary.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest)
                zip.closeEntry()
                for (relative in media) {
                    val attachment = mediaFile(context.filesDir, relative)
                    total += attachment.length()
                    require(total <= MAX_TOTAL) { "Резервная копия слишком большая" }
                    zip.putNextEntry(ZipEntry(relative))
                    attachment.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            // Keep the prior recovery snapshot intact until the replacement is ready.
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    private suspend fun snapshot(): JsonObject = database.withTransaction {
        val sql = database.openHelper.writableDatabase
        var totalRows = 0
        val tables = buildJsonObject {
            for (table in TABLES) {
                put(table, buildJsonArray {
                    // An unsaved stopwatch is tied to this device's monotonic clock.
                    // Only explicitly recorded performances belong in a portable backup.
                    if (table == "activity_timers") return@buildJsonArray
                    val order = when (table) {
                        "workout_exercises" -> "workoutId, position"
                        "template_exercises" -> "templateId, position"
                        FAVORITES, DISLIKES -> "athleteId, exerciseId"
                        else -> "id"
                    }
                    sql.query("SELECT * FROM `$table` ORDER BY $order").use { cursor ->
                        while (cursor.moveToNext()) {
                            require(++totalRows <= MAX_ROWS) { "Слишком много записей" }
                            add(buildJsonObject {
                                cursor.columnNames.forEachIndexed { i, name -> put(name, cursor.jsonValue(i)) }
                            })
                        }
                    }
                })
            }
        }
        fun idsOf(table: String) = tables.getValue(table).jsonArray.mapTo(mutableSetOf()) {
            it.jsonObject.getValue("id").jsonPrimitive.long
        }
        val safeSettings = settings.exportSafeSettings(idsOf("athletes"), idsOf("exercises"))
        buildJsonObject {
            put("format", FORMAT)
            put("schemaVersion", sql.version)
            put("createdAt", System.currentTimeMillis())
            put("settings", json.parseToJsonElement(safeSettings))
            put("tables", tables)
        }
    }

    suspend fun inspectBackup(uri: Uri): BackupPreview = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { inspectArchive(it) }
            ?: throw IllegalArgumentException("Не удалось открыть резервную копию")
    }

    suspend fun inspectArchive(input: InputStream): BackupPreview = withContext(Dispatchers.IO) {
        val stage = File(stagingRoot, UUID.randomUUID().toString()).apply { check(mkdirs()) }
        try {
            val names = mutableSetOf<String>()
            var total = 0L
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(!entry.isDirectory && (name == MANIFEST || isMediaPath(name))) { "Недопустимый файл в архиве" }
                    require(names.add(name) && names.size <= MAX_ENTRIES) { "Повторяющиеся файлы или слишком много файлов" }
                    val bytes = zip.readBytesBounded(if (name == MANIFEST) MAX_MANIFEST else mediaLimit(name))
                    total += bytes.size
                    require(total <= MAX_TOTAL && bytes.isNotEmpty()) { "Архив пустой или слишком большой" }
                    val target = File(stage, name)
                    require(target.canonicalPath.startsWith(stage.canonicalPath + File.separator)) { "Недопустимый путь в архиве" }
                    target.parentFile?.mkdirs()
                    target.writeBytes(bytes)
                    zip.closeEntry()
                }
            }
            require(MANIFEST in names) { "В архиве нет дневника" }
            val document = upgradeDocument(json.parseToJsonElement(File(stage, MANIFEST).readText(Charsets.UTF_8)).jsonObject)
            validate(document)
            val referenced = mediaPaths(document)
            require(names == referenced + MANIFEST) { "Вложения не соответствуют дневнику" }
            validateMedia(document, stage)
            val tables = document["tables"]!!.jsonObject
            BackupPreview(stage, document, tables["athletes"]!!.jsonArray.size,
                tables["workouts"]!!.jsonArray.size, tables["meals"]!!.jsonArray.size,
                referenced.count { !MealMediaStore.isAudioPath(it) }, tables["body_measurements"]!!.jsonArray.size, tables["workout_templates"]!!.jsonArray.size,
                tables["activity_entries"]!!.jsonArray.size, referenced.count(MealMediaStore::isAudioPath))
        } catch (e: Throwable) {
            stage.deleteRecursively()
            throw e
        }
    }

    /** Called only after the replacement warning has been explicitly confirmed. */
    suspend fun restoreBackup(preview: BackupPreview) = withContext(Dispatchers.IO + NonCancellable) {
        mutex.withLock {
            require(preview.staging.isDirectory && preview.staging.parentFile?.canonicalFile == stagingRoot.canonicalFile) { "Предпросмотр устарел" }
            validate(preview.document)
            // The staged files may have changed since preview; recheck before touching the diary.
            validateMedia(preview.document, preview.staging)
            val previousSettings = settings.exportSafeSettings()
            // Survives app restart; accessible through recoveryPreview() if needed.
            writeArchive(File(context.filesDir, "backups/before-restore.zip"))
            val newPhotos = mutableListOf<File>()
            var settingsAttempted = false
            try {
                val renamed = mediaPaths(preview.document).associateWith { old ->
                    val new = "${old.substringBefore('/')}/${UUID.randomUUID()}.${old.substringAfterLast('.')}"
                    val destination = mediaFile(context.filesDir, new)
                    destination.parentFile?.mkdirs()
                    newPhotos += destination
                    mediaFile(preview.staging, old).copyTo(destination)
                    new
                }
                database.withTransaction {
                    val sql = database.openHelper.writableDatabase
                    val tables = preview.document["tables"]!!.jsonObject
                    TABLES.asReversed().forEach { sql.execSQL("DELETE FROM `$it`") }
                    for (table in TABLES) {
                        for (element in tables[table]!!.jsonArray) {
                            val row = element.jsonObject
                            val columns = row.keys.toList()
                            val values = columns.map { column ->
                                val original = row[column]!!
                                if (original != JsonNull && ((table == "exercises" && column == "photoPath") ||
                                    (table == "meals" && column in setOf("photoPath", "audioPath"))))
                                    renamed.getValue(original.jsonPrimitive.content)
                                else original.sqlValue()
                            }.toTypedArray()
                            sql.execSQL("INSERT INTO `$table` (${columns.joinToString { "`$it`" }}) VALUES (${columns.joinToString { "?" }})", values)
                        }
                    }
                    ExerciseSeed.addRollingExercises(sql)
                    sql.query("PRAGMA foreign_key_check").use { require(!it.moveToFirst()) { "Нарушены связи дневника" } }
                    settingsAttempted = true
                    settings.restoreSafeSettings(preview.document["settings"]!!.toString())
                }
            } catch (e: Throwable) {
                if (settingsAttempted) runCatching { settings.restoreSafeSettings(previousSettings) }.exceptionOrNull()?.let(e::addSuppressed)
                newPhotos.forEach { it.delete() }
                throw e
            }
            // Old photos remain until a later cleanup; they are the rollback copy's source files.
            database.invalidationTracker.refreshVersionsAsync()
            discard(preview)
        }
    }

    suspend fun recoveryPreview(): BackupPreview = withContext(Dispatchers.IO) {
        val file = File(context.filesDir, "backups/before-restore.zip")
        require(file.isFile) { "Предыдущая копия отсутствует" }
        file.inputStream().use { inspectArchive(it) }
    }

    fun hasRecoveryCopy(): Boolean = File(context.filesDir, "backups/before-restore.zip").isFile

    fun discard(preview: BackupPreview) {
        if (preview.staging.parentFile?.canonicalFile == stagingRoot.canonicalFile) preview.staging.deleteRecursively()
    }

    private data class Column(val name: String, val type: String, val required: Boolean)

    /**
     * Upgrade portable data without inventing historical targets, performances or favorites.
     * Unknown versions are returned as is for validate() to reject; an older document must carry
     * exactly the table set of its own version.
     */
    private fun upgradeDocument(document: JsonObject): JsonObject {
        val version = document["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return document
        if (version !in UPGRADABLE_VERSIONS || database.openHelper.writableDatabase.version != SCHEMA_VERSION) return document
        require(document["format"]?.jsonPrimitive?.content == FORMAT) { "Неизвестный формат резервной копии" }
        val tables = document["tables"] as? JsonObject ?: error("Отсутствует дневник")
        val expected = when (version) {
            5 -> V5_TABLES
            6 -> V6_TABLES.toSet()
            7 -> V7_TABLES.toSet()
            8 -> V8_TABLES.toSet()
            else -> TABLES.toSet()
        }
        require(tables.keys == expected) { "Неполный набор таблиц старой копии" }
        val upgraded = tables.toMutableMap()
        if (version == 5) {
            val oldPlan = tables["workout_exercises"] as? JsonArray ?: error("Отсутствует план тренировки")
            upgraded["workout_exercises"] = JsonArray(oldPlan.map { element ->
                val row = element as? JsonObject ?: error("Некорректная запись плана")
                require(row.keys == setOf("workoutId", "exerciseId", "position")) { "Некорректная структура старого плана" }
                JsonObject(row.toMutableMap().apply {
                    put("targetSets", JsonNull); put("targetReps", JsonNull)
                    put("note", JsonNull); put("completedAt", JsonNull)
                })
            })
            upgraded["workout_templates"] = JsonArray(emptyList())
            upgraded["template_exercises"] = JsonArray(emptyList())
        }
        if (version == 5 || version == 6) ACTIVITY_TABLES.forEach { upgraded[it] = JsonArray(emptyList()) }
        // Favorites appeared in schema 8: an older diary simply has none.
        if (version in setOf(5, 6, 7)) upgraded[FAVORITES] = JsonArray(emptyList())
        // Schema 9: «Не нравится» and skipping inside one workout; nothing was skipped before.
        if (version < 9) {
            upgraded[DISLIKES] = JsonArray(emptyList())
            val plan = upgraded["workout_exercises"] as? JsonArray ?: error("Отсутствует план тренировки")
            upgraded["workout_exercises"] = JsonArray(plan.map { element ->
                val row = element as? JsonObject ?: error("Некорректная запись плана")
                require("skippedAt" !in row) { "Некорректная структура старого плана" }
                JsonObject(row + ("skippedAt" to JsonNull))
            })
        }
        // Earlier exports did not have a session type or an activity link. Never infer either from a timestamp.
        if (version < 10) {
        upgraded["workouts"] = JsonArray(upgraded.getValue("workouts").jsonArray.map { element ->
            val row = element as? JsonObject ?: error("Некорректная запись плана")
            require("kind" !in row) { "Некорректная структура старого занятия" }
            JsonObject(row + ("kind" to JsonPrimitive(WorkoutKind.STRENGTH.name)))
        })
        upgraded["activity_entries"] = JsonArray(upgraded.getValue("activity_entries").jsonArray.map { element ->
            val row = element as? JsonObject ?: error("Некорректная запись активности")
            require("workoutId" !in row) { "Некорректная структура старой активности" }
            JsonObject(row + ("workoutId" to JsonNull))
        })
        }
        upgraded["meals"] = JsonArray(upgraded.getValue("meals").jsonArray.map { element ->
            val row = element as? JsonObject ?: error("Некорректная запись питания")
            require(listOf("photoPath", "audioPath", "audioDurationMs").none { it in row }) { "Некорректная структура старого приёма пищи" }
            JsonObject(row + mapOf("photoPath" to JsonNull, "audioPath" to JsonNull, "audioDurationMs" to JsonNull))
        })
        return JsonObject(document.toMutableMap().apply {
            put("schemaVersion", JsonPrimitive(SCHEMA_VERSION))
            put("tables", JsonObject(upgraded))
        })
    }

    private fun validate(document: JsonObject) {
        require(document["format"]?.jsonPrimitive?.content == FORMAT) { "Неизвестный формат резервной копии" }
        val sql = database.openHelper.writableDatabase
        require(document["schemaVersion"]?.jsonPrimitive?.intOrNull == sql.version) { "Версия копии не поддерживается; обновите приложение" }
        val tables = document["tables"] as? JsonObject ?: error("Отсутствует дневник")
        require(tables.keys == TABLES.toSet()) { "Неполный набор таблиц" }
        require((tables["activity_timers"] as? JsonArray)?.isEmpty() == true) {
            "Перенос незаписанного секундомера между устройствами не поддерживается"
        }
        val ids = mutableMapOf<String, Set<Long>>()
        var totalRows = 0
        for (table in TABLES) {
            val columns = sql.query("PRAGMA table_info(`$table`)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(Column(cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        cursor.getString(cursor.getColumnIndexOrThrow("type")), cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) != 0))
                }
            }
            val rows = tables[table] as? JsonArray ?: error("Некорректная таблица")
            totalRows += rows.size
            require(totalRows <= MAX_ROWS) { "Слишком много записей" }
            val rowIds = mutableSetOf<Long>()
            val compositeIds = mutableSetOf<Pair<Long, Long>>()
            for (element in rows) {
                val row = element as? JsonObject ?: error("Некорректная запись")
                require(row.keys == columns.map { it.name }.toSet()) { "Структура записи не соответствует версии приложения" }
                for (column in columns) {
                    val value = row[column.name]!!
                    if (value == JsonNull) require(!column.required) { "Обязательное поле пустое" }
                    else {
                        val primitive = value as? JsonPrimitive ?: error("Некорректное поле")
                        when (column.type.uppercase()) {
                            "INTEGER" -> require(!primitive.isString && primitive.longOrNull != null) { "Некорректное целое число" }
                            "REAL" -> require(!primitive.isString && primitive.doubleOrNull?.isFinite() == true) { "Некорректное число" }
                            "TEXT" -> require(primitive.isString && primitive.content.length <=
                                if (table == "activity_plans" && column.name == "documentJson") TemplateExchange.MAX_BYTES else 100_000) { "Некорректный текст" }
                            else -> error("Неподдерживаемый тип поля")
                        }
                    }
                }
                if (table in setOf("workout_exercises", "template_exercises")) {
                    val parentKey = if (table == "workout_exercises") "workoutId" else "templateId"
                    require(compositeIds.add(row[parentKey]!!.jsonPrimitive.long to row["exerciseId"]!!.jsonPrimitive.long)) { "Повторяющиеся упражнения плана" }
                    require(row["position"]!!.jsonPrimitive.int >= 0) { "Некорректный порядок упражнений" }
                    row["targetSets"]?.takeUnless { it == JsonNull }?.let { require(it.jsonPrimitive.int in 1..100) { "Некорректная цель подходов" } }
                    row["targetReps"]?.takeUnless { it == JsonNull }?.let { require(it.jsonPrimitive.int in 1..999) { "Некорректная цель повторов" } }
                    row["note"]?.takeUnless { it == JsonNull }?.let { require(it.jsonPrimitive.content.length <= 500) { "Слишком длинное примечание" } }
                    if (table == "workout_exercises") require(row["completedAt"] == JsonNull || row["skippedAt"] == JsonNull) {
                        "Упражнение одновременно выполнено и пропущено"
                    }
                } else if (table == FAVORITES) {
                    // Composite key like a plan: one mark per profile and exercise, no own id.
                    require(compositeIds.add(row["athleteId"]!!.jsonPrimitive.long to row["exerciseId"]!!.jsonPrimitive.long)) { "Повторяющееся избранное упражнение" }
                    require(row["createdAt"]!!.jsonPrimitive.long >= 0) { "Некорректное время добавления в избранное" }
                } else if (table == DISLIKES) {
                    require(compositeIds.add(row["athleteId"]!!.jsonPrimitive.long to row["exerciseId"]!!.jsonPrimitive.long)) { "Повторяющаяся отметка «Не нравится»" }
                    require(row["createdAt"]!!.jsonPrimitive.long >= 0) { "Некорректное время отметки «Не нравится»" }
                } else {
                    val id = row.getValue("id").jsonPrimitive.long
                    require(id > 0 && rowIds.add(id)) { "Повторяющиеся идентификаторы" }
                }
                row["athleteId"]?.let { require(it.jsonPrimitive.long > 0) { "Некорректный профиль" } }
                for (flag in listOf("isArchived", "isCustom", "needsEstimate", "fromWorkout", "isClean")) {
                    row[flag]?.let { require(it.jsonPrimitive.int in 0..1) { "Некорректный флаг $flag" } }
                }
                for (field in listOf("weightKg", "valueCm", "calories", "proteinG", "fatG", "carbsG", "servingG", "caloriesPer100", "proteinPer100", "fatPer100", "carbsPer100")) {
                    row[field]?.takeUnless { it == JsonNull }?.let { require(it.jsonPrimitive.double >= 0) { "Отрицательное значение $field" } }
                }
                if (table == "meals") {
                    require(row["mealType"]!!.jsonPrimitive.content in setOf("BREAKFAST", "LUNCH", "DINNER", "SNACK")) { "Неизвестный тип приёма" }
                    MealMediaStore.validateMetadata(row.optionalPrimitive("photoPath")?.content,
                        row.optionalPrimitive("audioPath")?.content, row.optionalPrimitive("audioDurationMs")?.long)
                }
                if (table == "workouts") require(row["kind"]!!.jsonPrimitive.content in WorkoutKind.entries.map { it.name }) { "Неизвестный тип занятия" }
                row["epochDay"]?.let { require(runCatching { java.time.LocalDate.ofEpochDay(it.jsonPrimitive.long) }.isSuccess) { "Некорректная дата" } }
                if (table == "athletes") require(row["name"]!!.jsonPrimitive.content.trim().length in 1..40) { "Некорректное имя профиля" }
                if (table == "workout_templates") require(row["name"]!!.jsonPrimitive.content.trim().length in 1..80) { "Некорректное название программы" }
                if (table == "exercises") require(row["weightStepKg"]!!.jsonPrimitive.double > 0) { "Некорректный шаг веса" }
                if (table == "body_measurements") require(runCatching {
                    com.dtyan.fitdiary.domain.MeasurementType.valueOf(row["type"]!!.jsonPrimitive.content)
                }.isSuccess) { "Неизвестный тип замера" }
                if (table == "workout_sets") require(row["reps"]!!.jsonPrimitive.int > 0 && row["setIndex"]!!.jsonPrimitive.int > 0) { "Некорректный подход" }
            }
            ids[table] = rowIds
        }
        require(ids.getValue("athletes").isNotEmpty()) { "В копии нет профилей" }
        require(tables["athletes"]!!.jsonArray.any {
            it.jsonObject["id"]!!.jsonPrimitive.long == 1L && it.jsonObject["isArchived"]!!.jsonPrimitive.int == 0
        }) { "Основной профиль отсутствует или скрыт" }
        val profiles = ids.getValue("athletes")
        settings.validateSafeSettings(document["settings"]?.toString() ?: error("Отсутствуют настройки"),
            profiles, ids.getValue("exercises"))
        for (table in listOf("workouts", "meals", "weight_entries", "body_measurements", "workout_templates", "activity_definitions", "activity_plans", FAVORITES, DISLIKES)) {
            tables[table]!!.jsonArray.forEach { require(it.jsonObject["athleteId"]!!.jsonPrimitive.long in profiles) { "Запись без профиля" } }
        }
        val workouts = tables["workouts"]!!.jsonArray.map { it.jsonObject }
        workouts.forEach { row -> row["endedAt"]?.takeUnless { it == JsonNull }?.let {
            require(it.jsonPrimitive.long >= row["startedAt"]!!.jsonPrimitive.long) { "Тренировка завершена раньше начала" }
        } }
        val activeProfiles = workouts.filter { it["endedAt"] == JsonNull }.map { it["athleteId"]!!.jsonPrimitive.long }
        require(activeProfiles.distinct().size == activeProfiles.size) { "Несколько активных тренировок одного профиля" }
        val setKeys = tables["workout_sets"]!!.jsonArray.map { it.jsonObject.let { row ->
            Triple(row["workoutId"]!!.jsonPrimitive.long, row["exerciseId"]!!.jsonPrimitive.long, row["setIndex"]!!.jsonPrimitive.int)
        } }
        require(setKeys.distinct().size == setKeys.size) { "Повторяются номера подходов" }
        (tables["workout_sets"]!!.jsonArray + tables["workout_exercises"]!!.jsonArray).forEach { element ->
            val row = element.jsonObject
            require(row["workoutId"]!!.jsonPrimitive.long in ids.getValue("workouts") && row["exerciseId"]!!.jsonPrimitive.long in ids.getValue("exercises")) { "Подход без тренировки или упражнения" }
        }
        val recordedExercises = setKeys.map { it.first to it.second }.toSet()
        tables["workout_exercises"]!!.jsonArray.forEach { element ->
            val row = element.jsonObject
            if (row["completedAt"] != JsonNull) {
                require((row["workoutId"]!!.jsonPrimitive.long to row["exerciseId"]!!.jsonPrimitive.long) in recordedExercises) {
                    "Выполненное упражнение без записанных подходов"
                }
            }
        }
        tables["template_exercises"]!!.jsonArray.forEach { element ->
            val row = element.jsonObject
            require(row["templateId"]!!.jsonPrimitive.long in ids.getValue("workout_templates") && row["exerciseId"]!!.jsonPrimitive.long in ids.getValue("exercises")) { "Программа ссылается на отсутствующее упражнение" }
        }
        tables[FAVORITES]!!.jsonArray.forEach { element ->
            require(element.jsonObject["exerciseId"]!!.jsonPrimitive.long in ids.getValue("exercises")) { "Избранное ссылается на отсутствующее упражнение" }
        }
        tables[DISLIKES]!!.jsonArray.forEach { element ->
            require(element.jsonObject["exerciseId"]!!.jsonPrimitive.long in ids.getValue("exercises")) { "Отметка «Не нравится» ссылается на отсутствующее упражнение" }
        }
        val marks = MARK_TABLES.associateWith { table -> tables[table]!!.jsonArray.map { it.jsonObject.let { row ->
            row["athleteId"]!!.jsonPrimitive.long to row["exerciseId"]!!.jsonPrimitive.long
        } }.toSet() }
        require(marks.getValue(FAVORITES).none { it in marks.getValue(DISLIKES) }) { "Упражнение одновременно в избранном и в «Не нравится»" }
        val templateItems = tables["template_exercises"]!!.jsonArray.groupBy { it.jsonObject["templateId"]!!.jsonPrimitive.long }
        ids.getValue("workout_templates").forEach { require((templateItems[it]?.size ?: 0) in 1..100) { "В программе должно быть от 1 до 100 упражнений" } }
        tables["weight_entries"]!!.jsonArray.forEach { element ->
            val row = element.jsonObject
            row["sourceWorkoutId"]?.takeUnless { it == JsonNull }?.let { source ->
                val workout = workouts.firstOrNull { it["id"]!!.jsonPrimitive.long == source.jsonPrimitive.long }
                require(workout != null && workout["athleteId"] == row["athleteId"]) { "Замер веса связан с чужой тренировкой" }
            }
        }
        validateActivities(tables)
        tables.getValue("exercises").jsonArray.forEach { element ->
            element.jsonObject.optionalPrimitive("photoPath")?.content?.let {
                require(PHOTO_PATH.matches(it)) { "Некорректный путь фотографии упражнения" }
            }
        }
    }

    private fun validateActivities(tables: JsonObject) {
        val workouts = tables.getValue("workouts").jsonArray.associate { element ->
            val row = element.jsonObject
            row.getValue("id").jsonPrimitive.long to row
        }
        val definitions = tables.getValue("activity_definitions").jsonArray.map { it.jsonObject }
        val keys = mutableSetOf<Pair<Long, String>>()
        val definitionMap = definitions.associateBy { it.getValue("id").jsonPrimitive.long }
        for (row in definitions) {
            val key = row.getValue("key").jsonPrimitive.content
            require(keys.add(row.getValue("athleteId").jsonPrimitive.long to key)) { "Повторяется ключ активности профиля" }
            ActivityRepository.validateDefinition(ActivityDefinitionInput(
                key, row.getValue("name").jsonPrimitive.content,
                ActivityKind.valueOf(row.getValue("kind").jsonPrimitive.content),
                ActivityMetric.valueOf(row.getValue("goalMetric").jsonPrimitive.content),
                ActivityProgression.decodeGoals(row.getValue("goalsJson").jsonPrimitive.content),
                row.getValue("instructions").jsonPrimitive.content,
                row.optionalPrimitive("weeklyScheduleNote")?.content,
                row.getValue("sortOrder").jsonPrimitive.int,
            ))
        }
        val tokens = mutableSetOf<String>()
        tables.getValue("activity_entries").jsonArray.forEach { element ->
            val row = element.jsonObject
            val definition = definitionMap[row.getValue("activityId").jsonPrimitive.long]
            require(definition != null && definition["athleteId"] == row["athleteId"]) { "Активность связана с чужим профилем" }
            row.optionalPrimitive("workoutId")?.long?.let { workoutId ->
                val workout = workouts[workoutId]
                require(workout != null && workout["athleteId"] == row["athleteId"]) { "Активность связана с отсутствующим или чужим занятием" }
                require(definition["key"]?.jsonPrimitive?.content == "walking" &&
                    definition["kind"]?.jsonPrimitive?.content == ActivityKind.WALK.name) { "К занятию привязана активность, не являющаяся ходьбой" }
            }
            val token = row.getValue("clientToken").jsonPrimitive.content
            require(tokens.add(token)) { "Повторяющаяся запись активности" }
            require(row.getValue("timestamp").jsonPrimitive.long >= 0) { "Некорректное время активности" }
            ActivityRepository.validateEntry(ActivityKind.valueOf(definition.getValue("kind").jsonPrimitive.content),
                ActivityEntryInput(
                    epochDay = row.getValue("epochDay").jsonPrimitive.long,
                    reps = row.optionalPrimitive("reps")?.int,
                    durationSeconds = row.optionalPrimitive("durationSeconds")?.long,
                    distanceKm = row.optionalPrimitive("distanceKm")?.double,
                    steps = row.optionalPrimitive("steps")?.long,
                    speedKmh = row.optionalPrimitive("speedKmh")?.double,
                    inclinePercent = row.optionalPrimitive("inclinePercent")?.double,
                    note = row.optionalPrimitive("note")?.content,
                    isClean = row.getValue("isClean").jsonPrimitive.int == 1,
                    clientToken = token,
                ))
        }
        val planKeys = mutableSetOf<Pair<Long, String>>()
        tables.getValue("activity_plans").jsonArray.forEach { element ->
            val row = element.jsonObject
            val plan = PlanBundleExchange.parse(row.getValue("documentJson").jsonPrimitive.content)
            require(plan.key == row.getValue("planKey").jsonPrimitive.content &&
                plan.name == row.getValue("name").jsonPrimitive.content) { "Содержимое расписания не соответствует названию или ключу" }
            require(planKeys.add(row.getValue("athleteId").jsonPrimitive.long to plan.key)) { "Повторяется расписание профиля" }
        }
    }

    private fun JsonObject.optionalPrimitive(key: String): JsonPrimitive? =
        get(key)?.takeUnless { it == JsonNull }?.jsonPrimitive

    private fun mediaPaths(document: JsonObject): Set<String> {
        val tables = document.getValue("tables").jsonObject
        return buildSet {
            tables.getValue("exercises").jsonArray.forEach { it.jsonObject.optionalPrimitive("photoPath")?.content?.let(::add) }
            tables.getValue("meals").jsonArray.forEach {
                it.jsonObject.optionalPrimitive("photoPath")?.content?.let(::add)
                it.jsonObject.optionalPrimitive("audioPath")?.content?.let(::add)
            }
        }
    }

    private fun isMediaPath(path: String): Boolean = PHOTO_PATH.matches(path) || MealMediaStore.isPhotoPath(path) || MealMediaStore.isAudioPath(path)
    private fun mediaLimit(path: String): Int = if (MealMediaStore.isAudioPath(path)) MealMediaStore.MAX_AUDIO_BYTES.toInt() else MAX_PHOTO

    private fun mediaFile(root: File, path: String): File {
        require(isMediaPath(path)) { "Некорректный путь вложения" }
        val directory = File(root, path.substringBefore('/')).canonicalFile
        require(directory.parentFile == root.canonicalFile) { "Недопустимая папка вложения" }
        return File(root, path).canonicalFile.also {
            require(it.parentFile == directory) { "Недопустимый путь вложения" }
        }
    }

    private fun validateMedia(document: JsonObject, root: File) {
        var total = 0L
        val paths = mediaPaths(document)
        require(paths.size < MAX_ENTRIES) { "Слишком много вложений" }
        for (path in paths) {
            val file = mediaFile(root, path)
            require(file.isFile && file.length() in 1..mediaLimit(path).toLong()) { "Вложение отсутствует или слишком большое" }
            total += file.length()
            require(total <= MAX_TOTAL) { "Резервная копия слишком большая" }
            when {
                MealMediaStore.isAudioPath(path) -> MealMediaStore.validateAudioFile(file)
                MealMediaStore.isPhotoPath(path) -> MealMediaStore.validatePhotoFile(file)
                else -> validatePhoto(file)
            }
        }
        document.getValue("tables").jsonObject.getValue("meals").jsonArray.forEach { element ->
            val row = element.jsonObject
            row.optionalPrimitive("audioPath")?.content?.let { path ->
                MealMediaStore.validateAudioFile(mediaFile(root, path), row.optionalPrimitive("audioDurationMs")?.long)
            }
        }
    }

    private fun validatePhoto(file: File) {
        val isJpeg = file.inputStream().use { it.read() == 0xff && it.read() == 0xd8 && it.read() == 0xff }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(isJpeg && bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) { "Некорректная фотография в архиве" }
    }

    private fun Cursor.jsonValue(i: Int): JsonElement = when (getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JsonNull
        Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(getLong(i))
        Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(getDouble(i))
        Cursor.FIELD_TYPE_STRING -> JsonPrimitive(getString(i))
        else -> error("Неподдерживаемый тип данных")
    }

    private fun JsonElement.sqlValue(): Any? = if (this == JsonNull) null else jsonPrimitive.let { value ->
        if (value.isString) value.content else value.longOrNull ?: value.double
    }
}
