package com.amurcanov.tgwsproxy.ui

import com.amurcanov.tgwsproxy.LogEntry
import com.amurcanov.tgwsproxy.ProxyStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DiagnosticsTest {
    private fun entry(message: String, priority: Int = 6, count: Int = 1) =
        LogEntry("private-key", message, count, priority == 6, priority)

    @Test fun unknownMessagesNeverReachClipboard() {
        val log = entry("custom.example.org\nAuthorization: Bearer private-token " +
            "tg://proxy?server=192.168.10.1&secret=0123456789abcdef0123456789abcdef")
        assertEquals("[ERROR] other ×1", log.safeSummary())
        assertEquals("other", safeAbi("manufacturer-secret"))
    }

    @Test fun reportUsesOnlyRecentWarningsAndErrorCategories() {
        val messages = listOf(entry("DNS failure", 5), entry("status", 4)) +
            List(9) { entry("bad handshake for 127.0.0.1", 6, 3) } +
            entry("timeout https://private.example/path", 5)
        val lines = safeLogSummary(messages, errorsOnly = true).lines()
        assertEquals(10, lines.size)
        assertEquals("[WARN] timeout ×1", lines.first())
        assertEquals("[ERROR] client_handshake ×3", lines.last())
        assertFalse(lines.any { "127.0" in it || "private" in it })
    }

    @Test fun logsIncludeInfoButNeverRawAddressOrKey() {
        val logs = listOf(entry("pool hit via ::1", 4), entry("token=private", 5))
        assertEquals("[INFO] pool ×1\n[WARN] other ×1", safeLogSummary(logs, errorsOnly = false))
    }

    @Test fun listenerMustBeConfirmedAndLocal() {
        fun running(host: String) = ProxyStatus.Running(host, 1443, "private", 4, true)
        val local = running("127.0.0.1")
        assertEquals(Finding.OK, listenerCheck(local, true).finding)
        assertEquals(Finding.NOTE, listenerCheck(local, null).finding)
        assertEquals(Finding.ATTENTION, listenerCheck(local, false).finding)
        assertEquals(Finding.ATTENTION, listenerCheck(running("0.0.0.0"), true).finding)
        assertEquals(Finding.ATTENTION, listenerCheck(running("192.168.1.25"), true).finding)
        assertEquals(Finding.NOTE, listenerCheck(ProxyStatus.Restarting, true).finding)
        assertEquals(Finding.NOTE, listenerCheck(ProxyStatus.Idle, null).finding)
        assertEquals(Finding.ATTENTION, listenerCheck(ProxyStatus.Failed("private"), null).finding)
    }
}
