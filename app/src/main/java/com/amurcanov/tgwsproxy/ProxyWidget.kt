package com.amurcanov.tgwsproxy

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ProxyWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != START && intent.action != STOP) {
            super.onReceive(context, intent)
            return
        }
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Main).launch {
            try {
                // A stale widget button must never invert the intended command.
                val state = ProxyService.status.value
                when {
                    intent.action == START && state.canStart ->
                        ProxyController.startFromSavedSettings(app, showInvalidPortToast = true)
                    intent.action == STOP && !state.canStart && state != ProxyStatus.Stopping ->
                        ProxyController.stop(app)
                }
                refresh(app)
            } catch (e: Exception) {
                Log.w("ProxyWidget", "Could not apply widget action", e)
                Toast.makeText(app, if (intent.action == START) R.string.proxy_start_failed
                    else R.string.proxy_stop_failed, Toast.LENGTH_SHORT).show()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val START = "com.amurcanov.tgwsproxy.WIDGET_START"
        private const val STOP = "com.amurcanov.tgwsproxy.WIDGET_STOP"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun refresh(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, ProxyWidget::class.java))
                if (ids.isNotEmpty()) render(context, manager, ids)
            }.onFailure { Log.w("ProxyWidget", "Widget update unavailable", it) }
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val state = ProxyService.status.value
            val label = when (state) {
                ProxyStatus.Idle -> R.string.status_disconnected
                ProxyStatus.Starting -> R.string.status_connecting
                ProxyStatus.Restarting -> R.string.notification_restarting
                ProxyStatus.Stopping -> R.string.notification_stopping
                is ProxyStatus.Running -> R.string.status_connected
                is ProxyStatus.Failed -> R.string.widget_retry
            }
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val command = Intent(context, ProxyWidget::class.java)
                .setAction(if (state.canStart) START else STOP)
            val views = RemoteViews(context.packageName, R.layout.proxy_widget).apply {
                setTextViewText(R.id.widget_state, context.getString(label))
                setTextViewText(R.id.widget_control, if (state.canStart) "▶" else "■")
                setContentDescription(R.id.widget_control, context.getString(
                    if (state.canStart) R.string.proxy_start else R.string.notification_disconnect))
                setOnClickPendingIntent(R.id.widget_open, PendingIntent.getActivity(context, 31, open, FLAGS))
                setOnClickPendingIntent(R.id.widget_control, PendingIntent.getBroadcast(context, 32, command, FLAGS))
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
