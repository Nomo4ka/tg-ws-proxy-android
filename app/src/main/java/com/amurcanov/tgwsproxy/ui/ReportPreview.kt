package com.amurcanov.tgwsproxy.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.amurcanov.tgwsproxy.BuildConfig
import com.amurcanov.tgwsproxy.LogManager
import com.amurcanov.tgwsproxy.ProxyService
import com.amurcanov.tgwsproxy.ProxyStatus
import com.amurcanov.tgwsproxy.R

internal fun buildSupportReport(
    context: Context,
    savedPoolSize: Int,
    savedCfEnabled: Boolean
): String = buildString {
    val live = ProxyService.status.value as? ProxyStatus.Running
    val cf = live?.cfEnabled ?: savedCfEnabled
    val mode = if (cf) "Cloudflare" else context.getString(R.string.report_mode_direct)
    val errors = safeLogSummary(LogManager.logs.value, errorsOnly = true)
    appendLine(context.getString(R.string.report_app_version, BuildConfig.VERSION_NAME))
    appendLine("Android API ${Build.VERSION.SDK_INT} · ${safeAbi(Build.SUPPORTED_ABIS.firstOrNull())}")
    appendLine(context.getString(R.string.report_mode, mode))
    appendLine(context.getString(R.string.report_ws_pool, live?.poolSize ?: savedPoolSize))
    appendLine()
    appendLine(context.getString(R.string.report_recent_errors))
    append(errors.ifBlank { context.getString(R.string.none_lower) })
}

@Composable
internal fun ReportPreview(text: String, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.report_preview_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.report_preview_note))
                Spacer(Modifier.height(16.dp))
                Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val copied = copySummary(context, text)
                val result = if (copied) R.string.report_copied else R.string.report_copy_error
                Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
                if (copied) onClose()
            }) {
                Text(stringResource(R.string.copy))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        }
    )
}

private fun copySummary(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    val clip = ClipData.newPlainText("TG WS Proxy", text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    return try {
        clipboard.setPrimaryClip(clip)
        true
    } catch (_: RuntimeException) {
        false
    }
}
