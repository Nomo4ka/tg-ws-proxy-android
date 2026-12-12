package com.amurcanov.tgwsproxy.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amurcanov.tgwsproxy.R
import com.amurcanov.tgwsproxy.Traffic
import com.amurcanov.tgwsproxy.TrafficHistory
import com.amurcanov.tgwsproxy.formatBytes

@Composable
internal fun LiveTraffic() {
    val snapshot by TrafficHistory.state.collectAsStateWithLifecycle()
    val samples = snapshot.samples
    val current = samples.lastOrNull()?.rate ?: Traffic()
    val down = MaterialTheme.colorScheme.primary
    val up = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Text(stringResource(R.string.rate_down, formatBytes(current.down)), color = down,
            style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.rate_up, formatBytes(current.up)), color = up,
            style = MaterialTheme.typography.labelLarge)
    }
    Canvas(Modifier.fillMaxWidth().padding(8.dp).height(44.dp)) {
        for (i in 0..2) {
            val y = i * size.height / 2
            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        val peak = samples.maxOfOrNull { maxOf(it.rate.down, it.rate.up, 1L) } ?: return@Canvas
        val end = samples.last().second
        for (download in listOf(false, true)) {
            var previous: Offset? = null
            val color = if (download) down else up
            for (p in samples) {
                val value = if (download) p.rate.down else p.rate.up
                val point = Offset(size.width * (1f - (end - p.second) / 60f),
                    size.height * (1f - value.toFloat() / peak))
                previous?.let { drawLine(color, it, point, 2.dp.toPx(), StrokeCap.Round) }
                previous = point
            }
            previous?.let { drawCircle(color, 2.5.dp.toPx(), it) }
        }
    }
}

@Composable
internal fun TrafficButton() {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { TrafficHistory.load(context); open = true }) {
        Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.traffic_history))
    }
    if (!open) return
    val snapshot by TrafficHistory.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    var period by rememberSaveable { mutableIntStateOf(7) }
    val total = snapshot.total(period)
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.traffic_history)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (snapshot.enabled) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (count in listOf(1, 7, 30)) {
                            val label = when (count) {
                                1 -> R.string.period_today
                                7 -> R.string.period_week
                                else -> R.string.period_month
                            }
                            FilterChip(selected = period == count, onClick = { period = count },
                                label = { Text(stringResource(label)) })
                        }
                    }
                    Text(formatBytes(total.total), style = MaterialTheme.typography.headlineMedium)
                    Text("↓ ${formatBytes(total.down)}     ↑ ${formatBytes(total.up)}",
                        style = MaterialTheme.typography.bodyMedium)
                    if (period > 1) {
                        val days = (period - 1 downTo 0).map { snapshot.days[snapshot.today - it]?.total ?: 0L }
                        val primary = MaterialTheme.colorScheme.primary
                        val neutral = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
                            val step = size.width / period
                            val peak = days.max().coerceAtLeast(1L)
                            days.forEachIndexed { index, bytes ->
                                val height = (size.height * bytes / peak).coerceAtLeast(2.dp.toPx())
                                drawRect(if (bytes > 0) primary else neutral,
                                    Offset(index * step + step * 0.13f, size.height - height),
                                    Size(step * 0.74f, height))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.period_start, period - 1), style = MaterialTheme.typography.labelSmall)
                            Text(stringResource(R.string.period_today), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    HorizontalDivider()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.history_keep), Modifier.weight(1f))
                    Switch(checked = snapshot.enabled, onCheckedChange = {
                        if (it) TrafficHistory.reset(context, enabled = true) else confirm = false
                    })
                }
                Text(stringResource(R.string.history_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        dismissButton = {
            if (snapshot.days.isNotEmpty()) TextButton(onClick = { confirm = true }) {
                Text(stringResource(R.string.clear))
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) } }
    )
    confirm?.let { keepEnabled ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(if (keepEnabled) R.string.history_delete else R.string.history_disable)) },
            text = { Text(stringResource(R.string.history_confirm)) },
            confirmButton = {
                TextButton(onClick = { TrafficHistory.reset(context, keepEnabled); confirm = null }) {
                    Text(stringResource(R.string.clear), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(android.R.string.cancel)) } }
        )
    }
}
