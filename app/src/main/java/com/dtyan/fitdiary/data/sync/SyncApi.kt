package com.dtyan.fitdiary.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class SyncApiException(val statusCode: Int, val errorCode: String?, message: String) : IOException(message)

interface SyncTransport {
    fun request(method: String, path: String, token: String? = null, json: String? = null,
                file: File? = null, revision: Long? = null, operationId: String? = null): JsonObject
}

class SyncApi : SyncTransport {
    companion object {
        const val BASE_URL = "https://xn--b1aadfqb1a2ahe.xn--p1ai/api/fitdiary/v1"
        const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    }
    override fun request(method: String, path: String, token: String?, json: String?,
                file: File?, revision: Long?, operationId: String?): JsonObject {
        require(path.startsWith("/") && !path.contains("..") && !path.contains("\\"))
        require(json == null || file == null)
        val connection = URL(BASE_URL + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            revision?.let { connection.setRequestProperty("If-Match", "\"$it\"") }
            operationId?.let { connection.setRequestProperty("Idempotency-Key", it) }
            if (file != null) {
                require(file.length() in 1..100L * 1024 * 1024) { "Снимок дневника превышает 100 МБ" }
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/zip")
                connection.setFixedLengthStreamingMode(file.length())
                connection.outputStream.use { output -> file.inputStream().use { it.copyTo(output) } }
            } else if (json != null) {
                val bytes = json.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer); if (count < 0) break
                    require(output.size() + count <= MAX_RESPONSE_BYTES) { "Слишком большой ответ сервера" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: byteArrayOf()
            val result = runCatching { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject }.getOrNull()
            if (code !in 200..299) {
                val error = result?.get("detail")?.let { detail ->
                    runCatching { detail.jsonObject["code"]?.jsonPrimitive?.content }.getOrNull()
                } ?: result?.get("error")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                    ?: result?.get("detail")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                val message = when {
                    code == 401 -> "Войдите в учётную запись заново"
                    code == 403 -> "Нет доступа к этому дневнику"
                    code == 404 -> "Сервис дневника пока недоступен"
                    code == 409 && error in setOf("quota_exceeded", "account_quota_exceeded") -> "На сервере закончилось место для дневника. Запись на телефоне сохранена."
                    code == 409 && error in setOf("request_limit", "device_limit", "snapshot_limit") -> "Достигнут лимит сервиса. Записи сохранены на телефоне; обратитесь к администратору."
                    code == 409 -> "Данные на сервере изменились. Синхронизация будет повторена."
                    code == 413 -> "Снимок дневника слишком большой"
                    code == 422 -> "Сервер не принял формат снимка. Записи сохранены на телефоне."
                    code == 429 -> "Слишком много запросов. Попробуйте позже."
                    else -> "Не удалось связаться с сервером дневника ($code)"
                }
                throw SyncApiException(code, error, message)
            }
            return result ?: if (code == 204) JsonObject(emptyMap()) else throw IOException("Некорректный ответ сервера")
        } finally { connection.disconnect() }
    }
}
