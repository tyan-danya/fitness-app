package com.dtyan.fitdiary.data.audio

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.dtyan.fitdiary.data.MealMediaStore
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface MealTranscription {
    data class Text(val value: String) : MealTranscription
    data class Unavailable(val message: String) : MealTranscription
}

fun interface MealAudioTranscriber {
    suspend fun transcribe(file: File): MealTranscription
}

/**
 * Optional recognition of a completed local recording, never a recording replacement.
 * Offline stays on-device. The system network-capable service is used only by explicit choice.
 * Android documents that external PCM support is recognizer-dependent: preflight must succeed.
 * The caller must release AudioRecord before calling this class, and may cancel at any time.
 */
class RecordedMealTranscriber internal constructor(
    private val apiLevel: () -> Int,
    private val isAvailable: () -> Boolean,
    private val createSession: () -> MealRecognitionSession,
    private val cacheDirectory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val online: Boolean = false,
) : MealAudioTranscriber {
    constructor(context: Context, online: Boolean = false) : this(
        online = online,
        cacheDirectory = context.applicationContext.cacheDir,
        apiLevel = { Build.VERSION.SDK_INT },
        isAvailable = { Build.VERSION.SDK_INT >= 33 && if (online) SpeechRecognizer.isRecognitionAvailable(context.applicationContext)
            else SpeechRecognizer.isOnDeviceRecognitionAvailable(context.applicationContext) },
        createSession = {
            if (Build.VERSION.SDK_INT >= 33) AndroidMealRecognitionSession(context.applicationContext, online)
            else error("Recorded audio recognition requires Android 13")
        },
    )

    override suspend fun transcribe(file: File): MealTranscription = withContext(mainDispatcher) {
        if (Build.VERSION.SDK_INT < 33 || apiLevel() < 33) return@withContext unavailable("Расшифровка записи доступна на Android 13 и новее.")
        try {
            if (!isAvailable()) return@withContext unavailable(if (online) "На телефоне нет системной службы распознавания речи." else "На устройстве нет локального распознавания речи.")
            withContext(ioDispatcher) {
                val pcm = RecordedMealPcm.read(file)
                val samples = File.createTempFile("meal-recognition-", ".pcm", cacheDirectory)
                try {
                    samples.writeBytes(pcm)
                    ParcelFileDescriptor.open(samples, ParcelFileDescriptor.MODE_READ_ONLY).use { source ->
                        // Android keeps the opened inode available to the recognizer until its descriptor closes.
                        samples.delete()
                        withContext(mainDispatcher) {
                            val session = createSession()
                            try { recognize(session, source) } finally { session.close() }
                        }
                    }
                } finally { samples.delete() }
            }
        } catch (e: TimeoutCancellationException) {
            unavailable("Служба распознавания не ответила вовремя.")
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            unavailable("Устройство не смогло расшифровать эту запись.")
        }
    }

    @RequiresApi(33)
    private suspend fun recognize(session: MealRecognitionSession, source: ParcelFileDescriptor): MealTranscription {
        val intent = recordedAudioIntent(source, online)
        val languages = withTimeout(5_000) { session.supportedLanguages(intent) }
        if (languages.none { Locale.forLanguageTag(it.replace('_', '-')).language == "ru" }) {
            return unavailable(if (online) "Служба не поддерживает русский язык для этой записи." else "Русская модель для локального распознавания не установлена.")
        }
        val text = withTimeout(145_000) { session.recognize(intent) }.trim()
        return if (text.isBlank()) unavailable("Речь не распознана. Можно написать описание вручную.")
        else MealTranscription.Text(text.take(12_000))
    }

    private fun unavailable(reason: String) = MealTranscription.Unavailable("$reason Аудиозапись остаётся доступна.")
}

@RequiresApi(33)
internal fun recordedAudioIntent(source: ParcelFileDescriptor, online: Boolean = false): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !online)
    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, WavPcm.SAMPLE_RATE)
    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
}

internal interface MealRecognitionSession {
    suspend fun supportedLanguages(intent: Intent): List<String>
    suspend fun recognize(intent: Intent): String
    fun close()
}

/** Only this adapter touches Android's recognizer; tests can verify the fail-closed policy. */
@RequiresApi(33)
private class AndroidMealRecognitionSession(context: Context, private val online: Boolean) : MealRecognitionSession {
    private val recognizer = if (online) SpeechRecognizer.createSpeechRecognizer(context)
        else SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    private val mainExecutor = Executor { command -> context.mainExecutor.execute(command) }
    init { recognizer.setRecognitionListener(EmptyRecognitionListener()) }

    override suspend fun supportedLanguages(intent: Intent): List<String> = suspendCancellableCoroutine { continuation ->
        recognizer.checkRecognitionSupport(intent, mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                if (!continuation.isActive) return
                // An on-device service should not require remote recognition for this request.
                if (online) {
                    continuation.resume(recognitionSupport.onlineLanguages)
                } else if (recognitionSupport.onlineLanguages.isNotEmpty()) {
                    continuation.resumeWithException(IllegalStateException("Only local recognition is allowed"))
                } else continuation.resume(recognitionSupport.installedOnDeviceLanguages)
            }
            override fun onError(error: Int) {
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Support check failed: $error"))
            }
        })
    }

    override suspend fun recognize(intent: Intent): String = suspendCancellableCoroutine { continuation ->
        val segments = mutableListOf<String>()
        fun result(bundle: Bundle?): String = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        recognizer.setRecognitionListener(object : EmptyRecognitionListener() {
            override fun onResults(results: Bundle?) {
                if (continuation.isActive) continuation.resume(result(results).ifBlank { segments.joinToString(" ") })
            }
            override fun onSegmentResults(segmentResults: Bundle) {
                result(segmentResults).takeIf { it.isNotBlank() }?.let(segments::add)
            }
            override fun onEndOfSegmentedSession() {
                if (continuation.isActive) continuation.resume(segments.joinToString(" "))
            }
            override fun onError(error: Int) {
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Recognition failed: $error"))
            }
        })
        recognizer.startListening(intent)
    }

    override fun close() { runCatching { recognizer.cancel() }; recognizer.destroy() }
}

private open class EmptyRecognitionListener : RecognitionListener {
    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onError(error: Int) = Unit
    override fun onResults(results: Bundle?) = Unit
    override fun onPartialResults(partialResults: Bundle?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}

/** Validated, bounded PCM extraction also handles imported WAV files with extra chunks. */
internal object RecordedMealPcm {
    fun read(file: File): ByteArray {
        MealMediaStore.validateAudioFile(file)
        return RandomAccessFile(file, "r").use { input ->
            input.seek(12)
            while (input.filePointer < input.length()) {
                val key = ByteArray(4).also(input::readFully).toString(Charsets.US_ASCII)
                val length = Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
                if (key == "data") return@use ByteArray(length.toInt()).also(input::readFully)
                input.seek(input.filePointer + length + (length and 1L))
            }
            error("WAV has no sample data")
        }
    }
}
