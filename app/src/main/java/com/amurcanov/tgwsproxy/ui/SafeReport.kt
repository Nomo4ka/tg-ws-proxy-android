package com.amurcanov.tgwsproxy.ui

import com.amurcanov.tgwsproxy.LogEntry

// Native messages can contain arbitrary strings from a remote peer. Export fixed
// categories only, including for previously unknown errors. Never fall back to
// a raw message or the entry key.
internal fun LogEntry.safeSummary(): String {
    val level = when (priority) {
        6 -> "ERROR"
        5 -> "WARN"
        4 -> "INFO"
        else -> "DEBUG"
    }
    val text = message.lowercase()
    val category = when {
        "bad handshake" in text -> "client_handshake"
        "bind listener" in text || "address already in use" in text -> "local_bind"
        "timed out" in text || "timeout" in text -> "timeout"
        "certificate" in text || "tls" in text -> "tls"
        "dns" in text || "resolve" in text -> "dns"
        "refused" in text -> "connection_refused"
        "reset" in text -> "connection_reset"
        "update check" in text -> "update_check"
        "no fallback" in text || "недоступны" in text -> "unavailable"
        "fallback" in text -> "fallback"
        "pool" in text || "пул" in text -> "pool"
        "websocket" in text || " ws " in text -> "websocket"
        "proxy запущен" in text -> "started"
        "stopproxy" in text -> "stop"
        "closed" in text -> "closed"
        else -> "other"
    }
    return "[$level] $category ×${count.coerceAtLeast(1)}"
}

internal fun safeLogSummary(logs: List<LogEntry>, errorsOnly: Boolean): String {
    val selected = if (errorsOnly) {
        logs.asReversed().asSequence().filter { it.priority >= 5 }.take(10)
    } else {
        logs.asSequence()
    }
    return selected.joinToString("\n") { it.safeSummary() }
}

internal fun safeAbi(raw: String?): String = when (raw) {
    "arm64-v8a", "armeabi-v7a", "x86", "x86_64" -> raw
    else -> "other"
}
