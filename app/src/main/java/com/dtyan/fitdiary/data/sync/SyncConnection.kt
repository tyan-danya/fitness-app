package com.dtyan.fitdiary.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class SyncLink {
    OFFLINE, METERED, UNMETERED;

    fun allows(unmeteredOnly: Boolean): Boolean = this == UNMETERED || (this == METERED && !unmeteredOnly)
}

/** One default-network callback for the application, including VPN or unmetered Ethernet. */
internal class SyncConnection(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val mutableLink = MutableStateFlow(classify(manager?.getNetworkCapabilities(manager.activeNetwork)))
    val link = mutableLink.asStateFlow()

    fun observe(changed: (SyncLink, SyncLink) -> Unit) {
        manager?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null

            private fun publish(next: SyncLink) {
                val previous = mutableLink.value
                if (previous == next) return
                mutableLink.value = next
                changed(previous, next)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                current = network
                publish(classify(capabilities))
            }

            override fun onLost(network: Network) {
                if (current == network) {
                    current = null
                    publish(SyncLink.OFFLINE)
                }
            }
        })
    }

    private fun classify(caps: NetworkCapabilities?): SyncLink = when {
        // Android's connectivity probe can be blocked even when the FitDiary hostname is reachable.
        // Let the real HTTPS request decide whether this route reaches our service.
        caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> SyncLink.OFFLINE
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> SyncLink.UNMETERED
        else -> SyncLink.METERED
    }
}

internal fun syncFailureMessage(error: Throwable): String {
    if (error is SyncApiException) return error.message ?: "Сервер не принял запрос"
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    return when {
        causes.any { it is UnknownHostException } -> HOST_UNAVAILABLE
        causes.any { it is SocketTimeoutException } -> "Сервер не ответил вовремя. Попробуйте позже."
        causes.any { it is SSLException } -> "Не удалось установить защищённое соединение с сервером."
        causes.any { it is ConnectException || it is IOException } -> "Не удалось соединиться с сервером. Проверьте подключение."
        else -> error.message?.let(::readableSyncMessage) ?: "Не удалось выполнить синхронизацию."
    }
}

private const val HOST_UNAVAILABLE = "Не удалось определить адрес сервера. Проверьте подключение к интернету."

/** Versions through 1.16 could persist the raw Android resolver exception. */
internal fun readableSyncMessage(value: String): String =
    if (value.contains("resolve host", ignoreCase = true) || value.contains("getaddrinfo", ignoreCase = true))
        HOST_UNAVAILABLE else value
