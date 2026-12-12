package com.amurcanov.tgwsproxy

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val UPDATE_CHECK_NEVER = -1
const val DEFAULT_UPDATE_CHECK_INTERVAL_HOURS = 12
private const val GITHUB_REPOSITORY = "Nomo4ka/tg-ws-proxy-android"
internal const val PROJECT_GITHUB_URL = "https://github.com/$GITHUB_REPOSITORY"
private const val UPDATE_LOG_TAG = "TgWsProxy"
private const val GITHUB_RELEASES_API_URL = "https://api.github.com/repos/$GITHUB_REPOSITORY/releases"
private const val GITHUB_LATEST_RELEASE_WEB_URL = "$PROJECT_GITHUB_URL/releases/latest"
private const val GITHUB_RELEASE_TAG_URL_PREFIX = "$PROJECT_GITHUB_URL/releases/tag/"
private const val GITHUB_API_RATE_LIMIT_FALLBACK_MS = 30L * 60L * 1000L
private val VERSION_TAG_REGEX = Regex("v?(\\d+(?:\\.\\d+)*)(?:-local)?", RegexOption.IGNORE_CASE)
@Volatile
private var githubApiCooldownUntilMs = 0L

fun updateIntervalHoursToMillis(hours: Int): Long? = when {
    hours <= 0 -> null
    else -> hours * 60L * 60L * 1000L
}

internal data class UpdateSchedule(val hours: Int, val lastAttempt: Long, val failed: Boolean) {
    fun delayMillis(now: Long): Long? {
        val interval = updateIntervalHoursToMillis(hours) ?: return null
        if (lastAttempt <= 0L || lastAttempt > now) return 0L
        val wait = if (failed) minOf(interval, 30L * 60 * 1000) else interval
        return (wait - (now - lastAttempt)).coerceAtLeast(0L)
    }
}

fun updateIntervalLabel(context: Context, hours: Int): String = when (hours) {
    7 -> context.getString(R.string.interval_7h)
    24 -> context.getString(R.string.interval_24h)
    48 -> context.getString(R.string.interval_48h)
    UPDATE_CHECK_NEVER -> context.getString(R.string.interval_never)
    else -> context.getString(R.string.interval_hours, hours)
}

fun updateIntervalLabel(hours: Int): String = when (hours) {
    7 -> "7 h"
    24 -> "24 h"
    48 -> "48 h"
    UPDATE_CHECK_NEVER -> "Never"
    else -> "$hours h"
}

data class AppReleaseInfo(
    val versionTag: String,
    val releaseUrl: String
)

const val UPDATE_DIALOG_ACTION_POSTPONED = "postponed"
const val UPDATE_DIALOG_ACTION_UPDATE = "update"

internal class ReleaseChecks(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val request: suspend () -> AppReleaseInfo?
) {
    private val lock = Mutex()
    @Volatile private var generation = 0L
    private var lastResult: AppReleaseInfo? = null
    private var completedAt = 0L

    suspend fun check(manual: Boolean): AppReleaseInfo? {
        val seen = generation
        return lock.withLock {
            // Share an overlapping request, including a failed one. A later manual
            // retry always goes to GitHub. Auto checks can reuse recent results.
            if (seen != generation || (!manual && generation != 0L && clock() - completedAt in 0L..59_999L)) {
                return@withLock lastResult
            }
            lastResult = request()
            completedAt = clock()
            generation++
            lastResult
        }
    }
}

private val releaseChecks = ReleaseChecks { withContext(Dispatchers.IO) {
    fetchReleaseFromLatestWebRedirect()
        ?: fetchReleaseFromLatestEndpoint()
        ?: fetchLatestStableReleaseFromList()
} }

suspend fun fetchLatestReleaseInfo(manual: Boolean = false): AppReleaseInfo? =
    releaseChecks.check(manual)

fun isNewerVersion(local: String, remote: String): Boolean {
    val localParts = versionParts(local)
    val remoteParts = versionParts(remote)
    if (remoteParts.isEmpty()) return false

    val maxLen = maxOf(localParts.size, remoteParts.size)

    for (i in 0 until maxLen) {
        val l = localParts.getOrElse(i) { 0 }
        val r = remoteParts.getOrElse(i) { 0 }
        if (r > l) return true
        if (r < l) return false
    }

    return false
}

private fun fetchLatestStableReleaseFromList(): AppReleaseInfo? {
    val response = fetchGitHubApi("$GITHUB_RELEASES_API_URL?per_page=30") ?: return null
    val releases = try {
        JSONArray(response)
    } catch (e: Exception) {
        Log.w(UPDATE_LOG_TAG, "[WARN] Update check: failed to parse releases list", e)
        return null
    }

    var bestRelease: AppReleaseInfo? = null
    for (i in 0 until releases.length()) {
        val json = releases.optJSONObject(i) ?: continue
        val release = json.toAppReleaseInfo() ?: continue
        if (bestRelease == null || isNewerVersion(bestRelease.versionTag, release.versionTag)) {
            bestRelease = release
        }
    }

    return bestRelease
}

private fun fetchReleaseFromLatestEndpoint(): AppReleaseInfo? {
    val response = fetchGitHubApi("$GITHUB_RELEASES_API_URL/latest") ?: return null
    val json = try {
        JSONObject(response)
    } catch (e: Exception) {
        Log.w(UPDATE_LOG_TAG, "[WARN] Update check: failed to parse latest release", e)
        return null
    }

    return json.toAppReleaseInfo()
}

private fun fetchReleaseFromLatestWebRedirect(): AppReleaseInfo? {
    var conn: HttpURLConnection? = null
    return try {
        conn = URL(GITHUB_LATEST_RELEASE_WEB_URL).openConnection() as HttpURLConnection
        applyNoCacheHeaders(conn)
        conn.instanceFollowRedirects = false
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", "text/html,*/*")
        conn.setRequestProperty("User-Agent", "TGWSProxyAndroid/${BuildConfig.VERSION_NAME}")
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000

        val responseCode = conn.responseCode
        val location = conn.getHeaderField("Location")
        if (responseCode in 300..399 && !location.isNullOrBlank()) {
            val releaseUrl = URL(URL(GITHUB_LATEST_RELEASE_WEB_URL), location).toString()
            releaseInfoFromUrl(releaseUrl)?.let { return it }
        }

        Log.w(UPDATE_LOG_TAG, "[WARN] Update check: GitHub web fallback returned $responseCode")
        null
    } catch (e: Exception) {
        Log.w(UPDATE_LOG_TAG, "[WARN] Update check: GitHub web fallback failed", e)
        null
    } finally {
        conn?.disconnect()
    }
}

private fun fetchGitHubApi(url: String): String? {
    val now = System.currentTimeMillis()
    if (now < githubApiCooldownUntilMs) {
        return null
    }

    return fetchHttpText(
        url = url,
        sourceLabel = "GitHub API",
        accept = "application/vnd.github+json",
        isGitHubApi = true
    )
}

private fun fetchHttpText(
    url: String,
    sourceLabel: String,
    accept: String,
    isGitHubApi: Boolean = false
): String? {
    var conn: HttpURLConnection? = null
    return try {
        conn = URL(url).openConnection() as HttpURLConnection
        applyNoCacheHeaders(conn)
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", accept)
        if (isGitHubApi) {
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        conn.setRequestProperty("User-Agent", "TGWSProxyAndroid/${BuildConfig.VERSION_NAME}")
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000

        val responseCode = conn.responseCode
        val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

        if (responseCode in 200..299) {
            if (isGitHubApi) {
                githubApiCooldownUntilMs = 0L
            }
            response
        } else {
            if (isGitHubApi) {
                noteGitHubApiCooldown(conn, responseCode, response)
            }
            Log.w(
                UPDATE_LOG_TAG,
                "[WARN] Update check: $sourceLabel returned $responseCode ${response.take(300)}"
            )
            null
        }
    } catch (e: Exception) {
        Log.w(UPDATE_LOG_TAG, "[WARN] Update check: $sourceLabel request failed", e)
        null
    } finally {
        conn?.disconnect()
    }
}

private fun applyNoCacheHeaders(conn: HttpURLConnection) {
    conn.useCaches = false
    conn.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
    conn.setRequestProperty("Pragma", "no-cache")
    conn.setRequestProperty("Expires", "0")
}

private fun noteGitHubApiCooldown(conn: HttpURLConnection, responseCode: Int, response: String) {
    if (responseCode != HttpURLConnection.HTTP_FORBIDDEN && responseCode != 429) {
        return
    }

    val now = System.currentTimeMillis()
    val retryAfterUntil = conn
        .getHeaderField("Retry-After")
        ?.trim()
        ?.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.let { now + it * 1000L }
    val rateLimitResetUntil = conn
        .getHeaderField("X-RateLimit-Reset")
        ?.trim()
        ?.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.let { it * 1000L }
    val fallbackUntil = now + if (response.contains("rate limit", ignoreCase = true)) {
        GITHUB_API_RATE_LIMIT_FALLBACK_MS
    } else {
        5L * 60L * 1000L
    }

    val cooldownUntil = listOfNotNull(retryAfterUntil, rateLimitResetUntil)
        .filter { it > now }
        .minOrNull()
        ?: fallbackUntil

    if (cooldownUntil > githubApiCooldownUntilMs) {
        githubApiCooldownUntilMs = cooldownUntil
        Log.w(
            UPDATE_LOG_TAG,
            "[WARN] Update check: GitHub API cooldown ${(cooldownUntil - now) / 1000}s after HTTP $responseCode"
        )
    }
}

private fun JSONObject.toAppReleaseInfo(): AppReleaseInfo? {
    if (optBoolean("draft") || optBoolean("prerelease")) return null

    return releaseInfoFromUrl(optString("html_url"))?.takeIf {
        it.versionTag.equals(optString("tag_name"), ignoreCase = true)
    }
}

private fun versionParts(version: String): List<Int> {
    val versionNumbers = VERSION_TAG_REGEX.matchEntire(version.trim())?.groupValues?.get(1)
        ?: return emptyList()
    return versionNumbers.split(".").map { it.toIntOrNull() ?: return emptyList() }
}

private fun releaseInfoFromUrl(releaseUrl: String): AppReleaseInfo? {
    if (!releaseUrl.startsWith(GITHUB_RELEASE_TAG_URL_PREFIX, ignoreCase = true)) return null
    val versionTag = releaseUrl.substring(GITHUB_RELEASE_TAG_URL_PREFIX.length)
    if (versionParts(versionTag).isEmpty()) return null
    return AppReleaseInfo(versionTag = versionTag, releaseUrl = releaseUrl)
}
