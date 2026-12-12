package com.amurcanov.tgwsproxy

import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat

object ProxyController {

    suspend fun startFromSavedSettings(
        context: Context,
        showInvalidPortToast: Boolean = false
    ): Boolean {
        val settingsStore = SettingsStore(context)
        settingsStore.migrateLegacyDefaults()
        val config = settingsStore.launchSettings()
        if (config.port !in 1..65535) {
            if (showInvalidPortToast) {
                Toast.makeText(context, context.getString(R.string.invalid_port), Toast.LENGTH_SHORT).show()
            }
            syncProxyTile(context)
            return false
        }

        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ProxyService::class.java).apply {
                    action = ProxyService.ACTION_START
                    putExtra(ProxyService.EXTRA_BIND_IP, config.host)
                    putExtra(ProxyService.EXTRA_PORT, config.port)
                    putExtra(ProxyService.EXTRA_IPS, config.ips)
                    putExtra(ProxyService.EXTRA_POOL_SIZE, config.poolSize)
                    putExtra(ProxyService.EXTRA_CFPROXY_ENABLED, config.cfEnabled)
                    putExtra(ProxyService.EXTRA_CFPROXY_PRIORITY, true)
                    putExtra(
                        ProxyService.EXTRA_CFPROXY_DOMAIN,
                        config.cfDomain
                    )
                    putExtra(ProxyService.EXTRA_SECRET_KEY, config.secret)
                }
            )
        } catch (e: RuntimeException) {
            Log.w("ProxyController", "Android refused service startup", e)
            if (showInvalidPortToast) {
                Toast.makeText(context, R.string.proxy_start_failed, Toast.LENGTH_LONG).show()
            }
            syncProxyTile(context)
            return false
        }
        syncProxyTile(context)
        return true
    }

    fun stop(context: Context) {
        context.startService(
            Intent(context, ProxyService::class.java).apply {
                action = ProxyService.ACTION_STOP
            }
        )
        syncProxyTile(context)
    }
}
