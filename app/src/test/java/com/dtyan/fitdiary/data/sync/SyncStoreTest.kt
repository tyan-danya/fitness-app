package com.dtyan.fitdiary.data.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = android.app.Application::class, sdk = [28])
class SyncStoreTest {
    private lateinit var store: SyncStore
    private val owner = UUID.randomUUID().toString()
    private val cipher = object : SecretCipher {
        override fun encrypt(value: String) = "test:" + value.reversed()
        override fun decrypt(value: String) = value.removePrefix("test:").reversed()
    }
    @Before fun prepare() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).edit().clear().commit()
        store = SyncStore(context, cipher)
    }
    @Test fun anotherLoginCannotUploadExistingOwnersDiaryAfterLogout() {
        store.connect(owner, "owner", "private-token")
        val original = requireNotNull(store.session())
        store.clearSession()
        assertThat(runCatching { store.connect(UUID.randomUUID().toString(), "other", "different") }.isFailure).isTrue()
        assertThat(store.session()).isNull()
        store.connect(owner, "owner", "new-token")
        assertThat(store.session()!!.deviceId).isEqualTo(original.deviceId)
    }
    @Test fun lateWorkerCannotUpdateReportsOrStatusOfNewSession() {
        store.connect(owner, "owner", "first")
        val old = requireNotNull(store.session())
        store.clearSession(); store.connect(owner, "owner", "second")
        assertThat(store.isCurrent(old)).isFalse()
        store.uploaded(old, "stale", 99)
        store.cacheReports(old, "other reports")
        store.message(old, "old failure")
        store.expireSession(old)
        assertThat(store.session()?.token).isEqualTo("second")
        assertThat(store.status.value.lastSyncedAt).isEqualTo(0)
        assertThat(store.status.value.message).isNull()
        assertThat(store.reportsJson()).doesNotContain("other reports")
    }
    @Test fun brokenDeviceKeyRequiresLoginInsteadOfLeakingEncryptedToken() {
        store.connect(owner, "owner", "private-token")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val broken = SyncStore(context, object : SecretCipher {
            override fun encrypt(value: String): String = error("Unavailable")
            override fun decrypt(value: String): String = error("Unavailable")
        })
        assertThat(broken.session()).isNull()
        assertThat(broken.status.value.signedIn).isFalse()
        assertThat(broken.status.value.message).contains("Войдите снова")
    }

    @Test fun pauseAndLogoutSurviveRestartAndCachedReportsRequireCurrentLogin() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store.connect(owner, "owner", "private-token")
        val session = store.session()!!
        store.cacheReports(session, "{\"reports\":[{\"title\":\"Private report\"}]}")
        store.setEnabled(false); store.setWifiOnly(false)
        val restarted = SyncStore(context, cipher)
        assertThat(restarted.status.value.enabled).isFalse()
        assertThat(restarted.status.value.wifiOnly).isFalse()
        assertThat(restarted.reportsJson()).contains("Private report")
        assertThat(context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).getString("token", ""))
            .doesNotContain("private-token")
        restarted.clearSession()
        val loggedOut = SyncStore(context, cipher)
        assertThat(loggedOut.status.value.signedIn).isFalse()
        assertThat(loggedOut.reportsJson()).doesNotContain("Private report")
        assertThat(runCatching { loggedOut.setEnabled(true) }.isFailure).isTrue()
        loggedOut.connect(owner, "owner", "replacement-token")
        assertThat(loggedOut.session()!!.deviceId).isEqualTo(session.deviceId)
        assertThat(loggedOut.isCurrent(session)).isFalse()
    }

    @Test fun emptyServerTokenCannotReplaceValidSession() {
        store.connect(owner, "owner", "first")
        val first = store.session()!!
        assertThat(runCatching { store.connect(owner, "owner", "  ") }.isFailure).isTrue()
        assertThat(store.isCurrent(first)).isTrue()
    }

    @Test fun enabledLegacyAccountKeepsItsFullSyncAndCachedReportsOnUpgrade() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val generation = UUID.randomUUID().toString()
        val deviceId = UUID.randomUUID().toString()
        val reports = """{"reports":[{"title":"Saved report"}]}"""
        context.getSharedPreferences("fitdiary_sync", Context.MODE_PRIVATE).edit()
            .putString("accountId", owner).putString("boundAccountId", owner)
            .putString("token", cipher.encrypt("previous-token")).putString("username", "owner")
            .putString("generation", generation).putString("deviceId", deviceId)
            .putBoolean("enabled", true).putBoolean("wifiOnly", false)
            .putString("fingerprint", "existing-backup").putString("snapshotSha256", "previous-snapshot")
            .putLong("lastSyncedAt", 12345).putLong("reportsVersion", 5).putString("reports", reports)
            .putString("message", "Unable to resolve host").commit()

        val upgraded = SyncStore(context, cipher)
        val session = requireNotNull(upgraded.session())
        assertThat(session).isEqualTo(SyncSession(owner, "owner", "previous-token", generation, deviceId))
        assertThat(upgraded.status.value.enabled).isTrue()
        assertThat(upgraded.status.value.wifiOnly).isFalse()
        assertThat(upgraded.status.value.lastSyncedAt).isEqualTo(12345L)
        assertThat(upgraded.status.value.snapshotSha256).isEqualTo("previous-snapshot")
        assertThat(upgraded.fingerprint(session)).isEqualTo("existing-backup")
        assertThat(upgraded.reportsJson()).isEqualTo(reports)
        assertThat(upgraded.status.value.lastPlansAt).isEqualTo(0L)
        assertThat(upgraded.status.value.message).contains("адрес сервера")
    }
}
