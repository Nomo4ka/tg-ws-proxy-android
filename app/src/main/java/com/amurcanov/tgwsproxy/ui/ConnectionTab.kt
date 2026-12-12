package com.amurcanov.tgwsproxy.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amurcanov.tgwsproxy.BuildConfig
import com.amurcanov.tgwsproxy.ProxyController
import com.amurcanov.tgwsproxy.ProxyService
import com.amurcanov.tgwsproxy.ProxyStatus
import com.amurcanov.tgwsproxy.formatBytes
import com.amurcanov.tgwsproxy.SettingsStore
import com.amurcanov.tgwsproxy.R
import kotlinx.coroutines.launch

@Composable
fun ConnectionTab(settingsStore: SettingsStore) {
    val context = LocalContext.current
    val status by ProxyService.status.collectAsStateWithLifecycle()
    val endpoint = status as? ProxyStatus.Running
    val isRunning = endpoint != null
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    val isReady by settingsStore.isReady.collectAsStateWithLifecycle(initialValue = false)

    // Settings
    val savedPort by settingsStore.port.collectAsStateWithLifecycle(initialValue = "1443")
    val savedBindIp by settingsStore.bindIp.collectAsStateWithLifecycle(initialValue = "127.0.0.1")
    val savedCfEnabled by settingsStore.cfproxyEnabled.collectAsStateWithLifecycle(initialValue = true)
    val savedPoolSize by settingsStore.poolSize.collectAsStateWithLifecycle(initialValue = 4)
    val savedSecretKey by settingsStore.secretKey.collectAsStateWithLifecycle(initialValue = "LOADING")

    val scope = rememberCoroutineScope()
    val currentVersion = remember { "v${BuildConfig.VERSION_NAME.removePrefix("v")}" }

    LaunchedEffect(settingsStore) {
        settingsStore.ensureSecretKey()
    }

    if (!isReady || !savedSecretKey.matches(Regex("[0-9a-fA-F]{32}"))) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp
            )
        }
        return
    }

    var submitting by remember { mutableStateOf(false) }
    val statusText = when (val state = status) {
        is ProxyStatus.Running -> stringResource(R.string.status_connected)
        is ProxyStatus.Failed -> state.message
        ProxyStatus.Starting -> stringResource(R.string.status_connecting)
        ProxyStatus.Restarting -> stringResource(R.string.notification_restarting)
        ProxyStatus.Stopping -> stringResource(R.string.notification_stopping)
        ProxyStatus.Idle -> stringResource(R.string.status_disconnected)
    }

    val port = endpoint?.port ?: savedPort.toIntOrNull() ?: 1443
    val secretForUrl = endpoint?.secret ?: savedSecretKey
    val bindIp = (endpoint?.host ?: savedBindIp).trim().ifEmpty { "127.0.0.1" }
    val proxyUrl = Uri.Builder()
        .scheme("https")
        .authority("t.me")
        .appendPath("proxy")
        .appendQueryParameter("server", bindIp)
        .appendQueryParameter("port", port.toString())
        .appendQueryParameter("secret", "dd$secretForUrl")
        .build()
    
    var applyMode by rememberSaveable { mutableStateOf("packages") }

    val connectAction = {
        if (status.canStart && !submitting) {
            submitting = true
            scope.launch {
                val started = try {
                    ProxyController.startFromSavedSettings(context, showInvalidPortToast = true)
                } finally {
                    submitting = false
                }
                if (started && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    val preferences = context.getSharedPreferences("permissions", Context.MODE_PRIVATE)
                    if (!preferences.getBoolean("notificationsRequested", false)) {
                        preferences.edit().putBoolean("notificationsRequested", true).apply()
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
        }
    }

    val disconnectAction = {
        if (!status.canStart && status != ProxyStatus.Stopping) {
            ProxyController.stop(context)
        }
    }

    val isActiveVisual = !status.canStart
    val toggleLabel = stringResource(if (isActiveVisual) R.string.notification_disconnect else R.string.proxy_start)
    val logoScale by animateFloatAsState(
        targetValue = if (isActiveVisual) 1.12f else 0.94f,
        animationSpec = tween(durationMillis = 650, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "logo_scale"
    )
    val verifiedReveal by animateFloatAsState(
        targetValue = if (isRunning) 1f else 0f,
        animationSpec = if (isRunning) {
            tween(durationMillis = 620, easing = FastOutSlowInEasing)
        } else {
            snap()
        },
        label = "verified_logo_reveal"
    )
    val logoInteractionSource = remember { MutableInteractionSource() }
    val statusColor by animateColorAsState(
        targetValue = if (isRunning) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "connection_status_color"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.section_launch),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.weight(1f))
            TrafficButton()
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            AppSectionCard(
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isRunning) 126.dp else 172.dp)
                            .clip(RoundedCornerShape(40.dp))
                            .semantics { contentDescription = toggleLabel }
                            .clickable(
                                enabled = !submitting && status != ProxyStatus.Stopping,
                                role = androidx.compose.ui.semantics.Role.Button,
                                interactionSource = logoInteractionSource,
                                indication = null,
                                onClick = if (isActiveVisual) disconnectAction else connectAction
                            )
                            .scale(logoScale)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_telegram_logo),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
                            alpha = 0.52f
                        )
                        Image(
                            painter = painterResource(id = R.drawable.ic_telegram_logo),
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    if (verifiedReveal > 0f) {
                                        val radius = maxOf(size.width, size.height) * verifiedReveal
                                        val revealPath = Path().apply {
                                            addOval(
                                                Rect(
                                                    left = center.x - radius,
                                                    top = center.y - radius,
                                                    right = center.x + radius,
                                                    bottom = center.y + radius
                                                )
                                            )
                                        }
                                        clipPath(revealPath) { this@drawWithContent.drawContent() }
                                    }
                                }
                        )
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (status is ProxyStatus.Failed) MaterialTheme.colorScheme.error else statusColor,
                        textAlign = TextAlign.Center
                    )

                    if (isRunning) SessionSummary()

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { 
                                if (applyMode == "packages") {
                                    applyToTelegramPackages(context, proxyUrl)
                                } else {
                                    openTelegram(context, proxyUrl.toString())
                                }
                            },
                            enabled = isRunning,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
                            )
                        ) {
                            Text(
                                stringResource(R.string.apply_in_telegram),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ModeChip(
                                label = stringResource(R.string.apply_packages),
                                selected = applyMode == "packages",
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) { applyMode = "packages" }
                            ModeChip(
                                label = stringResource(R.string.apply_link),
                                selected = applyMode == "link",
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) { applyMode = "link" }
                        }

                        ProxyStatusPanel(
                            cfEnabled = endpoint?.cfEnabled ?: savedCfEnabled,
                            poolSize = endpoint?.poolSize ?: savedPoolSize,
                            port = port.toString(),
                            version = currentVersion
                        )

                        Surface(
                            onClick = {
                                copyProxyLink(context, proxyUrl, R.string.copied)
                            },
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.copy_private_link),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = stringResource(R.string.copy),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionSummary() {
    val stats by ProxyService.stats.collectAsStateWithLifecycle()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                stringResource(R.string.session_summary, stats.duration, stats.active),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            LiveTraffic()
            Text(
                "↓ ${formatBytes(stats.downloaded)}     ↑ ${formatBytes(stats.uploaded)}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ProxyStatusPanel(
    cfEnabled: Boolean,
    poolSize: Int,
    port: String,
    version: String
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProxyStatusItem(
                text = if (cfEnabled) "CF" else stringResource(R.string.direct_mode),
                modifier = Modifier
                    .weight(0.9f)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            )
            ProxyStatusDivider()
            ProxyStatusItem(
                text = stringResource(R.string.pool_short, poolSize),
                modifier = Modifier
                    .weight(1.05f)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            )
            ProxyStatusDivider()
            ProxyStatusItem(
                text = stringResource(R.string.port_short, port),
                modifier = Modifier
                    .weight(1.35f)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            )
            ProxyStatusDivider()
            ProxyStatusItem(
                text = version,
                modifier = Modifier
                    .weight(1.1f)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun ProxyStatusItem(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ProxyStatusDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
    )
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        )
    ) {
        Text(
            label,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

private fun applyToTelegramPackages(context: Context, proxyUrl: Uri) {
    val telegramUrl = Uri.Builder()
        .scheme("tg")
        .authority("proxy")
        .encodedQuery(proxyUrl.encodedQuery)
        .build()
    val viewIntent = Intent(Intent.ACTION_VIEW, telegramUrl)
    val packages = context.packageManager
        .queryIntentActivities(viewIntent, PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo.packageName }
        .distinct()

    val launchIntent = when (packages.size) {
        0 -> {
            copyProxyLink(context, proxyUrl, R.string.telegram_link_copied)
            return
        }
        1 -> viewIntent.setPackage(packages.single())
        else -> Intent.createChooser(viewIntent, context.getString(R.string.choose_telegram_client))
    }

    try {
        context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        copyProxyLink(context, proxyUrl, R.string.telegram_link_copied)
    } catch (_: SecurityException) {
        copyProxyLink(context, proxyUrl, R.string.telegram_link_copied)
    }
}

private fun copyProxyLink(context: Context, proxyUrl: Uri, messageId: Int) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Proxy", proxyUrl.toString())
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    clipboard.setPrimaryClip(clip)
    Toast.makeText(context, messageId, Toast.LENGTH_SHORT).show()
}
