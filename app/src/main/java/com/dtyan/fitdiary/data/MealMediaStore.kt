package com.dtyan.fitdiary.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.math.abs

/** Private meal media. Only generated relative names are accepted, never server URLs or arbitrary paths. */
class MealMediaStore(context: Context) {
    private val context = context.applicationContext

    companion object {
        const val PHOTO_DIR = "meal_photos"
        const val AUDIO_DIR = "meal_audio"
        const val SAMPLE_RATE = 16_000
        const val MAX_AUDIO_DURATION_MS = 120_000L
        const val MAX_AUDIO_BYTES = 4L * 1024 * 1024
        const val MAX_PHOTO_BYTES = 10L * 1024 * 1024
        private const val MAX_IMPORT_BYTES = 20L * 1024 * 1024
        private const val MAX_DIMENSION = 1280
        private const val UUID_PART = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
        private val PHOTO_PATH = Regex("$PHOTO_DIR/$UUID_PART\\.jpg")
        private val AUDIO_PATH = Regex("$AUDIO_DIR/$UUID_PART\\.wav")

        fun isPhotoPath(path: String): Boolean = PHOTO_PATH.matches(path)
        fun isAudioPath(path: String): Boolean = AUDIO_PATH.matches(path)

        fun validateMetadata(photoPath: String?, audioPath: String?, audioDurationMs: Long?) {
            require(photoPath == null || isPhotoPath(photoPath)) { "Некорректный путь фотографии приёма пищи" }
            require(audioPath == null || isAudioPath(audioPath)) { "Некорректный путь голосовой заметки" }
            require((audioPath == null && audioDurationMs == null) ||
                (audioPath != null && audioDurationMs != null && audioDurationMs in 1..MAX_AUDIO_DURATION_MS)) {
                "Некорректная длительность голосовой заметки"
            }
        }

        /** RIFF/WAVE PCM16, mono, 16 kHz only. Bounds apply to both the container and sample data. */
        fun validateAudioFile(file: File, durationMs: Long? = null): Long {
            require(file.isFile && file.length() in 44..MAX_AUDIO_BYTES) { "Голосовая заметка отсутствует или слишком большая" }
            return RandomAccessFile(file, "r").use { input ->
                fun fourCC(): String = ByteArray(4).also(input::readFully).toString(Charsets.US_ASCII)
                fun u16(): Int = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
                fun u32(): Long = u16().toLong() or (u16().toLong() shl 16)
                require(fourCC() == "RIFF") { "Ожидается WAV-файл" }
                require(u32() + 8 == file.length() && fourCC() == "WAVE") { "Повреждён заголовок WAV" }
                var formatSeen = false
                var dataBytes: Long? = null
                while (input.filePointer < input.length()) {
                    require(input.length() - input.filePointer >= 8) { "Обрезан WAV-файл" }
                    val kind = fourCC()
                    val size = u32()
                    val start = input.filePointer
                    val end = start + size
                    val paddedEnd = end + (size and 1L)
                    require(end >= start && paddedEnd <= input.length()) { "Некорректный размер блока WAV" }
                    when (kind) {
                        "fmt " -> {
                            require(!formatSeen && size >= 16) { "Некорректный формат WAV" }
                            require(u16() == 1 && u16() == 1 && u32() == SAMPLE_RATE.toLong() &&
                                u32() == SAMPLE_RATE * 2L && u16() == 2 && u16() == 16) {
                                "Нужен WAV PCM16: один канал, 16000 Гц"
                            }
                            formatSeen = true
                        }
                        "data" -> {
                            require(dataBytes == null && size > 0 && size % 2 == 0L &&
                                size <= SAMPLE_RATE * 2L * MAX_AUDIO_DURATION_MS / 1000) {
                                "Голосовая заметка должна быть не длиннее двух минут"
                            }
                            dataBytes = size
                        }
                    }
                    input.seek(paddedEnd)
                }
                val bytes = requireNotNull(dataBytes) { "В WAV нет звуковых данных" }
                require(formatSeen) { "В WAV нет описания формата" }
                val actualDuration = bytes * 1000 / (SAMPLE_RATE * 2L)
                require(actualDuration in 1..MAX_AUDIO_DURATION_MS) { "Некорректная длительность WAV" }
                require(durationMs == null || (durationMs in 1..MAX_AUDIO_DURATION_MS && abs(durationMs - actualDuration) <= 1000)) {
                    "Длительность заметки не совпадает с аудиофайлом"
                }
                actualDuration
            }
        }

        fun validatePhotoFile(file: File) {
            require(file.isFile && file.length() in 1..MAX_PHOTO_BYTES) { "Фотография отсутствует или слишком большая" }
            val jpeg = file.inputStream().use { it.read() == 0xff && it.read() == 0xd8 && it.read() == 0xff }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            require(jpeg && bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192) { "Некорректная фотография JPEG" }
        }
    }

    fun fileFor(relativePath: String): File {
        require(isPhotoPath(relativePath) || isAudioPath(relativePath)) { "Некорректный путь вложения" }
        val directory = File(context.filesDir, relativePath.substringBefore('/')).canonicalFile
        require(directory.parentFile == context.filesDir.canonicalFile) { "Некорректный каталог вложения" }
        val file = File(context.filesDir, relativePath).canonicalFile
        require(file.parentFile == directory) { "Вложение находится вне своего каталога" }
        return file
    }

    fun relativePath(file: File): String {
        val relative = "${file.parentFile?.name}/${file.name}"
        require(fileFor(relative) == file.canonicalFile) { "Файл не принадлежит хранилищу приёмов пищи" }
        return relative
    }

    fun createAudioFile(): File = fileFor("$AUDIO_DIR/${UUID.randomUUID()}.wav").apply {
        check(parentFile?.mkdirs() == true || parentFile?.isDirectory == true) { "Не удалось создать каталог аудио" }
        check(createNewFile()) { "Не удалось создать голосовую заметку" }
    }

    fun validateAudio(file: File, durationMs: Long? = null): Long {
        require(isAudioPath(relativePath(file))) { "Некорректный путь голосовой заметки" }
        return validateAudioFile(file, durationMs)
    }

    suspend fun importPhoto(uri: Uri): String {
        var created: File? = null
        try {
        return withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("meal-import-", ".tmp", context.cacheDir)
        val bitmaps = mutableListOf<Bitmap>()
        var destination: File? = null
        try {
            val source = requireNotNull(context.contentResolver.openInputStream(uri)) { "Не удалось открыть фотографию" }
            source.use { input -> temporary.outputStream().use { output ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n == -1) break
                    total += n
                    require(total <= MAX_IMPORT_BYTES) { "Фотография слишком большая" }
                    output.write(buffer, 0, n)
                }
            } }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temporary.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не удалось прочитать фотографию" }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_DIMENSION * 2) sample *= 2
            val decoded = requireNotNull(BitmapFactory.decodeFile(temporary.path,
                BitmapFactory.Options().apply { inSampleSize = sample })) { "Не удалось декодировать фотографию" }
            bitmaps += decoded
            val exif = ExifInterface(temporary)
            val matrix = Matrix().apply {
                postRotate(exif.rotationDegrees.toFloat())
                if (exif.isFlipped) postScale(-1f, 1f)
            }
            val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            bitmaps += oriented
            val scale = minOf(1f, MAX_DIMENSION.toFloat() / maxOf(oriented.width, oriented.height))
            val resized = if (scale < 1f) Bitmap.createScaledBitmap(oriented,
                (oriented.width * scale).toInt().coerceAtLeast(1), (oriented.height * scale).toInt().coerceAtLeast(1), true) else oriented
            bitmaps += resized
            val relative = "$PHOTO_DIR/${UUID.randomUUID()}.jpg"
            val file = fileFor(relative)
            created = file
            destination = file
            check(file.parentFile?.mkdirs() == true || file.parentFile?.isDirectory == true)
            file.outputStream().use { check(resized.compress(Bitmap.CompressFormat.JPEG, 85, it)) { "Не удалось сохранить фотографию" } }
            validatePhotoFile(file)
            currentCoroutineContext().ensureActive()
            destination = null
            relative
        } finally {
            destination?.delete()
            temporary.delete()
            bitmaps.distinct().forEach { if (!it.isRecycled) it.recycle() }
        }
        }
        } catch (failure: Throwable) {
            // Also handles prompt cancellation while returning from Dispatchers.IO.
            created?.delete()
            throw failure
        }
    }

    /** Caller must own the draft or have checked that no persisted Meal references this file. */
    suspend fun delete(relativePath: String?) = withContext(Dispatchers.IO) {
        if (relativePath != null) fileFor(relativePath).delete()
        Unit
    }
}
