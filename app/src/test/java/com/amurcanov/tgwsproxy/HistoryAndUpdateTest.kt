package com.amurcanov.tgwsproxy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class HistoryAndUpdateTest {
    @Test fun daysAreRollingAndSessionResetDoesNotSubtract() {
        var series = TrafficSnapshot()
        for (day in 1L..40L) {
            series = series.advance(day, SessionStats(), SessionStats(2, 8, 0, 3))
        }
        assertEquals(30, series.days.size)
        assertEquals(10L, series.total(1).total)
        assertEquals(70L, series.total(7).total)
        assertEquals(300L, series.total(30).total)
        assertTrue(series.moveTo(71).days.isEmpty())
    }

    @Test fun successiveSamplesAreCountedOnceAndSpeedUsesElapsedTime() {
        val sample = SessionStats(500, 3000, 1, 10)
        val next = SessionStats(560, 3300, 2, 13)
        val snapshot = TrafficSnapshot().advance(1L, SessionStats(), sample)
            .advance(1L, sample, next).advance(1L, next, next)
        assertEquals(Traffic(3300, 560), snapshot.total(1))
        assertEquals(Traffic(100, 20), snapshot.samples.last().rate)
        assertEquals(2, snapshot.samples.size)
    }

    @Test fun disabledHistoryKeepsOnlyLiveSpeed() {
        val snapshot = TrafficSnapshot(enabled = false)
            .advance(1L, SessionStats(), SessionStats(12, 21, seconds = 3))
        assertTrue(snapshot.days.isEmpty())
        assertEquals(Traffic(7, 4), snapshot.samples.single().rate)
    }

    @Test fun clearDoesNotReAddOldTraffic() {
        val initial = SessionStats(1000, 3000, 1, 3)
        val snapshot = TrafficSnapshot().advance(1L, SessionStats(), initial)
            .copy(days = emptyMap()).advance(1L, initial, initial.copy(downloaded = 4000, seconds = 6))
        assertEquals(Traffic(1000, 0), snapshot.total(1))
    }

    @Test fun overlappingUpdateRequestsShareOneResult() = runBlocking {
        val signal = CompletableDeferred<Unit>()
        var hits = 0
        val checks = ReleaseChecks {
            hits++
            signal.await()
            AppReleaseInfo("v1.3.0-local", "test")
        }
        val auto = async { checks.check(false) }
        val manual = async { checks.check(true) }
        yield()
        signal.complete(Unit)
        assertEquals(auto.await(), manual.await())
        assertEquals(1, hits)
    }

    @Test fun manualRetryAfterFailureIsImmediate() = runBlocking {
        var clock = 0L
        var hits = 0
        val checks = ReleaseChecks({ clock }) { hits++; null }
        checks.check(false)
        checks.check(false)
        assertEquals(1, hits)
        checks.check(true)
        assertEquals(2, hits)
        clock += 60000L
        checks.check(false)
        assertEquals(3, hits)
    }
}
