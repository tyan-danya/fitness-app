package com.dtyan.fitdiary.data.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SnapshotFingerprintTest {
    @get:Rule val folder = TemporaryFolder()
    private fun snapshot(created: Long, description: String = "Два яйца", media: ByteArray = byteArrayOf(1, 2, 3)): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("diary.json"))
            zip.write("""{"createdAt":$created,"tables":{"meals":[{"name":"$description"}]},"settings":{"diaryId":"a"}}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("meal_audio/example.wav")); zip.write(media); zip.closeEntry()
        }
        return file
    }
    @Test fun transportTimestampDoesNotUploadUnchangedDiaryAgain() {
        assertThat(SnapshotFingerprint.of(snapshot(1))).isEqualTo(SnapshotFingerprint.of(snapshot(2)))
    }
    @Test fun editedDescriptionOrAudioMustSyncEvenWhenMealIdsStayTheSame() {
        val original = SnapshotFingerprint.of(snapshot(1))
        assertThat(SnapshotFingerprint.of(snapshot(1, "Три яйца"))).isNotEqualTo(original)
        assertThat(SnapshotFingerprint.of(snapshot(1, media = byteArrayOf(1, 2, 4)))).isNotEqualTo(original)
    }

    private fun raw(vararg entries: Pair<String, ByteArray>): File = folder.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
        }
    }

    @Test fun objectAndArchiveOrderDoNotCreateAnotherUploadButRecordTimestampsDo() {
        val first = raw("diary.json" to """{"createdAt":1,"tables":{"meals":[{"name":"meal","timestamp":5}]},"settings":{"a":1,"b":2}}""".toByteArray(), "media" to byteArrayOf(1))
        val reordered = raw("media" to byteArrayOf(1), "diary.json" to """{"settings":{"b":2,"a":1},"tables":{"meals":[{"timestamp":5,"name":"meal"}]},"createdAt":2}""".toByteArray())
        val edited = raw("diary.json" to """{"createdAt":1,"tables":{"meals":[{"name":"meal","timestamp":6}]},"settings":{"a":1,"b":2}}""".toByteArray(), "media" to byteArrayOf(1))
        assertThat(SnapshotFingerprint.of(first)).isEqualTo(SnapshotFingerprint.of(reordered))
        assertThat(SnapshotFingerprint.of(first)).isNotEqualTo(SnapshotFingerprint.of(edited))
    }

    @Test fun fileBytesCannotImpersonateAnotherArchiveEntry() {
        val diary = "diary.json" to """{"createdAt":1,"tables":{}}""".toByteArray()
        val twoFiles = raw(diary, "a" to byteArrayOf(120), "b" to byteArrayOf(121))
        // The former name + zero + raw-byte framing gave these archives identical hash input.
        val oneFile = raw(diary, "a" to byteArrayOf(120, 98, 0, 121))
        assertThat(SnapshotFingerprint.of(twoFiles)).isNotEqualTo(SnapshotFingerprint.of(oneFile))
    }

    @Test fun missingManifestTraversalAndDecompressedSizeLimitAreRejected() {
        assertThat(runCatching { SnapshotFingerprint.of(raw("a" to byteArrayOf(1))) }.isFailure).isTrue()
        val diary = "diary.json" to "{}".toByteArray()
        assertThat(runCatching { SnapshotFingerprint.of(raw(diary, "../private" to byteArrayOf(1))) }.isFailure).isTrue()
        assertThat(runCatching { SnapshotFingerprint.of(raw(diary, "media" to ByteArray(10 * 1024 * 1024 + 1))) }.isFailure).isTrue()
    }
}
