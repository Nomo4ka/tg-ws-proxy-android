package com.amurcanov.tgwsproxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.Executors

class ProxyService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var statsJob: Job? = null
    private var transitionJob: Job? = null
    private var session: SessionProgress? = null
    private var lastNotificationContent: String = ""
    private var lastNotificationAtMs: Long = 0L
    private var notificationStartedAtMs: Long = 0L
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var lastConfig: Intent? = null

    companion object {
        const val ACTION_START = "com.amurcanov.tgwsproxy.START"
        const val ACTION_STOP = "com.amurcanov.tgwsproxy.STOP"
        const val ACTION_RESTART = "com.amurcanov.tgwsproxy.RESTART"
        const val EXTRA_BIND_IP = "EXTRA_BIND_IP"
        const val EXTRA_PORT = "EXTRA_PORT"
        const val EXTRA_IPS = "EXTRA_IPS"
        const val EXTRA_POOL_SIZE = "EXTRA_POOL_SIZE"
        const val EXTRA_CFPROXY_ENABLED = "EXTRA_CFPROXY_ENABLED"
        const val EXTRA_CFPROXY_PRIORITY = "EXTRA_CFPROXY_PRIORITY"
        const val EXTRA_CFPROXY_DOMAIN = "EXTRA_CFPROXY_DOMAIN"
        const val EXTRA_SECRET_KEY = "EXTRA_SECRET_KEY"
        
        private const val NOTIFICATION_ID = 101
        private const val CHANNEL_ID = "TG_WS_Proxy_Service_v4"
        private const val TAG = "ProxyService"

        // Wakelock refresh interval (25 min, re-acquire before 30-min timeout)
        private const val WAKELOCK_TIMEOUT_MS = 30L * 60 * 1000
        private const val WAKELOCK_REFRESH_MS = 25L * 60 * 1000

        // Stats/notification update interval
        private const val STATS_UPDATE_MS = 3_000L
        private const val SAVER_UPDATE_MS = 10_000L
        private const val NOTIFICATION_MIN_UPDATE_MS = 3_000L

        // FIFO across service recreation. A late start cannot overtake cleanup.
        private val nativeDispatcher = Executors.newSingleThreadExecutor { task ->
            Thread(task, "ProxyLifecycle").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        private val _status = MutableStateFlow<ProxyStatus>(ProxyStatus.Idle)
        val status: StateFlow<ProxyStatus> = _status
        private val _stats = MutableStateFlow(SessionStats())
        val stats: StateFlow<SessionStats> = _stats

        private const val RUN_STATE = "proxy_session"
        private const val INTERRUPTED = "running"

        // A prompt is offered once. Only an explicit user action can start the
        // proxy from this marker, which contains no address or credentials.
        fun consumeInterruptedSession(context: Context): Boolean {
            if (_status.value != ProxyStatus.Idle) return false
            val prefs = context.getSharedPreferences(RUN_STATE, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(INTERRUPTED, false)) return false
            prefs.edit().remove(INTERRUPTED).apply()
            return true
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (_status.value.canStart) {
                LogManager.clearLogs()
                startProxy(intent)
            }
            ACTION_RESTART -> {
                val config = lastConfig
                if (_status.value is ProxyStatus.Running && config != null) {
                    startProxy(config, restart = true)
                } else if (_status.value.canStart) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }
            ACTION_STOP -> {
                stopProxy()
                return START_NOT_STICKY
            }
            else -> if (_status.value.canStart) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        return START_REDELIVER_INTENT
    }

    private fun setStatus(value: ProxyStatus) {
        _status.value = value
        syncProxyTile(this)
        ProxyWidget.refresh(this)
    }

    private fun rememberSession(running: Boolean) {
        getSharedPreferences(RUN_STATE, MODE_PRIVATE).edit().putBoolean(INTERRUPTED, running).apply()
    }

    private fun startProxy(config: Intent, restart: Boolean = false) {
        lastConfig = config
        val host = config.getStringExtra(EXTRA_BIND_IP) ?: "127.0.0.1"
        val port = config.getIntExtra(EXTRA_PORT, 1443)
        val ips = config.getStringExtra(EXTRA_IPS).orEmpty()
        val pool = config.getIntExtra(EXTRA_POOL_SIZE, 4)
        val cf = config.getBooleanExtra(EXTRA_CFPROXY_ENABLED, true)
        val priority = config.getBooleanExtra(EXTRA_CFPROXY_PRIORITY, true)
        val domain = config.getStringExtra(EXTRA_CFPROXY_DOMAIN).orEmpty()
        val secret = config.getStringExtra(EXTRA_SECRET_KEY).orEmpty()

        statsJob?.cancel()
        if (!restart) _stats.value = SessionStats()
        setStatus(if (restart) ProxyStatus.Restarting else ProxyStatus.Starting)
        notificationStartedAtMs = System.currentTimeMillis()
        lastNotificationContent = getString(
            if (restart) R.string.notification_restarting else R.string.notification_starting
        )
        lastNotificationAtMs = SystemClock.elapsedRealtime()
        if (restart) {
            updateNotification(lastNotificationContent, force = true)
            releaseWakeLock()
        } else {
            try {
                val notification = createNotification(lastNotificationContent)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (e: RuntimeException) {
                Log.e(TAG, "Cannot enter foreground", e)
                finishService(getString(R.string.proxy_start_failed))
                return
            }
        }
        transitionJob = serviceScope.launch {
            if (restart && !stopNative()) {
                finishService(getString(R.string.proxy_stop_failed))
                return@launch
            }
            val result = try {
                withContext(nativeDispatcher) {
                    NativeProxy.setPoolSize(pool)
                    NativeProxy.setCfProxyCacheDir(cacheDir.absolutePath)
                    NativeProxy.setCfProxyConfig(cf, priority, domain)
                    NativeProxy.startProxy(host, port, ips, secret, 1)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Native startup failed", e)
                finishService(getString(R.string.proxy_start_failed))
                return@launch
            }
            if (result != 0) {
                val error = when (result) {
                    -3 -> getString(R.string.port_is_not_available, port)
                    -4 -> getString(R.string.proxy_bind_failed, port)
                    -5 -> getString(R.string.proxy_bind_timeout)
                    else -> getString(R.string.notification_start_error_code, result)
                }
                finishService(error)
                return@launch
            }
            if (session == null) {
                session = SessionProgress(SystemClock.elapsedRealtime())
                TrafficHistory.begin(this@ProxyService)
                rememberSession(true)
            } else {
                session?.nextListener()
                _stats.value = _stats.value.copy(active = 0)
            }
            setStatus(ProxyStatus.Running(host, port, secret, pool, cf))
            updateNotification(getString(R.string.notification_running), force = true)
            Log.i(TAG, "Proxy ready: listening on port $port")
            startStats(host)
        }
    }

    private fun startStats(host: String) {
        statsJob = serviceScope.launch {
            if (canRebindAfterHandover(host)) launch {
                observeRouteChanges(applicationContext) {
                    val config = lastConfig
                    if (config != null && _status.value is ProxyStatus.Running) {
                        Log.i(TAG, "Network changed, refreshing proxy connections")
                        startProxy(config, restart = true)
                    }
                }
            }
            SettingsStore(applicationContext).energySaving
                .distinctUntilChanged()
                .catch { error ->
                    Log.w(TAG, "Power settings unavailable", error)
                    emit(false)
                }
                .collectLatest { saving ->
                    releaseWakeLock()
                    coroutineScope {
                        if (!saving) launch {
                            while (isActive) {
                                acquireWakeLock()
                                delay(WAKELOCK_REFRESH_MS)
                                releaseWakeLock()
                            }
                        }
                        while (isActive) {
                            delay(if (saving) SAVER_UPDATE_MS else STATS_UPDATE_MS)
                            val stats = sampleTraffic() ?: continue
                            val traffic = formatBytes(stats.uploaded + stats.downloaded)
                            updateNotification(getString(R.string.notification_traffic, traffic, stats.active))
                        }
                    }
                }
        }
    }

    private suspend fun sampleTraffic(): SessionStats? {
        val progress = session ?: return null
        return try {
            val raw = withContext(nativeDispatcher) { NativeProxy.getStats() } ?: return null
            val stats = progress.sample(raw, SystemClock.elapsedRealtime())
            _stats.value = stats
            TrafficHistory.record(this, stats)
            stats
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Stats update failed", e)
            null
        }
    }

    private suspend fun stopNative(): Boolean {
        return try {
            // StopProxy resets native byte counters. Account for the interval
            // since the last scheduled sample before relinquishing the port.
            sampleTraffic()
            val result = withContext(nativeDispatcher) { NativeProxy.stopProxy() }
            // -1 means there was no listener, e.g. a cancelled start.
            result == 0 || result == -1
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Native stop failed", e)
            false
        }
    }

    private fun stopProxy() {
        rememberSession(false)
        if (_status.value == ProxyStatus.Stopping) return
        if (_status.value.canStart) {
            stopSelf()
            return
        }
        setStatus(ProxyStatus.Stopping)
        transitionJob?.cancel()
        statsJob?.cancel()
        updateNotification(getString(R.string.notification_stopping), force = true)
        transitionJob = serviceScope.launch {
            finishService(if (stopNative()) null else getString(R.string.proxy_stop_failed))
        }
    }

    private fun finishSession() {
        if (session != null) {
            TrafficHistory.finish(this)
            session = null
        }
        _stats.value = SessionStats()
    }

    private fun finishService(error: String?) {
        lastConfig = null
        releaseWakeLock()
        rememberSession(false)
        finishSession()
        if (error == null) {
            setStatus(ProxyStatus.Idle)
        } else {
            setStatus(ProxyStatus.Failed(error))
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun updateNotification(content: String, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force) {
            if (content == lastNotificationContent) return
            if (lastNotificationAtMs != 0L && now - lastNotificationAtMs < NOTIFICATION_MIN_UPDATE_MS) return
        }

        lastNotificationContent = content
        lastNotificationAtMs = now
        try {
            val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(NOTIFICATION_ID, createNotification(content))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update notification", e)
        }
    }

    private fun acquireWakeLock() {
        try {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "TgWsProxy::ServiceWakeLock"
            ).apply {
                // Acquire with timeout. System may ignore indefinite wakelocks.
                acquire(WAKELOCK_TIMEOUT_MS)
            }
            Log.d(TAG, "WakeLock acquired (${WAKELOCK_TIMEOUT_MS / 60000}min)")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WakeLock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to release WakeLock", e)
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(serviceChannel)
        }
    }

    private fun createNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 1, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ProxyService::class.java).apply {
            action = ACTION_STOP
        }
        val restartIntent = Intent(this, ProxyService::class.java).apply {
            action = ACTION_RESTART
        }
        val restartPendingIntent = PendingIntent.getService(
            this, 2, restartIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Telegram WS Proxy")
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openPendingIntent) // Tap notification → open app
            .addAction(android.R.drawable.ic_popup_sync, getString(R.string.notification_restart), restartPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.notification_disconnect), stopPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setWhen(notificationStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        releaseWakeLock()
        if (!_status.value.canStart) {
            // onDestroy cannot suspend. Queue cleanup ahead of any new service.
            nativeDispatcher.executor.execute {
                runCatching { NativeProxy.stopProxy() }
                    .onFailure { Log.e(TAG, "Cleanup failed", it) }
            }
            finishSession()
            setStatus(ProxyStatus.Idle)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}

/** Counts one user session across any number of fresh native listeners. */
internal class SessionProgress(private val startedAt: Long) {
    private var prefix = SessionStats()
    private var latest = SessionStats()

    fun nextListener() {
        prefix = latest
    }

    fun sample(summary: String, now: Long): SessionStats {
        val current = SessionStats.parse(summary, (now - startedAt).coerceAtLeast(0L) / 1000)
        // A stop can interrupt a pending restart after native counters are cleared.
        latest = current.copy(
            uploaded = maxOf(latest.uploaded, prefix.uploaded + current.uploaded),
            downloaded = maxOf(latest.downloaded, prefix.downloaded + current.downloaded)
        )
        return latest
    }
}
