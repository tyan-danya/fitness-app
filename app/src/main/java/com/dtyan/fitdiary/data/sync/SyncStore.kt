package com.dtyan.fitdiary.data.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Credentials never enter diary backups or Android cloud/device-transfer backups. */
interface SecretCipher {
    fun encrypt(value: String): String
    fun decrypt(value: String): String
}

class DeviceSecretCipher : SecretCipher {
    private val alias = "fitdiary-sync-v1"
    @Synchronized private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    override fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
    override fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        }
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
}

data class SyncSession(val accountId: String, val username: String, val token: String, val generation: String, val deviceId: String)
data class SyncStatus(
    val signedIn: Boolean = false,
    val username: String = "",
    val enabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val lastSyncedAt: Long = 0,
    val busy: Boolean = false,
    val message: String? = null,
    val reportsVersion: Long = 0,
    val snapshotSha256: String? = null,
    val uploadQueued: Boolean = false,
    val planRead: PlanRead = PlanRead.IDLE,
    val planError: String? = null,
    val lastPlansAt: Long = 0,
)

enum class PlanRead { IDLE, QUEUED, CHECKING }

class SyncStore(context: Context, private val cipher: SecretCipher = DeviceSecretCipher()) {
    private val prefs = context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE)
    private val planFile = AtomicFile(File(context.noBackupFilesDir, "fitdiary-plan-reports.json"))
    private var memoryPlans: Pair<String, CachedPlanReports>? = null
    private val mutableStatus = MutableStateFlow(readStatus())
    val status = mutableStatus.asStateFlow()
    private fun readStatus() = SyncStatus(
        signedIn = prefs.contains("token"), username = prefs.getString("username", "").orEmpty(),
        enabled = prefs.getBoolean("enabled", false), wifiOnly = prefs.getBoolean("wifiOnly", true),
        lastSyncedAt = prefs.getLong("lastSyncedAt", 0), message = prefs.getString("message", null)?.let(::readableSyncMessage),
        reportsVersion = prefs.getLong("reportsVersion", 0), snapshotSha256 = prefs.getString("snapshotSha256", null),
        planError = prefs.getString("planError", null), lastPlansAt = prefs.getLong("lastPlansAt", 0),
    )
    private fun refresh(resetWork: Boolean = false) {
        val saved = readStatus()
        val active = mutableStatus.value
        mutableStatus.value = if (resetWork || !saved.enabled || !saved.signedIn) saved
            else saved.copy(busy = active.busy, uploadQueued = active.uploadQueued, planRead = active.planRead)
    }
    @Synchronized fun session(): SyncSession? {
        val encrypted = prefs.getString("token", null) ?: return null
        return runCatching {
            SyncSession(prefs.getString("accountId", null) ?: error("No account"),
                prefs.getString("username", "").orEmpty(), cipher.decrypt(encrypted),
                prefs.getString("generation", null) ?: error("No session"),
                prefs.getString("deviceId", null) ?: error("No device"))
        }.getOrElse {
            clearSession("Войдите снова: ключ устройства недоступен")
            null
        }
    }
    /** A different login must never upload the previous owner's local diary. */
    @Synchronized fun connect(accountId: String, username: String, token: String) {
        UUID.fromString(accountId)
        require(token.isNotBlank() && token.length <= 16_384) { "Сервер не вернул корректную сессию" }
        val bound = prefs.getString("boundAccountId", null)
        require(bound == null || bound == accountId) {
            "Этот дневник уже связан с другой учётной записью. Войдите в прежнюю учётку; чужие данные отправлены не будут."
        }
        val encrypted = cipher.encrypt(token)
        val deviceId = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString()
        check(prefs.edit().putString("token", encrypted).putString("accountId", accountId)
            .putString("boundAccountId", accountId).putString("username", username)
            .putString("deviceId", deviceId).putString("generation", UUID.randomUUID().toString())
            .putLong("reportsVersion", status.value.reportsVersion + 1)
            .putBoolean("enabled", true).remove("message").remove("planError").remove("lastPlansAt").commit()) { "Не удалось сохранить подключение" }
        refresh(resetWork = true)
    }
    @Synchronized fun isCurrent(session: SyncSession): Boolean =
        prefs.getString("accountId", null) == session.accountId &&
            prefs.getString("generation", null) == session.generation && prefs.contains("token")
    @Synchronized fun clearSession(message: String? = null) {
        planFile.delete(); memoryPlans = null
        val persisted = prefs.edit().remove("token").remove("generation").remove("reports")
            .remove("planError").remove("lastPlansAt").putBoolean("enabled", false)
            .putLong("reportsVersion", status.value.reportsVersion + 1)
            .putString("message", message).commit()
        // Binding, device ID and history deliberately survive logout.
        refresh()
        check(persisted) { "Не удалось сохранить выход из учётной записи" }
    }
    @Synchronized fun expireSession(session: SyncSession) {
        if (isCurrent(session)) clearSession("Сессия закончилась. Войдите снова. Записи сохранены на телефоне.")
    }
    @Synchronized fun setEnabled(value: Boolean) {
        require(!value || session() != null) { "Сначала войдите в учётную запись" }
        val persisted = prefs.edit().putBoolean("enabled", value).commit()
        refresh()
        check(persisted) { "Не удалось сохранить настройку синхронизации" }
    }
    @Synchronized fun setWifiOnly(value: Boolean) {
        val persisted = prefs.edit().putBoolean("wifiOnly", value).commit()
        refresh()
        check(persisted) { "Не удалось сохранить настройку сети" }
    }
    @Synchronized fun uploadQueued(session: SyncSession) {
        if (isCurrent(session) && status.value.enabled && !status.value.busy)
            mutableStatus.value = status.value.copy(uploadQueued = true)
    }
    @Synchronized fun setBusy(session: SyncSession, value: Boolean) {
        if (isCurrent(session) && status.value.enabled)
            mutableStatus.value = status.value.copy(busy = value, uploadQueued = false)
    }
    @Synchronized fun setPlanRead(session: SyncSession, read: PlanRead) {
        if (isCurrent(session) && status.value.enabled)
            mutableStatus.value = status.value.copy(planRead = read)
    }
    @Synchronized fun planError(session: SyncSession, message: String) {
        if (isCurrent(session) && status.value.enabled) {
            prefs.edit().putString("planError", message).apply()
            refresh()
        }
    }
    @Synchronized fun message(session: SyncSession?, value: String?) {
        if (session != null && !isCurrent(session)) return
        prefs.edit().putString("message", value).commit(); refresh()
    }
    @Synchronized fun fingerprint(session: SyncSession): String? =
        if (isCurrent(session)) prefs.getString("fingerprint", null) else null
    @Synchronized fun uploaded(session: SyncSession, fingerprint: String, revision: Long, snapshotSha256: String? = null) {
        if (!isCurrent(session)) return
        check(prefs.edit().putString("fingerprint", fingerprint).putLong("revision", revision)
            .apply { if (snapshotSha256 != null) putString("snapshotSha256", snapshotSha256) }
            .putLong("lastSyncedAt", System.currentTimeMillis()).remove("message").commit())
        refresh()
    }
    @Synchronized fun cacheReports(session: SyncSession, json: String) {
        if (isCurrent(session)) {
            check(prefs.edit().putString("reports", json).putLong("reportsVersion", status.value.reportsVersion + 1)
                .putLong("lastPlansAt", System.currentTimeMillis()).remove("planError").commit())
            refresh()
        }
    }
    @Synchronized fun reportsJson(): String = if (session() != null)
        prefs.getString("reports", "{\"reports\":[]}").orEmpty() else "{\"reports\":[]}"

    /** Atomic private file, excluded from backups; parse once per process/cache update, not per frame. */
    @Synchronized fun planReports(session: SyncSession? = session()): CachedPlanReports {
        if (session == null || !isCurrent(session)) return CachedPlanReports()
        memoryPlans?.takeIf { it.first == session.accountId }?.let { return it.second }
        val result = runCatching {
            planFile.openRead().use { input ->
                val bytes = input.readBytesBounded(ReportHistory.MAX_CACHE_BYTES)
                val root = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
                require(root["accountId"]?.jsonPrimitive?.contentOrNull == session.accountId)
                val rows = root.getValue("reports").jsonArray.map { it.jsonObject }
                require(rows.size <= ReportHistory.MAX_PLANS)
                CachedPlanReports(root["headId"]?.jsonPrimitive?.contentOrNull, rows,
                    root["truncated"]?.jsonPrimitive?.booleanOrNull == true,
                    root["dailyPriority"]?.jsonPrimitive?.booleanOrNull == true,
                    root["nutritionRead"]?.jsonPrimitive?.booleanOrNull == true)
            }
        }.getOrDefault(CachedPlanReports())
        memoryPlans = session.accountId to result
        return result
    }

    @Synchronized fun cacheReportHistory(session: SyncSession, result: FetchedReports) {
        if (!isCurrent(session)) return
        require(result.plans.reports.size <= ReportHistory.MAX_PLANS)
        val text = buildJsonObject {
            put("accountId", session.accountId); put("headId", result.plans.headId)
            put("reports", JsonArray(result.plans.reports)); put("truncated", result.plans.truncated)
            put("dailyPriority", result.plans.dailyPriority)
            put("nutritionRead", result.plans.nutritionRead)
        }.toString().toByteArray(Charsets.UTF_8)
        require(text.size <= ReportHistory.MAX_CACHE_BYTES)
        val output = planFile.startWrite()
        try { output.write(text); planFile.finishWrite(output) }
        catch (failure: Exception) { planFile.failWrite(output); throw failure }
        memoryPlans = session.accountId to result.plans
        cacheReports(session, result.latest.toString())
    }

    private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer); if (count < 0) break
            require(output.size() + count <= limit) { "Кэш планов слишком велик" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
