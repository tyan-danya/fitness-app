package com.dtyan.fitdiary.data.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface MealAudioRecorder {
    suspend fun record(file: File, onProgress: (Long) -> Unit): Long
    val level: Float get() = 0f
    fun stop()
}

/** One microphone owner, one local PCM file. No recognizer, service or network is started. */
class PcmMealAudioRecorder : MealAudioRecorder {
    private val stopped = AtomicBoolean(false)
    @Volatile override var level = 0f
        private set
    override fun stop() { stopped.set(true) }

    @SuppressLint("MissingPermission") // The UI requests RECORD_AUDIO before starting this operation.
    override suspend fun record(file: File, onProgress: (Long) -> Unit): Long = withContext(Dispatchers.IO) {
        val minimum = AudioRecord.getMinBufferSize(WavPcm.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        require(minimum > 0) { "Микрофон не поддерживает запись" }
        val microphone = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(WavPcm.SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(minimum, 8192)).build()
        var bytes = 0L
        try {
            require(microphone.state == AudioRecord.STATE_INITIALIZED) { "Не удалось открыть микрофон" }
            RandomAccessFile(file, "rw").use { output ->
                output.setLength(0)
                WavPcm.writeHeader(output, 0)
                try {
                    if (!stopped.get()) microphone.startRecording()
                    val buffer = ByteArray(4096)
                    while (!stopped.get() && bytes < WavPcm.MAX_BYTES) {
                        currentCoroutineContext().ensureActive()
                        val size = minOf(buffer.size.toLong(), WavPcm.MAX_BYTES - bytes).toInt()
                        val read = microphone.read(buffer, 0, size, AudioRecord.READ_BLOCKING)
                        if (read < 0) throw IOException("Запись с микрофона прервана")
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        bytes += read
                        level = WavPcm.displayLevel(buffer, read)
                        withContext(Dispatchers.Main.immediate) { onProgress(WavPcm.durationMs(bytes)) }
                    }
                } finally {
                    runCatching { microphone.stop() }
                    // Also finalise partial recordings when the screen closes or the job is cancelled.
                    WavPcm.writeHeader(output, bytes - bytes % 2)
                    output.setLength(44 + bytes - bytes % 2)
                }
            }
        } finally { microphone.release() }
        WavPcm.durationMs(bytes)
    }
}

object WavPcm {
    const val SAMPLE_RATE = 16_000
    const val BYTES_PER_SECOND = 32_000L
    const val MAX_BYTES = BYTES_PER_SECOND * 120
    fun durationMs(bytes: Long): Long = bytes * 1000 / BYTES_PER_SECOND

    /** RMS of the actual signed little-endian PCM block, mapped from −55 dBFS to full scale. */
    fun displayLevel(buffer: ByteArray, count: Int): Float {
        val samples = count.coerceIn(0, buffer.size) / 2
        if (samples == 0) return 0f
        var energy = 0.0
        for (i in 0 until samples) {
            val sample = (buffer[2 * i + 1].toInt() shl 8) or (buffer[2 * i].toInt() and 255)
            energy += sample.toDouble() * sample
        }
        if (energy == 0.0) return 0f
        val db = 10.0 * kotlin.math.log10(energy / samples / (32768.0 * 32768.0))
        return ((db + 55.0) / 55.0).coerceIn(0.0, 1.0).toFloat()
    }

    fun writeHeader(output: RandomAccessFile, bytes: Long) {
        require(bytes in 0..MAX_BYTES && bytes % 2 == 0L)
        output.seek(0)
        output.writeBytes("RIFF"); output.writeInt(Integer.reverseBytes((bytes + 36).toInt()))
        output.writeBytes("WAVEfmt "); output.writeInt(Integer.reverseBytes(16))
        output.writeShort(java.lang.Short.reverseBytes(1).toInt())
        output.writeShort(java.lang.Short.reverseBytes(1).toInt())
        output.writeInt(Integer.reverseBytes(SAMPLE_RATE))
        output.writeInt(Integer.reverseBytes(BYTES_PER_SECOND.toInt()))
        output.writeShort(java.lang.Short.reverseBytes(2).toInt())
        output.writeShort(java.lang.Short.reverseBytes(16).toInt())
        output.writeBytes("data"); output.writeInt(Integer.reverseBytes(bytes.toInt()))
    }

    /** The draft path is persisted before recording. Recover a partial WAV after process death. */
    fun recover(file: File): Long {
        require(file.isFile && file.length() > 44) { "Аудиозапись пуста. Запишите ещё раз." }
        val bytes = (file.length() - 44).coerceAtMost(MAX_BYTES).let { it - it % 2 }
        require(bytes > 0)
        RandomAccessFile(file, "rw").use { output ->
            WavPcm.writeHeader(output, bytes)
            output.setLength(44 + bytes)
        }
        return durationMs(bytes)
    }
}
