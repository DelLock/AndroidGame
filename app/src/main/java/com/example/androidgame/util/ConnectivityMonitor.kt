package com.example.androidgame.util

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.util.Log
import com.example.androidgame.data.DroneRepository
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Следит за сетью и сообщает репозиторию, есть ли интернет. Подпиской управляет DroneApp:
 * регистрирует, пока виден хотя бы один экран, и отписывает, когда приложение уходит в фон.
 */
@Singleton
class ConnectivityMonitor @Inject constructor(
    private val cm: ConnectivityManager,
    @Named("main") private val mainHandler: Handler,
    private val repository: DroneRepository,
) {
    private fun onChange(online: Boolean) = repository.onSystemNetworkChanged(online)

    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) {
            onChange(false)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            onChange(hasInternet(networkCapabilities))
        }
    }

    fun register() {
        if (registered) return
        onChange(currentlyOnline())
        try {
            // Handler главного потока: состояние меняется из того же потока, что и действия пользователя.
            cm.registerDefaultNetworkCallback(callback, mainHandler)
            registered = true
        } catch (e: RuntimeException) {
            Log.e("ConnectivityMonitor", "Failed to register network callback", e)
            onChange(true)
        }
    }

    fun unregister() {
        if (!registered) return
        cm.unregisterNetworkCallback(callback)
        registered = false
    }

    private fun currentlyOnline(): Boolean {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return hasInternet(caps)
    }

    private fun hasInternet(caps: NetworkCapabilities): Boolean =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
