package com.dtyan.fitdiary.data.audio

import android.content.Intent
import android.media.AudioFormat
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OfflineMealTranscriberTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun wav(): File = temporary.newFile("voice.wav").apply {
        RandomAccessFile(this, "rw").use { output ->
            WavPcm.writeHeader(output, 32_000)
            output.write(ByteArray(32_000) { (it % 100).toByte() })
        }
    }
    private open class FakeSession : OfflineMealRecognitionSession {
        var checked = false
        var started = false
        var closed = false
        var languages = listOf("ru-RU")
        var received: ByteArray? = null
        override suspend fun installedLanguages(intent: Intent): List<String> { checked = true; return languages }
        override suspend fun recognize(intent: Intent): String {
            started = true
            assertThat(checked).isTrue()
            assertThat(intent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)).isTrue()
            assertThat(intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)).isEqualTo("ru-RU")
            assertThat(intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 0)).isEqualTo(1)
            assertThat(intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, 0)).isEqualTo(AudioFormat.ENCODING_PCM_16BIT)
            assertThat(intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 0)).isEqualTo(16_000)
            val source = requireNotNull(intent.getParcelableExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java))
            received = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.AutoCloseInputStream(source.dup()).use { it.readBytes() }
            }
            return "Суп, хлеб и чай"
        }
        override fun close() { closed = true }
    }
    private fun transcriber(session: FakeSession, api: Int = 33, available: Boolean = true) = OfflineMealTranscriber(
        // The fake session uses real pipe IO; keep its timeouts on real time too.
        apiLevel = { api }, isAvailable = { available }, createSession = { session }, mainDispatcher = Dispatchers.Default,
    )

    @Test fun usesOnlySuppliedPcm_afterSupportCheck_andKeepsOriginalWav() = runTest {
        val file = wav()
        val original = file.readBytes()
        val engine = FakeSession()
        val result = transcriber(engine).transcribe(file)
        assertThat(result).isEqualTo(MealTranscription.Text("Суп, хлеб и чай"))
        assertThat(engine.received!!.toList()).containsExactlyElementsIn(original.drop(44)).inOrder()
        assertThat(file.readBytes().toList()).containsExactlyElementsIn(original.toList()).inOrder()
        assertThat(engine.closed).isTrue()
    }

    @Test fun oldAndroidOrUnavailableService_neverCreatesRecognitionSession() = runTest {
        var creations = 0
        val file = wav()
        val helper = OfflineMealTranscriber({ 32 }, { true }, { creations++; FakeSession() }, mainDispatcher = Dispatchers.Default)
        assertThat(helper.transcribe(file)).isInstanceOf(MealTranscription.Unavailable::class.java)
        assertThat(creations).isEqualTo(0)
        val engine = FakeSession()
        assertThat(transcriber(engine, available = false).transcribe(file)).isInstanceOf(MealTranscription.Unavailable::class.java)
        assertThat(engine.checked).isFalse()
        assertThat(engine.started).isFalse()
    }

    @Test fun absentRussianModel_doesNotListenOrDownload() = runTest {
        val engine = FakeSession().apply { languages = listOf("en-US") }
        val result = transcriber(engine).transcribe(wav()) as MealTranscription.Unavailable
        assertThat(result.message).contains("Русская модель")
        assertThat(engine.checked).isTrue()
        assertThat(engine.started).isFalse()
        assertThat(engine.closed).isTrue()
    }

    @Test fun failedSupportCheck_neverFallsBackToListening() = runTest {
        val engine = object : FakeSession() {
            override suspend fun installedLanguages(intent: Intent): List<String> = error("Unsupported audio source")
        }
        val file = wav()
        assertThat(transcriber(engine).transcribe(file)).isInstanceOf(MealTranscription.Unavailable::class.java)
        assertThat(engine.started).isFalse()
        assertThat(engine.closed).isTrue()
        assertThat(file.length()).isEqualTo(32_044L)
    }

    @Test fun cancellationClosesRecognizer_andRetainsRecording() = runTest {
        val waiting = kotlinx.coroutines.CompletableDeferred<Unit>()
        val engine = object : FakeSession() {
            override suspend fun installedLanguages(intent: Intent): List<String> { waiting.complete(Unit); awaitCancellation() }
        }
        val file = wav()
        val operation = async { transcriber(engine).transcribe(file) }
        waiting.await()
        operation.cancelAndJoin()
        runCurrent()
        assertThat(engine.closed).isTrue()
        assertThat(engine.started).isFalse()
        assertThat(file.length()).isEqualTo(32_044L)
    }

    @Test fun wavContainerDoesNotEnterRecognitionStream() {
        val file = wav()
        val pcm = RecordedMealPcm.read(file)
        assertThat(pcm.size).isEqualTo(32_000)
        assertThat(pcm.take(5)).containsExactly(0.toByte(), 1.toByte(), 2.toByte(), 3.toByte(), 4.toByte()).inOrder()
    }
}
