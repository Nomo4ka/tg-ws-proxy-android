package com.amurcanov.tgwsproxy

import java.util.Locale

sealed interface ProxyStatus {
    data object Idle : ProxyStatus
    data object Starting : ProxyStatus
    data object Restarting : ProxyStatus
    data object Stopping : ProxyStatus
    class Failed(val message: String) : ProxyStatus

    // Deliberately avoid generated toString() for sensitive connection data.
    class Running(
        val host: String,
        val port: Int,
        val secret: String,
        val poolSize: Int,
        val cfEnabled: Boolean
    ) : ProxyStatus

    val canStart: Boolean get() = this is Idle || this is Failed
}

data class SessionStats(
    val uploaded: Long = 0,
    val downloaded: Long = 0,
    val active: Int = 0,
    val seconds: Long = 0
) {
    val duration: String get() = String.format(
        Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60
    )

    companion object {
        fun parse(summary: String, seconds: Long): SessionStats {
            var up = 0L
            var down = 0L
            var active = 0
            for (field in summary.split(' ')) {
                val value = field.substringAfter('=')
                when (field.substringBefore('=')) {
                    "up_bytes" -> up = value.toLongOrNull()?.coerceAtLeast(0) ?: 0L
                    "down_bytes" -> down = value.toLongOrNull()?.coerceAtLeast(0) ?: 0L
                    "active" -> active = value.toIntOrNull()?.coerceAtLeast(0) ?: 0
                }
            }
            return SessionStats(up, down, active, seconds)
        }
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "${bytes} B"
    bytes < 1024L * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    else -> "%.2f GB".format(bytes / 1073741824.0)
}
