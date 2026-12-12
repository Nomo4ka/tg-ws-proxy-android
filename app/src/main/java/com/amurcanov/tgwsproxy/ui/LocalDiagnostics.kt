package com.amurcanov.tgwsproxy.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.amurcanov.tgwsproxy.NativeProxy
import com.amurcanov.tgwsproxy.ProxyService
import com.amurcanov.tgwsproxy.ProxyStatus
import com.amurcanov.tgwsproxy.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Finding { OK, NOTE, ATTENTION }

internal data class CheckResult(val title: Int, val explanation: Int, val finding: Finding)

// A snapshot of local signals only. Don't open a test connection to the proxy:
// that would create a bogus client and a failed handshake in the user's logs.
internal suspend fun runLocalChecks(context: Context): List<CheckResult> = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    listOf(
        checkSafely(R.string.diag_network) { networkCheck(app) },
        checkSafely(R.string.diag_proxy) {
            val state = ProxyService.status.value
            val active = if (state is ProxyStatus.Running) NativeProxy.listenerActive() else null
            if (state !== ProxyService.status.value) {
                CheckResult(R.string.diag_proxy, R.string.diag_transition, Finding.NOTE)
            } else {
                listenerCheck(state, active)
            }
        },
        checkSafely(R.string.diag_telegram) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("tg://proxy"))
            val clients = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (clients.isEmpty()) {
                CheckResult(R.string.diag_telegram, R.string.diag_client_missing, Finding.ATTENTION)
            } else {
                CheckResult(R.string.diag_telegram, R.string.diag_client_found, Finding.OK)
            }
        },
        checkSafely(R.string.diag_background) {
            val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.P ->
                    CheckResult(R.string.diag_background, R.string.diag_background_legacy, Finding.NOTE)
                manager.isBackgroundRestricted ->
                    CheckResult(R.string.diag_background, R.string.diag_background_restricted, Finding.ATTENTION)
                else -> CheckResult(R.string.diag_background, R.string.diag_background_ok, Finding.OK)
            }
        },
        checkSafely(R.string.diag_notifications) {
            if (NotificationManagerCompat.from(app).areNotificationsEnabled()) {
                CheckResult(R.string.diag_notifications, R.string.diag_notifications_ok, Finding.OK)
            } else {
                CheckResult(R.string.diag_notifications, R.string.diag_notifications_off, Finding.NOTE)
            }
        }
    )
}

private inline fun checkSafely(title: Int, check: () -> CheckResult): CheckResult = try {
    check()
} catch (_: RuntimeException) {
    CheckResult(title, R.string.diag_unknown, Finding.NOTE)
} catch (_: LinkageError) {
    CheckResult(title, R.string.diag_unknown, Finding.NOTE)
}

@Suppress("DEPRECATION")
private fun networkCheck(context: Context): CheckResult {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val offline = CheckResult(R.string.diag_network, R.string.diag_offline, Finding.ATTENTION)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
        return if (manager.activeNetworkInfo?.isConnected == true) {
            CheckResult(R.string.diag_network, R.string.diag_legacy_connected, Finding.NOTE)
        } else offline
    }
    val network = manager.activeNetwork ?: return offline
    val capabilities = manager.getNetworkCapabilities(network)
        ?: return CheckResult(R.string.diag_network, R.string.diag_unknown, Finding.NOTE)
    return when {
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ->
            CheckResult(R.string.diag_network, R.string.diag_portal, Finding.ATTENTION)
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ->
            CheckResult(R.string.diag_network, R.string.diag_online, Finding.OK)
        else -> CheckResult(R.string.diag_network, R.string.diag_unverified, Finding.NOTE)
    }
}

internal fun listenerCheck(state: ProxyStatus, active: Boolean?): CheckResult {
    val title = R.string.diag_proxy
    return when (state) {
        is ProxyStatus.Running -> when {
            active == null -> CheckResult(title, R.string.diag_unknown, Finding.NOTE)
            !active -> CheckResult(title, R.string.diag_listener_lost, Finding.ATTENTION)
            !isLoopback(state.host) -> CheckResult(title, R.string.diag_lan, Finding.ATTENTION)
            else -> CheckResult(title, R.string.diag_listener_ok, Finding.OK)
        }
        is ProxyStatus.Failed -> CheckResult(title, R.string.diag_failed, Finding.ATTENTION)
        ProxyStatus.Idle -> CheckResult(title, R.string.diag_idle, Finding.NOTE)
        else -> CheckResult(title, R.string.diag_transition, Finding.NOTE)
    }
}

private fun isLoopback(host: String): Boolean {
    if (host == "::1" || host == "[::1]" || host.equals("localhost", ignoreCase = true)) return true
    val parts = host.split('.')
    return parts.size == 4 && parts.first() == "127" && parts.all { (it.toIntOrNull() ?: -1) in 0..255 }
}
