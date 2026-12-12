package com.amurcanov.tgwsproxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate

// An explicit interface IP may disappear during handover. Never tear down
// such a listener or silently widen its binding to all interfaces.
internal fun canRebindAfterHandover(host: String): Boolean =
    host.startsWith("127.") || host == "0.0.0.0" || host == "localhost" ||
        host == "::1" || host == "::"

/**
 * Keep the local listener available while offline. Only rebuild the upstream
 * connections once a different default route or a restored route is present.
 */
internal class RouteChanges(initial: Long?) {
    private var current = initial

    fun shouldReconnect(next: Long?): Boolean {
        val changed = next != current
        current = next
        return changed && next != null
    }
}

private const val SETTLE_MS = 1_500L

@Suppress("DEPRECATION")
private fun ConnectivityManager.route(): Long? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) return activeNetwork?.networkHandle
    // API 21 and 22 only expose the current transport via activeNetworkInfo.
    return activeNetworkInfo?.takeIf { it.isConnected }?.type?.toLong()
}

private fun ConnectivityManager.changes() = callbackFlow<Unit> {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        registerDefaultNetworkCallback(callback)
    } else {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        registerNetworkCallback(request, callback)
    }
    trySend(Unit) // Recheck the interval between reading the initial route and registration.
    awaitClose { unregisterNetworkCallback(callback) }
}

internal suspend fun observeRouteChanges(context: Context, reconnect: () -> Unit) {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
    try {
        val routes = RouteChanges(manager.route())
        manager.changes().conflate().collectLatest {
            // A handover can report the old and new transports in either order.
            delay(SETTLE_MS)
            if (routes.shouldReconnect(manager.route())) reconnect()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: RuntimeException) {
        // A device can deny network observations. Manual restart remains available.
        Log.w("ProxyService", "Network observation unavailable", error)
    }
}
