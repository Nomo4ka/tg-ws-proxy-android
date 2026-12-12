package com.amurcanov.tgwsproxy

import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    @Test fun startOnlyWhenIdleOrAfterError() {
        assertTrue(ProxyStatus.Idle.canStart)
        assertTrue(ProxyStatus.Failed("busy").canStart)
        assertFalse(ProxyStatus.Starting.canStart)
        assertFalse(ProxyStatus.Stopping.canStart)
        assertFalse(ProxyStatus.Restarting.canStart)
        assertFalse(ProxyStatus.Running("localhost", 1443, "", 4, true).canStart)
    }

    @Test fun statsUseExactCountersEvenAfterRounding() {
        val stats = SessionStats.parse(
            "total=7 active=2 up=1.0KB down=4.0GB up_bytes=1025 down_bytes=4294967297", 90061
        )
        assertEquals(1025L, stats.uploaded)
        assertEquals(4294967297L, stats.downloaded)
        assertEquals(2, stats.active)
        assertEquals("25:01:01", stats.duration)
    }

    @Test fun malformedCountersDoNotCrashNotifications() {
        assertEquals(SessionStats(), SessionStats.parse("active=-3 up_bytes=bad", 0))
    }

    @Test fun retriesKeepTheUsersChosenInterval() {
        val last = 100000L
        assertNull(UpdateSchedule(UPDATE_CHECK_NEVER, last, true).delayMillis(last))
        assertEquals(1800000L, UpdateSchedule(12, last, true).delayMillis(last))
        assertEquals(43199000L, UpdateSchedule(12, last, false).delayMillis(last + 1000))
        assertEquals(0L, UpdateSchedule(12, last, false).delayMillis(last - 1))
        assertEquals(0L, UpdateSchedule(12, last, true).delayMillis(last + 1800000))
    }

    @Test fun stableVersionComparison() {
        assertTrue(isNewerVersion("1.2.5-local", "v1.2.6-local"))
        assertTrue(isNewerVersion("1.2.9-local", "v1.2.10-local"))
        assertFalse(isNewerVersion("1.2.6-local", "v1.2.6-local"))
        assertFalse(isNewerVersion("1.2.6-local", "v1.2.7-beta"))
        assertFalse(isNewerVersion("1.2.6-local", "v1.2.5-local"))
    }
}
