package com.amurcanov.tgwsproxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkRecoveryTest {
    @Test fun onlyNetworkIndependentBindingsCanRestartAutomatically() {
        assertTrue(canRebindAfterHandover("127.0.0.1"))
        assertTrue(canRebindAfterHandover("0.0.0.0"))
        assertTrue(canRebindAfterHandover("::1"))
        assertFalse(canRebindAfterHandover("192.168.10.4"))
        assertFalse(canRebindAfterHandover("10.0.0.5"))
    }

    @Test fun startupAndDuplicateCallbacksLeaveConnectionsAlone() {
        val changes = RouteChanges(42)
        repeat(5) { assertFalse(changes.shouldReconnect(42)) }
    }

    @Test fun switchingToAnotherDefaultNetworkRebuildsOnce() {
        val changes = RouteChanges(42)
        assertTrue(changes.shouldReconnect(43))
        assertFalse(changes.shouldReconnect(43))
        assertTrue(changes.shouldReconnect(42))
    }

    @Test fun offlinePeriodsWaitForAWorkingRoute() {
        val changes = RouteChanges(42)
        repeat(3) { assertFalse(changes.shouldReconnect(null)) }
        assertTrue(changes.shouldReconnect(42))
        assertFalse(changes.shouldReconnect(42))
    }

    @Test fun proxyStartedOfflineRefreshesOnFirstNetwork() {
        val changes = RouteChanges(null)
        assertFalse(changes.shouldReconnect(null))
        assertTrue(changes.shouldReconnect(0))
    }

    @Test fun restartKeepsSessionAgeAndNeverCountsTheSameBytesTwice() {
        val progress = SessionProgress(5000L)
        val before = "active=2 up_bytes=120 down_bytes=300"
        assertEquals(SessionStats(120, 300, 2, 3), progress.sample(before, 8000))
        progress.sample(before, 8500)
        progress.nextListener()
        val after = "active=1 up_bytes=10 down_bytes=20"
        assertEquals(SessionStats(130, 320, 1, 5), progress.sample(after, 10000))
        assertEquals(SessionStats(130, 320, 1, 6), progress.sample(after, 11000))
        // A stop issued during restart can observe a listener that already reset.
        assertEquals(SessionStats(130, 320, 0, 7), progress.sample("active=0", 12000))
        progress.nextListener()
        assertEquals(SessionStats(140, 340, 1, 8), progress.sample(after, 13000))
    }
}
