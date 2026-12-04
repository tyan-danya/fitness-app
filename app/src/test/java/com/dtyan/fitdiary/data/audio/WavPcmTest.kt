package com.dtyan.fitdiary.data.audio

import com.dtyan.fitdiary.data.MealMediaStore
import com.google.common.truth.Truth.assertThat
import java.io.RandomAccessFile
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WavPcmTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun headerMatchesPcm16Mono16k_andMaximumDuration() {
        val file = temporary.newFile("voice.wav")
        RandomAccessFile(file, "rw").use {
            WavPcm.writeHeader(it, WavPcm.MAX_BYTES)
            it.setLength(44 + WavPcm.MAX_BYTES)
        }
        assertThat(MealMediaStore.validateAudioFile(file)).isEqualTo(120_000L)
        assertThat(file.length()).isEqualTo(3_840_044L)
    }
    @Test fun recoveryFixesInterruptedHeader_andDiscardsOnlyIncompleteSample() {
        val file = temporary.newFile("partial.wav")
        RandomAccessFile(file, "rw").use { WavPcm.writeHeader(it, 0); it.setLength(32_045) }
        assertThat(WavPcm.recover(file)).isEqualTo(1000L)
        assertThat(file.length()).isEqualTo(32_044L)
        assertThat(MealMediaStore.validateAudioFile(file)).isEqualTo(1000L)
    }
    @Test(expected = IllegalArgumentException::class) fun emptyAudioDoesNotBecomeAResult() {
        val file = temporary.newFile("empty.wav")
        RandomAccessFile(file, "rw").use { WavPcm.writeHeader(it, 0) }
        WavPcm.recover(file)
    }
}
