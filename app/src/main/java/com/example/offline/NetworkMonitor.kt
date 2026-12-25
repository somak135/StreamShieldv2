package com.example.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.example.data.NetworkKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether Android has a working internet connection: the default network has internet and was
 * validated (Android reached the internet through it). A network that is connected but carries
 * nothing (one bar) is not seen here; the switch to downloaded songs times out on that instead.
 *
 * Also whether that network costs data ([kind]: Wi-Fi or mobile data, for the video quality
 * settings; [NetworkKind.classify]).
 */
class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(currentlyOnline())
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _kind = MutableStateFlow(currentKind())

    /**
     * Whether the default network costs data. Kept as it was while there is no network (nothing
     * plays then, and the quality should not flip on every short drop).
     */
    val kind: StateFlow<NetworkKind> = _kind.asStateFlow()

    /** When [online] last changed (elapsed realtime). */
    @Volatile
    var changedAt: Long = SystemClock.elapsedRealtime()
        private set

    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            set(usable(caps))
            _kind.value = kindOf(caps)
        }
        override fun onLost(network: Network) = set(false)
        override fun onUnavailable() = set(false)
    }

    fun start() {
        if (registered || cm == null) return
        try {
            cm.registerDefaultNetworkCallback(callback)
            registered = true
        } catch (_: Exception) {
            // Too many callbacks registered, or no permission: assume online, timers still work.
        }
    }

    fun stop() {
        if (!registered) return
        try {
            cm?.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
        registered = false
    }

    /** Online without a break for at least [ms]. */
    fun onlineFor(ms: Long): Boolean = _online.value && SystemClock.elapsedRealtime() - changedAt >= ms

    private fun set(value: Boolean) {
        if (_online.value == value) return
        changedAt = SystemClock.elapsedRealtime()
        _online.value = value
    }

    private fun currentlyOnline(): Boolean = try {
        cm?.getNetworkCapabilities(cm.activeNetwork)?.let(::usable) ?: false
    } catch (_: Exception) {
        true
    }

    // Not known (no network at start, or no permission): mobile data, the one that saves data.
    private fun currentKind(): NetworkKind = try {
        cm?.getNetworkCapabilities(cm.activeNetwork)?.let(::kindOf) ?: NetworkKind.MOBILE
    } catch (_: Exception) {
        NetworkKind.MOBILE
    }

    private fun kindOf(caps: NetworkCapabilities): NetworkKind = NetworkKind.classify(
        notMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    )

    private fun usable(caps: NetworkCapabilities): Boolean =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
