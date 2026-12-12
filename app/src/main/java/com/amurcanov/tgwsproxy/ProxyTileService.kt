package com.amurcanov.tgwsproxy

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ProxyTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listenJob?.cancel()
        listenJob = scope.launch {
            ProxyService.status.collectLatest { renderTile() }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()

        val toggleAction: () -> Unit = {
            scope.launch {
                val state = ProxyService.status.value
                if (state.canStart) {
                    ProxyController.startFromSavedSettings(
                        context = this@ProxyTileService,
                        showInvalidPortToast = true
                    )
                } else if (state != ProxyStatus.Stopping) {
                    ProxyController.stop(this@ProxyTileService)
                }
            }
        }

        if (isLocked) {
            unlockAndRun(toggleAction)
        } else {
            toggleAction()
        }
    }

    override fun onDestroy() {
        listenJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun renderTile() {
        qsTile?.apply {
            label = "Telegram WS Proxy"
            icon = Icon.createWithResource(this@ProxyTileService, R.drawable.ic_qs_proxy_t)
            val status = ProxyService.status.value
            state = when (status) {
                is ProxyStatus.Running -> Tile.STATE_ACTIVE
                ProxyStatus.Stopping -> Tile.STATE_UNAVAILABLE
                else -> Tile.STATE_INACTIVE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = getString(when (status) {
                    is ProxyStatus.Running -> R.string.tile_connected
                    ProxyStatus.Starting -> R.string.status_connecting
                    ProxyStatus.Restarting -> R.string.notification_restarting
                    ProxyStatus.Stopping -> R.string.notification_stopping
                    else -> R.string.tile_disconnected
                })
            }
            contentDescription = label
            updateTile()
        }
    }
}

// Some supported devices predate TileService. Keep the guard outside the class
// so these devices can start the proxy without loading its unavailable superclass.
internal fun syncProxyTile(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        runCatching {
            TileService.requestListeningState(context, ComponentName(context, ProxyTileService::class.java))
        }
    }
}
