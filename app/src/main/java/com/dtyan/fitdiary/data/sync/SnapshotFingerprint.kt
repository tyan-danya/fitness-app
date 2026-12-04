package com.dtyan.fitdiary.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Excludes transport timestamps but includes every persisted row, setting and attachment byte. */
object SnapshotFingerprint {
    private const val MAX_MANIFEST = 16 * 1024 * 1024
    private const val MAX_MEDIA = 10 * 1024 * 1024
    private const val MAX_TOTAL = 256L * 1024 * 1024
    private const val MAX_ENTRIES = 2001

    fun of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence().take(MAX_ENTRIES + 1).toList().sortedBy { it.name }
            require(entries.size in 1..MAX_ENTRIES && entries.map { it.name }.toSet().size == entries.size &&
                entries.any { it.name == "diary.json" }) { "Некорректный снимок дневника" }
            entries.forEach { entry ->
                require(!entry.isDirectory && entry.name.length <= 200 && !entry.name.startsWith('/') &&
                    !entry.name.contains('\\') && entry.name.split('/').none { it == ".." || it.isEmpty() }) {
                    "Некорректный путь снимка"
                }
                val name = entry.name.toByteArray(Charsets.UTF_8)
                digest.update(ByteBuffer.allocate(4).putInt(name.size).array())
                digest.update(name)
                // Hash each framed entry separately: file bytes cannot impersonate the next entry's name.
                val contentDigest = MessageDigest.getInstance("SHA-256")
                zip.getInputStream(entry).use { input ->
                    if (entry.name == "diary.json") {
                        val bytes = input.readBounded(MAX_MANIFEST)
                        total += bytes.size
                        val document = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
                        contentDigest.update(canonical(JsonObject(document.filterKeys { it != "createdAt" }))
                            .toString().toByteArray(Charsets.UTF_8))
                    } else {
                        val buffer = ByteArray(8192)
                        var size = 0L
                        while (true) {
                            val count = input.read(buffer); if (count < 0) break
                            size += count; total += count
                            require(size <= MAX_MEDIA && total <= MAX_TOTAL) { "Снимок дневника слишком большой" }
                            contentDigest.update(buffer, 0, count)
                        }
                    }
                }
                require(total <= MAX_TOTAL) { "Снимок дневника слишком большой" }
                digest.update(contentDigest.digest())
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun canonical(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.toSortedMap().mapValues { canonical(it.value) })
        is JsonArray -> JsonArray(element.map(::canonical)) // Row order stays meaningful.
        else -> element
    }

    private fun InputStream.readBounded(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer); if (count < 0) break
            require(output.size() + count <= limit) { "Дневник слишком большой" }
            output.write(buffer, 0, count)
        }
        require(output.size() > 0) { "В снимке нет дневника" }
        return output.toByteArray()
    }
}
