package com.dtyan.fitdiary.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealMediaStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = MealMediaStore(context)
    private val created = mutableListOf<File>()
    @After fun cleanup() { created.forEach { it.delete() } }

    private fun wav(bytes: ByteArray = MealMediaFixtures.wav()): File = store.createAudioFile().also {
        created += it; it.writeBytes(bytes)
    }

    @Test fun validWavReturnsActualDurationAndOwnRelativePath() {
        val file = wav(MealMediaFixtures.wav(120_000))
        assertThat(store.validateAudio(file, 120_000)).isEqualTo(120_000L)
        assertThat(store.fileFor(store.relativePath(file))).isEqualTo(file.canonicalFile)
    }

    @Test fun rejectsWrongFormatTruncationOversizedAudioAndInventedDuration() {
        val valid = MealMediaFixtures.wav()
        val malformed = listOf(
            valid.copyOf(43), valid.copyOf(valid.size - 2),
            valid.clone().apply { this[22] = 2 }, // stereo
            valid.clone().apply { this[20] = 3 }, // IEEE float, not PCM
            valid.clone().apply { this[24] = 0 }, // wrong sample rate
            valid.clone().apply { this[34] = 8 }, // wrong sample width
            MealMediaFixtures.wav(120_001),
        )
        malformed.forEach { bytes ->
            assertThat(runCatching { store.validateAudio(wav(bytes)) }.isFailure).isTrue()
        }
        assertThat(runCatching { store.validateAudio(wav(), 3000) }.isFailure).isTrue()
    }

    @Test fun rejectsTraversalAndOtherOwnersStoresWithoutTouchingTheirFiles() = runTest {
        val foreign = File(context.filesDir, "exercise_photos/${UUID.randomUUID()}.jpg").also {
            it.parentFile!!.mkdirs(); it.writeBytes(MealMediaFixtures.jpeg); created += it
        }
        listOf("../secret", "meal_photos/../${foreign.name}", "exercise_photos/${foreign.name}",
            "meal_audio/fake.wav", "https://example.com/meal.wav", foreign.absolutePath).forEach { path ->
            assertThat(runCatching { store.fileFor(path) }.isFailure).isTrue()
            assertThat(runCatching { store.delete(path) }.isFailure).isTrue()
        }
        assertThat(foreign.readBytes()).isEqualTo(MealMediaFixtures.jpeg)
    }

    @Test fun importsPhotoIntoMealStoreAndRejectsNonImageWithoutLeavingPartialFile() = runTest {
        val source = File(context.cacheDir, "meal-source-${UUID.randomUUID()}.jpg").also {
            it.writeBytes(MealMediaFixtures.jpeg); created += it
        }
        val path = store.importPhoto(Uri.fromFile(source))
        val saved = store.fileFor(path).also { created += it }
        assertThat(MealMediaStore.isPhotoPath(path)).isTrue()
        MealMediaStore.validatePhotoFile(saved)
        val before = saved.parentFile!!.listFiles()!!.map { it.name }.toSet()
        source.writeText("This is not a photograph")
        assertThat(runCatching { store.importPhoto(Uri.fromFile(source)) }.isFailure).isTrue()
        assertThat(saved.parentFile!!.listFiles()!!.map { it.name }.toSet()).isEqualTo(before)
    }

    @Test fun attachmentMetadataMustBeACompleteValidPair() {
        val path = store.relativePath(wav())
        MealMediaStore.validateMetadata(null, path, 1000)
        listOf(null, 0L, 120001L).forEach { duration ->
            assertThat(runCatching { MealMediaStore.validateMetadata(null, path, duration) }.isFailure).isTrue()
        }
        assertThat(runCatching { MealMediaStore.validateMetadata(null, null, 1000) }.isFailure).isTrue()
    }
}
