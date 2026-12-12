package com.amurcanov.tgwsproxy

import android.content.Context
import android.os.SystemClock
import androidx.annotation.MainThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.TimeZone

internal data class Traffic(val down: Long = 0, val up: Long = 0) {
    operator fun plus(other: Traffic) = Traffic(down + other.down, up + other.up)
    val total get() = down + up
}

internal data class RateSample(val second: Long, val rate: Traffic)

internal data class TrafficSnapshot(
    val today: Long = 0,
    val days: Map<Long, Traffic> = emptyMap(),
    val samples: List<RateSample> = emptyList(),
    val enabled: Boolean = true
) {
    fun total(count: Int) = days.filterKeys { it in (today - count + 1)..today }
        .values.fold(Traffic(), Traffic::plus)

    fun moveTo(day: Long) = copy(
        today = day,
        days = days.filterKeys { it in day - 29..day }
    )

    fun advance(day: Long, previous: SessionStats, current: SessionStats): TrafficSnapshot {
        val delta = Traffic(
            (current.downloaded - previous.downloaded).coerceAtLeast(0),
            (current.uploaded - previous.uploaded).coerceAtLeast(0)
        )
        val elapsed = current.seconds - previous.seconds
        val base = if (today == day) this else moveTo(day)
        val points = if (elapsed > 0) {
            val speed = Traffic(delta.down / elapsed, delta.up / elapsed)
            samples.filter { it.second > current.seconds - 60 } + RateSample(current.seconds, speed)
        } else samples
        val updated = if (enabled && delta.total > 0) {
            base.days + (day to ((base.days[day] ?: Traffic()) + delta))
        } else base.days
        return base.copy(days = updated, samples = points)
    }
}

// One writer on the service/UI main thread. The persisted values never contain
// connection metadata or session samples. Batch disk writes during transfers.
internal object TrafficHistory {
    private const val FILE = "daily_traffic"
    private const val ENABLED = "enabled"
    private val current = MutableStateFlow(TrafficSnapshot())
    val state = current.asStateFlow()
    private var loaded = false
    private var previous: SessionStats? = null
    private var lastSave = 0L
    private var dirty = false

    private fun localDay(): Long {
        val now = System.currentTimeMillis()
        return (now + TimeZone.getDefault().getOffset(now)) / 86_400_000L
    }

    @MainThread
    fun load(context: Context) {
        val today = localDay()
        if (!loaded) {
            val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val enabled = prefs.getBoolean(ENABLED, true)
            val days = mutableMapOf<Long, Traffic>()
            if (enabled) {
                for ((key, value) in prefs.all) {
                    val day = key.toLongOrNull() ?: continue
                    val fields = (value as? String)?.split(',') ?: continue
                    if (fields.size != 2) continue
                    val down = fields[0].toLongOrNull() ?: continue
                    val up = fields[1].toLongOrNull() ?: continue
                    if (down >= 0 && up >= 0) days[day] = Traffic(down, up)
                }
            }
            current.value = TrafficSnapshot(days = days, enabled = enabled).moveTo(today)
            loaded = true
            dirty = days.size != current.value.days.size
        } else if (current.value.today != today) {
            current.value = current.value.moveTo(today)
            dirty = true
        }
        if (dirty && previous == null) save(context)
    }

    @MainThread
    fun begin(context: Context) {
        load(context)
        previous = SessionStats()
        current.value = current.value.copy(samples = emptyList())
    }

    @MainThread
    fun record(context: Context, stats: SessionStats) {
        val before = previous ?: return
        val old = current.value
        val next = old.advance(localDay(), before, stats)
        previous = stats
        current.value = next
        if (old.days !== next.days) dirty = true
        if (dirty && SystemClock.elapsedRealtime() - lastSave >= 60_000L) save(context)
    }

    @MainThread
    fun finish(context: Context) {
        previous = null
        current.value = current.value.copy(samples = emptyList())
        if (dirty) save(context)
    }

    @MainThread
    fun reset(context: Context, enabled: Boolean = current.value.enabled) {
        // Keep the current counter baseline. The next sample adds only new traffic.
        current.value = current.value.copy(enabled = enabled, days = emptyMap())
        save(context)
    }

    private fun save(context: Context) {
        val data = current.value
        val edit = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().clear().putBoolean(ENABLED, data.enabled)
        for ((key, traffic) in data.days) {
            edit.putString(key.toString(), "${traffic.down},${traffic.up}")
        }
        edit.apply()
        lastSave = SystemClock.elapsedRealtime()
        dirty = false
    }
}
